package com.pulse.tts

import android.app.Application
import android.content.Context
import android.os.Build
import com.pulse.tts.data.AudioCache
import com.pulse.tts.data.BuiltinTtsClient
import com.pulse.tts.data.LogStore
import com.pulse.tts.data.NetworkMonitor
import com.pulse.tts.data.NodePool
import com.pulse.tts.data.NodeRepository
import com.pulse.tts.data.NodeStore
import com.pulse.tts.data.SettingsStore
import com.pulse.tts.data.TtsApiClient
import com.pulse.tts.data.UpdateClient
import com.pulse.tts.data.UpdateDownloader
import com.pulse.tts.data.UpdateRepository
import com.pulse.tts.data.VoiceRepository
import com.pulse.tts.tts.SynthesisNotification
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

/**
 * 手写依赖容器（替代 Hilt）：
 * 本项目单例很少，一个 AppContainer 就够。
 *
 * 依赖方向（自下而上）：
 *   NodeStore / LogStore / SettingsStore   —— 存储层（SQLite / SharedPrefs）
 *   TtsApiClient                           —— 网络层（纯 HTTP，无状态存储）
 *   NodeRepository / VoiceRepository       —— 仓库层（存储 + 网络编排，暴露 StateFlow）
 *   NodePool                               —— 调度层（按配置路由合成请求）
 */
class AppContainer(context: Context) {
    val appContext = context.applicationContext

    // 存储层
    val settings = SettingsStore(appContext)
    val nodeStore = NodeStore(appContext)
    val logStore = LogStore(appContext)

    // 网络层
    val api = TtsApiClient()
    val builtinClient = BuiltinTtsClient()
    val networkMonitor = NetworkMonitor(appContext)

    // 缓存层
    val audioCache = AudioCache(appContext, settings)

    // 仓库层
    val nodeRepository = NodeRepository(appContext, nodeStore, api, builtinClient)
    val voiceRepository = VoiceRepository(appContext, settings, api) { nodeRepository.nodes.value }

    // 调度层
    val nodePool = NodePool(
        nodeRepository, settings, logStore, api, builtinClient, networkMonitor, audioCache,
    )

    init {
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            nodePool.ensureAutoQueueSeeded()
        }
    }

    // 更新检查
    val updateClient = UpdateClient()
    val updateRepository = UpdateRepository(
        settings = settings,
        client = updateClient,
        downloader = UpdateDownloader(
            http = updateClient.http,
            dir = File(appContext.cacheDir, "updates"),
        ),
        currentVersionCode = BuildConfig.VERSION_CODE,
        deviceAbis = Build.SUPPORTED_ABIS.toList(),
    )
}

class App : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        SynthesisNotification.ensureChannel(this)
    }
}

/** 从任意 Context 取容器 */
val Context.appContainer: AppContainer
    get() = (applicationContext as App).container
