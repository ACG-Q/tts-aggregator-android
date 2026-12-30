package com.pulse.tts.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket

/** TCP 握手探测超时（毫秒） */
internal const val TCP_PROBE_TIMEOUT_MS = 4_000

/** 建连函数抽象：测试注入假实现，生产使用真实 Socket。 */
internal fun interface TcpConnector {
    fun connect(host: String, port: Int, timeoutMs: Int)
}

private val socketConnect = TcpConnector { host, port, timeoutMs ->
    Socket().use { it.connect(InetSocketAddress(host, port), timeoutMs) }
}

/**
 * 测量到 host:port 的 TCP 握手耗时；连接失败或超时返回 null。
 * 阻塞建连放在 IO 线程，最长等待 [timeoutMs]；协程取消在返回时抛出。
 */
internal suspend fun tcpHandshakeMs(
    host: String,
    port: Int,
    timeoutMs: Int = TCP_PROBE_TIMEOUT_MS,
    connect: TcpConnector = socketConnect,
): Long? = withContext(Dispatchers.IO) {
    try {
        val started = System.nanoTime()
        connect.connect(host, port, timeoutMs)
        ((System.nanoTime() - started) / 1_000_000L).coerceAtLeast(0L)
    } catch (e: IOException) {
        null
    }
}
