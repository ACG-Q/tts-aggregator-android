package com.pulse.tts.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class TcpPingTest {

    @Test
    fun `握手成功返回毫秒耗时并传入 host port timeout`() = runBlocking {
        var seen: Triple<String, Int, Int>? = null
        val ms = tcpHandshakeMs("example.com", 443, timeoutMs = 1234, connect = TcpConnector { h, p, t ->
            seen = Triple(h, p, t)
            Thread.sleep(25)
        })
        assertEquals(Triple("example.com", 443, 1234), seen)
        assertTrue(ms != null && ms >= 20)
    }

    @Test
    fun `握手失败返回 null`() = runBlocking {
        val ms = tcpHandshakeMs(
            "example.com",
            443,
            connect = TcpConnector { _, _, _ -> throw IOException("refused") },
        )
        assertNull(ms)
    }

    @Test
    fun `默认超时为 4 秒`() {
        assertEquals(4_000, TCP_PROBE_TIMEOUT_MS)
    }
}
