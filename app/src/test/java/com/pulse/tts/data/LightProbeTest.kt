package com.pulse.tts.data

import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

class LightProbeTest {

    private class FakeApi(
        private val handler: (path: String, callIndex: Int) -> Pair<Int, String>,
    ) {
        val paths = mutableListOf<String>()
        var now = 0L
        var tcpResult: Long? = 10L
        val api: TtsApiClient

        init {
            val interceptor = Interceptor { chain ->
                val req = chain.request()
                val query = req.url.query?.let { "?$it" } ?: ""
                paths += req.url.encodedPath + query
                val (code, body) = handler(req.url.encodedPath, paths.size - 1)
                now += 20
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(code)
                    .message("fake")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            }
            val client = OkHttpClient.Builder()
                .addInterceptor(interceptor)
                .connectTimeout(1, TimeUnit.SECONDS)
                .build()
            api = TtsApiClient(
                shortHttp = client,
                tcpPingFn = { _, _ -> tcpResult },
                clock = { now },
            )
        }
    }

    @Test
    fun `V1 health 成功写入延迟与版本`() = runBlocking {
        val fake = FakeApi { _, _ -> 200 to "{}" }
        val node = fake.api.probe("https://n.example.com/", "节点", null)

        assertEquals(TtsNode.Health.OK, node.health)
        assertEquals(ApiVersion.V1, node.apiVersion)
        assertEquals(10L, node.lastLatencyTcpMs)
        assertEquals(30L, node.lastLatencyMs)
        assertEquals(listOf("/api/v1/health"), fake.paths.map { it.substringBefore('?') })
    }

    @Test
    fun `V1 404 回退老版 tts 并判定 keyless`() = runBlocking {
        val fake = FakeApi { path, _ ->
            if (path == "/api/v1/health") 404 to "" else 400 to "必须提供文本参数"
        }
        val node = fake.api.probe("http://old.example.com", "", null)

        assertEquals(TtsNode.Health.OK, node.health)
        assertEquals(ApiVersion.LEGACY, node.apiVersion)
        assertTrue(node.keyless)
        assertEquals(
            listOf("/api/v1/health", "/tts"),
            fake.paths.map { it.substringBefore('?') },
        )
    }

    @Test
    fun `带密钥时健康查询携带 api_key 且不标 keyless`() = runBlocking {
        val fake = FakeApi { path, _ ->
            if (path == "/api/v1/health") 404 to "" else 400 to "必须提供文本参数"
        }
        val node = fake.api.probe("http://old.example.com", "", "secret")

        assertTrue(fake.paths.all { it.contains("api_key=secret") })
        assertFalse(node.keyless)
    }

    @Test
    fun `HTTP 确认失败判 FAIL 且不写延迟`() = runBlocking {
        val fake = FakeApi { _, _ -> 401 to "" }
        val node = fake.api.probe("http://n.example.com", "", null)

        assertEquals(TtsNode.Health.FAIL, node.health)
        assertEquals(0L, node.lastLatencyMs)
        assertEquals(0L, node.lastLatencyTcpMs)
    }

    @Test
    fun `health 500 直接失败不再回退老版`() = runBlocking {
        val fake = FakeApi { _, _ -> 500 to "" }
        val node = fake.api.probe("http://n.example.com", "", null)

        assertEquals(TtsNode.Health.FAIL, node.health)
        assertEquals(1, fake.paths.size)
    }

    @Test
    fun `TCP 握手失败不发 HTTP`() = runBlocking {
        val fake = FakeApi { _, _ -> 200 to "{}" }
        fake.tcpResult = null
        val node = fake.api.probe("http://n.example.com", "", null)

        assertEquals(TtsNode.Health.FAIL, node.health)
        assertTrue(fake.paths.isEmpty())
    }

    @Test
    fun `测速三轮取平均并统计轮数`() = runBlocking {
        val fake = FakeApi { _, _ -> 200 to "{}" }
        val node = TtsNode(id = "id", baseUrl = "https://n.example.com")
        val sample = fake.api.measureSpeed(node)

        assertEquals(30L, sample?.latencyMs)
        assertEquals(10L, sample?.tcpMs)
        assertEquals(3, sample?.rounds)
        assertEquals(3, fake.paths.size)
    }

    @Test
    fun `测速部分失败取成功轮平均`() = runBlocking {
        val fake = FakeApi { _, index -> if (index == 1) 500 to "" else 200 to "{}" }
        val node = TtsNode(id = "id", baseUrl = "https://n.example.com")
        val sample = fake.api.measureSpeed(node)

        assertEquals(2, sample?.rounds)
        assertEquals(30L, sample?.latencyMs)
        assertEquals(10L, sample?.tcpMs)
    }

    @Test
    fun `测速全部失败返回 null`() = runBlocking {
        val fake = FakeApi { _, _ -> 503 to "" }
        val node = TtsNode(id = "id", baseUrl = "https://n.example.com")
        assertNull(fake.api.measureSpeed(node))
    }
}
