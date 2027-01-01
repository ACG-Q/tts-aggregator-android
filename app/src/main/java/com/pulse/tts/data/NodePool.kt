package com.pulse.tts.data

import android.util.Log
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * 节点池：按配置的调用逻辑调度多个节点合成。
 *
 * - [CallMode.AUTO]   自动：显式自动队列按最近测延迟升序依次尝试，失败自动切换；
 *                     连续失败 3 次 → 冷却 10 分钟（期间跳过，到点回到原位）；内置节点固定兜底
 * - [CallMode.GROUP]  轮询：池内依次尝试，成功后记录本次成功节点，下次从它之后轮换；
 *                     并发请求避让彼此正在占用的起始节点；池成员由用户显式勾选，
 *                     不按健康度 FAIL 预过滤（异常节点仍按顺序尝试）
 * - [CallMode.MANUAL] 手选：只用选中节点，连续失败 3 次后停止调用
 *
 * 每次尝试（成功/失败/切换/冷却触发）都会写入 [LogStore]。
 */
class NodePool(
    private val repo: NodeRepository,
    private val settings: SettingsStore,
    private val logs: LogStore,
    private val api: TtsApiClient,
    private val builtin: BuiltinTtsClient,
    private val network: NetworkState,
    private val cache: AudioCache,
) {

    private val health = NodeHealthRegistry(
        update = repo::updateNode,
        failThreshold = { settings.appSettings.value.failThreshold },
        cooldownMs = { settings.appSettings.value.cooldownMinutes * 60_000L },
    )

    val config get() = settings.poolConfig.value

    /** 串行化轮询起始节点选择，避免并发请求从同一节点开始 */
    private val groupSelectionLock = Mutex()

    /** 正在进行的轮询请求占用的起始节点 ID（按引用计数） */
    private val groupInFlight = InFlightNodes()

    /** 旧配置首次迁移：仓库就绪后按当前节点列表一次性写入自动队列；已迁移则无操作。 */
    suspend fun ensureAutoQueueSeeded() {
        repo.awaitReady()
        if (settings.poolConfig.value.autoQueue != null) return
        settings.updatePoolConfig { cur ->
            if (cur.autoQueue != null) cur
            else cur.seedAutoQueueIfNeeded(seedAutoQueue(repo.nodes.value))
        }
    }

    /** 入口：所有朗读（首页 HTTP 朗读、系统 TTS）都走这里 */
    suspend fun synthesize(
        text: String,
        prefs: SynthPrefs = SynthPrefs(),
        onEvent: (SynthesisEvent) -> Unit = {},
    ): Result<ByteArray> {
        // 先查缓存再判断网络：断网时重复朗读同一段话依然能播放
        cache.get(text, prefs)?.let { return Result.success(it) }
        repo.awaitReady()
        ensureAutoQueueSeeded()
        if (!network.isOnline()) {
            onEvent(SynthesisEvent.Offline)
            return Result.failure(IllegalStateException(NETWORK_UNAVAILABLE_MESSAGE))
        }
        val nodes = repo.nodes.first()
        if (nodes.isEmpty()) {
            val message = "还没有节点：请先到底部「节点」页添加"
            onEvent(SynthesisEvent.Failed(message))
            return Result.failure(IllegalStateException(message))
        }
        return when (config.mode) {
            CallMode.AUTO -> auto(nodes, text, prefs, onEvent)
            CallMode.GROUP -> group(nodes, text, prefs, onEvent)
            CallMode.MANUAL -> manual(nodes, text, prefs, onEvent)
        }
    }

    /**
     * 执行一次节点合成并记录日志。
     * @param fromNode 失败链上游节点（用于日志展示切换来源）
     */
    private suspend fun attempt(
        node: TtsNode,
        text: String,
        prefs: SynthPrefs,
        mode: CallMode,
        attemptNo: Int,
        fromNode: String? = null,
    ): Result<ByteArray> {
        // 已取消（停止朗读 / 被新请求顶掉）时不再发请求，也不记节点失败
        currentCoroutineContext().ensureActive()
        if (!network.isOnline()) {
            return Result.failure(IllegalStateException(NETWORK_UNAVAILABLE_MESSAGE))
        }
        val t0 = System.currentTimeMillis()
        val r: Result<ByteArray> = if (node.builtin) {
            builtin.synthesize(text, prefs)
        } else {
            val bytes = api.synthesize(node, text, prefs, retries = SYNTH_RETRIES_PER_NODE)
            if (bytes != null) Result.success(bytes)
            else Result.failure(IllegalStateException("合成失败：${node.baseUrl}（v1/兼容端点均不可用）"))
        }
        val ms = System.currentTimeMillis() - t0

        r.onSuccess {
            // 成功：普通节点清零失败计数与冷却；内置节点不参与健康统计
            if (!node.builtin) health.onSuccess(node)
            cache.put(text, prefs, it)
            logs.insert(
                CallLog(
                    nodeUrl = node.baseUrl, mode = mode, textLen = text.length,
                    attempt = attemptNo, success = true, latencyMs = ms, fromNode = fromNode,
                    textPreview = text.take(TEXT_PREVIEW_LEN),
                    voice = prefs.voice.ifBlank { node.defaultVoice },
                    rate = prefs.rate, pitch = prefs.pitch,
                ),
            )
            Log.i(TAG, "ok ${node.baseUrl} ${ms}ms attempt=$attemptNo")
        }
        r.onFailure {
            val online = network.isOnline()
            val err = if (online) it.message ?: it.javaClass.simpleName else NETWORK_UNAVAILABLE_MESSAGE
            val state = if (online && !node.builtin) {
                health.onFailure(node, mode)
            } else {
                AttemptState(failCount = 0, cooldownUntil = 0, triggeredCooldown = false)
            }
            logs.insert(
                CallLog(
                    nodeUrl = node.baseUrl, mode = mode, textLen = text.length,
                    attempt = attemptNo, success = false, latencyMs = ms,
                    fromNode = fromNode, error = err,
                    triggeredCooldown = state.triggeredCooldown,
                    textPreview = text.take(TEXT_PREVIEW_LEN),
                    voice = prefs.voice.ifBlank { node.defaultVoice },
                    rate = prefs.rate, pitch = prefs.pitch,
                ),
            )
            Log.w(TAG, "fail ${node.baseUrl} ${ms}ms: $err")
        }
        return if (network.isOnline()) r
        else Result.failure(IllegalStateException(NETWORK_UNAVAILABLE_MESSAGE))
    }

    // ---------- 自动：失败切换下一个 ----------

    private suspend fun auto(
        nodes: List<TtsNode>,
        text: String,
        prefs: SynthPrefs,
        onEvent: (SynthesisEvent) -> Unit,
    ): Result<ByteArray> {
        if (!network.isOnline()) {
            onEvent(SynthesisEvent.Offline)
            return Result.failure(IllegalStateException(NETWORK_UNAVAILABLE_MESSAGE))
        }
        val now = System.currentTimeMillis()
        val queue = config.autoQueue.orEmpty()
        val candidates = selectAutoCandidates(nodes, queue, now)
        if (candidates.isEmpty()) {
            val message = autoUnavailableMessage(nodes, queue, now)
            onEvent(SynthesisEvent.Failed(message, CallMode.AUTO))
            return Result.failure(IllegalStateException(message))
        }

        var prevFailed: String? = null
        candidates.forEachIndexed { idx, node ->
            if (!network.isOnline()) {
                onEvent(SynthesisEvent.Offline)
                return Result.failure(IllegalStateException(NETWORK_UNAVAILABLE_MESSAGE))
            }
            onEvent(
                SynthesisEvent.AttemptStarted(
                    node = node,
                    attempt = idx + 1,
                    total = candidates.size,
                    mode = CallMode.AUTO,
                    fromNode = prevFailed,
                ),
            )
            val t0 = System.currentTimeMillis()
            val r = attempt(node, text, prefs, CallMode.AUTO, attemptNo = idx + 1, fromNode = prevFailed)
            val elapsed = System.currentTimeMillis() - t0
            r.onSuccess {
                onEvent(SynthesisEvent.Succeeded(node, elapsed, CallMode.AUTO))
                return Result.success(it)
            }
            if (!network.isOnline()) {
                onEvent(SynthesisEvent.Offline)
                return Result.failure(IllegalStateException(NETWORK_UNAVAILABLE_MESSAGE))
            }
            onEvent(
                SynthesisEvent.AttemptFailed(
                    node = node,
                    error = r.exceptionOrNull()?.message ?: "未知错误",
                    willRetry = idx < candidates.lastIndex,
                    mode = CallMode.AUTO,
                ),
            )
            prevFailed = node.baseUrl
        }
        val message = "全部 ${candidates.size} 个节点调用失败，详见调用日志"
        onEvent(SynthesisEvent.Failed(message, CallMode.AUTO))
        return Result.failure(IllegalStateException(message))
    }

    // ---------- 轮询：成功后轮换下一个 ----------

    private suspend fun group(
        nodes: List<TtsNode>,
        text: String,
        prefs: SynthPrefs,
        onEvent: (SynthesisEvent) -> Unit,
    ): Result<ByteArray> {
        if (!network.isOnline()) {
            onEvent(SynthesisEvent.Offline)
            return Result.failure(IllegalStateException(NETWORK_UNAVAILABLE_MESSAGE))
        }
        val cfg = config
        val now = System.currentTimeMillis()
        val order = groupSelectionLock.withLock {
            selectGroupOrder(nodes, cfg.groupIds, cfg.groupLastId, now, groupInFlight.snapshot()).also { list ->
                list.firstOrNull()?.let { groupInFlight.acquire(it.id) }
            }
        }
        if (order.isEmpty()) {
            val message = groupUnavailableMessage(nodes, cfg.groupIds, now)
            onEvent(SynthesisEvent.Failed(message, CallMode.GROUP))
            return Result.failure(IllegalStateException(message))
        }
        val claimed = order.first()
        var prevFailed: String? = null
        try {
            for (i in order.indices) {
                if (!network.isOnline()) {
                    onEvent(SynthesisEvent.Offline)
                    return Result.failure(IllegalStateException(NETWORK_UNAVAILABLE_MESSAGE))
                }
                val node = order[i]
                onEvent(
                    SynthesisEvent.AttemptStarted(
                        node = node,
                        attempt = i + 1,
                        total = order.size,
                        mode = CallMode.GROUP,
                        fromNode = prevFailed,
                    ),
                )
                val t0 = System.currentTimeMillis()
                val r = attempt(node, text, prefs, CallMode.GROUP, attemptNo = i + 1, fromNode = prevFailed)
                val elapsed = System.currentTimeMillis() - t0
                r.onSuccess {
                    onEvent(SynthesisEvent.Succeeded(node, elapsed, CallMode.GROUP))
                    // 成功 → 记录本次成功节点，下次从它之后开始轮询
                    settings.updatePoolConfig { it.recordGroupSuccess(node.id) }
                    return Result.success(it)
                }
                if (!network.isOnline()) {
                    onEvent(SynthesisEvent.Offline)
                    return Result.failure(IllegalStateException(NETWORK_UNAVAILABLE_MESSAGE))
                }
                onEvent(
                    SynthesisEvent.AttemptFailed(
                        node = node,
                        error = r.exceptionOrNull()?.message ?: "未知错误",
                        willRetry = i < order.lastIndex,
                        mode = CallMode.GROUP,
                    ),
                )
                prevFailed = node.baseUrl
            }
        } finally {
            // 取消也可能发生在挂起清理期间，需在不可取消上下文中释放占用
            withContext(NonCancellable) {
                groupSelectionLock.withLock { groupInFlight.release(claimed.id) }
            }
        }
        val message = "轮询池 ${order.size} 个节点全部失败，详见调用日志"
        onEvent(SynthesisEvent.Failed(message, CallMode.GROUP))
        return Result.failure(IllegalStateException(message))
    }

    // ---------- 手选：失败 3 次停止 ----------

    private suspend fun manual(
        nodes: List<TtsNode>,
        text: String,
        prefs: SynthPrefs,
        onEvent: (SynthesisEvent) -> Unit,
    ): Result<ByteArray> {
        if (!network.isOnline()) {
            onEvent(SynthesisEvent.Offline)
            return Result.failure(IllegalStateException(NETWORK_UNAVAILABLE_MESSAGE))
        }
        val cfg = config
        val node = nodes.find { it.id == cfg.manualId }
            ?: run {
                val message = "尚未选择手选节点，请在 节点列表 选择"
                onEvent(SynthesisEvent.Failed(message, CallMode.MANUAL))
                return Result.failure(IllegalStateException(message))
            }
        // 手选停止检查只对普通节点生效；内置节点永不停止
        if (!node.builtin && cfg.manualFailCount >= FAIL_LIMIT) {
            val message = "手选节点已连续失败 $FAIL_LIMIT 次，调用已停止。" +
                "请在「节点」页重新测试该节点（测试成功即恢复），或更换手选节点。"
            onEvent(SynthesisEvent.Failed(message, CallMode.MANUAL))
            return Result.failure(IllegalStateException(message))
        }
        val attemptNo = if (node.builtin) 1 else cfg.manualFailCount + 1
        onEvent(
            SynthesisEvent.AttemptStarted(
                node = node,
                attempt = attemptNo,
                total = 1,
                mode = CallMode.MANUAL,
            ),
        )
        val t0 = System.currentTimeMillis()
        val r = attempt(node, text, prefs, CallMode.MANUAL, attemptNo = attemptNo)
        val elapsed = System.currentTimeMillis() - t0
        if (r.isSuccess) {
            onEvent(SynthesisEvent.Succeeded(node, elapsed, CallMode.MANUAL))
            settings.updatePoolConfig { it.recordManualSuccess(node.id, isBuiltin = node.builtin) }
            return Result.success(r.getOrNull()!!)
        }

        if (!network.isOnline()) {
            onEvent(SynthesisEvent.Offline)
            return Result.failure(IllegalStateException(NETWORK_UNAVAILABLE_MESSAGE))
        }

        val err = r.exceptionOrNull()?.message ?: "未知错误"
        if (node.builtin) {
            onEvent(
                SynthesisEvent.AttemptFailed(
                    node = node,
                    error = err,
                    willRetry = true,
                    mode = CallMode.MANUAL,
                ),
            )
            return Result.failure(IllegalStateException("内置节点调用失败：$err"))
        }

        var fails = cfg.manualFailCount + 1
        var counted = false
        var currentCount = cfg.manualFailCount
        settings.updatePoolConfig { cur ->
            val next = cur.recordManualFailure(node.id)
            if (next != cur) {
                counted = true
                fails = next.manualFailCount
            } else {
                currentCount = cur.manualFailCount
            }
            next
        }
        if (!counted) {
            val willRetry = currentCount < FAIL_LIMIT
            onEvent(
                SynthesisEvent.AttemptFailed(
                    node = node,
                    error = err,
                    willRetry = willRetry,
                    mode = CallMode.MANUAL,
                ),
            )
            return Result.failure(IllegalStateException("手选节点调用失败：$err"))
        }
        val willRetry = fails < FAIL_LIMIT
        onEvent(
            SynthesisEvent.AttemptFailed(
                node = node,
                error = err,
                willRetry = willRetry,
                mode = CallMode.MANUAL,
            ),
        )
        return if (!willRetry) {
            val message = "手选节点连续失败 $FAIL_LIMIT 次，已停止调用：$err。" +
                "请在「节点」页重新测试该节点（测试成功即恢复），或更换手选节点。"
            onEvent(SynthesisEvent.Failed(message, CallMode.MANUAL))
            Result.failure(IllegalStateException(message))
        } else {
            Result.failure(
                IllegalStateException("手选节点第 $fails 次失败（剩余 ${FAIL_LIMIT - fails} 次机会）：$err"),
            )
        }
    }

    companion object {
        private const val TAG = "TTS-Agg"
        private const val FAIL_LIMIT = 3
        private const val TEXT_PREVIEW_LEN = 80     // 日志记录的文本预览长度
        private const val SYNTH_RETRIES_PER_NODE = 1 // 池内每个节点只试一次（切换即重试）
    }
}

/**
 * 自动队列的调度顺序：只取队列中仍存在且非内置的成员，按最近测延迟升序（未测 / 测延迟失败排后），
 * 同延迟或同为未测时保持队列中的加入先后（稳定排序）。抽成纯函数便于单测。
 */
internal fun orderedAutoQueueIds(nodes: List<TtsNode>, autoQueue: Collection<String>): List<String> {
    val byId = nodes.associateBy { it.id }
    return autoQueue.distinct()
        .filter { id -> byId[id]?.builtin == false }
        .sortedWith(
            compareBy<String> { id ->
                val latency = byId.getValue(id).lastLatencyMs
                if (latency > 0) 0 else 1
            }.thenBy { id ->
                val latency = byId.getValue(id).lastLatencyMs
                if (latency > 0) latency else 0L
            },
        )
}

/**
 * 自动模式候选：按 [orderedAutoQueueIds] 的顺序取队列成员，跳过停用与冷却中的节点，
 * 末尾追加启用中的内置节点作为兜底（不受冷却与健康度影响）。健康度不参与过滤。
 */
internal fun selectAutoCandidates(
    nodes: List<TtsNode>,
    autoQueue: Collection<String>,
    now: Long,
): List<TtsNode> {
    val byId = nodes.associateBy { it.id }
    val queued = orderedAutoQueueIds(nodes, autoQueue)
        .mapNotNull { byId[it] }
        .filter { !it.disabled && !it.isCoolingDown(now) }
    val fallback = nodes.filter { it.builtin && !it.disabled }
    return queued + fallback
}

/**
 * 自动模式无可用候选时的提示：区分队列为空、队列节点均已不存在、队列成员全部停用或冷却；
 * 内置兜底被停用时补充启用提示。
 */
internal fun autoUnavailableMessage(
    nodes: List<TtsNode>,
    autoQueue: Collection<String>,
    now: Long,
): String {
    val ids = autoQueue.distinct()
    val members = ids.mapNotNull { id -> nodes.firstOrNull { it.id == id && !it.builtin } }
    val base = when {
        ids.isEmpty() -> "自动队列为空，请在「节点」页多选加入节点"
        members.isEmpty() -> "自动队列中的节点已不存在，请重新选择"
        else -> {
            val disabled = members.count { it.disabled }
            val cooling = members.count { !it.disabled && it.isCoolingDown(now) }
            "自动队列内节点均不可用（停用 $disabled 个 · 冷却 $cooling 个），请在「节点」页调整"
        }
    }
    return if (nodes.any { it.builtin && it.disabled }) {
        "$base；内置兜底已停用，请在「节点」页启用"
    } else {
        base
    }
}

/**
 * 轮询模式无可用候选时的提示：区分轮询池为空、成员已全部不存在、成员均停用或冷却。
 */
internal fun groupUnavailableMessage(
    nodes: List<TtsNode>,
    groupIds: Collection<String>,
    now: Long,
): String = when {
    groupIds.isEmpty() -> "轮询池为空，请在「节点」页选择轮询节点"
    nodes.none { it.id in groupIds } -> "轮询池中的节点已不存在，请重新选择轮询节点"
    else -> {
        val disabled = nodes.count { it.id in groupIds && it.disabled }
        val cooling = nodes.count { it.id in groupIds && !it.disabled && it.isCoolingDown(now) }
        "轮询池内节点均不可用（停用 $disabled 个 · 冷却 $cooling 个），请在「节点」页调整"
    }
}

/**
 * 轮询池候选：只保留已加入、未停用、未冷却的节点，保持原有顺序；
 * 轮询池是用户显式勾选，不按健康度 FAIL 预过滤（与自动模式不同），FAIL 节点仍按顺序尝试。
 */
internal fun selectGroupCandidates(
    nodes: List<TtsNode>,
    groupIds: Collection<String>,
    now: Long,
): List<TtsNode> = nodes.filter { it.id in groupIds && !it.disabled && !it.isCoolingDown(now) }

/**
 * 将候选按轮询顺序旋转：从上次成功节点之后开始并回绕。
 * [lastId] 为 null 或不在候选中时保持原顺序。
 */
internal fun rotateGroupOrder(candidates: List<TtsNode>, lastId: String?): List<TtsNode> {
    if (candidates.isEmpty()) return emptyList()
    val last = candidates.indexOfFirst { it.id == lastId }
    val start = if (last < 0) 0 else (last + 1) % candidates.size
    return candidates.drop(start) + candidates.take(start)
}

/**
 * 轮询池本次调用的尝试顺序：先按 [lastId] 旋转，再跳过正在进行的起始节点（[inFlight]），
 * 全部节点都在途时回退为旋转后的原始顺序。
 */
internal fun selectGroupOrder(
    nodes: List<TtsNode>,
    groupIds: Collection<String>,
    lastId: String?,
    now: Long,
    inFlight: Set<String> = emptySet(),
): List<TtsNode> {
    val rotated = rotateGroupOrder(selectGroupCandidates(nodes, groupIds, now), lastId)
    if (rotated.isEmpty()) return rotated
    val offset = rotated.indexOfFirst { it.id !in inFlight }.let { if (it < 0) 0 else it }
    return rotated.drop(offset) + rotated.take(offset)
}

/**
 * 轮询在途起始节点的引用计数表：同一节点可被多个并发请求同时占用，
 * 仅在计数归零后才视为空闲。非线程安全，调用方需自行加锁。
 */
internal class InFlightNodes {
    private val counts = mutableMapOf<String, Int>()

    /** 当前被占用（计数大于 0）的节点 ID 快照 */
    fun snapshot(): Set<String> = counts.keys.toSet()

    /** 占用一次 [id]，计数加一 */
    fun acquire(id: String) {
        counts[id] = (counts[id] ?: 0) + 1
    }

    /** 释放一次 [id]；计数归零时移除，未知 ID 忽略 */
    fun release(id: String) {
        val c = counts[id] ?: return
        if (c <= 1) counts.remove(id) else counts[id] = c - 1
    }
}
