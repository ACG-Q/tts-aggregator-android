package com.pulse.tts.playback

import com.pulse.tts.tts.Mp3Decoder
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BoostedAudioTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private val decode: (ByteArray) -> Mp3Decoder.PcmResult = {
        Mp3Decoder.PcmResult(
            pcm = byteArrayOf(0xE8.toByte(), 0x03, 0x18, 0xFC.toByte()),
            sampleRate = 24000,
            channelCount = 1,
        )
    }

    @Test
    fun `倍数为 1 时不生成文件`() {
        val out = File(tmp.root, "boost.wav")
        assertNull(writeBoostedWav(byteArrayOf(1), 1f, out, decode))
        assertTrue(!out.exists())
    }

    @Test
    fun `倍数为 2 时写出放大后的 WAV`() {
        val out = File(tmp.root, "boost.wav")
        val result = writeBoostedWav(byteArrayOf(1), 2f, out, decode)
        assertEquals(out, result)
        val wav = out.readBytes()
        assertEquals(44 + 4, wav.size)
        assertEquals(24000, ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN).getInt(24))
        val pcm = (44 until wav.size).map { wav[it] }.toByteArray()
        assertArrayEquals(byteArrayOf(0xD0.toByte(), 0x07, 0x30, 0xF8.toByte()), pcm)
    }

    @Test
    fun `解码失败返回 null 并回调错误`() {
        val out = File(tmp.root, "boost.wav")
        var captured: Throwable? = null
        val result = writeBoostedWav(
            mp3 = byteArrayOf(1),
            multiplier = 2f,
            outFile = out,
            decode = { error("bad mp3") },
            onError = { captured = it },
        )
        assertNull(result)
        assertNotNull(captured)
        assertTrue(!out.exists())
    }
}
