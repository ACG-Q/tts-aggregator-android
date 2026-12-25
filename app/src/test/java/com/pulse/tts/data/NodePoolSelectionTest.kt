package com.pulse.tts.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NodePoolSelectionTest {

    private val now = 1_000_000L

    private fun node(
        id: String,
        health: TtsNode.Health = TtsNode.Health.OK,
        disabled: Boolean = false,
        cooldownUntil: Long = 0,
        lastChecked: Long = 0,
    ) = TtsNode(
        id = id,
        baseUrl = "http://$id",
        health = health,
        disabled = disabled,
        cooldownUntil = cooldownUntil,
        lastChecked = lastChecked,
    )

    @Test
    fun `自动候选排除停用节点`() {
        val list = listOf(node("a"), node("b", disabled = true))
        assertEquals(listOf("a"), selectAutoCandidates(list, now).map { it.id })
    }

    @Test
    fun `自动候选排除异常与冷却节点`() {
        val list = listOf(
            node("ok"),
            node("fail", health = TtsNode.Health.FAIL),
            node("cooling", cooldownUntil = now + 1000),
        )
        assertEquals(listOf("ok"), selectAutoCandidates(list, now).map { it.id })
    }

    @Test
    fun `自动候选健康优先 同健康度最近测试在前`() {
        val list = listOf(
            node("unknown", health = TtsNode.Health.UNKNOWN, lastChecked = 999),
            node("okOld", lastChecked = 100),
            node("okNew", lastChecked = 500),
        )
        assertEquals(listOf("okNew", "okOld", "unknown"), selectAutoCandidates(list, now).map { it.id })
    }

    @Test
    fun `组轮询排除停用节点`() {
        val list = listOf(node("a"), node("b", disabled = true), node("c"))
        assertEquals(listOf("a"), selectGroupCandidates(list, setOf("a", "b"), now).map { it.id })
    }

    @Test
    fun `组轮询保持原顺序并排除冷却节点`() {
        val list = listOf(
            node("c"),
            node("a", cooldownUntil = now + 1000),
            node("b"),
        )
        val result = selectGroupCandidates(list, setOf("a", "b", "c"), now)
        assertEquals(listOf("c", "b"), result.map { it.id })
    }

    @Test
    fun `组轮询忽略组外节点`() {
        val list = listOf(node("in"), node("out"))
        assertTrue(selectGroupCandidates(list, setOf("in"), now).none { it.id == "out" })
    }

    @Test
    fun `组轮询包含探测异常节点`() {
        val list = listOf(node("fail", health = TtsNode.Health.FAIL), node("ok"))
        assertEquals(listOf("fail", "ok"), selectGroupCandidates(list, setOf("fail", "ok"), now).map { it.id })
    }

    @Test
    fun `轮询顺序从上次成功节点之后开始并回绕`() {
        val a = node("a")
        val b = node("b")
        val c = node("c")
        val candidates = listOf(a, b, c)
        assertEquals(listOf("c", "a", "b"), rotateGroupOrder(candidates, "b").map { it.id })
        assertEquals(listOf("a", "b", "c"), rotateGroupOrder(candidates, "c").map { it.id })
        assertEquals(listOf("a", "b", "c"), rotateGroupOrder(candidates, null).map { it.id })
        assertEquals(listOf("a", "b", "c"), rotateGroupOrder(candidates, "gone").map { it.id })
        assertTrue(rotateGroupOrder(emptyList(), "b").isEmpty())
    }

    @Test
    fun `轮询顺序避让并发占用的起始节点`() {
        val list = listOf(node("a"), node("b"), node("c"))
        val ids = setOf("a", "b", "c")
        assertEquals(
            listOf("b", "c", "a"),
            selectGroupOrder(list, ids, lastId = null, now = now, inFlight = setOf("a")).map { it.id },
        )
        assertEquals(
            listOf("c", "a", "b"),
            selectGroupOrder(list, ids, lastId = "a", now = now, inFlight = setOf("b")).map { it.id },
        )
        assertEquals(
            listOf("b", "c", "a"),
            selectGroupOrder(list, ids, lastId = "c", now = now, inFlight = setOf("a")).map { it.id },
        )
        assertEquals(
            listOf("a", "b", "c"),
            selectGroupOrder(list, ids, lastId = null, now = now, inFlight = setOf("a", "b", "c")).map { it.id },
        )
    }

    @Test
    fun `轮询顺序单节点时命中自身仍保持原序`() {
        val candidates = listOf(node("a"))
        assertEquals(listOf("a"), rotateGroupOrder(candidates, "a").map { it.id })
        assertEquals(listOf("a"), rotateGroupOrder(candidates, null).map { it.id })
    }

    @Test
    fun `轮询顺序在途节点位于末位时保持原序`() {
        val list = listOf(node("a"), node("b"), node("c"))
        val ids = setOf("a", "b", "c")
        assertEquals(
            listOf("a", "b", "c"),
            selectGroupOrder(list, ids, lastId = null, now = now, inFlight = setOf("c")).map { it.id },
        )
    }

    @Test
    fun `轮询顺序忽略非候选的在途节点`() {
        val list = listOf(node("a"), node("b"), node("c"))
        val ids = setOf("a", "b", "c")
        assertEquals(
            listOf("a", "b", "c"),
            selectGroupOrder(list, ids, lastId = null, now = now, inFlight = setOf("gone")).map { it.id },
        )
    }

    @Test
    fun `自动空池提示不把停用节点算作冷却`() {
        val list = listOf(
            node("disabledCooling", disabled = true, cooldownUntil = now + 1000),
            node("cooling", cooldownUntil = now + 1000),
        )
        assertEquals(
            "所有节点均不可用（1 个冷却中），请在「节点」页重新测试",
            autoUnavailableMessage(list, now),
        )
        val onlyDisabled = listOf(node("d", disabled = true, cooldownUntil = now + 1000))
        assertTrue(autoUnavailableMessage(onlyDisabled, now).startsWith("没有可用节点"))
        assertTrue("冷却中" !in autoUnavailableMessage(onlyDisabled, now))
    }

    @Test
    fun `轮询空池提示区分空池 已删除 全部停用冷却`() {
        val nodes = listOf(
            node("d", disabled = true),
            node("c", cooldownUntil = now + 1000),
        )
        assertEquals(
            "轮询池为空，请在「节点」页选择轮询节点",
            groupUnavailableMessage(nodes, emptyList(), now),
        )
        assertEquals(
            "轮询池中的节点已不存在，请重新选择轮询节点",
            groupUnavailableMessage(nodes, listOf("gone"), now),
        )
        assertEquals(
            "轮询池内节点均不可用（停用 1 个 · 冷却 1 个），请在「节点」页调整",
            groupUnavailableMessage(nodes, listOf("d", "c"), now),
        )
    }
}
