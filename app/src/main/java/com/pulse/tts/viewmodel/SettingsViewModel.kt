package com.pulse.tts.viewmodel

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pulse.tts.data.AppSettings
import com.pulse.tts.data.AppSettingsOptions
import com.pulse.tts.data.AudioCache
import com.pulse.tts.data.CallMode
import com.pulse.tts.data.LogStore
import com.pulse.tts.data.NodeRepository
import com.pulse.tts.data.SettingsStore
import com.pulse.tts.data.Voice
import com.pulse.tts.data.VoiceRepository
import com.pulse.tts.data.parseNodeBundle
import com.pulse.tts.data.volumeBoostAfterStep
import com.pulse.tts.playback.ReadTuning
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 设置页状态与配置写入。
 *
 * 所有配置都通过 [SettingsStore] 原子更新，主题等全局状态由 MainActivity 直接订阅，
 * 因此这里不需要额外缓存；节点与日志数量直接暴露仓库的 StateFlow。
 */
class SettingsViewModel(
    private val repo: NodeRepository,
    private val settings: SettingsStore,
    private val logs: LogStore,
    private val voices: VoiceRepository,
    private val cache: AudioCache,
) : ViewModel() {

    val appSettings: StateFlow<AppSettings> = settings.appSettings
    val synthSettings = settings.synthSettings
    val poolConfig = settings.poolConfig
    val nodes = repo.nodes
    val logCount = logs.count
    val voiceList: StateFlow<List<Voice>> = voices.voices

    private val _importing = MutableStateFlow(false)
    val importing: StateFlow<Boolean> = _importing

    private val _cacheBytes = MutableStateFlow(0L)

    /** 当前语音缓存占用（字节）；打开缓存托盘时刷新 */
    val cacheBytes: StateFlow<Long> = _cacheBytes

    fun refreshCacheSize() {
        viewModelScope.launch(Dispatchers.IO) {
            _cacheBytes.value = cache.stats().bytes
        }
    }

    /** 清空语音缓存，回调在主线提交释放的字节数 */
    fun clearAudioCache(onDone: (Long) -> Unit) {
        viewModelScope.launch(Dispatchers.IO) {
            val freed = cache.clear()
            _cacheBytes.value = 0L
            withContext(Dispatchers.Main) { onDone(freed) }
        }
    }

    fun setAudioCacheDays(days: Int) = updateApp {
        it.copy(audioCacheDays = days.coerceAtLeast(0))
    }

    fun updateApp(transform: (AppSettings) -> AppSettings) {
        settings.updateAppSettings(transform)
    }

    fun stepRate(delta: Int) = settings.updateSynthSettings {
        it.copy(rate = stepOption(it.rate, ReadTuning.RATES, delta))
    }

    fun stepPitch(delta: Int) = settings.updateSynthSettings {
        it.copy(pitch = stepOption(it.pitch, ReadTuning.PITCHES, delta))
    }

    fun stepCooldown(delta: Int) = updateApp {
        it.copy(cooldownMinutes = stepOption(it.cooldownMinutes, AppSettingsOptions.COOLDOWN_MINUTES, delta))
    }

    fun stepFailThreshold(delta: Int) = updateApp {
        it.copy(failThreshold = stepOption(it.failThreshold, AppSettingsOptions.FAIL_THRESHOLDS, delta))
    }

    fun stepVolumeBoost(delta: Int) = updateApp {
        it.copy(volumeBoost = volumeBoostAfterStep(it.volumeBoost, delta))
    }

    /**
     * 睡眠定时是「点一下换一个档位」的循环控件，必须能回到「关闭」。
     * 用 [cycleOption] 而不是 [stepOption]：后者到 60 分钟就夹死，关闭档位再也点不回来。
     */
    fun cycleSleep() = updateApp {
        it.copy(sleepMinutes = cycleOption(it.sleepMinutes, AppSettingsOptions.SLEEP_MINUTES))
    }

    fun cycleMode() = settings.updatePoolConfig { it.copy(mode = it.mode.nextMode()) }

    /** 托盘直接选档位，0 表示关闭；未知值归到关闭。 */
    fun setSleep(minutes: Int) = updateApp {
        it.copy(sleepMinutes = minutes.coerceAtLeast(0))
    }

    fun setMode(mode: CallMode) = settings.updatePoolConfig { it.copy(mode = mode) }

    fun clearLogs() = logs.clear()

    fun importNodes(raw: String, onDone: (String) -> Unit) {
        if (_importing.value) return
        viewModelScope.launch(Dispatchers.IO) {
            _importing.value = true
            val message = try {
                val bundle = parseNodeBundle(raw)
                val drafts = bundle.drafts
                if (drafts.isEmpty()) {
                    "没有可导入的有效节点"
                } else {
                    val existingUrls = repo.nodes.value.mapTo(mutableSetOf()) { it.baseUrl }
                    val unique = drafts.distinctBy { it.url.trimEnd('/') }
                    val added = unique.count { it.url.trimEnd('/') !in existingUrls }
                    repo.saveRawBatch(unique)
                    val restored = bundle.settings?.let { imported ->
                        settings.saveAppSettings(imported)
                        true
                    } ?: false
                    "导入完成：新增 $added 个，共 ${unique.size} 个" +
                        if (restored) "，已恢复偏好设置" else ""
                }
            } catch (e: Exception) {
                Log.w(TAG, "importNodes failed", e)
                "导入失败：${e.message ?: "未知错误"}"
            } finally {
                _importing.value = false
            }
            withContext(Dispatchers.Main) { onDone(message) }
        }
    }

    companion object {
        private const val TAG = "TTS-Agg"
    }
}

/** 在固定选项集中前后移动；未知值从第一项开始，越界时夹在两端。 */
internal fun <T> stepOption(current: T, options: List<T>, delta: Int): T {
    if (options.isEmpty()) return current
    val index = options.indexOf(current).takeIf { it >= 0 } ?: 0
    return options[(index + delta).coerceIn(0, options.lastIndex)]
}

/** 在固定选项集中向下循环；用于「点一下切下一档」且必须能回到首档的控件。 */
internal fun <T> cycleOption(current: T, options: List<T>): T {
    if (options.isEmpty()) return current
    val index = options.indexOf(current).takeIf { it >= 0 } ?: 0
    return options[(index + 1) % options.size]
}

internal fun CallMode.nextMode(): CallMode = when (this) {
    CallMode.AUTO -> CallMode.GROUP
    CallMode.GROUP -> CallMode.MANUAL
    CallMode.MANUAL -> CallMode.AUTO
}
