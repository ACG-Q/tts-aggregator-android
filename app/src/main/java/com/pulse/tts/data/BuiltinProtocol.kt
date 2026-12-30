package com.pulse.tts.data

import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import java.io.ByteArrayOutputStream
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

// 微软 Translator Android 客户端的公开协议常量，与公开参考实现一致，不是用户私密凭据
const val BUILTIN_ENDPOINT_URL = "https://dev.microsofttranslator.com/apps/endpoint?api-version=1.0"
const val BUILTIN_CLIENT_VERSION = "4.0.530a 5fe1dc6c"
const val BUILTIN_HOME_REGION = "zh-Hans-CN"
const val BUILTIN_USER_AGENT = "okhttp/4.5.0"
const val BUILTIN_SIGN_KEY_BASE64 =
    "oik6PdDdMnOXemTbwvMn9de/h9lFnfBaCWbGMMZqqoSaQaqUOqjVGm5NqsmjcBI1x+sS9ugjB55HEJWRiFXYFw=="
const val BUILTIN_OUTPUT_FORMAT = "audio-24khz-48kbitrate-mono-mp3"
const val BUILTIN_TOKEN_REFRESH_AHEAD_MS = 5 * 60_000L
const val BUILTIN_MAX_TEXT_CHARS = 65535

/** 内置节点 TCP 测速目标（与凭据端点同主机） */
const val BUILTIN_ENDPOINT_HOST = "dev.microsofttranslator.com"
const val BUILTIN_ENDPOINT_PORT = 443

private const val SIGN_PREFIX = "MSTranslatorAndroidApp"

/** 凭据请求签名用的 UTC 时间串：英文格式小写后追加 `gmt`。 */
internal fun builtinAuthDate(timestampMs: Long): String {
    val format = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss", Locale.US)
    format.timeZone = TimeZone.getTimeZone("UTC")
    return format.format(Date(timestampMs)).lowercase(Locale.ROOT) + "gmt"
}

/** 生成 `X-MT-Signature` 请求头：[uuidNoDash] 为 32 位无横线十六进制串。 */
internal fun builtinSignature(url: String, timestampMs: Long, uuidNoDash: String): String {
    val date = builtinAuthDate(timestampMs)
    val escapedUrl = URLEncoder.encode(url.substringAfter("://"), StandardCharsets.UTF_8.name())
    val toSign = (SIGN_PREFIX + escapedUrl + date + uuidNoDash).lowercase(Locale.ROOT)
    val mac = Mac.getInstance("HmacSHA256")
    val key = Base64.getDecoder().decode(BUILTIN_SIGN_KEY_BASE64)
    mac.init(SecretKeySpec(key, "HmacSHA256"))
    val signature = Base64.getEncoder().encodeToString(
        mac.doFinal(toSign.toByteArray(StandardCharsets.UTF_8)),
    )
    return "$SIGN_PREFIX::$signature::$date::$uuidNoDash"
}

/** 解析 JWT 的 `exp`（秒）并转为毫秒；格式异常或缺字段返回 null。 */
internal fun parseJwtExpMs(token: String): Long? {
    val payload = token.split('.').getOrNull(1)?.takeIf { it.isNotEmpty() } ?: return null
    return try {
        val bytes = Base64.getUrlDecoder().decode(payload)
        val exp = AppJson.parseToJsonElement(String(bytes, StandardCharsets.UTF_8))
            .jsonObject["exp"]?.jsonPrimitive?.longOrNull ?: return null
        exp * 1000L
    } catch (e: Exception) {
        null
    }
}

/** 按 `SynthPrefs` 构造微软语音 SSML；音色缺省用内置默认音色，风格缺省 `general`。 */
internal fun buildBuiltinSsml(text: String, prefs: SynthPrefs): String {
    val voice = prefs.voice.ifBlank { BUILTIN_DEFAULT_VOICE }
    val parts = voice.split('-')
    val locale = if (parts.size >= 2 && parts[0].isNotBlank() && parts[1].isNotBlank()) {
        "${parts[0]}-${parts[1]}"
    } else {
        "zh-CN"
    }
    val style = prefs.style.ifBlank { "general" }
    return "<speak version='1.0' xmlns='http://www.w3.org/2001/10/synthesis' " +
        "xmlns:mstts=\"http://www.w3.org/2001/mstts\" xml:lang='$locale'>" +
        "<voice name='$voice'><mstts:express-as style=\"$style\" styledegree=\"1.0\" role=\"default\">" +
        "<prosody rate='${prefs.rate}%' pitch='${prefs.pitch}%' volume=\"medium\">" +
        escapeXml(text) +
        "</prosody></mstts:express-as></voice></speak>"
}

internal fun escapeXml(text: String): String = buildString(text.length) {
    for (ch in text) {
        when (ch) {
            '&' -> append("&amp;")
            '<' -> append("&lt;")
            '>' -> append("&gt;")
            '"' -> append("&quot;")
            '\'' -> append("&apos;")
            else -> append(ch)
        }
    }
}

/** 按 Unicode 码点计数，避免表情等代理对字符被重复计数。 */
internal fun codePointLength(text: String): Int = text.codePointCount(0, text.length)

private fun hardSplit(text: String, maxLen: Int): List<String> {
    if (codePointLength(text) <= maxLen) return listOf(text)
    val out = mutableListOf<String>()
    var start = 0
    while (start < text.length) {
        val count = minOf(maxLen, text.codePointCount(start, text.length))
        val end = text.offsetByCodePoints(start, count)
        out += text.substring(start, end)
        start = end
    }
    return out
}

private const val SENTENCE_ENDINGS = "。！？!?；;"

private fun isSentenceEnd(line: String, index: Int): Boolean {
    val ch = line[index]
    if (ch in SENTENCE_ENDINGS) return true
    if (ch != '.') return false
    val prev = line.getOrNull(index - 1)
    val next = line.getOrNull(index + 1)
    return !(prev?.isLetterOrDigit() == true || next?.isLetterOrDigit() == true)
}

/** 按句末标点切句，标点保留在句尾；连续标点视为同一句结尾。 */
internal fun splitSentences(line: String): List<String> {
    val out = mutableListOf<String>()
    val current = StringBuilder()
    var i = 0
    while (i < line.length) {
        current.append(line[i])
        if (isSentenceEnd(line, i)) {
            var j = i + 1
            while (j < line.length && line[j] in SENTENCE_ENDINGS) {
                current.append(line[j])
                j++
            }
            out += current.toString()
            current.setLength(0)
            i = j
            continue
        }
        i++
    }
    if (current.isNotEmpty()) out += current.toString()
    return out
}

/**
 * 长文本分段：不超过 [threshold] 原样单段；超过时按行、按句切分，超长句按 [maxLen] 硬切，
 * 再把不足 [minLen] 的相邻短句用换行合并（合并后不超过 [maxLen]）。
 * 空白文本与超过 65535 字符的文本返回失败。
 */
internal fun splitTextForBuiltin(
    text: String,
    threshold: Int = 100,
    minLen: Int = 60,
    maxLen: Int = 100,
): Result<List<String>> {
    if (text.isBlank()) return Result.failure(IllegalArgumentException("合成文本为空"))
    val total = codePointLength(text)
    if (total > BUILTIN_MAX_TEXT_CHARS) {
        return Result.failure(
            IllegalArgumentException("文本过长（最多 $BUILTIN_MAX_TEXT_CHARS 字）"),
        )
    }
    if (total <= threshold) return Result.success(listOf(text))
    val pieces = mutableListOf<String>()
    text.lines().map { it.trim() }.filter { it.isNotEmpty() }.forEach { line ->
        splitSentences(line).forEach { sentence ->
            pieces += hardSplit(sentence, maxLen)
        }
    }
    val merged = mutableListOf<String>()
    for (piece in pieces) {
        if (piece.isEmpty()) continue
        val last = merged.lastOrNull()
        if (last != null && codePointLength(last) < minLen &&
            codePointLength(last) + 1 + codePointLength(piece) <= maxLen
        ) {
            merged[merged.size - 1] = last + "\n" + piece
        } else {
            merged += piece
        }
    }
    if (merged.isEmpty()) return Result.success(listOf(text))
    return Result.success(merged)
}

/** 多段音频按原顺序拼接为单个字节数组。 */
internal fun mergeAudioParts(parts: List<ByteArray>): ByteArray {
    if (parts.size == 1) return parts[0]
    val out = ByteArrayOutputStream(parts.sumOf { it.size })
    parts.forEach { out.write(it) }
    return out.toByteArray()
}
