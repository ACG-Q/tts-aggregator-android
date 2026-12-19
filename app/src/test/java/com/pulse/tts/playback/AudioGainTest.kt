package com.pulse.tts.playback

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioGainTest {

    private fun pcmOf(vararg samples: Int): ByteArray {
        val buf = ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        samples.forEach { buf.putShort(it.toShort()) }
        return buf.array()
    }

    private fun samplesOf(pcm: ByteArray): List<Int> =
        (0 until pcm.size / 2).map { i ->
            ((pcm[i * 2].toInt() and 0xFF) or (pcm[i * 2 + 1].toInt() shl 8)).toShort().toInt()
        }

    @Test
    fun `倍数为 1 时逐字节不变`() {
        val input = pcmOf(1000, -2000, 30000, -32768)
        assertArrayEquals(input, applyGain(input, 1f))
    }

    @Test
    fun `低于阈值的采样按倍数线性放大`() {
        val out = samplesOf(applyGain(pcmOf(1000, -1000, 100), 2f))
        assertEquals(listOf(2000, -2000, 200), out)
    }

    @Test
    fun `峰值被软限幅且不超过 16 位上限`() {
        for (multiplier in listOf(5f, 10f)) {
            val out = samplesOf(applyGain(pcmOf(20000, -20000, 32767, -32768), multiplier))
            assertTrue(out.all { it in -32767..32767 })
            assertTrue(out.all { kotlin.math.abs(it) > 30000 })
        }
    }

    @Test
    fun `10 倍时峰值仍不溢出且正负对称`() {
        val out = samplesOf(applyGain(pcmOf(12345, -12345, 30000, -30000), 10f))
        assertEquals(out[0], -out[1])
        assertEquals(out[2], -out[3])
        assertTrue(out.all { it in -32767..32767 })
    }

    @Test
    fun `正负采样对称`() {
        val out = samplesOf(applyGain(pcmOf(12345, -12345, 30000, -30000), 3.5f))
        assertEquals(out[0], -out[1])
        assertEquals(out[2], -out[3])
    }

    @Test
    fun `奇数尾字节原样保留`() {
        val input = pcmOf(1000) + byteArrayOf(0x7F)
        val out = applyGain(input, 2f)
        assertEquals(3, out.size)
        assertEquals(0x7F.toByte(), out[2])
        assertEquals(2000, samplesOf(out.copyOf(2)).single())
    }

    @Test
    fun `空数组返回空数组，入参不被修改`() {
        assertArrayEquals(ByteArray(0), applyGain(ByteArray(0), 3f))
        val input = pcmOf(1000, -1000)
        val before = input.copyOf()
        applyGain(input, 3f)
        assertArrayEquals(before, input)
    }

    @Test
    fun `WAV 头字段与 PCM 数据正确`() {
        val pcm = pcmOf(1000, -1000)
        val wav = encodeWav(pcm, sampleRate = 24000, channelCount = 1)
        assertEquals(44 + pcm.size, wav.size)
        val buf = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN)
        fun tag(offset: Int): String = String(wav, offset, 4, Charsets.US_ASCII)
        assertEquals("RIFF", tag(0))
        assertEquals("WAVE", tag(8))
        assertEquals("fmt ", tag(12))
        assertEquals("data", tag(36))
        assertEquals(36 + pcm.size, buf.getInt(4))
        assertEquals(16, buf.getInt(16))
        assertEquals(1, buf.getShort(20).toInt())
        assertEquals(1, buf.getShort(22).toInt())
        assertEquals(24000, buf.getInt(24))
        assertEquals(48000, buf.getInt(28))
        assertEquals(2, buf.getShort(32).toInt())
        assertEquals(16, buf.getShort(34).toInt())
        assertEquals(pcm.size, buf.getInt(40))
        assertArrayEquals(pcm, wav.copyOfRange(44, wav.size))
    }

    @Test
    fun `双声道 WAV 的 blockAlign 与 byteRate 按声道数计算`() {
        val wav = encodeWav(ByteArray(8), sampleRate = 16000, channelCount = 2)
        val buf = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(2, buf.getShort(22).toInt())
        assertEquals(4, buf.getShort(32).toInt())
        assertEquals(64000, buf.getInt(28))
    }

    @Test
    fun `倍数的显示文案去掉多余尾零`() {
        assertEquals("1.0×", volumeBoostLabel(1f))
        assertEquals("1.25×", volumeBoostLabel(1.25f))
        assertEquals("2.5×", volumeBoostLabel(2.5f))
        assertEquals("5.0×", volumeBoostLabel(5f))
        assertEquals("10.0×", volumeBoostLabel(10f))
    }
}
