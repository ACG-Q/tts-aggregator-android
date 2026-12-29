package com.pulse.tts.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BuiltinProtocolTest {

    private val fixedTime = 1_798_548_459_000L // 2026-12-29T12:47:39Z
    private val fixedUuid = "aada7be3c784469b8dc1c56bd84a3ebc"

    @Test
    fun `固定时间与 UUID 的签名头符合协议期望值`() {
        val expected = "MSTranslatorAndroidApp::r7HKWHgJZvgwA3MUjwH1HTg7V6hY41sp140ViySr0vE=" +
            "::tue, 29 dec 2026 12:47:39gmt::$fixedUuid"
        assertEquals(expected, builtinSignature(BUILTIN_ENDPOINT_URL, fixedTime, fixedUuid))
        assertEquals("tue, 29 dec 2026 12:47:39gmt", builtinAuthDate(fixedTime))
    }

    @Test
    fun `签名头由四段组成且时间串小写`() {
        val header = builtinSignature("https://Example.COM/Path?A=B", fixedTime, fixedUuid)
        val parts = header.split("::")
        assertEquals(4, parts.size)
        assertEquals("MSTranslatorAndroidApp", parts[0])
        assertEquals("tue, 29 dec 2026 12:47:39gmt", parts[2])
        assertEquals(fixedUuid, parts[3])
        assertTrue(parts[1].isNotBlank())
    }

    private fun jwt(payloadJson: String): String {
        val enc = java.util.Base64.getUrlEncoder().withoutPadding()
        return enc.encodeToString("{\"alg\":\"HS256\"}".toByteArray()) + "." +
            enc.encodeToString(payloadJson.toByteArray()) + ".sig"
    }

    @Test
    fun `解析 JWT exp 秒为毫秒`() {
        assertEquals(1_798_552_059_000L, parseJwtExpMs(jwt("{\"exp\":1798552059}")))
        assertNull(parseJwtExpMs(jwt("{\"iat\":1}")))
        assertNull(parseJwtExpMs("not-a-jwt"))
        assertNull(parseJwtExpMs("a.!!!.c"))
    }

    @Test
    fun `SSML 使用默认音色与风格并转义五个 XML 实体`() {
        val ssml = buildBuiltinSsml("你好 & <世界> \"引号\" '单引'", SynthPrefs())
        assertTrue(ssml.contains("xml:lang='zh-CN'"))
        assertTrue(ssml.contains("<voice name='zh-CN-XiaoxiaoNeural'>"))
        assertTrue(ssml.contains("style=\"general\""))
        assertTrue(ssml.contains("<prosody rate='0%' pitch='0%' volume=\"medium\">"))
        assertTrue(
            ssml.contains("你好 &amp; &lt;世界&gt; &quot;引号&quot; &apos;单引&apos;"),
        )
    }

    @Test
    fun `SSML 使用自定义音色 locale style rate pitch`() {
        val ssml = buildBuiltinSsml(
            "hello",
            SynthPrefs(voice = "en-US-JennyNeural", rate = 25, pitch = -10, style = "cheerful"),
        )
        assertTrue(ssml.contains("xml:lang='en-US'"))
        assertTrue(ssml.contains("<voice name='en-US-JennyNeural'>"))
        assertTrue(ssml.contains("style=\"cheerful\""))
        assertTrue(ssml.contains("<prosody rate='25%' pitch='-10%' volume=\"medium\">"))
    }

    @Test
    fun `分段空白与超长文本直接失败`() {
        assertEquals("合成文本为空", splitTextForBuiltin("   \n ").exceptionOrNull()?.message)
        val tooLong = "字".repeat(BUILTIN_MAX_TEXT_CHARS + 1)
        assertEquals(
            "文本过长（最多 65535 字）",
            splitTextForBuiltin(tooLong).exceptionOrNull()?.message,
        )
    }

    @Test
    fun `不超过阈值的文本原样返回单段`() {
        val text = "第一行\n第二行"
        assertEquals(listOf(text), splitTextForBuiltin(text).getOrThrow())
    }

    @Test
    fun `字符数按 Unicode 码点计算而非 UTF-16 长度`() {
        val emoji = "\uD83D\uDE00".repeat(60)
        assertEquals(120, emoji.length)
        assertEquals(listOf(emoji), splitTextForBuiltin(emoji).getOrThrow())
    }

    @Test
    fun `句末标点切句且小数与缩写不误切`() {
        assertEquals(
            listOf("圆周率是3.14，不是整数。", "下一句在这里。"),
            splitSentences("圆周率是3.14，不是整数。下一句在这里。"),
        )
        assertEquals(
            listOf("Version 1.2 is e.g. ready."),
            splitSentences("Version 1.2 is e.g. ready."),
        )
        assertEquals(
            listOf("真的吗？！", "好吧；"),
            splitSentences("真的吗？！好吧；"),
        )
    }

    @Test
    fun `标点切句后短句合并到 60 到 100 字符`() {
        val sentence = "一二三四五六七八九十" + "甲乙丙丁戊己庚辛壬癸" + "。"
        val text = sentence.repeat(6)
        val parts = splitTextForBuiltin(text).getOrThrow()
        assertEquals(2, parts.size)
        assertTrue(parts.all { codePointLength(it) in 60..100 })
        assertEquals(text, parts.joinToString("").replace("\n", ""))
    }

    @Test
    fun `无标点长句按最大长度硬切且保留全部内容`() {
        val text = "啊".repeat(250)
        val parts = splitTextForBuiltin(text).getOrThrow()
        assertEquals(listOf(100, 100, 50), parts.map { codePointLength(it) })
        assertEquals(text, parts.joinToString(""))
    }

    @Test
    fun `超过阈值的文本过滤空行再分段`() {
        val first = "甲".repeat(70) + "。"
        val second = "乙".repeat(70) + "。"
        val text = "$first\n\n$second"
        val parts = splitTextForBuiltin(text).getOrThrow()
        assertEquals(listOf(first, second), parts)
    }

    @Test
    fun `音频分段按原顺序拼接`() {
        val merged = mergeAudioParts(listOf(byteArrayOf(1, 2), byteArrayOf(3), byteArrayOf(4, 5)))
        assertTrue(merged.contentEquals(byteArrayOf(1, 2, 3, 4, 5)))
    }
}
