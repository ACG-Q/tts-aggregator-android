package com.pulse.tts.ui.util

import com.pulse.tts.data.CallMode
import com.pulse.tts.data.TtsNode
import java.util.Locale

enum class NodeState { AVAILABLE, UNTESTED, COOLING, FAILED, DISABLED }

/**
 * 徽标色调：[OK] 仅作为徽标默认色调；正常可用状态不显示状态徽标
 * （[statusBadge]、[statusTone]、[nodeBadges] 的 statusTone 均返回 null），
 * 状态徽标只会得到 [WARN]（冷却/异常）或 [MUTED]（停用/未测试）。
 */
enum class BadgeTone { OK, WARN, MUTED }

data class NodeSummary(val available: Int, val cooling: Int, val disabled: Int)

/** 添加节点表单校验：返回首个错误文案，通过则返回 null。 */
fun validateNodeDraft(name: String, url: String): String? {
    val trimmedUrl = url.trim()
    return when {
        name.isBlank() -> "给节点起个名字"
        !Regex("^https?://\\S+$", RegexOption.IGNORE_CASE).matches(trimmedUrl) ->
            "请输入有效的 http(s) 地址"
        else -> null
    }
}

fun TtsNode.uiState(now: Long = System.currentTimeMillis()): NodeState = when {
    disabled -> NodeState.DISABLED
    isCoolingDown(now) -> NodeState.COOLING
    health == TtsNode.Health.FAIL -> NodeState.FAILED
    health == TtsNode.Health.UNKNOWN -> NodeState.UNTESTED
    else -> NodeState.AVAILABLE
}

fun List<TtsNode>.nodeSummary(now: Long = System.currentTimeMillis()): NodeSummary = NodeSummary(
    available = count { !it.disabled && it.health != TtsNode.Health.FAIL && !it.isCoolingDown(now) },
    cooling = count { !it.disabled && (it.isCoolingDown(now) || it.health == TtsNode.Health.FAIL) },
    disabled = count { it.disabled },
)

fun relativeTimeLabel(timestamp: Long, now: Long = System.currentTimeMillis()): String {
    if (timestamp <= 0L) return "尚未测试"
    val seconds = ((now - timestamp).coerceAtLeast(0L) / 1000L)
    return when {
        seconds < 5 -> "刚刚"
        seconds < 60 -> "$seconds 秒前"
        seconds < 3_600 -> "${seconds / 60} 分钟前"
        seconds < 86_400 -> "${seconds / 3_600} 小时前"
        else -> "${seconds / 86_400} 天前"
    }
}

fun cooldownRemainingLabel(until: Long, now: Long = System.currentTimeMillis()): String {
    val remain = ((until - now).coerceAtLeast(0L) / 1000L)
    return String.format(Locale.ROOT, "剩余 %02d:%02d", remain / 60, remain % 60)
}

fun TtsNode.statusLabel(now: Long = System.currentTimeMillis()): String = when (uiState(now)) {
    NodeState.AVAILABLE -> "可用"
    NodeState.UNTESTED -> "未测试"
    NodeState.COOLING -> cooldownRemainingLabel(cooldownUntil, now)
    NodeState.FAILED -> "连接异常"
    NodeState.DISABLED -> "已停用"
}

fun TtsNode.secondaryLabel(now: Long = System.currentTimeMillis()): String {
    val testTime = relativeTimeLabel(lastChecked, now)
    if (builtin) return "上次测试 $testTime"
    return when (uiState(now)) {
        NodeState.COOLING -> "失败 ${failCount.coerceAtLeast(1)} 次 · $testTime"
        NodeState.FAILED -> "失败 ${failCount.coerceAtLeast(1)} 次 · $testTime"
        else -> "上次测试 $testTime"
    }
}

/** 最近测速文案；未测速返回 null。 */
fun TtsNode.speedLabel(now: Long = System.currentTimeMillis()): String? =
    lastSpeedMs.takeIf { it > 0 }?.let { "测速 $it ms · ${relativeTimeLabel(lastSpeedAt, now)}" }

private fun statusBadgeText(state: NodeState): String? = when (state) {
    NodeState.DISABLED -> "停用"
    NodeState.COOLING -> "冷却"
    NodeState.FAILED -> "异常"
    NodeState.UNTESTED -> "未测试"
    NodeState.AVAILABLE -> null
}

private fun statusBadgeTone(state: NodeState): BadgeTone? = when (state) {
    NodeState.DISABLED, NodeState.UNTESTED -> BadgeTone.MUTED
    NodeState.COOLING, NodeState.FAILED -> BadgeTone.WARN
    NodeState.AVAILABLE -> null
}

/** 节点状态徽标；正常可用时返回 null。 */
fun TtsNode.statusBadge(now: Long = System.currentTimeMillis()): String? =
    statusBadgeText(uiState(now))

/** 节点状态徽标色调；正常可用时返回 null。 */
fun TtsNode.statusTone(now: Long = System.currentTimeMillis()): BadgeTone? =
    statusBadgeTone(uiState(now))

/**
 * 节点在调用模式中的角色标签；不承担角色时返回 null。
 *
 * @param mode 当前调用模式：
 * - [CallMode.AUTO]：当前节点显示「首选」，与是否在组内无关；未停用的内置节点不是当前候选时显示「兜底」；
 * - [CallMode.GROUP]：先按 inGroup 限定可参与轮询的轮询池，池内当前节点显示「本轮」，其余可参与轮询的池内节点显示「轮询中」；
 * - [CallMode.MANUAL]：仅当前节点显示「当前手选」，与是否在组内无关。
 * @param isCurrent 该节点是否为当前选中/正在使用的节点。
 * @param inGroup 该节点是否属于可参与轮询的轮询池（已加入且未停用、未冷却）。
 * @param isBuiltin 是否为应用内置节点。
 * @param isDisabled 是否被用户停用。
 */
fun roleLabel(
    mode: CallMode,
    isCurrent: Boolean,
    inGroup: Boolean,
    isBuiltin: Boolean = false,
    isDisabled: Boolean = false,
): String? = when (mode) {
    CallMode.AUTO -> when {
        isCurrent -> "首选"
        isBuiltin && !isDisabled -> "兜底"
        else -> null
    }
    CallMode.GROUP -> when {
        !inGroup -> null
        isCurrent -> "本轮"
        else -> "轮询中"
    }
    CallMode.MANUAL -> if (isCurrent) "当前手选" else null
}

/**
 * 节点在当前模式下的两个独立标签：status 按健康状态给出徽标文案（正常可用时为 null），
 * statusTone 仅用于状态徽标着色（正常可用或仅角色时为 null），role 仅对实际参与调度的节点给出。
 *
 * 角色语义：
 * - [CallMode.AUTO]：当前首选节点显示「首选」；
 * - [CallMode.GROUP]：仅未停用且未冷却的池内成员显示角色，当前节点为「本轮」，其余为「轮询中」；
 * - [CallMode.MANUAL]：选定节点即使停用、冷却或异常也保留「当前手选」。
 */
data class NodeBadges(
    val status: String?,
    val role: String?,
    val statusTone: BadgeTone?,
)

fun nodeBadges(
    mode: CallMode,
    node: TtsNode,
    primaryId: String?,
    manualId: String?,
    groupIds: Collection<String>,
    now: Long,
): NodeBadges {
    val isCurrent = when (mode) {
        CallMode.MANUAL -> node.id == manualId
        CallMode.AUTO, CallMode.GROUP -> node.id == primaryId
    }
    val inPollingPool = node.id in groupIds && !node.disabled && !node.isCoolingDown(now)
    val state = node.uiState(now)
    return NodeBadges(
        status = statusBadgeText(state),
        role = roleLabel(
            mode,
            isCurrent,
            inPollingPool,
            isBuiltin = node.builtin,
            isDisabled = node.disabled,
        ),
        statusTone = statusBadgeTone(state),
    )
}
