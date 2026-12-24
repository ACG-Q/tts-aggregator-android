package com.pulse.tts.data

/**
 * 节点健康状态归并：通过 [update] 在仓库写锁内“读最新 → 计算 → 写回”，
 * 避免并发合成与探测合并时读改写丢计数或覆盖最新状态。
 *
 * 冷却采用半开语义：冷却截止时间已过（`cooldownUntil in 1..now`）后的下一次失败
 * 从 0 重新累计失败次数并清掉过期冷却，重新达到阈值才会再次进入冷却。
 *
 * [update] 必须同步执行 [transform] 并返回更新后的节点（节点不存在返回 null），
 * 且 [transform] 内不得挂起或回调仓库其他写方法。
 */
internal class NodeHealthRegistry(
    private val update: (id: String, transform: (TtsNode) -> TtsNode) -> TtsNode?,
    private val clock: () -> Long = System::currentTimeMillis,
    private val failThreshold: () -> Int = { COOLDOWN_AFTER_FAILURES },
    private val cooldownMs: () -> Long = { COOLDOWN_MS },
) {

    fun onSuccess(node: TtsNode) {
        update(node.id) { current ->
            if (current.failCount != 0 || current.cooldownUntil != 0L) {
                current.copy(failCount = 0, cooldownUntil = 0)
            } else {
                current
            }
        }
    }

    fun onFailure(node: TtsNode, mode: CallMode): AttemptState {
        val threshold = failThreshold()
        val updated = update(node.id) { current ->
            val now = clock()
            val expired = current.cooldownUntil in 1..now
            val failCount = (if (expired) 0 else current.failCount) + 1
            val triggeredCooldown = mode != CallMode.MANUAL && failCount >= threshold
            val cooldownUntil = when {
                triggeredCooldown -> now + cooldownMs()
                expired -> 0L
                else -> current.cooldownUntil
            }
            current.copy(failCount = failCount, cooldownUntil = cooldownUntil)
        } ?: return AttemptState(0, 0, false)
        val triggeredCooldown = mode != CallMode.MANUAL && updated.failCount >= threshold
        return AttemptState(updated.failCount, updated.cooldownUntil, triggeredCooldown)
    }

    companion object {
        const val COOLDOWN_AFTER_FAILURES = 3
        const val COOLDOWN_MS = 10 * 60 * 1000L
    }
}

internal data class AttemptState(
    val failCount: Int,
    val cooldownUntil: Long,
    val triggeredCooldown: Boolean,
)
