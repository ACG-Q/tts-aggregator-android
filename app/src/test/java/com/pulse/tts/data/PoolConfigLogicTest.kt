package com.pulse.tts.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PoolConfigLogicTest {

    @Test
    fun `在途节点引用计数在全部释放后才移除`() {
        val inFlight = InFlightNodes()
        inFlight.acquire("a")
        inFlight.acquire("a")
        assertEquals(setOf("a"), inFlight.snapshot())

        inFlight.release("a")
        assertTrue("a" in inFlight.snapshot())

        inFlight.release("a")
        assertFalse("a" in inFlight.snapshot())
        assertTrue(inFlight.snapshot().isEmpty())
    }

    @Test
    fun `在途节点多节点互不影响`() {
        val inFlight = InFlightNodes()
        inFlight.acquire("a")
        inFlight.acquire("b")
        inFlight.release("a")
        assertEquals(setOf("b"), inFlight.snapshot())
    }

    @Test
    fun `释放在途节点不存在的 ID 不抛异常`() {
        val inFlight = InFlightNodes()
        inFlight.release("missing")
        assertTrue(inFlight.snapshot().isEmpty())
    }

    @Test
    fun `轮询成功后记录成功节点`() {
        val cfg = PoolConfig(mode = CallMode.GROUP, groupIds = listOf("a", "b"), groupLastId = "a")
        assertEquals("b", cfg.recordGroupSuccess("b").groupLastId)
    }

    @Test
    fun `非轮询模式成功后不修改配置`() {
        val auto = PoolConfig(mode = CallMode.AUTO, groupIds = listOf("a", "b"), groupLastId = "a")
        assertEquals(auto, auto.recordGroupSuccess("b"))
        val manual = PoolConfig(mode = CallMode.MANUAL, groupIds = listOf("a", "b"), groupLastId = "a")
        assertEquals(manual, manual.recordGroupSuccess("b"))
    }

    @Test
    fun `成功节点不在轮询池内不修改配置`() {
        val cfg = PoolConfig(mode = CallMode.GROUP, groupIds = listOf("a"), groupLastId = "a")
        assertEquals(cfg, cfg.recordGroupSuccess("out"))
        assertNull(
            PoolConfig(mode = CallMode.GROUP, groupIds = emptyList()).recordGroupSuccess("a").groupLastId,
        )
    }

    @Test
    fun `删除节点后移出轮询池并保留其他成员顺序`() {
        val cfg = PoolConfig(mode = CallMode.GROUP, groupIds = listOf("a", "b", "c", "d"))
        val result = cfg.withoutNodes(listOf("b", "d"))
        assertEquals(listOf("a", "c"), result.groupIds)
    }

    @Test
    fun `删除当前手选节点后清空手选并清零失败计数`() {
        val cfg = PoolConfig(
            mode = CallMode.MANUAL,
            groupIds = listOf("a", "b"),
            manualId = "a",
            manualFailCount = 2,
            groupLastId = "a",
        )
        val result = cfg.withoutNodes(listOf("a"))
        assertNull(result.manualId)
        assertEquals(0, result.manualFailCount)
        assertEquals(listOf("b"), result.groupIds)
        assertNull(result.groupLastId)
    }

    @Test
    fun `删除非手选节点不影响手选配置`() {
        val cfg = PoolConfig(
            mode = CallMode.MANUAL,
            groupIds = listOf("a", "b"),
            manualId = "a",
            manualFailCount = 2,
            groupLastId = "b",
        )
        val result = cfg.withoutNodes(listOf("b"))
        assertEquals("a", result.manualId)
        assertEquals(2, result.manualFailCount)
        assertNull(result.groupLastId)
    }

    @Test
    fun `删除节点仅清理指向被删节点的轮询游标`() {
        val cfg = PoolConfig(mode = CallMode.GROUP, groupIds = listOf("a", "b", "c"), groupLastId = "a")
        assertEquals("a", cfg.withoutNodes(listOf("c")).groupLastId)
        assertNull(cfg.withoutNodes(listOf("a")).groupLastId)
    }

    @Test
    fun `手选为空时删除其他节点清零残留失败计数`() {
        val cfg = PoolConfig(
            mode = CallMode.AUTO,
            groupIds = listOf("a", "b"),
            manualId = null,
            manualFailCount = 2,
            groupLastId = "b",
        )
        val result = cfg.withoutNodes(listOf("a"))
        assertNull(result.manualId)
        assertEquals(0, result.manualFailCount)
        assertEquals(listOf("b"), result.groupIds)
        assertEquals("b", result.groupLastId)
    }

    @Test
    fun `空删除集合返回配置不变`() {
        val cfg = PoolConfig(
            mode = CallMode.GROUP,
            groupIds = listOf("a", "b"),
            manualId = "a",
            manualFailCount = 1,
            groupLastId = "b",
        )
        assertEquals(cfg, cfg.withoutNodes(emptyList()))
    }
}
