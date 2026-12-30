package com.pulse.tts.data

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit
import kotlin.math.roundToLong

/**
 * TTS 节点 HTTP 客户端：探测 / 元数据 / 音色 / 合成。
 *
 * 纯网络层，不碰存储。所有方法挂起、失败返回 null 或抛异常，
 * 由上层（NodeRepository / NodePool）决定重试、落库与用户提示。
 *
 * 兼容两代 zuoban/tts 部署：
 * - 新版 V1：/api/v1/{health,voices,tts}
 * - 老版：/tts、/voices（部分部署 /voices 挂起 → 短超时）
 */
class TtsApiClient(
    // 轻量探测/元数据用：短超时（老版 /voices 部署实测挂起，不能拖死探测）
    private val shortHttp: OkHttpClient = defaultShortHttp(),
    private val tcpPingFn: suspend (host: String, port: Int) -> Long? = { host, port ->
        tcpHandshakeMs(host, port)
    },
    private val clock: () -> Long = System::currentTimeMillis,
) {

    // 合成用：允许较长等待（长文本服务端处理慢）
    private val http = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .build()

    private val jsonType = "application/json; charset=utf-8".toMediaType()

    // ---------- 探测 ----------

    /**
     * 轻量延迟探测：TCP 握手计时 + 一次轻量 HTTP 确认（不重试、不拉音色）。
     * 返回带 health/lastChecked/延迟/版本/keyless 的节点（保留入参 id/label/apiKey）。
     */
    suspend fun probe(base: String, label: String = "", apiKey: String? = null): TtsNode =
        withContext(Dispatchers.IO) {
            val url = base.removeTrailingSlash()
            val parsed = url.toHttpUrlOrNull()
            val tcpMs = parsed?.let { tcpPingFn(it.host, it.port) }
            val confirm = if (tcpMs != null) confirmHttp(url, apiKey) else null
            val ok = confirm != null && tcpMs != null
            Log.d(TAG, "probe: $url ok=$ok ver=${confirm?.version}")
            TtsNode(
                baseUrl = url,
                label = label,
                keyless = confirm != null && confirm.keyless && apiKey.isNullOrBlank(),
                apiKey = apiKey,
                health = if (ok) TtsNode.Health.OK else TtsNode.Health.FAIL,
                lastChecked = clock(),
                apiVersion = confirm?.version ?: ApiVersion.UNKNOWN,
                lastLatencyMs = if (ok) tcpMs + confirm!!.elapsedMs else 0,
                lastLatencyTcpMs = if (ok) tcpMs!! else 0,
            )
        }

    /**
     * 轻量 HTTP 确认（单次、不重试）：
     * 1. GET /api/v1/health：2xx → V1 可用；404 → 尝试老版；其余状态或网络错误 → 失败
     * 2. GET /tts（无参数）：400 + "必须提供文本参数" → 老版免 Key 可用；2xx → 老版可用；其余 → 失败
     */
    private suspend fun confirmHttp(base: String, apiKey: String?): ConfirmResult? {
        val started = clock()
        val healthUrl = authUrl("$base/api/v1/health", apiKey) ?: return null
        val health = catchingCancellable {
            shortHttp.newCall(Request.Builder().url(healthUrl).get().build()).await().use { resp ->
                when {
                    resp.isSuccessful -> HealthCheck.Ok
                    resp.code == 404 -> HealthCheck.NotFound
                    else -> HealthCheck.Failed
                }
            }
        } ?: HealthCheck.Failed
        when (health) {
            HealthCheck.Ok -> return ConfirmResult(
                version = ApiVersion.V1,
                keyless = false,
                elapsedMs = (clock() - started).coerceAtLeast(0L),
            )
            HealthCheck.Failed -> return null
            HealthCheck.NotFound -> Unit
        }
        val ttsUrl = authUrl("$base/tts", apiKey) ?: return null
        val legacy = catchingCancellable {
            shortHttp.newCall(Request.Builder().url(ttsUrl).get().build()).await().use { resp ->
                when {
                    resp.code == 400 && resp.body?.string()?.contains("必须提供文本参数") == true ->
                        LegacyCheck(available = true, keyless = true)
                    resp.isSuccessful -> LegacyCheck(available = true, keyless = false)
                    else -> LegacyCheck(available = false, keyless = false)
                }
            }
        } ?: return null
        if (!legacy.available) return null
        return ConfirmResult(
            version = ApiVersion.LEGACY,
            keyless = legacy.keyless,
            elapsedMs = (clock() - started).coerceAtLeast(0L),
        )
    }

    private sealed interface HealthCheck {
        data object Ok : HealthCheck
        data object NotFound : HealthCheck
        data object Failed : HealthCheck
    }

    private data class LegacyCheck(val available: Boolean, val keyless: Boolean)

    private data class ConfirmResult(val version: ApiVersion, val keyless: Boolean, val elapsedMs: Long)

    // ---------- 音色 ----------

    /**
     * 拉取音色列表：新老端点回退，自动附带 node 的 API Key。
     * @return null = 两个端点都失败
     */
    suspend fun fetchVoices(node: TtsNode): List<Voice>? {
        val base = node.baseUrl.removeTrailingSlash()
        // 新老版本端点回退：/api/v1/voices（新版） → /voices（老版，部分部署该端点挂起 → 短超时）
        val urls = listOf("$base/api/v1/voices" to http, "$base/voices" to shortHttp)
        for ((endpoint, client) in urls) {
            val signed = endpoint.withApiKeyIfNeeded(node) ?: continue
            val list = retry {
                client.newCall(Request.Builder().url(signed).get().build()).await().use {
                    if (it.isSuccessful) AppJson.decodeFromString(ListSerializer(Voice.serializer()), it.body!!.string())
                    else null
                }
            }
            if (!list.isNullOrEmpty()) return list
        }
        return null
    }

    // ---------- 合成 ----------

    /**
     * 合成文本 → 音频字节。三级端点回退，覆盖新老版本部署：
     * 1. POST /api/v1/tts   —— 新版 v1（wanjq 等）
     * 2. POST /tts          —— 老版（66421ee 等，JSON 字段相同）
     * 3. GET  /tts?t=&text= —— 兼容层（新老都认，参数双发）
     *
     * @return null = 三级端点均失败（调用方决定是否重试/报错）
     */
    suspend fun synthesize(node: TtsNode, text: String, prefs: SynthPrefs, retries: Int = SYNTH_RETRIES): ByteArray? {
        val result = retry(times = retries) {
            postAny(node, text, prefs, node.v1TtsEndpoint, http)
                ?: postAny(node, text, prefs, node.ttsEndpoint, http)
                ?: getSynthesize(node, text, prefs)
        }
        if (result == null) Log.w(TAG, "synthesize failed: ${node.baseUrl}")
        return result
    }

    /**
     * 轻量测速：连续 [rounds] 轮「TCP 握手 + 轻量 HTTP 确认」，成功轮取平均。
     * 不重试、不改健康度；全部失败返回 null。
     */
    suspend fun measureSpeed(node: TtsNode, rounds: Int = SPEED_ROUNDS): SpeedSample? =
        withContext(Dispatchers.IO) {
            val base = node.baseUrl.removeTrailingSlash()
            val parsed = base.toHttpUrlOrNull() ?: return@withContext null
            val roundTrips = mutableListOf<Long>()
            val tcpSamples = mutableListOf<Long>()
            repeat(rounds) {
                val tcpMs = tcpPingFn(parsed.host, parsed.port) ?: return@repeat
                val confirm = confirmHttp(base, node.apiKey) ?: return@repeat
                tcpSamples += tcpMs
                roundTrips += tcpMs + confirm.elapsedMs
            }
            if (roundTrips.isEmpty()) {
                Log.w(TAG, "speed test failed: ${node.baseUrl}")
                return@withContext null
            }
            SpeedSample(
                latencyMs = roundTrips.average().roundToLong(),
                tcpMs = tcpSamples.average().roundToLong(),
                rounds = roundTrips.size,
            )
        }

    /** 到指定主机端口的纯 TCP 握手耗时（内置节点延迟测试与测速用）。 */
    suspend fun tcpPing(host: String, port: Int): Long? = tcpPingFn(host, port)

    data class SpeedSample(val latencyMs: Long, val tcpMs: Long, val rounds: Int)

    /**
     * POST 合成：先发字符串 rate/pitch，被服务端拒绝（400/415/422）再用数字重试一次。
     * 连接层失败不换格式重试，避免把一次故障放大成两倍等待。
     */
    private suspend fun postAny(
        node: TtsNode,
        text: String,
        p: SynthPrefs,
        endpoint: String,
        client: OkHttpClient = http,
    ): ByteArray? {
        val first = postSynthesize(node, text, p, endpoint, numericRate = false, client = client)
        when (first) {
            is PostResult.Ok -> return first.bytes
            PostResult.Failed -> return null
            PostResult.Rejected -> Unit
        }
        val second = postSynthesize(node, text, p, endpoint, numericRate = true, client = client)
        return (second as? PostResult.Ok)?.bytes
    }

    private suspend fun postSynthesize(
        node: TtsNode,
        text: String,
        p: SynthPrefs,
        endpoint: String,
        numericRate: Boolean,
        client: OkHttpClient = http,
    ): PostResult = catchingCancellable {
        val json = buildSynthJson(text, p, node.defaultVoice, numericRate).toRequestBody(jsonType)
        val url = endpoint.withApiKeyIfNeeded(node) ?: return@catchingCancellable PostResult.Failed
        val resp = client.newCall(Request.Builder().url(url).post(json).build()).await()
        resp.use {
            if (!it.isSuccessful) {
                // 仅 400/415/422 可能是参数格式问题；其余状态码换格式没有意义
                if (it.code == 400 || it.code == 415 || it.code == 422) PostResult.Rejected
                else PostResult.Failed
            } else {
                // 200 + 空 body 也是失败：空音频会让解码器空转
                it.body?.bytes()?.takeIf { b -> b.isNotEmpty() }
                    ?.let(PostResult::Ok)
                    ?: PostResult.Failed
            }
        }
    } ?: PostResult.Failed

    private sealed interface PostResult {
        data class Ok(val bytes: ByteArray) : PostResult
        /** 参数格式不被接受：换一种 rate/pitch 类型再试 */
        data object Rejected : PostResult
        /** 连接层失败：换参数类型没有意义 */
        data object Failed : PostResult
    }

    /**
     * 兼容 GET 回退：不同部署参数名不一致
     * （有的只认旧参数 t=，有的只认 text=，同时发送两者覆盖全部版本）
     */
    private suspend fun getSynthesize(
        node: TtsNode,
        text: String,
        p: SynthPrefs,
        client: OkHttpClient = http,
    ): ByteArray? =
        catchingCancellable {
            val url = node.ttsEndpoint.toHttpUrlOrNull()?.newBuilder()
                ?.addQueryParameter("text", text)
                ?.addQueryParameter("t", text)
                ?.addQueryParameter("v", p.voice.ifBlank { node.defaultVoice })
                ?.addQueryParameter("r", p.rate.toString())
                ?.addQueryParameter("p", p.pitch.toString())
                ?.apply { if (p.style.isNotBlank()) addQueryParameter("s", p.style) }
                ?.apply {
                    if (!node.keyless && !node.apiKey.isNullOrBlank()) addQueryParameter("api_key", node.apiKey)
                }
                ?.build() ?: return@catchingCancellable null
            val resp = client.newCall(Request.Builder().url(url).get().build()).await()
            resp.use { if (it.isSuccessful) it.body?.bytes()?.takeIf { b -> b.isNotEmpty() } else null }
        }

    // ---------- 工具 ----------

    /** 老版认证只认 query/header（JSON 里没有 api_key 字段），统一挂 query */
    private fun String.withApiKeyIfNeeded(node: TtsNode): okhttp3.HttpUrl? =
        toHttpUrlOrNull()?.newBuilder()?.apply {
            if (!node.keyless && !node.apiKey.isNullOrBlank()) addQueryParameter("api_key", node.apiKey)
        }?.build()

    private suspend fun <T> retry(times: Int = 3, block: suspend () -> T?): T? {
        repeat(times - 1) { attempt ->
            val r = catchingCancellable(block)
            if (r != null) return r
            Log.w(TAG, "retry ${attempt + 1}/$times failed, retrying…")
            kotlinx.coroutines.delay(400L * (attempt + 1))
        }
        return catchingCancellable(block)
    }

    companion object {
        private const val TAG = "TTS-Agg"
        const val DEFAULT_VOICE = "zh-CN-XiaoxiaoNeural"
        private const val SYNTH_RETRIES = 3
        const val SPEED_ROUNDS = 3

        /** 探测/轻量确认用短超时客户端 */
        fun defaultShortHttp(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(4, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .build()
    }
}

/**
 * 合成请求体：rate/pitch 默认发字符串，部分部署收到数字会回 400「无效的JSON请求」。
 * numericRate 用于兼容只认数字的旧部署。
 */
internal fun buildSynthJson(
    text: String,
    prefs: SynthPrefs,
    defaultVoice: String,
    numericRate: Boolean = false,
): String = buildJsonObject {
    put("text", text)
    val voice = prefs.voice.ifBlank { defaultVoice }
    if (voice.isNotBlank()) put("voice", voice)
    if (numericRate) {
        put("rate", prefs.rate)
        put("pitch", prefs.pitch)
    } else {
        put("rate", prefs.rate.toString())
        put("pitch", prefs.pitch.toString())
    }
    if (prefs.style.isNotBlank()) put("style", prefs.style)
}.toString()

/** 解析端点并仅在提供 Key 时附加认证参数（供探测等无 keyless 判定的调用使用）。 */
internal fun authUrl(url: String, apiKey: String?): okhttp3.HttpUrl? {
    val parsed = url.toHttpUrlOrNull() ?: return null
    if (apiKey.isNullOrBlank()) return parsed
    return parsed.newBuilder().addQueryParameter("api_key", apiKey).build()
}
