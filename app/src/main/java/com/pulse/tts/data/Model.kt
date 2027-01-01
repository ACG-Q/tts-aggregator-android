package com.pulse.tts.data

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.util.UUID

const val BUILTIN_NODE_ID = "builtin-azure-tts"
const val BUILTIN_NODE_URL = "builtin://azure-tts"
const val BUILTIN_NODE_LABEL = "内置兜底"

/** 内置兜底节点的默认音色（与普通节点默认音色一致） */
const val BUILTIN_DEFAULT_VOICE = "zh-CN-XiaoxiaoNeural"

/** 部署的 API 世代（探测时识别，展示为节点标签） */
enum class ApiVersion {
    // 新版：有 /api/v1 路由（wanjq 等）
    V1,
    // 老版：只有 /tts、/voices 兼容路由（66421ee 等）
    LEGACY,
    // 探测未确定
    UNKNOWN,
}

/** TTS 节点（聚合的核心实体） */
@Serializable
data class TtsNode(
    @SerialName("id") val id: String = UUID.randomUUID().toString(),
    @SerialName("baseUrl") val baseUrl: String,
    @SerialName("label") val label: String = "",
    @SerialName("keyless") val keyless: Boolean = false,
    @SerialName("apiKey") val apiKey: String? = null,
    @SerialName("health") val health: Health = Health.UNKNOWN,
    @SerialName("lastChecked") val lastChecked: Long = 0,
    @SerialName("defaultVoice") val defaultVoice: String = "",
    @SerialName("voiceCount") val voiceCount: Int = 0,
    @SerialName("failCount") val failCount: Int = 0,          // 连续合成失败次数
    @SerialName("cooldownUntil") val cooldownUntil: Long = 0,  // 冷却截止时间戳（0=无）
    @SerialName("disabled") val disabled: Boolean = false,     // 用户手动禁用（不参与自动调度）
    @SerialName("group") val group: String = "默认",
    @SerialName("apiVersion") val apiVersion: ApiVersion = ApiVersion.UNKNOWN,
    @SerialName("lastSpeedMs") val lastSpeedMs: Long = 0,      // 最近一次测速平均完整往返（内置节点为平均 TCP 握手）
    @SerialName("lastSpeedAt") val lastSpeedAt: Long = 0,      // 最近一次测速时间戳
    @SerialName("lastLatencyMs") val lastLatencyMs: Long = 0,  // 最近一次延迟测试总耗时（TCP 握手 + 轻量 HTTP）
    @SerialName("lastLatencyTcpMs") val lastLatencyTcpMs: Long = 0, // 最近一次延迟测试的 TCP 握手耗时
    @SerialName("lastSpeedTcpMs") val lastSpeedTcpMs: Long = 0, // 最近一次测速的平均 TCP 握手耗时
    @SerialName("lastSpeedRounds") val lastSpeedRounds: Int = 0, // 最近一次测速成功轮数（0=未测）
    @SerialName("builtin") val builtin: Boolean = false,       // 应用内置节点（不可编辑/删除）
) {
    enum class Health { OK, FAIL, UNKNOWN }

    val ttsEndpoint: String get() = "$baseUrl/tts"
    val v1TtsEndpoint: String get() = "$baseUrl/api/v1/tts"
    val voicesEndpoint: String get() = "$baseUrl/api/v1/voices"

    fun isCoolingDown(now: Long = System.currentTimeMillis()): Boolean = cooldownUntil > now
}

/** 创建应用内置兜底节点：固定 id 与占位地址，默认启用，初始健康度 UNKNOWN。 */
fun builtinNode(): TtsNode = TtsNode(
    id = BUILTIN_NODE_ID,
    baseUrl = BUILTIN_NODE_URL,
    label = BUILTIN_NODE_LABEL,
    keyless = true,
    health = TtsNode.Health.UNKNOWN,
    defaultVoice = BUILTIN_DEFAULT_VOICE,
    group = "内置",
    builtin = true,
)

/** 节点地址 → 对外显示名：内置占位地址统一显示「内置兜底」，其余原样返回。 */
fun nodeDisplayName(url: String): String =
    if (url == BUILTIN_NODE_URL) BUILTIN_NODE_LABEL else url

/**
 * Azure 中文音色英文人名 → 中文人名。
 * 覆盖经典音色与新一代 Dragon HD 系列（它们 local_name 为空、display_name 为纯英文，
 * 如 "Xiaoxiao Dragon HD Flash Latest" → "晓晓 Dragon HD Flash Latest"）。
 */
private val VOICE_NAME_ZH = mapOf(
    "Xiaoxiao" to "晓晓", "Xiaochen" to "晓辰", "Xiaoyi" to "晓伊",
    "Xiaorui" to "晓睿", "Xiaozhou" to "晓舟", "Xiaomo" to "晓墨",
    "Xiaohan" to "晓涵", "Xiaorou" to "晓柔", "Xiaobei" to "晓北",
    "Xiaoni" to "晓妮", "Xiaozhen" to "晓臻", "Xiaoxuan" to "晓萱",
    "Xiaomeng" to "晓梦", "XiaobeiNeural" to "晓北", "Xiaojiao" to "晓娇",
    "Yunxi" to "云希", "Yunyang" to "云扬", "Yunxia" to "云夏",
    "Yunfeng" to "云枫", "Yunze" to "云泽", "Yunjian" to "云健",
    "Yunxiao" to "云骁", "Yunfan" to "云帆", "Yunyi" to "云逸",
    "Yunhao" to "云皓", "Yunjin" to "云瑾", "Yunrui" to "云睿",
    "HsiaoChen" to "晓臻", "HsiaoYu" to "晓雅", "HsiaoTing" to "晓婷",
    "YunJhe" to "云哲", "YunJhih" to "云智", "YunZe" to "云泽",
    "HiuMaan" to "晓曼", "HiuGaai" to "晓佳", "HiuGei" to "晓儿",
    "HiuSin" to "晓芯", "HiuChing" to "晓晴", "WanLung" to "云龙",
    "WanYiu" to "云尧", "HoYan" to "可欣",
)

/** 系列/产品词 → 中文（display_name 中人名之后的部分逐词翻译） */
private val VOICE_SERIES_ZH = mapOf(
    "Dragon" to "龙", "HD" to "高清", "Flash" to "闪速", "Latest" to "最新版",
    "Multilingual" to "多语种", "Instant" to "即时", "Turbo" to "加速版",
    "Lite" to "轻量版", "Pro" to "专业版", "Nano" to "微型版",
    "Standard" to "标准版", "Enhanced" to "增强版", "Natural" to "自然",
    "Fast" to "快速", "New" to "新版", "HighQuality" to "高品质",
    "Narrator" to "旁白", "Reader" to "朗读", "Mini" to "迷你版",
)

/** /api/v1/voices 单条（只取需要的字段，ignoreUnknownKeys 容错） */
@Serializable
data class Voice(
    @SerialName("short_name") val id: String,
    @SerialName("display_name") val name: String = "",
    /** 本地化名称（经典音色返回"晓晓"等，显示优先用它） */
    @SerialName("local_name") val localName: String = "",
    @SerialName("gender") val gender: String = "",
    @SerialName("locale") val locale: String = "",
    @SerialName("style_list") val styles: List<String>? = null, // 该声音支持的风格子集（可为空=不支持）
    /** 内置中文名；网络返回的数据由仓库按 short_name 合并补全 */
    @SerialName("name_zh") val nameZh: String = "",
    /** 一句中文简介；网络新声音缺失时由界面生成兜底文案 */
    @SerialName("intro_zh") val introZh: String = "",
) {
    /** 基础人名（去掉 Neural / 系列后缀），用于内置翻译匹配 */
    val baseName: String get() = (localName.ifBlank { name }).trim().substringBefore(' ')

    /**
     * 显示名四级映射（全中文）：
     * 1. 内置/缓存的中文名 name_zh
     * 2. local_name（服务端本地化名，如"晓晓"）
     * 3. 无 local_name 时（Dragon 新系列）：英文人名 → 中文人名 + 系列词逐词中文化
     * 4. 非中文音色保留原文（Jenny / Nanami 等）
     */
    val displayName: String get() {
        if (nameZh.isNotBlank()) return nameZh
        val raw = localName.ifBlank { name }
        if (raw.isBlank()) return name
        // 人名前缀替换
        var base = raw
        VOICE_NAME_ZH.entries.firstOrNull { base.startsWith(it.key) }?.let { m ->
            base = m.value + base.substring(m.key.length)
        }
        // 系列词逐词翻译（命中的换中文，未命中的保留）
        return base.split(' ')
            .map { word -> VOICE_SERIES_ZH[word] ?: word }
            .filter { it.isNotEmpty() }
            .joinToString(" ")
    }
}

/** 合成偏好（作用于单次合成请求） */
data class SynthPrefs(
    val voice: String = "",
    val rate: Int = 0,   // -100..100
    val pitch: Int = 0,  // -100..100
    val style: String = "",
)

/** 节点调用逻辑 */
enum class CallMode {
    /** 自动：显式自动队列按最近测延迟升序依次尝试，失败自动切换并临时冷却 */
    AUTO,
    /** 轮询：轮询池内依次调用，成功后换下一个节点 */
    GROUP,
    /** 手选：显式覆盖只用选中节点（停用/冷却/异常仍调用），连续失败 3 次后停止 */
    MANUAL,
}

/** 节点池配置（持久化） */
@Serializable
data class PoolConfig(
    val mode: CallMode = CallMode.AUTO,
    /** 自动队列成员 ID；null = 旧配置尚未迁移，空列表 = 用户清空 */
    val autoQueue: List<String>? = null,
    val groupIds: List<String> = emptyList(),
    val manualId: String? = null,
    val groupLastId: String? = null, // 轮询池上次成功节点 ID；null 从第一个候选开始
    val manualFailCount: Int = 0,    // 手选连续失败计数
)

/** 升级后首次迁移的自动队列：所有未停用的普通节点，保持传入顺序。 */
fun seedAutoQueue(nodes: List<TtsNode>): List<String> =
    nodes.filter { !it.builtin && !it.disabled }.map { it.id }

/** 若旧配置尚未迁移自动队列，用 [nodeIds] 一次性写入；已迁移则原样返回。 */
fun PoolConfig.seedAutoQueueIfNeeded(nodeIds: List<String>): PoolConfig =
    if (autoQueue != null) this else copy(autoQueue = nodeIds)

/** 新节点追加到自动队列末尾并去重；未迁移或无需变更时原样返回（未迁移时由迁移统一灌入）。 */
fun PoolConfig.appendAutoQueue(nodeIds: Collection<String>): PoolConfig {
    val current = autoQueue ?: return this
    if (nodeIds.isEmpty()) return this
    val added = nodeIds.filterNot { it in current }
    return if (added.isEmpty()) this else copy(autoQueue = current + added)
}

/** 切换自动队列成员：内置节点忽略；已在队列则移除，否则追加到末尾；未迁移视为空队列。 */
fun PoolConfig.toggleAutoQueue(nodeId: String, isBuiltin: Boolean = false): PoolConfig {
    if (isBuiltin) return this
    val current = autoQueue ?: emptyList()
    return if (nodeId in current) copy(autoQueue = current - nodeId) else copy(autoQueue = current + nodeId)
}

/** 轮询成功后记录成功节点；仅当仍处于轮询模式且节点仍在轮询池时生效。 */
fun PoolConfig.recordGroupSuccess(nodeId: String): PoolConfig =
    if (mode == CallMode.GROUP && nodeId in groupIds) copy(groupLastId = nodeId) else this

/** 删除节点后清理调度配置：移除池成员、失效手选及计数、失效轮询游标。 */
fun PoolConfig.withoutNodes(deletedIds: Collection<String>): PoolConfig {
    if (deletedIds.isEmpty()) return this
    val ids = deletedIds.toSet()
    val manualRemoved = manualId in ids
    return copy(
        autoQueue = autoQueue?.filterNot { it in ids },
        groupIds = groupIds.filterNot { it in ids },
        manualId = if (manualRemoved) null else manualId,
        manualFailCount = if (manualRemoved || manualId == null) 0 else manualFailCount,
        groupLastId = groupLastId?.takeIf { it !in ids },
    )
}

/** 手选节点失败一次；仅当它仍是当前手选且不是内置节点时累计。 */
fun PoolConfig.recordManualFailure(nodeId: String, isBuiltin: Boolean = false): PoolConfig =
    if (isBuiltin || manualId != nodeId) this else copy(manualFailCount = manualFailCount + 1)

/** 手选节点成功；仅当它仍是当前手选且不是内置节点时清零失败计数。 */
fun PoolConfig.recordManualSuccess(nodeId: String, isBuiltin: Boolean = false): PoolConfig =
    if (isBuiltin || manualId != nodeId || manualFailCount == 0) this else copy(manualFailCount = 0)

/** 探测成功的节点集合包含当前手选节点时恢复手选调用。 */
fun PoolConfig.clearManualFailOnProbeSuccess(okIds: Collection<String>): PoolConfig =
    if (manualId != null && manualId in okIds && manualFailCount != 0) copy(manualFailCount = 0) else this

/** 语音参数（持久化，作用于朗读与系统 TTS） */
@Serializable
data class SynthSettings(
    val rate: Int = 0,      // -100..100
    val pitch: Int = 0,     // -100..100
    val voice: String = "", // 系统 TTS 音色（空 = 节点默认）
    val style: String = "", // 情感风格（空 = 不带 style 参数）
    /** 最近成功应用的声音，最新在前；旧配置缺少该字段时按空列表解码 */
    val recentVoices: List<String> = emptyList(),
)

/** 一条调用日志 */
data class CallLog(
    val id: Long = 0,
    val time: Long = System.currentTimeMillis(),
    val nodeUrl: String,
    val mode: CallMode,
    val textLen: Int,
    val attempt: Int,        // 本次调用中的第几次节点尝试
    val success: Boolean,
    val latencyMs: Long,
    val fromNode: String? = null,   // 从哪个节点切换而来
    val error: String? = null,
    val triggeredCooldown: Boolean = false,
    val textPreview: String = "",   // 文本内容前缀（详情页展示）
    val voice: String = "",         // 本次使用的音色
    val rate: Int = 0,
    val pitch: Int = 0,
)

/** 日志过滤维度（UI 与存储共用，独立于存储实现） */
enum class LogFilter { ALL, OK, FAIL, SWITCH }

/**
 * 用探测结果更新节点，但保留运行期状态与用户配置：
 * id/label/disabled/冷却/失败计数/分组/测速明细不能被一次探测重置；
 * 本次探测未带回的音色数、默认音色、API 版本沿用原值；
 * baseUrl 与 apiKey 始终以当前节点 [previous] 为准，不用探测快照覆盖。
 */
internal fun TtsNode.mergeProbe(previous: TtsNode): TtsNode = copy(
    id = previous.id,
    baseUrl = previous.baseUrl,
    label = previous.label,
    apiKey = previous.apiKey,
    disabled = previous.disabled,
    cooldownUntil = if (health == TtsNode.Health.OK) 0 else previous.cooldownUntil,
    failCount = if (health == TtsNode.Health.OK) 0 else previous.failCount,
    group = previous.group,
    lastSpeedMs = previous.lastSpeedMs,
    lastSpeedAt = previous.lastSpeedAt,
    lastSpeedTcpMs = previous.lastSpeedTcpMs,
    lastSpeedRounds = previous.lastSpeedRounds,
    builtin = previous.builtin,
    voiceCount = if (voiceCount > 0) voiceCount else previous.voiceCount,
    defaultVoice = if (defaultVoice.isNotBlank()) defaultVoice else previous.defaultVoice,
    apiVersion = if (apiVersion != ApiVersion.UNKNOWN) apiVersion else previous.apiVersion,
)

/**
 * 决定探测结果如何合并到最新节点：
 * 若最新节点的 baseUrl 或 apiKey 已与探测开始时的快照不同，本次探测使用了旧凭据/地址，
 * 结果（健康度/keyless/音色等）不再可信，直接返回最新节点（不变更）。
 */
internal fun mergeProbeUpdate(snapshot: TtsNode, latest: TtsNode, probed: TtsNode): TtsNode =
    if (latest.baseUrl != snapshot.baseUrl || latest.apiKey != snapshot.apiKey) latest
    else probed.mergeProbe(latest)
