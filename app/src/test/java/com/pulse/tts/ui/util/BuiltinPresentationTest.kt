package com.pulse.tts.ui.util

import com.pulse.tts.data.CallMode
import com.pulse.tts.data.TtsNode
import com.pulse.tts.data.builtinNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BuiltinPresentationTest {

    private val now = 1_700_000_000_000L

    private fun builtin(
        health: TtsNode.Health = TtsNode.Health.UNKNOWN,
        disabled: Boolean = false,
        lastChecked: Long = 0,
        failCount: Int = 0,
    ) = builtinNode().copy(
        health = health,
        disabled = disabled,
        lastChecked = lastChecked,
        failCount = failCount,
    )

    @Test
    fun `自动模式内置节点未选中时角色为兜底`() {
        val b = builtin()
        assertEquals(
            "兜底",
            roleLabel(
                CallMode.AUTO,
                isCurrent = false,
                inGroup = false,
                isBuiltin = true,
                isDisabled = false,
            ),
        )
        val badges = nodeBadges(
            CallMode.AUTO,
            b,
            primaryId = "other",
            manualId = null,
            groupIds = emptyList(),
            now = now,
        )
        assertEquals("兜底", badges.role)
    }

    @Test
    fun `自动模式内置节点成为首选时不再显示兜底`() {
        val b = builtin()
        val badges = nodeBadges(
            CallMode.AUTO,
            b,
            primaryId = b.id,
            manualId = null,
            groupIds = emptyList(),
            now = now,
        )
        assertEquals("首选", badges.role)
        assertEquals("未测试", badges.status)
        assertEquals(BadgeTone.MUTED, badges.statusTone)
    }

    @Test
    fun `自动模式停用的内置节点没有角色`() {
        val b = builtin(disabled = true)
        assertEquals(
            null,
            roleLabel(
                CallMode.AUTO,
                isCurrent = false,
                inGroup = false,
                isBuiltin = true,
                isDisabled = true,
            ),
        )
        val badges = nodeBadges(
            CallMode.AUTO,
            b,
            primaryId = "other",
            manualId = null,
            groupIds = emptyList(),
            now = now,
        )
        assertNull(badges.role)
        assertEquals("停用", badges.status)
    }

    @Test
    fun `轮询与手选模式下内置节点角色规则与普通节点一致`() {
        assertEquals(
            "本轮",
            roleLabel(
                CallMode.GROUP,
                isCurrent = true,
                inGroup = true,
                isBuiltin = true,
                isDisabled = false,
            ),
        )
        assertEquals(
            "轮询中",
            roleLabel(
                CallMode.GROUP,
                isCurrent = false,
                inGroup = true,
                isBuiltin = true,
                isDisabled = false,
            ),
        )
        assertNull(
            roleLabel(
                CallMode.GROUP,
                isCurrent = false,
                inGroup = false,
                isBuiltin = true,
                isDisabled = false,
            ),
        )
        assertEquals(
            "当前手选",
            roleLabel(
                CallMode.MANUAL,
                isCurrent = true,
                inGroup = false,
                isBuiltin = true,
                isDisabled = true,
            ),
        )
    }

    @Test
    fun `内置节点次要文案不显示失败次数`() {
        val b = builtin(health = TtsNode.Health.FAIL, lastChecked = now - 60_000, failCount = 3)
        assertEquals("上次测试 1 分钟前", b.secondaryLabel(now))
        assertEquals("连接异常", b.statusLabel(now))
        assertEquals("异常", b.statusBadge(now))
    }

    @Test
    fun `短地址显示把内置占位地址映射为内置兜底`() {
        assertEquals("内置兜底", shortUrl("builtin://azure-tts"))
        assertEquals("tts.example.com", shortUrl("https://tts.example.com"))
    }
}
