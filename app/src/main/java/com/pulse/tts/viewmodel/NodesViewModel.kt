package com.pulse.tts.viewmodel

import android.util.Log
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pulse.tts.data.CallMode
import com.pulse.tts.data.LogStore
import com.pulse.tts.data.NETWORK_UNAVAILABLE_MESSAGE
import com.pulse.tts.data.NetworkMonitor
import com.pulse.tts.data.NetworkState
import com.pulse.tts.data.NodeRepository
import com.pulse.tts.data.SettingsStore
import com.pulse.tts.data.TtsNode
import com.pulse.tts.data.appendAutoQueue
import com.pulse.tts.data.clearManualFailOnProbeSuccess
import com.pulse.tts.data.parseNodeImport
import com.pulse.tts.data.toggleAutoQueue
import com.pulse.tts.data.withoutNodes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 节点列表页（调用逻辑子页）：按当前模式选择/配置调度成员。
 */
class NodesViewModel(
    private val repo: NodeRepository,
    private val settings: SettingsStore,
    logs: LogStore,
    private val network: NetworkState,
) : ViewModel() {

    val nodes: StateFlow<List<TtsNode>> = repo.nodes
    val callLogs = logs.logs
    val poolConfig = settings.poolConfig
    val online: StateFlow<Boolean> = (network as? NetworkMonitor)?.online
        ?: MutableStateFlow(network.isOnline())

    private val _adding = MutableStateFlow(false)
    val adding: StateFlow<Boolean> = _adding

    private val _busyNodeIds = MutableStateFlow<Set<String>>(emptySet())
    val busyNodeIds: StateFlow<Set<String>> = _busyNodeIds

    private val _speedBusyIds = MutableStateFlow<Set<String>>(emptySet())
    val speedBusyIds: StateFlow<Set<String>> = _speedBusyIds

    private val _importing = MutableStateFlow(false)
    val importing: StateFlow<Boolean> = _importing

    fun testNode(id: String, onDone: (String) -> Unit) {
        if (id in _busyNodeIds.value) return
        if (!network.isOnline()) return onDone(NETWORK_UNAVAILABLE_MESSAGE)
        viewModelScope.launch(Dispatchers.IO) {
            _busyNodeIds.value = _busyNodeIds.value + id
            val message = try {
                val node = repo.probeAndUpdate(id)
                if (node?.health == TtsNode.Health.OK) {
                    settings.updatePoolConfig { it.clearManualFailOnProbeSuccess(listOf(id)) }
                }
                when (node?.health) {
                    TtsNode.Health.OK -> node.lastLatencyMs.takeIf { it > 0 }
                        ?.let { "连接正常 · 延迟 $it ms" } ?: "连接正常"
                    TtsNode.Health.FAIL -> "连接测试失败"
                    else -> "测试完成"
                }
            } catch (e: Exception) {
                Log.w(TAG, "testNode failed", e)
                "测试失败：${e.message ?: "未知错误"}"
            } finally {
                _busyNodeIds.value = _busyNodeIds.value - id
            }
            withContext(Dispatchers.Main) { onDone(message) }
        }
    }

    fun deleteNode(id: String, onDone: (String) -> Unit) {
        deleteNodesWithConfigCleanup(
            ids = listOf(id),
            successMessage = { "节点已删除" },
            configFailedMessage = { "节点已删除，但调度配置清理失败" },
            logTag = "deleteNode",
            onDone = onDone,
        )
    }

    /**
     * 先过滤内置节点并删库，成功后再清理调度配置。
     * 删库失败仅报“删除失败”；删库成功但配置清理失败时仍提示已删除，并单独记录日志说明配置未清理。
     */
    private fun deleteNodesWithConfigCleanup(
        ids: Collection<String>,
        successMessage: (Int) -> String,
        configFailedMessage: (Int) -> String,
        logTag: String,
        onDone: (String) -> Unit,
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val message = try {
                val targets = ids.filterNot { id -> repo.get(id)?.builtin == true }
                if (targets.isEmpty()) {
                    "内置节点不可删除"
                } else {
                    repo.delete(targets)
                    try {
                        settings.updatePoolConfig { it.withoutNodes(targets) }
                        successMessage(targets.size)
                    } catch (e: Exception) {
                        Log.w(TAG, "$logTag config cleanup failed", e)
                        configFailedMessage(targets.size)
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "$logTag failed", e)
                "删除失败：${e.message ?: "未知错误"}"
            }
            withContext(Dispatchers.Main) { onDone(message) }
        }
    }

    fun updateNodeMeta(id: String, label: String, apiKey: String?, group: String? = null) {
        viewModelScope.launch(Dispatchers.IO) {
            repo.updateNodeMeta(id, label, apiKey, group)
        }
    }

    fun setDisabled(id: String, disabled: Boolean, onDone: (String) -> Unit = {}) {
        viewModelScope.launch(Dispatchers.IO) {
            val message = try {
                repo.setDisabled(listOf(id), disabled)
                if (disabled) "节点已停用" else "节点已启用"
            } catch (e: Exception) {
                Log.w(TAG, "setDisabled failed", e)
                "操作失败：${e.message ?: "未知错误"}"
            }
            withContext(Dispatchers.Main) { onDone(message) }
        }
    }

    /**
     * 先保存节点，保存成功立即回调，弹层随即关闭；随后在后台探测连接，
     * 探测结果再通过 [onDone] 回调一次（失败也保留节点，便于后续重试）。
     */
    fun addNode(
        url: String,
        label: String,
        apiKey: String?,
        group: String = "默认",
        onDone: (String) -> Unit,
    ) {
        if (_adding.value) return
        viewModelScope.launch(Dispatchers.IO) {
            _adding.value = true
            var savedId: String? = null
            var saveMessage = "保存失败"
            try {
                val trimmed = url.trim().removeSuffix("/")
                if (!Regex("^https?://.+", RegexOption.IGNORE_CASE).matches(trimmed)) {
                    saveMessage = "URL 无效（需以 http(s) 开头）"
                } else {
                    val node = repo.saveRaw(
                        baseUrl = trimmed,
                        label = label.trim().ifBlank { trimmed },
                        apiKey = apiKey?.trim()?.ifEmpty { null },
                        group = group,
                    )
                    savedId = node.id
                    saveMessage = "节点已保存，正在测试连接…"
                }
            } catch (e: Exception) {
                Log.w(TAG, "addNode failed", e)
                saveMessage = "保存失败：${e.message ?: "未知错误"}"
            } finally {
                _adding.value = false
            }
            withContext(Dispatchers.Main) { onDone(saveMessage) }

            val id = savedId ?: return@launch
            settings.updatePoolConfig { it.appendAutoQueue(listOf(id)) }
            val testMessage = try {
                repo.probeAndUpdate(id)
                when (repo.get(id)?.health) {
                    TtsNode.Health.OK -> "连接正常"
                    TtsNode.Health.FAIL -> "连接测试失败，节点已保留"
                    else -> "节点已保存"
                }
            } catch (e: Exception) {
                Log.w(TAG, "addNode probe failed", e)
                "连接测试失败，节点已保留"
            }
            withContext(Dispatchers.Main) { onDone(testMessage) }
        }
    }

    fun testNodes(ids: Collection<String>, onDone: (String) -> Unit) {
        if (ids.isEmpty()) return onDone("先勾选节点")
        if (!network.isOnline()) return onDone(NETWORK_UNAVAILABLE_MESSAGE)
        viewModelScope.launch(Dispatchers.IO) {
            _busyNodeIds.value = ids.toSet()
            val message = try {
                repo.probeAll(ids.toList())
                val okIds = repo.nodes.value
                    .filter { it.id in ids && it.health == TtsNode.Health.OK }
                    .map { it.id }
                settings.updatePoolConfig { it.clearManualFailOnProbeSuccess(okIds) }
                val ok = okIds.size
                "测延迟完成：${ids.size} 个节点，正常 $ok 个"
            } catch (e: Exception) {
                Log.w(TAG, "testNodes failed", e)
                "测试失败：${e.message ?: "未知错误"}"
            } finally {
                _busyNodeIds.value = emptySet()
            }
            withContext(Dispatchers.Main) { onDone(message) }
        }
    }

    fun testSpeed(ids: Collection<String>, onDone: (String) -> Unit) {
        if (ids.isEmpty()) return onDone("先勾选节点")
        if (!network.isOnline()) return onDone(NETWORK_UNAVAILABLE_MESSAGE)
        viewModelScope.launch(Dispatchers.IO) {
            _busyNodeIds.value = ids.toSet()
            _speedBusyIds.value = ids.toSet()
            val message = try {
                val results = repo.speedTest(ids.toList())
                val ok = results.filter { it.latencyMs != null }
                val fastest = ok.minByOrNull { it.latencyMs ?: Long.MAX_VALUE }
                if (fastest == null) {
                    "测速失败：${ids.size} 个节点均未成功"
                } else {
                    "测速完成：${ok.size}/${ids.size} 成功，最快 ${fastest.latencyMs} ms（${fastest.label}）"
                }
            } catch (e: Exception) {
                Log.w(TAG, "testSpeed failed", e)
                "测速失败：${e.message ?: "未知错误"}"
            } finally {
                _busyNodeIds.value = emptySet()
                _speedBusyIds.value = emptySet()
            }
            withContext(Dispatchers.Main) { onDone(message) }
        }
    }

    fun clearCooldown(ids: Collection<String>, onDone: (String) -> Unit) {
        if (ids.isEmpty()) return onDone("先勾选节点")
        viewModelScope.launch(Dispatchers.IO) {
            val message = try {
                val count = repo.clearCooldown(ids)
                if (count == 0) "所选节点没有冷却" else "已解除 $count 个节点的冷却"
            } catch (e: Exception) {
                Log.w(TAG, "clearCooldown failed", e)
                "操作失败：${e.message ?: "未知错误"}"
            }
            withContext(Dispatchers.Main) { onDone(message) }
        }
    }

    fun deleteNodes(ids: Collection<String>, onDone: (String) -> Unit) {
        if (ids.isEmpty()) return onDone("先勾选节点")
        deleteNodesWithConfigCleanup(
            ids = ids,
            successMessage = { count -> "已删除 $count 个节点" },
            configFailedMessage = { count -> "已删除 $count 个节点，但调度配置清理失败" },
            logTag = "deleteNodes",
            onDone = onDone,
        )
    }

    fun setDisabledBatch(ids: Collection<String>, disabled: Boolean, onDone: (String) -> Unit) {
        if (ids.isEmpty()) return onDone("先勾选节点")
        viewModelScope.launch(Dispatchers.IO) {
            val message = try {
                repo.setDisabled(ids, disabled)
                if (disabled) "已停用 ${ids.size} 个节点" else "已启用 ${ids.size} 个节点"
            } catch (e: Exception) {
                Log.w(TAG, "setDisabledBatch failed", e)
                "操作失败：${e.message ?: "未知错误"}"
            }
            withContext(Dispatchers.Main) { onDone(message) }
        }
    }

    fun setGroupMembers(ids: Set<String>) {
        settings.updatePoolConfig { it.copy(groupIds = ids.toList(), groupLastId = null) }
    }

    fun importNodes(raw: String, group: String, autoTest: Boolean, onDone: (String) -> Unit) {
        if (_importing.value) return
        viewModelScope.launch(Dispatchers.IO) {
            _importing.value = true
            val message = try {
                val drafts = parseNodeImport(raw).map { it.copy(group = group) }
                if (drafts.isEmpty()) {
                    "没有可导入的节点"
                } else {
                    val existing = repo.nodes.value.map { it.baseUrl }.toSet()
                    val unique = drafts.distinctBy { it.url }.filterNot { it.url in existing }
                    val skipped = drafts.size - unique.size
                    if (unique.isEmpty()) {
                        "没有新节点，跳过重复 $skipped 个"
                    } else {
                        repo.saveRawBatch(unique)
                        val addedIds = unique.mapNotNull { draft ->
                            repo.nodes.value.firstOrNull { it.baseUrl == draft.url }?.id
                        }
                        settings.updatePoolConfig { it.appendAutoQueue(addedIds) }
                        if (autoTest && network.isOnline()) {
                            val addedUrls = unique.map { it.url }.toSet()
                            val addedIds = repo.nodes.value
                                .filter { it.baseUrl in addedUrls }
                                .map { it.id }
                            repo.probeAll(addedIds)
                        }
                        "已导入 ${unique.size} 个节点，跳过重复 $skipped 个"
                    }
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

    fun setMode(mode: CallMode) {
        settings.updatePoolConfig { it.copy(mode = mode) }
    }

    /** 多选页：切换节点是否加入自动队列（内置节点不可加入） */
    fun toggleAutoQueueMember(id: String) {
        val node = nodes.value.find { it.id == id } ?: return
        settings.updatePoolConfig { it.toggleAutoQueue(id, isBuiltin = node.builtin) }
    }

    /** 轮询模式：勾选/取消轮询池成员 */
    fun toggleGroupMember(id: String) {
        settings.updatePoolConfig { cur ->
            val group = if (id in cur.groupIds) cur.groupIds - id else cur.groupIds + id
            cur.copy(groupIds = group, groupLastId = null)
        }
    }

    /** 手选模式：指定/取消手选节点 */
    fun setManual(id: String) {
        settings.updatePoolConfig { cur ->
            if (cur.manualId == id) cur.copy(manualId = null, manualFailCount = 0)
            else cur.copy(manualId = id, manualFailCount = 0)
        }
    }

    /** 自动模式：切换节点是否参与调度（IO 线程写库） */
    fun toggleDisabled(id: String) {
        val node = nodes.value.find { it.id == id } ?: return
        viewModelScope.launch(Dispatchers.IO) {
            try {
                repo.setDisabled(listOf(id), disabled = !node.disabled)
            } catch (e: Exception) {
                Log.w(TAG, "toggleDisabled failed", e)
            }
        }
    }

    companion object {
        private const val TAG = "NodesViewModel"
    }
}
