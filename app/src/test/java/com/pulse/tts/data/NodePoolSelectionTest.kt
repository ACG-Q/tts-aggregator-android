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
        lastLatencyMs: Long = 0,
        builtin: Boolean = false,
    ) = TtsNode(
        id = id,
        baseUrl = "http://$id",
        health = health,
        disabled = disabled,
        cooldownUntil = cooldownUntil,
        lastChecked = lastChecked,
        lastLatencyMs = lastLatencyMs,
        builtin = builtin,
    )

    @Test
    fun `自动队列顺序按延迟升序 未测排后 同延迟按加入先后`() {
        val nodes = listOf(
            node("slow", lastLatencyMs = 90),
            node("fast", lastLatencyMs = 20),
            node("untestedB"),
            node("tieA", lastLatencyMs = 50),
            node("tieB", lastLatencyMs = 50),
            node("untestedA"),
        )
        val queue = listOf("tieA", "untestedB", "slow", "fast", "tieB", "untestedA", "gone")
        assertEquals(
            listOf("fast", "tieA", "tieB", "slow", "untestedB", "untestedA"),
            orderedAutoQueueIds(nodes, queue),
        )
    }

    @Test
    fun `自动队列只取存在且非内置的成员`() {
        val nodes = listOf(node("a"), node("builtin", builtin = true))
        assertEquals(listOf("a"), orderedAutoQueueIds(nodes, listOf("builtin", "gone", "a")))
        assertEquals(emptyList<String>(), orderedAutoQueueIds(nodes, emptyList()))
    }

    @Test
    fun `自动候选按队列延迟顺序 排除停用冷却 内置兜底最后`() {
        val nodes = listOf(
            node("disabled", disabled = true, lastLatencyMs = 10),
            node("cooling", cooldownUntil = now + 1000, lastLatencyMs = 20),
            node("slow", lastLatencyMs = 80),
            node("fast", lastLatencyMs = 30),
            node("untested"),
            node("builtin", builtin = true, lastLatencyMs = 1),
        )
        val queue = listOf("slow", "disabled", "cooling", "untested", "fast", "builtin")
        assertEquals(
            listOf("fast", "slow", "untested", "builtin"),
            selectAutoCandidates(nodes, queue, now).map { it.id },
        )
    }

    @Test
    fun `自动候选不因测延迟失败踢出队列`() {
        val failed = node("failed", health = TtsNode.Health.FAIL, lastLatencyMs = 0)
        val ok = node("ok", lastLatencyMs = 40)
        assertEquals(
            listOf("ok", "failed"),
            selectAutoCandidates(listOf(failed, ok), listOf("failed", "ok"), now).map { it.id },
        )
    }

    @Test
    fun `自动候选内置停用时不兜底 无队列成员时只留内置`() {
        val nodes = listOf(node("a", disabled = true), node("builtinOff", builtin = true, disabled = true))
        assertEquals(emptyList<String>(), selectAutoCandidates(nodes, listOf("a"), now).map { it.id })
        val nodes2 = listOf(node("builtin", builtin = true))
        assertEquals(listOf("builtin"), selectAutoCandidates(nodes2, emptyList(), now).map { it.id })
    }

    @Test
    fun `升级灌入只取未停用普通节点并保持列表顺序`() {
        val nodes = listOf(
            node("ok"),
            node("cooling", cooldownUntil = now + 1000),
            node("failed", health = TtsNode.Health.FAIL),
            node("disabled", disabled = true),
            node("builtin", builtin = true),
        )
        assertEquals(listOf("ok", "cooling", "failed"), seedAutoQueue(nodes))
    }

    @Test
    fun `自动空池提示区分空队列 已不存在 停用冷却 内置停用`() {
        val nodes = listOf(
            node("d", disabled = true),
            node("c", cooldownUntil = now + 1000),
            node("builtin", builtin = true),
        )
        assertEquals(
            "自动队列为空，请在「节点」页多选加入节点",
            autoUnavailableMessage(nodes, emptyList(), now),
        )
        assertEquals(
            "自动队列中的节点已不存在，请重新选择",
            autoUnavailableMessage(nodes, listOf("gone"), now),
        )
        assertEquals(
            "自动队列内节点均不可用（停用 1 个 · 冷却 1 个），请在「节点」页调整",
            autoUnavailableMessage(nodes, listOf("d", "c"), now),
        )
        val builtinOff = nodes.map { if (it.builtin) it.copy(disabled = true) else it }
        assertEquals(
            "自动队列为空，请在「节点」页多选加入节点；内置兜底已停用，请在「节点」页启用",
            autoUnavailableMessage(builtinOff, emptyList(), now),
        )
        val queueWithBuiltin = listOf("d", "c", "builtin")
        assertEquals(
            "自动队列内节点均不可用（停用 1 个 · 冷却 1 个），请在「节点」页调整",
            autoUnavailableMessage(nodes, queueWithBuiltin, now),
        )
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
