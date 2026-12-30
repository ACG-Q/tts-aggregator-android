package com.pulse.tts.data

import android.content.Context
import android.util.Log
import com.pulse.tts.data.lansync.MergeStats
import com.pulse.tts.data.lansync.SyncedNode
import com.pulse.tts.data.lansync.mergeSyncedNodes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import java.io.File
import java.util.UUID
import kotlin.math.roundToLong

/**
 * 节点仓库：节点 CRUD + 探测编排。
 *
 * - 存储 → [NodeStore]（SQLite，增量写）
 * - 网络 → [TtsApiClient]（探测/元数据，纯 HTTP）
 * - 以 [StateFlow] 暴露节点列表，任何写操作后自动刷新，UI 直接 collect。
 */
class NodeRepository(
    private val context: Context,
    private val store: NodeStore,
    private val api: TtsApiClient,
    private val builtin: BuiltinTtsClient,
) {

    private val _nodes = MutableStateFlow<List<TtsNode>>(emptyList())
    val nodes: StateFlow<List<TtsNode>> = _nodes

    /** 仓库统一写锁：串行化首次加载与所有节点写入，保证读改写原子性 */
    private val nodeLock = Any()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val ready = CompletableDeferred<Unit>()

    init {
        // 建库/迁移/首次全表读取都放到 IO，避免冷启动阻塞主线程
        scope.launch {
            try {
                synchronized(nodeLock) {
                    migrateLegacyIfNeeded()
                    val loaded = store.getAll()
                    _nodes.value = _nodes.value.fold(loaded) { acc, n -> acc.withUpserted(n) }
                    seedBuiltinIfMissing()
                }
            } catch (e: Exception) {
                Log.e(TAG, "load nodes failed", e)
            } finally {
                ready.complete(Unit)
            }
        }
    }

    /** 等待首次加载完成（调度入口调用，避免启动瞬间误判“没有节点”） */
    suspend fun awaitReady() {
        ready.await()
    }

    /** 首次加载后确保存在内置节点；已存在时保留其停用状态与健康信息。 */
    private fun seedBuiltinIfMissing() {
        if (_nodes.value.any { it.builtin }) return
        val node = builtinNode()
        store.insertOrUpdate(node)
        _nodes.update { it.withUpserted(node) }
    }

    fun get(id: String): TtsNode? = _nodes.value.find { it.id == id }

    fun searchNodes(query: String, limit: Int, offset: Int): List<TtsNode> =
        store.search(query, limit, offset)

    fun countNodes(query: String = ""): Int =
        if (query.isEmpty()) store.count() else store.searchCount(query)

    // ---------- 写操作 ----------

    /**
     * 在仓库写锁内读取最新节点、应用变换、写库并刷新列表；节点不存在返回 null 且不写入。
     * [transform] 必须同步执行且不得挂起或回调仓库其他方法。
     */
    fun updateNode(id: String, transform: (TtsNode) -> TtsNode): TtsNode? = synchronized(nodeLock) {
        val current = _nodes.value.firstOrNull { it.id == id } ?: return@synchronized null
        val updated = transform(current)
        if (updated != current) {
            store.insertOrUpdate(updated)
            _nodes.update { it.withUpserted(updated) }
        }
        updated
    }

    fun delete(ids: Collection<String>) = synchronized(nodeLock) {
        val builtinIds = _nodes.value.filter { it.builtin }.map { it.id }.toSet()
        val targets = ids.filterNot { it in builtinIds }
        if (targets.isEmpty()) return@synchronized
        store.delete(targets)
        _nodes.update { list -> list.filterNot { it.id in targets } }
    }

    /** 批量启用/停用 */
    fun setDisabled(ids: Collection<String>, disabled: Boolean) = synchronized(nodeLock) {
        store.setDisabled(ids, disabled)
        _nodes.update { list ->
            list.map { if (it.id in ids) it.copy(disabled = disabled) else it }
        }
    }

    /**
     * 手动解除冷却：清零失败计数与冷却截止时间。
     * 健康度为 FAIL 时改为 UNKNOWN，让自动模式重新把它纳入候选。
     *
     * @return 实际解除的节点数
     */
    fun clearCooldown(ids: Collection<String>): Int = synchronized(nodeLock) {
        if (ids.isEmpty()) return@synchronized 0
        val targets = _nodes.value.filter {
            it.id in ids && !it.builtin &&
                (it.cooldownUntil != 0L || it.failCount != 0 || it.health == TtsNode.Health.FAIL)
        }
        if (targets.isEmpty()) return@synchronized 0
        val updated = targets.map {
            it.copy(
                cooldownUntil = 0,
                failCount = 0,
                health = if (it.health == TtsNode.Health.FAIL) TtsNode.Health.UNKNOWN else it.health,
            )
        }
        store.insertOrUpdateAll(updated)
        _nodes.update { list -> updated.fold(list) { acc, node -> acc.withUpserted(node) } }
        updated.size
    }

    /**
     * 局域网同步合并：只增不删，已有节点保留密钥、禁用与分组。
     * 单事务写入，不触发探测。
     */
    fun mergeSynced(remote: List<SyncedNode>): MergeStats = synchronized(nodeLock) {
        val current = _nodes.value
        val (merged, stats) = mergeSyncedNodes(current, remote)
        val changed = merged.filter { candidate ->
            current.none { it.id == candidate.id && it == candidate }
        }
        if (changed.isNotEmpty()) {
            store.insertOrUpdateAll(changed)
            _nodes.update { list -> changed.fold(list) { acc, node -> acc.withUpserted(node) } }
        }
        stats
    }

    /** 编辑节点元信息（标签 / API Key / 分组）；内置节点不可编辑。 */
    fun updateNodeMeta(
        id: String,
        label: String,
        apiKey: String?,
        group: String? = null,
    ) {
        updateNode(id) {
            if (it.builtin) it else it.copy(label = label, apiKey = apiKey, group = group ?: it.group)
        }
    }

    /** 纯保存：任意链接直接入库，不做网络请求；重复 URL 保留原节点运行期状态。 */
    fun saveRaw(
        baseUrl: String,
        label: String = "",
        apiKey: String? = null,
        group: String = "默认",
    ): TtsNode = synchronized(nodeLock) {
        val existing = _nodes.value.firstOrNull { it.baseUrl == baseUrl.removeTrailingSlash() }
        val node = mergeSavedNode(
            existing = existing,
            url = baseUrl,
            label = label,
            apiKey = apiKey,
            group = group,
        )
        store.insertOrUpdate(node)
        _nodes.update { it.withUpserted(node) }
        node
    }

    /** 批量纯保存（单事务，万级节点一次写完）；已有 URL 保留运行期状态，批内重复 URL 后者覆盖前者。 */
    fun saveRawBatch(entries: List<NodeDraft>) {
        if (entries.isEmpty()) return
        synchronized(nodeLock) {
            val nodes = mergeSavedNodes(existing = _nodes.value, drafts = entries)
            store.insertOrUpdateAll(nodes)
            _nodes.update { current -> nodes.fold(current) { acc, n -> acc.withUpserted(n) } }
        }
    }

    // ---------- 探测 ----------

    /** 探测已有节点并更新结果；探测期间节点被删或凭据/地址被改时保留最新状态。 */
    suspend fun probeAndUpdate(id: String): TtsNode? {
        val node = get(id) ?: return null
        if (node.builtin) return probeBuiltinAndUpdate(id)
        val probed = api.probe(node.baseUrl, node.label, node.apiKey)
        return synchronized(nodeLock) {
            val latest = _nodes.value.firstOrNull { it.id == id } ?: return@synchronized null
            val merged = mergeProbeUpdate(node, latest, probed)
            if (merged != latest) {
                store.insertOrUpdate(merged)
                _nodes.update { it.withUpserted(merged) }
            }
            merged
        }
    }

    /** 内置节点延迟测试：TCP 握手 dev 主机 + 凭据探测确认可用，写入健康度、测试时间与延迟明细。 */
    private suspend fun probeBuiltinAndUpdate(id: String): TtsNode? {
        val started = System.currentTimeMillis()
        val tcpMs = api.tcpPing(BUILTIN_ENDPOINT_HOST, BUILTIN_ENDPOINT_PORT)
        val ok = tcpMs != null && builtin.probe().isSuccess
        val finished = System.currentTimeMillis()
        return synchronized(nodeLock) {
            val latest = _nodes.value.firstOrNull { it.id == id } ?: return@synchronized null
            if (!latest.builtin) return@synchronized null
            val updated = latest.copy(
                health = if (ok) TtsNode.Health.OK else TtsNode.Health.FAIL,
                lastChecked = finished,
                failCount = 0,
                cooldownUntil = 0,
                lastLatencyMs = if (ok && tcpMs != null) {
                    (finished - started).coerceAtLeast(0L)
                } else {
                    0
                },
                lastLatencyTcpMs = if (ok && tcpMs != null) tcpMs else 0,
            )
            store.insertOrUpdate(updated)
            _nodes.update { it.withUpserted(updated) }
            updated
        }
    }

    /** 批量探测（每批 [BATCH_SIZE] 个并发，带进度回调；每批结束统一刷新一次列表） */
    suspend fun probeAll(
        ids: List<String>,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): List<TtsNode> {
        val result = mutableListOf<TtsNode>()
        var done = 0
        for (batch in ids.chunked(BATCH_SIZE)) {
            coroutineScope {
                batch.map { id -> async { probeAndUpdate(id) } }
                    .awaitAll()
                    .filterNotNull()
                    .forEach { result.add(it) }
            }
            done += batch.size
            onProgress(minOf(done, ids.size), ids.size)
        }
        return result
    }

    /**
     * 批量测速：每节点 3 轮「TCP 握手 + 轻量 HTTP 确认」，并发 [SPEED_BATCH_SIZE] 个。
     *
     * 只写最近测速字段，不修改健康度、失败计数或冷却，避免测速本身影响调度。
     */
    suspend fun speedTest(
        ids: List<String>,
        onProgress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): List<SpeedResult> = withContext(Dispatchers.IO) {
        val results = mutableListOf<SpeedResult>()
        var done = 0
        for (batch in ids.chunked(SPEED_BATCH_SIZE)) {
            val outcomes = coroutineScope {
                batch.map { id -> async { speedTestOne(id) } }.awaitAll()
            }
            synchronized(nodeLock) {
                val updated = outcomes.mapNotNull { outcome ->
                    val latencyMs = outcome.result.latencyMs ?: return@mapNotNull null
                    val completedAt = outcome.completedAt
                    val current = _nodes.value.firstOrNull { it.id == outcome.result.nodeId }
                        ?: return@mapNotNull null
                    current.copy(
                        lastSpeedMs = latencyMs,
                        lastSpeedTcpMs = outcome.tcpMs ?: 0,
                        lastSpeedRounds = outcome.rounds,
                        lastSpeedAt = completedAt,
                    )
                }
                if (updated.isNotEmpty()) {
                    store.insertOrUpdateAll(updated)
                    _nodes.update { list ->
                        updated.fold(list) { acc, node -> acc.withUpserted(node) }
                    }
                }
            }
            results += outcomes.map { it.result }
            done += batch.size
            onProgress(minOf(done, ids.size), ids.size)
        }
        results
    }

    private suspend fun speedTestOne(id: String): SpeedOutcome {
        val node = get(id)
            ?: return SpeedOutcome(SpeedResult(id, "", null, "节点不存在"))
        val label = node.label.ifBlank { node.baseUrl }
        if (node.builtin) {
            val samples = mutableListOf<Long>()
            repeat(TtsApiClient.SPEED_ROUNDS) {
                api.tcpPing(BUILTIN_ENDPOINT_HOST, BUILTIN_ENDPOINT_PORT)?.let { samples += it }
            }
            if (samples.isEmpty()) {
                return SpeedOutcome(SpeedResult(id, label, null, "测速失败"))
            }
            val avg = samples.average().roundToLong()
            return SpeedOutcome(
                result = SpeedResult(id, label, avg, null),
                completedAt = System.currentTimeMillis(),
                tcpMs = avg,
                rounds = samples.size,
            )
        }
        val sample = api.measureSpeed(node)
            ?: return SpeedOutcome(SpeedResult(id, label, null, "测速失败"))
        return SpeedOutcome(
            result = SpeedResult(id, label, sample.latencyMs, null),
            completedAt = System.currentTimeMillis(),
            tcpMs = sample.tcpMs,
            rounds = sample.rounds,
        )
    }

    private data class SpeedOutcome(
        val result: SpeedResult,
        val completedAt: Long = 0L,
        val tcpMs: Long? = null,
        val rounds: Int = 0,
    )

    private fun migrateLegacyIfNeeded() {
        if (store.count() > 0) return
        // 1) 上一版的 nodes.json
        File(context.filesDir, "nodes.json").takeIf { it.exists() }?.let { f ->
            runCatching {
                AppJson.decodeFromString(ListSerializer(TtsNode.serializer()), f.readText())
            }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { list ->
                store.insertOrUpdateAll(list)
                Log.i(TAG, "migrated ${list.size} nodes from nodes.json")
                return
            }
        }
        // 2) 最早版本的 SharedPrefs
        context.getSharedPreferences("tts_nodes", Context.MODE_PRIVATE)
            .getString("nodes", null)?.let { raw ->
                runCatching {
                    AppJson.decodeFromString(ListSerializer(TtsNode.serializer()), raw)
                }.getOrNull()?.takeIf { it.isNotEmpty() }?.let { list ->
                    store.insertOrUpdateAll(list)
                    Log.i(TAG, "migrated ${list.size} nodes from legacy prefs")
                }
            }
    }

    companion object {
        private const val TAG = "TTS-Agg"
        private const val BATCH_SIZE = 5
        private const val SPEED_BATCH_SIZE = 3
    }
}

/** 单个节点的测速结果。 */
data class SpeedResult(
    val nodeId: String,
    val label: String,
    val latencyMs: Long?,
    val error: String?,
)

/** 与存储层 ORDER BY 一致：普通节点在前、内置节点固定最后，其次健康优先、最近测试时间倒序。 */
internal val NodeOrder: Comparator<TtsNode> =
    compareBy<TtsNode> { it.builtin }
        .thenBy { it.health.ordinal }
        .thenByDescending { it.lastChecked }

/** 本地增量更新列表，避免每次写入都重读全表。 */
internal fun List<TtsNode>.withUpserted(node: TtsNode): List<TtsNode> =
    (filterNot { it.id == node.id || it.baseUrl == node.baseUrl } + node).sortedWith(NodeOrder)

/**
 * 按 URL 合并一条待保存节点。
 * 已有节点以原对象为基准，只更新本次提供的元信息，保留 id、健康度、冷却、禁用、测速等运行期状态。
 * 不存在时生成新 id 与新节点（health = UNKNOWN）。
 */
internal fun mergeSavedNode(
    existing: TtsNode?,
    url: String,
    label: String,
    apiKey: String?,
    group: String,
    newId: () -> String = { UUID.randomUUID().toString() },
): TtsNode {
    val normalized = url.removeTrailingSlash()
    if (existing != null) {
        return existing.copy(
            baseUrl = normalized,
            label = label.ifBlank { existing.label },
            group = group.ifBlank { existing.group },
            apiKey = apiKey ?: existing.apiKey,
        )
    }
    return TtsNode(
        id = newId(),
        baseUrl = normalized,
        label = label,
        group = group,
        apiKey = apiKey,
        health = TtsNode.Health.UNKNOWN,
    )
}

/**
 * 批量合并待保存节点：已有 URL 复用原节点并保留运行期状态；
 * 同一批内重复 URL 后出现者在前一次合并结果上继续合并（共用同一 id），最终按 URL 去重。
 * 返回顺序与各 URL 首次出现的顺序一致。
 */
internal fun mergeSavedNodes(
    existing: List<TtsNode>,
    drafts: List<NodeDraft>,
    newId: () -> String = { UUID.randomUUID().toString() },
): List<TtsNode> {
    val existingByUrl = existing.associateBy { it.baseUrl }
    val mergedByUrl = LinkedHashMap<String, TtsNode>()
    drafts.forEach { draft ->
        val url = draft.url.removeTrailingSlash()
        val base = mergedByUrl[url] ?: existingByUrl[url]
        mergedByUrl[url] = mergeSavedNode(
            existing = base,
            url = url,
            label = draft.label,
            apiKey = draft.apiKey,
            group = draft.group,
            newId = newId,
        )
    }
    return mergedByUrl.values.toList()
}
