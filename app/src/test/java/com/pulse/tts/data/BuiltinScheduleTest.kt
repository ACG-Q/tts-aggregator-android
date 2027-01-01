package com.pulse.tts.data

import org.junit.Assert.assertEquals
import org.junit.Test

class BuiltinScheduleTest {

    private val now = 1_000_000L

    private fun node(
        id: String,
        health: TtsNode.Health = TtsNode.Health.OK,
        disabled: Boolean = false,
        cooldownUntil: Long = 0,
        lastChecked: Long = 0,
        builtin: Boolean = false,
    ) = TtsNode(
        id = id,
        baseUrl = if (builtin) BUILTIN_NODE_URL else "https://$id.example.com",
        health = health,
        disabled = disabled,
        cooldownUntil = cooldownUntil,
        lastChecked = lastChecked,
        builtin = builtin,
    )

    private fun builtin(
        health: TtsNode.Health = TtsNode.Health.UNKNOWN,
        disabled: Boolean = false,
        cooldownUntil: Long = 0,
        lastChecked: Long = 0,
    ) = node(
        id = BUILTIN_NODE_ID,
        health = health,
        disabled = disabled,
        cooldownUntil = cooldownUntil,
        lastChecked = lastChecked,
        builtin = true,
    )

    @Test
    fun `自动候选普通可用节点在前内置节点固定最后`() {
        val list = listOf(
            builtin(),
            node("ok", lastChecked = 10),
            node("untested", health = TtsNode.Health.UNKNOWN, lastChecked = 99),
        )

        val ids = selectAutoCandidates(list, listOf("ok", "untested"), now).map { it.id }

        assertEquals(listOf("ok", "untested", BUILTIN_NODE_ID), ids)
    }

    @Test
    fun `自动候选内置节点仅在普通节点不可用时兜底`() {
        val list = listOf(
            builtin(),
            node("cool", cooldownUntil = now + 1000),
            node("off", disabled = true),
        )

        assertEquals(
            listOf(BUILTIN_NODE_ID),
            selectAutoCandidates(list, listOf("cool", "off"), now).map { it.id },
        )
    }

    @Test
    fun `自动候选内置节点停用时不参与且其健康度不影响入选`() {
        assertEquals(
            emptyList<String>(),
            selectAutoCandidates(listOf(builtin(disabled = true)), emptyList(), now).map { it.id },
        )
        val list = listOf(
            builtin(health = TtsNode.Health.FAIL, cooldownUntil = now + 9999, lastChecked = 5),
        )
        assertEquals(
            listOf(BUILTIN_NODE_ID),
            selectAutoCandidates(list, emptyList(), now).map { it.id },
        )
    }

    @Test
    fun `自动无候选时内置停用给出启用提示`() {
        val msg = autoUnavailableMessage(listOf(builtin(disabled = true)), emptyList(), now)
        assertEquals(
            "自动队列为空，请在「节点」页多选加入节点；内置兜底已停用，请在「节点」页启用",
            msg,
        )
    }

    @Test
    fun `自动无候选提示保留冷却计数且不含内置节点`() {
        val list = listOf(builtin(), node("cool", cooldownUntil = now + 1000))
        val queue = listOf("cool")
        assertEquals(
            "自动队列内节点均不可用（停用 0 个 · 冷却 1 个），请在「节点」页调整",
            autoUnavailableMessage(list, queue, now),
        )
        val noBuiltin = listOf(node("cool", cooldownUntil = now + 1000))
        assertEquals(
            "自动队列内节点均不可用（停用 0 个 · 冷却 1 个），请在「节点」页调整",
            autoUnavailableMessage(noBuiltin, queue, now),
        )
    }

    @Test
    fun `轮询候选内置停用排除且健康异常仍保留`() {
        val list = listOf(builtin(health = TtsNode.Health.FAIL), node("a"))
        assertEquals(
            listOf(BUILTIN_NODE_ID, "a"),
            selectGroupCandidates(list, listOf(BUILTIN_NODE_ID, "a"), now).map { it.id },
        )
        val disabledBuiltin = listOf(builtin(disabled = true), node("a"))
        assertEquals(
            listOf("a"),
            selectGroupCandidates(disabledBuiltin, listOf(BUILTIN_NODE_ID, "a"), now).map { it.id },
        )
    }

    @Test
    fun `轮询顺序旋转包含内置节点并按列表位置轮换`() {
        val list = listOf(node("a"), builtin())
        val ids = listOf("a", BUILTIN_NODE_ID)
        assertEquals(ids, selectGroupOrder(list, ids, null, now).map { it.id })
        assertEquals(
            listOf(BUILTIN_NODE_ID, "a"),
            selectGroupOrder(list, ids, "a", now).map { it.id },
        )
        assertEquals(
            listOf("a", BUILTIN_NODE_ID),
            selectGroupOrder(list, ids, BUILTIN_NODE_ID, now).map { it.id },
        )
    }

    @Test
    fun `轮询不可用提示的停用计数包含停用的内置节点`() {
        val list = listOf(builtin(disabled = true))
        assertEquals(
            "轮询池内节点均不可用（停用 1 个 · 冷却 0 个），请在「节点」页调整",
            groupUnavailableMessage(list, listOf(BUILTIN_NODE_ID), now),
        )
    }
}
