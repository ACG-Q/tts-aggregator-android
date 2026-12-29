package com.pulse.tts.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.Serializable
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit

internal class BuiltinException(message: String, cause: Throwable? = null) : Exception(message, cause)

/**
 * 内置兜底 TTS 客户端：复刻微软 Translator Android 客户端协议，在应用内直接获取短期凭据并合成语音。
 *
 * - 凭据仅缓存于内存，Mutex 串行化刷新；JWT 过期前 5 分钟视为需要刷新。
 * - 凭据请求对网络异常 / 429 / 5xx 最多尝试 3 次（退避 200ms、400ms），其他状态码立即失败。
 * - 合成请求 400 / 401 / 403 时清空缓存刷新凭据重试一次；其他失败不重试。
 * - 长文本按 [splitTextForBuiltin] 分段，最多 3 路并发，结果按原顺序拼接。
 * - 错误信息不包含令牌、签名或响应体全文；协程取消异常始终继续上抛。
 */
class BuiltinTtsClient(
    private val endpointHttp: OkHttpClient = defaultEndpointHttp(),
    private val synthHttp: OkHttpClient = defaultSynthHttp(),
    private val clock: () -> Long = System::currentTimeMillis,
    private val uuid: () -> String = { UUID.randomUUID().toString() },
    private val sleep: suspend (Long) -> Unit = { delay(it) },
) {

    private data class Credentials(val region: String, val token: String, val refreshAt: Long)

    @Serializable
    private data class EndpointResponse(val r: String = "", val t: String = "")

    private sealed interface SynthResult {
        data class Ok(val bytes: ByteArray) : SynthResult
        data class Auth(val code: Int) : SynthResult
        data class Error(val message: String) : SynthResult
    }

    private val mutex = Mutex()
    private var cached: Credentials? = null

    /** 轻量探测：强制重新获取凭据并校验 JWT 未过期，不发起合成请求。 */
    suspend fun probe(): Result<Unit> = runBuiltin {
        val creds = credentials(force = true)
        val expMs = parseJwtExpMs(creds.token)
        if (expMs == null || expMs <= clock()) {
            mutex.withLock { cached = null }
            throw BuiltinException("微软语音凭据无效或已过期")
        }
        Unit
    }

    /** 合成语音：短文本单次请求，长文本分段后按顺序拼接。 */
    suspend fun synthesize(text: String, prefs: SynthPrefs): Result<ByteArray> = runBuiltin {
        val parts = splitTextForBuiltin(text).getOrElse { throw it }
        if (parts.size <= 1) {
            synthesizePart(parts.single(), prefs)
        } else {
            synthesizeParts(parts, prefs)
        }
    }

    private suspend fun credentials(force: Boolean): Credentials = mutex.withLock {
        val current = cached
        if (!force && current != null && clock() < current.refreshAt) return@withLock current
        val fresh = fetchCredentials()
        cached = fresh
        fresh
    }

    private suspend fun fetchCredentials(): Credentials {
        var lastError = "获取微软语音凭据失败"
        repeat(CREDENTIAL_ATTEMPTS) { attempt ->
            try {
                val request = buildEndpointRequest()
                endpointHttp.newCall(request).await().use { resp ->
                    if (resp.code == 200) {
                        val raw = resp.body?.string().orEmpty()
                        val parsed = AppJson.decodeFromString(EndpointResponse.serializer(), raw)
                        if (parsed.r.isBlank() || parsed.t.isBlank()) {
                            throw BuiltinException("微软语音凭据响应缺少必要字段")
                        }
                        val expMs = parseJwtExpMs(parsed.t)
                            ?: throw BuiltinException("微软语音凭据格式异常")
                        return Credentials(parsed.r, parsed.t, expMs - BUILTIN_TOKEN_REFRESH_AHEAD_MS)
                    }
                    lastError = "获取微软语音凭据失败：HTTP ${resp.code}"
                    if (resp.code != 429 && resp.code < 500) throw BuiltinException(lastError)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: BuiltinException) {
                throw e
            } catch (e: IOException) {
                lastError = "获取微软语音凭据失败：网络错误（${e.message ?: e.javaClass.simpleName}）"
            } catch (e: Exception) {
                throw BuiltinException("微软语音凭据解析失败")
            }
            if (attempt < CREDENTIAL_ATTEMPTS - 1) sleep(RETRY_DELAYS_MS[attempt])
        }
        throw BuiltinException(lastError)
    }

    private fun buildEndpointRequest(): Request {
        val traceId = uuid()
        val userId = uuid().replace("-", "").take(16).padEnd(16, '0')
        val signature = builtinSignature(
            BUILTIN_ENDPOINT_URL,
            clock(),
            traceId.replace("-", ""),
        )
        return Request.Builder()
            .url(BUILTIN_ENDPOINT_URL)
            .post(ByteArray(0).toRequestBody(jsonMediaType))
            .header("Accept-Language", "zh-Hans")
            .header("X-ClientVersion", BUILTIN_CLIENT_VERSION)
            .header("X-UserId", userId)
            .header("X-HomeGeographicRegion", BUILTIN_HOME_REGION)
            .header("X-ClientTraceId", traceId)
            .header("X-MT-Signature", signature)
            .header("User-Agent", BUILTIN_USER_AGENT)
            .build()
    }

    private suspend fun synthesizeParts(parts: List<String>, prefs: SynthPrefs): ByteArray =
        coroutineScope {
            val gate = Semaphore(MAX_CONCURRENT_PARTS)
            val tasks = parts.mapIndexed { index, part ->
                async {
                    gate.withPermit {
                        try {
                            synthesizePart(part, prefs)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            throw BuiltinException(
                                "内置 TTS 第 ${index + 1}/${parts.size} 段合成失败：" +
                                    (e.message ?: "未知错误"),
                                e,
                            )
                        }
                    }
                }
            }
            try {
                mergeAudioParts(tasks.awaitAll())
            } catch (e: CancellationException) {
                tasks.forEach { it.cancel() }
                throw e
            }
        }

    private suspend fun synthesizePart(text: String, prefs: SynthPrefs): ByteArray {
        val body = buildBuiltinSsml(text, prefs).toRequestBody(ssmlMediaType)
        return when (val first = requestSynth(body)) {
            is SynthResult.Ok -> first.bytes
            is SynthResult.Error -> throw BuiltinException(first.message)
            is SynthResult.Auth -> {
                mutex.withLock { cached = null }
                when (val second = requestSynth(body)) {
                    is SynthResult.Ok -> second.bytes
                    is SynthResult.Auth -> throw BuiltinException("微软语音服务返回 HTTP ${second.code}")
                    is SynthResult.Error -> throw BuiltinException(second.message)
                }
            }
        }
    }

    private suspend fun requestSynth(body: RequestBody): SynthResult {
        val creds = try {
            credentials(force = false)
        } catch (e: BuiltinException) {
            return SynthResult.Error(e.message ?: "获取微软语音凭据失败")
        }
        val request = Request.Builder()
            .url("https://${creds.region}.tts.speech.microsoft.com/cognitiveservices/v1")
            .post(body)
            .header("Authorization", creds.token)
            .header("X-Microsoft-OutputFormat", BUILTIN_OUTPUT_FORMAT)
            .header("User-Agent", BUILTIN_USER_AGENT)
            .build()
        return try {
            synthHttp.newCall(request).await().use { resp ->
                when {
                    resp.code == 200 -> {
                        val bytes = resp.body?.bytes()
                        if (bytes == null || bytes.isEmpty()) {
                            SynthResult.Error("返回空音频")
                        } else {
                            SynthResult.Ok(bytes)
                        }
                    }
                    resp.code == 400 || resp.code == 401 || resp.code == 403 ->
                        SynthResult.Auth(resp.code)
                    else -> SynthResult.Error("微软语音服务返回 HTTP ${resp.code}")
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            SynthResult.Error("网络错误：${e.message ?: e.javaClass.simpleName}")
        }
    }

    private suspend fun <T> runBuiltin(block: suspend () -> T): Result<T> = try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e)
    }

    companion object {
        private const val CREDENTIAL_ATTEMPTS = 3
        private val RETRY_DELAYS_MS = longArrayOf(200L, 400L)
        private const val MAX_CONCURRENT_PARTS = 3

        private val jsonMediaType = "application/json; charset=utf-8".toMediaType()
        private val ssmlMediaType = "application/ssml+xml".toMediaType()

        /** 凭据请求默认客户端：连接 4s / 读 8s / 总 15s。 */
        fun defaultEndpointHttp(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(8, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.SECONDS)
            .build()

        /** 合成请求默认客户端：连接 6s / 读 30s / 总 45s。 */
        fun defaultSynthHttp(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(6, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .callTimeout(45, TimeUnit.SECONDS)
            .build()
    }
}
