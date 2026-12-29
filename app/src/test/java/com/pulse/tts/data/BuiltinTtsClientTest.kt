package com.pulse.tts.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.util.Base64
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger

class BuiltinTtsClientTest {

    private val fixedNow = 1_798_548_459_000L // 2026-12-29T12:47:39Z
    private val fixedUuid = "aada7be3-c784-469b-8dc1-c56bd84a3ebc"
    private val futureExp = fixedNow / 1000 + 3600

    private fun jwt(expSeconds: Long): String {
        val enc = Base64.getUrlEncoder().withoutPadding()
        val header = enc.encodeToString("{\"alg\":\"HS256\"}".toByteArray())
        val payload = enc.encodeToString("{\"exp\":$expSeconds}".toByteArray())
        return "$header.$payload.sig"
    }

    private fun Request.bodyText(): String {
        val buffer = Buffer()
        body?.writeTo(buffer)
        return buffer.readUtf8()
    }

    private class FakeServer : Interceptor {
        val requests: MutableList<Request> = Collections.synchronizedList(mutableListOf())
        var endpointHandler: (Request) -> Response = { error("endpoint handler not set") }
        var synthHandler: (Request) -> Response = { error("synth handler not set") }

        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            requests += request
            return if (request.url.host == "dev.microsofttranslator.com") {
                endpointHandler(request)
            } else {
                synthHandler(request)
            }
        }

        fun endpointRequests(): List<Request> = synchronized(requests) {
            requests.filter { it.url.host == "dev.microsofttranslator.com" }
        }

        fun synthRequests(): List<Request> = synchronized(requests) {
            requests.filter { it.url.host != "dev.microsofttranslator.com" }
        }
    }

    private fun response(
        request: Request,
        code: Int,
        body: String,
        contentType: String = "application/json",
    ): Response = Response.Builder()
        .request(request)
        .protocol(Protocol.HTTP_1_1)
        .code(code)
        .message("test")
        .body(body.toResponseBody(contentType.toMediaType()))
        .build()

    private fun responseBytes(request: Request, code: Int, bytes: ByteArray): Response =
        Response.Builder()
            .request(request)
            .protocol(Protocol.HTTP_1_1)
            .code(code)
            .message("test")
            .body(bytes.toResponseBody("audio/mpeg".toMediaType()))
            .build()

    private fun endpointOk(
        exp: Long = futureExp,
        region: String = "southeastasia",
        token: String? = null,
    ): (Request) -> Response = { req ->
        response(req, 200, "{\"r\":\"$region\",\"t\":\"${token ?: jwt(exp)}\"}")
    }

    private fun synthOk(bytes: ByteArray): (Request) -> Response = { req ->
        responseBytes(req, 200, bytes)
    }

    private fun client(
        server: FakeServer,
        clock: () -> Long = { fixedNow },
        uuid: () -> String = { fixedUuid },
        sleep: suspend (Long) -> Unit = {},
    ): BuiltinTtsClient {
        val endpoint = OkHttpClient.Builder().addInterceptor(server).build()
        val synth = OkHttpClient.Builder().addInterceptor(server).build()
        return BuiltinTtsClient(endpoint, synth, clock, uuid, sleep)
    }

    @Test
    fun `探测成功并发送完整签名请求头`() = runBlocking {
        val server = FakeServer()
        server.endpointHandler = endpointOk()

        val result = client(server).probe()

        assertTrue(result.isSuccess)
        val req = server.endpointRequests().single()
        assertEquals("POST", req.method)
        assertEquals("zh-Hans", req.header("Accept-Language"))
        assertEquals("4.0.530a 5fe1dc6c", req.header("X-ClientVersion"))
        assertEquals("aada7be3c784469b", req.header("X-UserId"))
        assertEquals("zh-Hans-CN", req.header("X-HomeGeographicRegion"))
        assertEquals(fixedUuid, req.header("X-ClientTraceId"))
        assertEquals(
            "MSTranslatorAndroidApp::r7HKWHgJZvgwA3MUjwH1HTg7V6hY41sp140ViySr0vE=" +
                "::tue, 29 dec 2026 12:47:39gmt::aada7be3c784469b8dc1c56bd84a3ebc",
            req.header("X-MT-Signature"),
        )
        assertEquals("okhttp/4.5.0", req.header("User-Agent"))
        assertTrue(server.synthRequests().isEmpty())
    }

    @Test
    fun `探测响应缺少字段失败`() = runBlocking {
        val server = FakeServer()
        server.endpointHandler = { req ->
            response(req, 200, "{\"r\":\"southeastasia\",\"t\":\"\"}")
        }

        val result = client(server).probe()

        assertEquals("微软语音凭据响应缺少必要字段", result.exceptionOrNull()?.message)
    }

    @Test
    fun `探测过期令牌失败且不发合成请求`() = runBlocking {
        val server = FakeServer()
        server.endpointHandler = endpointOk(exp = fixedNow / 1000 - 10)

        val result = client(server).probe()

        assertEquals("微软语音凭据无效或已过期", result.exceptionOrNull()?.message)
        assertTrue(server.synthRequests().isEmpty())
    }

    @Test
    fun `探测强制刷新不复用已有凭据`() = runBlocking {
        val server = FakeServer()
        val count = AtomicInteger()
        server.endpointHandler = { req ->
            endpointOk(exp = futureExp + count.incrementAndGet()).invoke(req)
        }
        val c = client(server)

        assertTrue(c.probe().isSuccess)
        assertTrue(c.probe().isSuccess)

        assertEquals(2, server.endpointRequests().size)
    }

    @Test
    fun `探测非 200 立即失败不重试`() = runBlocking {
        val sleeps = mutableListOf<Long>()
        val server = FakeServer()
        server.endpointHandler = { req -> response(req, 400, "{}") }

        val result = client(server, sleep = { sleeps += it }).probe()

        assertEquals("获取微软语音凭据失败：HTTP 400", result.exceptionOrNull()?.message)
        assertEquals(1, server.endpointRequests().size)
        assertTrue(sleeps.isEmpty())
    }

    @Test
    fun `凭据请求对网络异常与 5xx 重试后成功并退避`() = runBlocking {
        val sleeps = mutableListOf<Long>()
        val server = FakeServer()
        val attempts = AtomicInteger()
        server.endpointHandler = { req ->
            when (attempts.incrementAndGet()) {
                1 -> throw IOException("boom")
                2 -> response(req, 503, "{}")
                else -> endpointOk().invoke(req)
            }
        }

        val result = client(server, sleep = { sleeps += it }).probe()

        assertTrue(result.isSuccess)
        assertEquals(3, server.endpointRequests().size)
        assertEquals(listOf(200L, 400L), sleeps)
    }

    @Test
    fun `凭据请求 3 次均 429 返回最后一次错误`() = runBlocking {
        val sleeps = mutableListOf<Long>()
        val server = FakeServer()
        server.endpointHandler = { req -> response(req, 429, "{}") }

        val result = client(server, sleep = { sleeps += it }).probe()

        assertEquals("获取微软语音凭据失败：HTTP 429", result.exceptionOrNull()?.message)
        assertEquals(3, server.endpointRequests().size)
        assertEquals(listOf(200L, 400L), sleeps)
    }

    @Test
    fun `凭据请求网络异常 3 次后返回可读错误`() = runBlocking {
        val server = FakeServer()
        server.endpointHandler = { throw IOException("boom") }

        val result = client(server).probe()

        assertTrue(
            result.exceptionOrNull()?.message?.startsWith("获取微软语音凭据失败：网络错误") == true,
        )
        assertEquals(3, server.endpointRequests().size)
    }

    @Test
    fun `合成请求使用区域地址原样令牌并复用凭据`() = runBlocking {
        val token = jwt(futureExp)
        val server = FakeServer()
        server.endpointHandler = endpointOk(token = token)
        server.synthHandler = synthOk(byteArrayOf(1, 2, 3))
        val c = client(server)

        val first = c.synthesize(
            "你好 & <世界>",
            SynthPrefs(voice = "zh-CN-YunxiNeural", rate = 10, pitch = -5, style = "cheerful"),
        )
        val second = c.synthesize("再见", SynthPrefs())

        assertTrue(first.isSuccess)
        assertTrue(second.isSuccess)
        assertEquals(1, server.endpointRequests().size)
        assertEquals(2, server.synthRequests().size)
        val req = server.synthRequests().first()
        assertEquals(
            "https://southeastasia.tts.speech.microsoft.com/cognitiveservices/v1",
            req.url.toString(),
        )
        assertEquals(token, req.header("Authorization"))
        assertEquals(
            "application/ssml+xml; charset=utf-8",
            req.body?.contentType().toString(),
        )
        assertEquals("audio-24khz-48kbitrate-mono-mp3", req.header("X-Microsoft-OutputFormat"))
        assertEquals("okhttp/4.5.0", req.header("User-Agent"))
        val body = req.bodyText()
        assertTrue(body.contains("你好 &amp; &lt;世界&gt;"))
        assertTrue(body.contains("<voice name='zh-CN-YunxiNeural'>"))
        assertTrue(body.contains("style=\"cheerful\""))
        assertTrue(body.contains("rate='10%' pitch='-5%'"))
    }

    @Test
    fun `合成 401 后刷新凭据并重试一次成功`() = runBlocking {
        val firstToken = jwt(futureExp)
        val secondToken = jwt(futureExp + 10)
        val server = FakeServer()
        val endpointCount = AtomicInteger()
        server.endpointHandler = { req ->
            if (endpointCount.incrementAndGet() == 1) endpointOk(token = firstToken).invoke(req)
            else endpointOk(token = secondToken).invoke(req)
        }
        server.synthHandler = { req ->
            if (req.header("Authorization") == firstToken) response(req, 401, "")
            else responseBytes(req, 200, byteArrayOf(9))
        }

        val result = client(server).synthesize("你好", SynthPrefs())

        assertEquals(listOf<Byte>(9), result.getOrThrow().toList())
        assertEquals(2, server.endpointRequests().size)
        assertEquals(2, server.synthRequests().size)
        assertEquals(secondToken, server.synthRequests().last().header("Authorization"))
    }

    @Test
    fun `合成 401 重试仍失败返回状态码且不含令牌`() = runBlocking {
        val token = jwt(futureExp)
        val server = FakeServer()
        server.endpointHandler = endpointOk(token = token)
        server.synthHandler = { req -> response(req, 401, "") }

        val result = client(server).synthesize("你好", SynthPrefs())

        val message = result.exceptionOrNull()?.message.orEmpty()
        assertEquals("微软语音服务返回 HTTP 401", message)
        assertFalse(message.contains(token))
        assertEquals(2, server.synthRequests().size)
        assertEquals(2, server.endpointRequests().size)
    }

    @Test
    fun `合成 429 与 5xx 不重试直接失败`() = runBlocking {
        for (code in listOf(429, 500, 503)) {
            val server = FakeServer()
            server.endpointHandler = endpointOk()
            server.synthHandler = { req -> response(req, code, "") }

            val result = client(server).synthesize("你好", SynthPrefs())

            assertEquals("微软语音服务返回 HTTP $code", result.exceptionOrNull()?.message)
            assertEquals(1, server.synthRequests().size)
        }
    }

    @Test
    fun `合成 200 空响应体失败`() = runBlocking {
        val server = FakeServer()
        server.endpointHandler = endpointOk()
        server.synthHandler = { req -> responseBytes(req, 200, ByteArray(0)) }

        val result = client(server).synthesize("你好", SynthPrefs())

        assertEquals("返回空音频", result.exceptionOrNull()?.message)
    }

    @Test
    fun `合成网络异常返回网络错误`() = runBlocking {
        val server = FakeServer()
        server.endpointHandler = endpointOk()
        server.synthHandler = { throw IOException("timeout") }

        val result = client(server).synthesize("你好", SynthPrefs())

        assertTrue(result.exceptionOrNull()?.message?.startsWith("网络错误：") == true)
    }

    private fun sevenSentences(): String =
        (0 until 7).joinToString("") { "第${it}段" + "朗".repeat(70) + "。" }

    @Test
    fun `长文本按段请求并按顺序拼接且并发不超过 3`() = runBlocking {
        val server = FakeServer()
        server.endpointHandler = endpointOk()
        val active = AtomicInteger()
        val maxActive = AtomicInteger()
        server.synthHandler = { req ->
            val current = active.incrementAndGet()
            maxActive.updateAndGet { maxOf(it, current) }
            try {
                val body = req.bodyText()
                val index = (0 until 7).first { body.contains("第${it}段") }
                Thread.sleep(30)
                responseBytes(req, 200, byteArrayOf(index.toByte()))
            } finally {
                active.decrementAndGet()
            }
        }

        val result = client(server).synthesize(sevenSentences(), SynthPrefs())

        val bytes = result.getOrThrow()
        assertTrue(bytes.contentEquals(ByteArray(7) { it.toByte() }))
        assertEquals(7, server.synthRequests().size)
        assertEquals(1, server.endpointRequests().size)
        assertTrue("并发应不超过 3，实际 ${maxActive.get()}", maxActive.get() <= 3)
    }

    @Test
    fun `长文本某段失败时整体失败并带段序号`() = runBlocking {
        val server = FakeServer()
        server.endpointHandler = endpointOk()
        server.synthHandler = { req ->
            val body = req.bodyText()
            if (body.contains("第1段")) {
                responseBytes(req, 500, ByteArray(0))
            } else {
                Thread.sleep(20)
                responseBytes(req, 200, byteArrayOf(1))
            }
        }

        val result = client(server).synthesize(sevenSentences(), SynthPrefs())

        assertEquals(
            "内置 TTS 第 2/7 段合成失败：微软语音服务返回 HTTP 500",
            result.exceptionOrNull()?.message,
        )
    }

    @Test
    fun `重试等待期间取消协程会传播 CancellationException`() = runBlocking {
        val server = FakeServer()
        server.endpointHandler = { req -> response(req, 500, "{}") }
        val c = BuiltinTtsClient(
            OkHttpClient.Builder().addInterceptor(server).build(),
            OkHttpClient.Builder().addInterceptor(server).build(),
            { fixedNow },
            { fixedUuid },
        )

        val deferred = async(Dispatchers.Default) { c.probe() }
        val deadline = System.currentTimeMillis() + 3000
        while (server.endpointRequests().isEmpty() && System.currentTimeMillis() < deadline) {
            delay(5)
        }
        delay(30)
        deferred.cancel()

        val error = runCatching { deferred.await() }.exceptionOrNull()
        assertTrue("应为 CancellationException，实际 $error", error is CancellationException)
        assertEquals(1, server.endpointRequests().size)
    }
}
