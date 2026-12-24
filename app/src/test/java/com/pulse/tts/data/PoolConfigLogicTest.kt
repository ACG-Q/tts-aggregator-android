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
}
