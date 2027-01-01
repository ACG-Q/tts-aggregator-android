package com.pulse.tts.ui.util

import com.pulse.tts.data.CallMode
import com.pulse.tts.data.TtsNode
import com.pulse.tts.data.builtinNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NodePresentationTest {

    private val now = 1_700_000_000_000L

    private fun node(
        health: TtsNode.Health = TtsNode.Health.OK,
        disabled: Boolean = false,
        cooldownUntil: Long = 0,
        failCount: Int = 0,
    ) = TtsNode(
        baseUrl = "https://tts.example.com",
        health = health,
        disabled = disabled,
        cooldownUntil = cooldownUntil,
        failCount = failCount,
    )

    @Test
    fun summary_countsUnknownAsAvailableAndFailureAsCooling() {
        val nodes = listOf(
            node(health = TtsNode.Health.OK),
            node(health = TtsNode.Health.UNKNOWN),
            node(health = TtsNode.Health.FAIL, failCount = 3),
            node(health = TtsNode.Health.FAIL, cooldownUntil = now + 60_000),
            node(disabled = true),
        )
        assertEquals(NodeSummary(available = 2, cooling = 2, disabled = 1), nodes.nodeSummary(now))
    }

    @Test
    fun cooldownState_winsOverFailedHealth() {
        assertEquals(NodeState.COOLING, node(health = TtsNode.Health.FAIL, cooldownUntil = now + 1).uiState(now))
    }

    @Test
    fun disabledState_winsOverCooldown() {
        val disabled = node(disabled = true, cooldownUntil = now + 60_000)
        assertEquals(NodeState.DISABLED, disabled.uiState(now))
    }

    @Test
    fun relativeTimeLabel_handlesMinuteHourDay() {
        assertEquals("刚刚", relativeTimeLabel(now - 2_000, now))
        assertEquals("12 秒前", relativeTimeLabel(now - 12_000, now))
        assertEquals("1 分钟前", relativeTimeLabel(now - 75_000, now))
        assertEquals("3 小时前", relativeTimeLabel(now - 3 * 3_600_000, now))
        assertEquals("2 天前", relativeTimeLabel(now - 2 * 86_400_000, now))
        assertEquals("尚未测试", relativeTimeLabel(0, now))
    }

    @Test
    fun cooldownRemainingLabel_formatsMinutesAndSeconds() {
        assertEquals("剩余 08:12", cooldownRemainingLabel(now + 492_000, now))
        assertEquals("剩余 00:00", cooldownRemainingLabel(now - 1, now))
    }

    @Test
    fun statusLabel_reflectsNodeState() {
        assertEquals("可用", node().statusLabel(now))
        assertEquals("未测试", node(health = TtsNode.Health.UNKNOWN).statusLabel(now))
        assertEquals("已停用", node(disabled = true).statusLabel(now))
        assertEquals("连接异常", node(health = TtsNode.Health.FAIL, failCount = 2).statusLabel(now))
        assertEquals(
            "剩余 08:12",
            node(health = TtsNode.Health.FAIL, cooldownUntil = now + 492_000).statusLabel(now),
        )
    }

    @Test
    fun statusBadge_prefersDisabledThenCooldownThenFailureThenUntested() {
        assertEquals(
            "停用",
            node(disabled = true, cooldownUntil = now + 60_000, health = TtsNode.Health.FAIL)
                .statusBadge(now),
        )
        assertEquals(
            "冷却",
            node(cooldownUntil = now + 60_000, health = TtsNode.Health.FAIL).statusBadge(now),
        )
        assertEquals("异常", node(health = TtsNode.Health.FAIL).statusBadge(now))
        assertEquals("未测试", node(health = TtsNode.Health.UNKNOWN).statusBadge(now))
        assertEquals(null, node().statusBadge(now))
        assertEquals(null, node(cooldownUntil = now - 1).statusBadge(now))
        assertEquals(null, node(cooldownUntil = now).statusBadge(now))
        assertEquals("冷却", node(cooldownUntil = now + 1).statusBadge(now))
    }

    @Test
    fun roleLabel_autoMode_onlyMarksCurrentAsPrimary() {
        assertEquals("首选", roleLabel(CallMode.AUTO, isCurrent = true, inGroup = false))
        assertEquals("首选", roleLabel(CallMode.AUTO, isCurrent = true, inGroup = true))
        assertEquals(null, roleLabel(CallMode.AUTO, isCurrent = false, inGroup = false))
        assertEquals(null, roleLabel(CallMode.AUTO, isCurrent = false, inGroup = true))
    }

    @Test
    fun roleLabel_groupMode_distinguishesCurrentPollingAndOutsidePool() {
        assertEquals("本轮", roleLabel(CallMode.GROUP, isCurrent = true, inGroup = true))
        assertEquals("轮询中", roleLabel(CallMode.GROUP, isCurrent = false, inGroup = true))
        assertEquals(null, roleLabel(CallMode.GROUP, isCurrent = true, inGroup = false))
        assertEquals(null, roleLabel(CallMode.GROUP, isCurrent = false, inGroup = false))
    }

    @Test
    fun roleLabel_manualMode_onlyMarksCurrentSelection() {
        assertEquals("当前手选", roleLabel(CallMode.MANUAL, isCurrent = true, inGroup = false))
        assertEquals("当前手选", roleLabel(CallMode.MANUAL, isCurrent = true, inGroup = true))
        assertEquals(null, roleLabel(CallMode.MANUAL, isCurrent = false, inGroup = false))
        assertEquals(null, roleLabel(CallMode.MANUAL, isCurrent = false, inGroup = true))
    }

    @Test
    fun nodeBadges_groupMode_onlyActivePoolMembersGetRole() {
        val primaryId = "current"
        val groupIds = listOf("current", "pool", "disabled", "cooling")

        assertEquals(
            NodeBadges(status = null, role = "轮询中", statusTone = null),
            nodeBadges(
                mode = CallMode.GROUP,
                node = node().copy(id = "pool"),
                primaryId = primaryId,
                manualId = null,
                groupIds = groupIds,
                now = now,
            ),
        )
        assertEquals(
            NodeBadges(status = null, role = "本轮", statusTone = null),
            nodeBadges(
                mode = CallMode.GROUP,
                node = node().copy(id = "current"),
                primaryId = primaryId,
                manualId = null,
                groupIds = groupIds,
                now = now,
            ),
        )
        assertEquals(
            NodeBadges(status = "停用", role = null, statusTone = BadgeTone.MUTED),
            nodeBadges(
                mode = CallMode.GROUP,
                node = node(disabled = true).copy(id = "disabled"),
                primaryId = primaryId,
                manualId = null,
                groupIds = groupIds,
                now = now,
            ),
        )
        assertEquals(
            NodeBadges(status = "冷却", role = null, statusTone = BadgeTone.WARN),
            nodeBadges(
                mode = CallMode.GROUP,
                node = node(cooldownUntil = now + 60_000).copy(id = "cooling"),
                primaryId = primaryId,
                manualId = null,
                groupIds = groupIds,
                now = now,
            ),
        )
        assertEquals(
            NodeBadges(status = null, role = null, statusTone = null),
            nodeBadges(
                mode = CallMode.GROUP,
                node = node().copy(id = "current"),
                primaryId = primaryId,
                manualId = null,
                groupIds = emptyList(),
                now = now,
            ),
        )
    }

    @Test
    fun nodeBadges_groupMode_keepsRoleForFailedPoolMember() {
        val failed = node(health = TtsNode.Health.FAIL).copy(id = "failed")
        val groupIds = listOf("failed")

        assertEquals(
            NodeBadges(status = "异常", role = "本轮", statusTone = BadgeTone.WARN),
            nodeBadges(
                mode = CallMode.GROUP,
                node = failed,
                primaryId = "failed",
                manualId = null,
                groupIds = groupIds,
                now = now,
            ),
        )
        assertEquals(
            NodeBadges(status = "异常", role = "轮询中", statusTone = BadgeTone.WARN),
            nodeBadges(
                mode = CallMode.GROUP,
                node = failed,
                primaryId = "other",
                manualId = null,
                groupIds = groupIds,
                now = now,
            ),
        )
    }

    @Test
    fun nodeBadges_isolatesParametersAcrossModes() {
        val current = node().copy(id = "n")

        assertEquals(
            NodeBadges(status = null, role = null, statusTone = null),
            nodeBadges(
                mode = CallMode.MANUAL,
                node = current,
                primaryId = "n",
                manualId = "other",
                groupIds = listOf("n"),
                now = now,
            ),
        )
        assertEquals(
            NodeBadges(status = null, role = null, statusTone = null),
            nodeBadges(
                mode = CallMode.AUTO,
                node = current,
                primaryId = "other",
                manualId = "n",
                groupIds = listOf("n"),
                now = now,
            ),
        )
        assertEquals(
            NodeBadges(status = null, role = "轮询中", statusTone = null),
            nodeBadges(
                mode = CallMode.GROUP,
                node = current,
                primaryId = "other",
                manualId = "n",
                groupIds = listOf("n"),
                now = now,
            ),
        )
    }

    @Test
    fun statusTone_matchesHealthState() {
        assertEquals(null, node().statusTone(now))
        assertEquals(BadgeTone.MUTED, node(disabled = true).statusTone(now))
        assertEquals(BadgeTone.MUTED, node(health = TtsNode.Health.UNKNOWN).statusTone(now))
        assertEquals(BadgeTone.WARN, node(health = TtsNode.Health.FAIL).statusTone(now))
        assertEquals(
            BadgeTone.WARN,
            node(cooldownUntil = now + 60_000, health = TtsNode.Health.FAIL).statusTone(now),
        )
        assertEquals(BadgeTone.WARN, node(cooldownUntil = now + 1).statusTone(now))
        assertEquals(null, node(cooldownUntil = now).statusTone(now))
        assertEquals(null, node(cooldownUntil = now - 1).statusTone(now))
        assertEquals(
            BadgeTone.MUTED,
            node(disabled = true, cooldownUntil = now + 60_000).statusTone(now),
        )
    }

    @Test
    fun nodeBadges_keepsStatusAndToneNullInSync() {
        val nodes = listOf(
            node().copy(id = "n"),
            node(health = TtsNode.Health.UNKNOWN).copy(id = "n"),
            node(health = TtsNode.Health.FAIL).copy(id = "n"),
            node(cooldownUntil = now + 60_000).copy(id = "n"),
            node(disabled = true).copy(id = "n"),
            node(disabled = true, cooldownUntil = now + 60_000).copy(id = "n"),
        )
        val referenceIds = listOf(null, "n", "other")

        CallMode.entries.forEach { mode ->
            referenceIds.forEach { primaryId ->
                referenceIds.forEach { manualId ->
                    nodes.forEach { candidate ->
                        val badges = nodeBadges(
                            mode = mode,
                            node = candidate,
                            primaryId = primaryId,
                            manualId = manualId,
                            groupIds = listOf("n"),
                            now = now,
                        )
                        assertEquals(
                            "status/tone 应为空同步：$badges",
                            badges.status == null,
                            badges.statusTone == null,
                        )
                        if (badges.status != null) {
                            assertTrue(
                                "状态徽标色调不得为 OK：$badges",
                                badges.statusTone == BadgeTone.WARN ||
                                    badges.statusTone == BadgeTone.MUTED,
                            )
                        }
                    }
                }
            }
        }
    }

    @Test
    fun nodeBadges_autoMode_showsStatusAndPrimaryTogether() {
        val untested = node(health = TtsNode.Health.UNKNOWN).copy(id = "first")

        assertEquals(
            NodeBadges(status = "未测试", role = "首选", statusTone = BadgeTone.MUTED),
            nodeBadges(
                mode = CallMode.AUTO,
                node = untested,
                primaryId = "first",
                manualId = null,
                groupIds = emptyList(),
                now = now,
            ),
        )

        val inGroupButNotCurrent = node().copy(id = "other")
        assertEquals(
            NodeBadges(status = null, role = null, statusTone = null),
            nodeBadges(
                mode = CallMode.AUTO,
                node = inGroupButNotCurrent,
                primaryId = "first",
                manualId = null,
                groupIds = listOf("other"),
                now = now,
            ),
        )
    }

    @Test
    fun nodeBadges_manualMode_keepsRoleWhenSelectedNodeUnavailable() {
        assertEquals(
            NodeBadges(status = "停用", role = "当前手选", statusTone = BadgeTone.MUTED),
            nodeBadges(
                mode = CallMode.MANUAL,
                node = node(disabled = true).copy(id = "selected"),
                primaryId = null,
                manualId = "selected",
                groupIds = emptyList(),
                now = now,
            ),
        )
        assertEquals(
            NodeBadges(status = "冷却", role = "当前手选", statusTone = BadgeTone.WARN),
            nodeBadges(
                mode = CallMode.MANUAL,
                node = node(cooldownUntil = now + 60_000).copy(id = "selected"),
                primaryId = "selected",
                manualId = "selected",
                groupIds = emptyList(),
                now = now,
            ),
        )
        assertEquals(
            NodeBadges(status = null, role = null, statusTone = null),
            nodeBadges(
                mode = CallMode.MANUAL,
                node = node().copy(id = "other"),
                primaryId = "selected",
                manualId = "selected",
                groupIds = listOf("other"),
                now = now,
            ),
        )
    }

    @Test
    fun cardMeta_separatesLatencyAndSpeed() {
        val available = node().copy(
            health = TtsNode.Health.OK,
            group = "默认",
            lastLatencyMs = 38,
            lastSpeedMs = 126,
        )
        assertEquals("延迟 38 ms · 测速 126 ms · 默认", available.cardMeta(now))
        assertEquals("延迟 38 ms · 默认", available.copy(lastSpeedMs = 0).cardMeta(now))
        assertEquals("可用 · 默认", available.copy(lastLatencyMs = 0, lastSpeedMs = 0).cardMeta(now))
        assertEquals(
            "剩余 01:00 · 默认",
            available.copy(cooldownUntil = now + 60_000).cardMeta(now),
        )
    }

    @Test
    fun cardMeta_builtinNodeShowsOwnMetricsOrDefaultHint() {
        val b = builtinNode().copy(
            health = TtsNode.Health.OK,
            lastLatencyMs = 64,
            lastLatencyTcpMs = 22,
            lastSpeedMs = 31,
            lastSpeedTcpMs = 31,
            lastSpeedRounds = 3,
            lastSpeedAt = now - 5_000,
        )
        assertEquals("内置 · 延迟 64 ms · 测速 31 ms", b.cardMeta(now))
        assertEquals("内置 · 延迟 64 ms", b.copy(lastSpeedMs = 0).cardMeta(now))
        assertEquals("内置 · 微软 TTS · 免配置", builtinNode().cardMeta(now))
        assertEquals("64 ms · TCP 握手 22 ms", b.latencyDetailLabel())
        assertEquals("31 ms · TCP 3 轮平均 · 5 秒前", b.speedDetailLabel(now))
    }

    @Test
    fun detailLabels_showLatencyAndSpeedBreakdown() {
        val n = node().copy(
            health = TtsNode.Health.OK,
            lastLatencyMs = 38,
            lastLatencyTcpMs = 12,
            lastSpeedMs = 126,
            lastSpeedTcpMs = 14,
            lastSpeedRounds = 3,
            lastSpeedAt = now - 12_000,
        )
        assertEquals("38 ms · TCP 握手 12 ms", n.latencyDetailLabel())
        assertEquals("126 ms · TCP 握手 14 ms · 3 轮平均 · 12 秒前", n.speedDetailLabel(now))
        assertEquals("38 ms", n.copy(lastLatencyTcpMs = 0).latencyDetailLabel())
        assertEquals(
            "126 ms · 2 轮平均 · 12 秒前",
            n.copy(lastSpeedTcpMs = 0, lastSpeedRounds = 2).speedDetailLabel(now),
        )
        assertNull(node().latencyDetailLabel())
        assertNull(node().speedDetailLabel(now))
    }

    @Test
    fun sortNodesForSelection_ordersByLatencyThenUntestedWithStableTies() {
        val nodes = listOf(
            node(health = TtsNode.Health.UNKNOWN).copy(id = "untested1", lastLatencyMs = 0),
            node().copy(id = "slow", lastLatencyMs = 90),
            node().copy(id = "untested2", lastLatencyMs = 0),
            node().copy(id = "tie1", lastLatencyMs = 40),
            node().copy(id = "fast", lastLatencyMs = 15),
            node().copy(id = "tie2", lastLatencyMs = 40),
        )
        assertEquals(
            listOf("fast", "tie1", "tie2", "slow", "untested1", "untested2"),
            sortNodesForSelection(nodes).map { it.id },
        )
    }

    @Test
    fun sortNodesForSelection_putsDisabledLastKeepingTheirOrder() {
        val nodes = listOf(
            node(disabled = true).copy(id = "disabledSlow", lastLatencyMs = 10),
            node().copy(id = "slow", lastLatencyMs = 90),
            node(disabled = true).copy(id = "disabledUntested", lastLatencyMs = 0),
            node().copy(id = "fast", lastLatencyMs = 15),
        )
        assertEquals(
            listOf("fast", "slow", "disabledSlow", "disabledUntested"),
            sortNodesForSelection(nodes).map { it.id },
        )
    }

    @Test
    fun validateNodeDraft_rejectsBlankName() {
        assertEquals("给节点起个名字", validateNodeDraft("  ", "https://tts.example.com"))
    }

    @Test
    fun validateNodeDraft_rejectsMissingSchemeOrSpaces() {
        assertEquals("请输入有效的 http(s) 地址", validateNodeDraft("东京", "tts.example.com"))
        assertEquals("请输入有效的 http(s) 地址", validateNodeDraft("东京", "ftp://tts.example.com"))
        assertEquals("请输入有效的 http(s) 地址", validateNodeDraft("东京", "https://tts example.com"))
    }

    @Test
    fun validateNodeDraft_acceptsHttpAndHttps() {
        assertEquals(null, validateNodeDraft("东京", "https://tts.example.com/v1"))
        assertEquals(null, validateNodeDraft("本地", "http://10.0.2.2:8766"))
    }
}
