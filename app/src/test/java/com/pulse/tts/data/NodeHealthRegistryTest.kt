package com.pulse.tts.data

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

@OptIn(ExperimentalCoroutinesApi::class)
class NodeHealthRegistryTest {

    private fun node(
        id: String = "n",
        failCount: Int = 0,
        cooldownUntil: Long = 0,
    ) = TtsNode(
        id = id,
        baseUrl = "http://$id",
        failCount = failCount,
        cooldownUntil = cooldownUntil,
    )

    private fun registry(
        store: MutableMap<String, TtsNode>,
        clock: () -> Long = { 1000L },
    ) = NodeHealthRegistry(
        update = { id, transform ->
            synchronized(store) {
                val cur = store[id] ?: return@synchronized null
                val next = transform(cur)
                if (next != cur) store[id] = next
                next
            }
        },
        clock = clock,
    )

    @Test
    fun `连续失败三次触发十分钟冷却`() = runTest {
        val store = mutableMapOf("n" to node())
        val reg = registry(store)
        val snapshot = store.getValue("n")

        val first = reg.onFailure(snapshot, CallMode.AUTO)
        val second = reg.onFailure(snapshot, CallMode.AUTO)
        val third = reg.onFailure(snapshot, CallMode.AUTO)

        assertFalse(first.triggeredCooldown)
        assertFalse(second.triggeredCooldown)
        assertTrue(third.triggeredCooldown)
        assertEquals(3, third.failCount)
        assertEquals(1000L + 10 * 60 * 1000L, third.cooldownUntil)
        assertEquals(3, store.getValue("n").failCount)
        assertEquals(third.cooldownUntil, store.getValue("n").cooldownUntil)
    }

    @Test
    fun `自定义阈值与冷却时长生效`() = runTest {
        val store = mutableMapOf("n" to node())
        val reg = NodeHealthRegistry(
            update = { id, transform ->
                synchronized(store) {
                    val cur = store[id] ?: return@synchronized null
                    val next = transform(cur)
                    if (next != cur) store[id] = next
                    next
                }
            },
            clock = { 1000L },
            failThreshold = { 2 },
            cooldownMs = { 60_000L },
        )
        val snapshot = store.getValue("n")

        val first = reg.onFailure(snapshot, CallMode.AUTO)
        val second = reg.onFailure(snapshot, CallMode.AUTO)

        assertFalse(first.triggeredCooldown)
        assertTrue(second.triggeredCooldown)
        assertEquals(61_000L, second.cooldownUntil)
    }

    @Test
    fun `手选模式累计失败但不触发冷却`() = runTest {
        val store = mutableMapOf("n" to node())
        val reg = registry(store)
        val snapshot = store.getValue("n")

        repeat(3) { reg.onFailure(snapshot, CallMode.MANUAL) }

        assertEquals(3, store.getValue("n").failCount)
        assertEquals(0L, store.getValue("n").cooldownUntil)
    }

    @Test
    fun `成功后清零失败计数与冷却`() = runTest {
        val store = mutableMapOf("n" to node(failCount = 2, cooldownUntil = 500))
        val reg = registry(store)

        reg.onSuccess(store.getValue("n"))

        assertEquals(0, store.getValue("n").failCount)
        assertEquals(0L, store.getValue("n").cooldownUntil)
    }

    @Test
    fun `并发失败不丢计数`() {
        val store = ConcurrentHashMap<String, TtsNode>()
        store["n"] = node()
        val reg = registry(store)
        val snapshot = store.getValue("n")
        val threads = 8
        val perThread = 50
        val pool = Executors.newFixedThreadPool(threads)
        val start = CountDownLatch(1)
        val done = CountDownLatch(threads)
        val firstError = AtomicReference<Throwable?>(null)
        try {
            repeat(threads) {
                pool.execute {
                    try {
                        start.await()
                        repeat(perThread) { reg.onFailure(snapshot, CallMode.AUTO) }
                    } catch (t: Throwable) {
                        firstError.compareAndSet(null, t)
                    } finally {
                        done.countDown()
                    }
                }
            }
            start.countDown()
            assertTrue("并发执行超时", done.await(10, TimeUnit.SECONDS))
            assertNull(firstError.get())
        } finally {
            pool.shutdownNow()
            pool.awaitTermination(5, TimeUnit.SECONDS)
        }

        assertEquals(threads * perThread, store.getValue("n").failCount)
    }

    @Test
    fun `cooldownUntil 等于当前时间视为到期`() = runTest {
        val store = mutableMapOf("n" to node(failCount = 3, cooldownUntil = 1000))
        val reg = registry(store)
        val snapshot = store.getValue("n")

        val state = reg.onFailure(snapshot, CallMode.AUTO)

        assertEquals(1, state.failCount)
        assertEquals(0L, state.cooldownUntil)
        assertFalse(state.triggeredCooldown)
        assertEquals(1, store.getValue("n").failCount)
        assertEquals(0L, store.getValue("n").cooldownUntil)
    }

    @Test
    fun `手选模式冷却到期后从 1 重新计数且不触发冷却`() = runTest {
        val store = mutableMapOf("n" to node(failCount = 3, cooldownUntil = 500))
        val reg = registry(store)
        val snapshot = store.getValue("n")

        val state = reg.onFailure(snapshot, CallMode.MANUAL)

        assertEquals(1, state.failCount)
        assertEquals(0L, state.cooldownUntil)
        assertFalse(state.triggeredCooldown)
        assertEquals(1, store.getValue("n").failCount)
        assertEquals(0L, store.getValue("n").cooldownUntil)
    }

    @Test
    fun `冷却到期后失败从 1 重新计数`() = runTest {
        val store = mutableMapOf("n" to node(failCount = 3, cooldownUntil = 500))
        val reg = registry(store)
        val snapshot = store.getValue("n")

        val first = reg.onFailure(snapshot, CallMode.AUTO)
        assertEquals(1, first.failCount)
        assertEquals(0L, first.cooldownUntil)
        assertFalse(first.triggeredCooldown)
        assertEquals(1, store.getValue("n").failCount)
        assertEquals(0L, store.getValue("n").cooldownUntil)

        val second = reg.onFailure(snapshot, CallMode.AUTO)
        assertFalse(second.triggeredCooldown)
        assertEquals(2, second.failCount)

        val third = reg.onFailure(snapshot, CallMode.AUTO)
        assertTrue(third.triggeredCooldown)
        assertEquals(3, third.failCount)
        assertEquals(1000L + 10 * 60 * 1000L, third.cooldownUntil)
        assertEquals(3, store.getValue("n").failCount)
        assertEquals(third.cooldownUntil, store.getValue("n").cooldownUntil)
    }

    @Test
    fun `冷却未到期时失败不清零计数`() = runTest {
        val store = mutableMapOf("n" to node(failCount = 2, cooldownUntil = 2000))
        val reg = registry(store)
        val snapshot = store.getValue("n")

        val third = reg.onFailure(snapshot, CallMode.AUTO)
        assertTrue(third.triggeredCooldown)
        assertEquals(3, third.failCount)
        assertEquals(1000L + 10 * 60 * 1000L, third.cooldownUntil)
    }

    @Test
    fun `节点不存在时返回未触发状态且不崩溃`() = runTest {
        val store = mutableMapOf<String, TtsNode>()
        val reg = registry(store)
        val snapshot = node()

        val state = reg.onFailure(snapshot, CallMode.AUTO)
        assertEquals(AttemptState(0, 0, false), state)

        reg.onSuccess(snapshot)
        assertTrue(store.isEmpty())
    }
}
