package com.pulse.tts.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pulse.tts.data.AppSettings
import com.pulse.tts.data.MAX_GITHUB_PROXIES
import com.pulse.tts.data.NetworkMonitor
import com.pulse.tts.data.ProxyProbe
import com.pulse.tts.data.SettingsStore
import com.pulse.tts.data.UpdateClient
import com.pulse.tts.data.buildProxiedUrl
import com.pulse.tts.data.githubProxyKey
import com.pulse.tts.data.normalizeGithubProxy
import com.pulse.tts.data.normalizeGithubProxyList
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.io.IOException

/**
 * GitHub 加速地址的增删排序与手动测速。
 *
 * 测速结果只保存在内存，离开页面即丢弃；不写入设置，也不参与自动排序。
 */
class GithubProxyViewModel(
    private val client: UpdateClient,
    private val settings: SettingsStore,
    private val network: NetworkMonitor,
) : ViewModel() {

    enum class AddResult { ADDED, INVALID, DUPLICATE, FULL }

    val appSettings: StateFlow<AppSettings> = settings.appSettings

    private val _probes = MutableStateFlow<Map<String, ProxyProbe>>(emptyMap())
    val probes: StateFlow<Map<String, ProxyProbe>> = _probes

    private val _testing = MutableStateFlow(false)
    val testing: StateFlow<Boolean> = _testing

    fun add(raw: String): AddResult {
        val normalized = normalizeGithubProxy(raw) ?: return AddResult.INVALID
        if (normalized.isBlank()) return AddResult.INVALID
        val current = appSettings.value.githubProxies
        if (current.size >= MAX_GITHUB_PROXIES) return AddResult.FULL
        val next = normalizeGithubProxyList(current + normalized)
        if (next.size <= current.size) return AddResult.DUPLICATE
        settings.updateAppSettings { it.copy(githubProxies = next) }
        return AddResult.ADDED
    }

    fun remove(url: String) {
        val key = githubProxyKey(url)
        settings.updateAppSettings { s ->
            s.copy(githubProxies = s.githubProxies.filterNot { githubProxyKey(it) == key })
        }
        _probes.value = _probes.value - url
    }

    fun move(url: String, delta: Int) {
        settings.updateAppSettings { s ->
            val list = s.githubProxies.toMutableList()
            val index = list.indexOfFirst { githubProxyKey(it) == githubProxyKey(url) }
            val target = index + delta
            if (index < 0 || target !in list.indices) return@updateAppSettings s
            list.add(target, list.removeAt(index))
            s.copy(githubProxies = list)
        }
    }

    fun clear() {
        settings.updateAppSettings { it.copy(githubProxies = emptyList()) }
        _probes.value = emptyMap()
    }

    /** 全量测速；返回非空字符串表示本次没有开始，界面用它提示原因。 */
    fun testAll(): String? {
        val targets = appSettings.value.githubProxies
        if (targets.isEmpty()) return "尚未添加加速地址"
        if (!network.checkNow()) return "当前无网络，未开始测速"
        if (_testing.value) return null
        _probes.value = targets.associateWith { ProxyProbe.Testing }
        _testing.value = true
        viewModelScope.launch {
            val results = coroutineScope {
                targets.map { proxy -> async { proxy to probe(proxy) } }.awaitAll()
            }
            _probes.value = results.toMap()
            _testing.value = false
        }
        return null
    }

    fun testOne(url: String) {
        if (!network.checkNow()) return
        _probes.value = _probes.value + (url to ProxyProbe.Testing)
        viewModelScope.launch {
            _probes.value = _probes.value + (url to probe(url))
        }
    }

    private suspend fun probe(proxy: String): ProxyProbe {
        val started = System.nanoTime()
        return try {
            withTimeout(PROBE_TIMEOUT_MS) {
                client.fetch(buildProxiedUrl(proxy, UpdateClient.MANIFEST_URL))
            }
            ProxyProbe.Ok((System.nanoTime() - started) / 1_000_000)
        } catch (e: TimeoutCancellationException) {
            ProxyProbe.Failed("超时")
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            ProxyProbe.Failed(failureReason(e))
        } catch (e: Exception) {
            ProxyProbe.Failed("网络错误")
        }
    }

    private fun failureReason(error: IOException): String {
        val message = error.message.orEmpty()
        return when {
            message.startsWith("HTTP ") -> message
            message.contains("格式无效") -> "内容无效"
            else -> "连接失败"
        }
    }

    private companion object {
        const val PROBE_TIMEOUT_MS = 8_000L
    }
}
