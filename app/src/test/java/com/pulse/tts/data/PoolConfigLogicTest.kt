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

    @Test
    fun `手选失败仅对当前手选节点累计计数`() {
        var cfg = PoolConfig(mode = CallMode.MANUAL, manualId = "a", manualFailCount = 0)
        cfg = cfg.recordManualFailure("a")
        assertEquals(1, cfg.manualFailCount)
        cfg = cfg.recordManualFailure("a")
        assertEquals(2, cfg.manualFailCount)
        cfg = cfg.recordManualFailure("a")
        assertEquals(3, cfg.manualFailCount)
    }

    @Test
    fun `手选失败非当前手选节点或未手选时配置不变`() {
        val cfg = PoolConfig(mode = CallMode.MANUAL, manualId = "a", manualFailCount = 1)
        assertEquals(cfg, cfg.recordManualFailure("b"))
        val noManual = PoolConfig(mode = CallMode.MANUAL, manualId = null, manualFailCount = 1)
        assertEquals(noManual, noManual.recordManualFailure("a"))
        val empty = PoolConfig(mode = CallMode.MANUAL, manualId = null, manualFailCount = 0)
        assertEquals(empty, empty.recordManualFailure("a"))
    }

    @Test
    fun `手选成功仅对当前手选节点清零失败计数`() {
        val cfg = PoolConfig(mode = CallMode.MANUAL, manualId = "a", manualFailCount = 2)
        val cleared = cfg.recordManualSuccess("a")
        assertEquals(0, cleared.manualFailCount)
        assertEquals("a", cleared.manualId)
    }

    @Test
    fun `手选成功其他节点、计数为零或未手选时配置不变`() {
        val cfg = PoolConfig(mode = CallMode.MANUAL, manualId = "a", manualFailCount = 2)
        assertEquals(cfg, cfg.recordManualSuccess("b"))
        val zero = PoolConfig(mode = CallMode.MANUAL, manualId = "a", manualFailCount = 0)
        assertEquals(zero, zero.recordManualSuccess("a"))
        val noManual = PoolConfig(mode = CallMode.MANUAL, manualId = null, manualFailCount = 2)
        assertEquals(noManual, noManual.recordManualSuccess("a"))
    }

    @Test
    fun `探测成功包含当前手选节点时清零失败计数`() {
        val cfg = PoolConfig(mode = CallMode.MANUAL, manualId = "a", manualFailCount = 3)
        val recovered = cfg.clearManualFailOnProbeSuccess(listOf("a", "b"))
        assertEquals(0, recovered.manualFailCount)
        assertEquals("a", recovered.manualId)
    }

    @Test
    fun `探测成功不包含手选节点或计数为零等情况下配置不变`() {
        val cfg = PoolConfig(mode = CallMode.MANUAL, manualId = "a", manualFailCount = 2)
        assertEquals(cfg, cfg.clearManualFailOnProbeSuccess(listOf("b")))
        assertEquals(cfg, cfg.clearManualFailOnProbeSuccess(emptyList()))
        val zero = PoolConfig(mode = CallMode.MANUAL, manualId = "a", manualFailCount = 0)
        assertEquals(zero, zero.clearManualFailOnProbeSuccess(listOf("a")))
        val noManual = PoolConfig(mode = CallMode.MANUAL, manualId = null, manualFailCount = 2)
        assertEquals(noManual, noManual.clearManualFailOnProbeSuccess(listOf("a", "b")))
    }

    @Test
    fun `探测成功非手选节点不影响手选失败计数`() {
        val cfg = PoolConfig(mode = CallMode.MANUAL, manualId = "a", manualFailCount = 2)
        val result = cfg.clearManualFailOnProbeSuccess(listOf("b", "c"))
        assertEquals(cfg, result)
        assertEquals(2, result.manualFailCount)
    }

    @Test
    fun `自动队列旧配置默认为空表示未迁移`() {
        assertNull(PoolConfig().autoQueue)
        assertEquals(listOf("a"), PoolConfig(autoQueue = listOf("a")).autoQueue)
    }

    @Test
    fun `删除节点同时从自动队列移除并保留顺序`() {
        val cfg = PoolConfig(mode = CallMode.AUTO, autoQueue = listOf("a", "b", "c"))
        assertEquals(listOf("a", "c"), cfg.withoutNodes(listOf("b")).autoQueue)
        assertEquals(emptyList<String>(), cfg.withoutNodes(listOf("a", "b", "c")).autoQueue)
        assertEquals(listOf("a", "b", "c"), cfg.withoutNodes(emptyList()).autoQueue)
        val unmigrated = PoolConfig(mode = CallMode.AUTO, autoQueue = null)
        assertNull(unmigrated.withoutNodes(listOf("a")).autoQueue)
    }

    @Test
    fun `未迁移时按节点列表一次性灌入自动队列`() {
        val unmigrated = PoolConfig(mode = CallMode.AUTO)
        assertEquals(listOf("x", "y"), unmigrated.seedAutoQueueIfNeeded(listOf("x", "y")).autoQueue)
        val migrated = PoolConfig(mode = CallMode.AUTO, autoQueue = emptyList())
        assertEquals(emptyList<String>(), migrated.seedAutoQueueIfNeeded(listOf("x")).autoQueue)
        val existing = PoolConfig(mode = CallMode.AUTO, autoQueue = listOf("z"))
        assertEquals(listOf("z"), existing.seedAutoQueueIfNeeded(listOf("x")).autoQueue)
    }

    @Test
    fun `新增节点追加到自动队列末尾并去重 未迁移时不抢先写入`() {
        val cfg = PoolConfig(autoQueue = listOf("a", "b"))
        assertEquals(listOf("a", "b", "c", "d"), cfg.appendAutoQueue(listOf("c", "a", "d")).autoQueue)
        assertEquals(cfg, cfg.appendAutoQueue(emptyList()))
        assertEquals(cfg, cfg.appendAutoQueue(listOf("a")))
        assertNull(PoolConfig(autoQueue = null).appendAutoQueue(listOf("c")).autoQueue)
        assertEquals(listOf("c"), PoolConfig(autoQueue = emptyList()).appendAutoQueue(listOf("c")).autoQueue)
    }

    @Test
    fun `切换自动队列成员 内置节点忽略 未迁移视为空队列`() {
        val cfg = PoolConfig(autoQueue = listOf("a", "b"))
        assertEquals(listOf("a", "b", "c"), cfg.toggleAutoQueue("c").autoQueue)
        assertEquals(listOf("b"), cfg.toggleAutoQueue("a").autoQueue)
        assertEquals(cfg, cfg.toggleAutoQueue("c", isBuiltin = true))
        assertEquals(listOf("a"), PoolConfig(autoQueue = null).toggleAutoQueue("a").autoQueue)
    }
}
