package com.pulse.tts.playback

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.tanh

/** 软限幅开始生效的阈值（占满幅的比例），低于它保持线性放大。 */
private const val LIMIT_THRESHOLD = 0.8f

/**
 * 对 16-bit 小端 PCM 做音量放大。
 *
 * 倍数为 1 或更低（含 NaN）时原样返回副本；超过阈值的峰值用 tanh 软限幅压回 ±1.0 内，
 * 避免硬削波破音。奇数尾字节原样保留，入参数组不会被修改。
 */
fun applyGain(pcm: ByteArray, multiplier: Float): ByteArray {
    val copy = pcm.copyOf()
    if (!(multiplier > 1f) || copy.size < 2) return copy
    val sampleCount = copy.size / 2
    for (i in 0 until sampleCount) {
        val offset = i * 2
        val sample = ((copy[offset].toInt() and 0xFF) or (copy[offset + 1].toInt() shl 8)).toShort().toInt()
        val y = sample / 32768f * multiplier
        val magnitude = abs(y)
        val limited = if (magnitude <= LIMIT_THRESHOLD) {
            y
        } else {
            val sign = if (y < 0f) -1f else 1f
            val excess = (magnitude - LIMIT_THRESHOLD) / (1f - LIMIT_THRESHOLD)
            sign * (LIMIT_THRESHOLD + (1f - LIMIT_THRESHOLD) * tanh(excess))
        }
        val out = (limited * 32768f).roundToInt().coerceIn(-32767, 32767)
        copy[offset] = (out and 0xFF).toByte()
        copy[offset + 1] = ((out shr 8) and 0xFF).toByte()
    }
    return copy
}

/** 把 16-bit 小端 PCM 包成标准 44 字节头的 WAV 文件字节。 */
fun encodeWav(pcm: ByteArray, sampleRate: Int, channelCount: Int): ByteArray {
    val channels = channelCount.coerceAtLeast(1)
    val blockAlign = channels * 2
    val byteRate = sampleRate * blockAlign
    val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
    header.put("RIFF".toByteArray(Charsets.US_ASCII))
    header.putInt(36 + pcm.size)
    header.put("WAVE".toByteArray(Charsets.US_ASCII))
    header.put("fmt ".toByteArray(Charsets.US_ASCII))
    header.putInt(16)
    header.putShort(1.toShort())
    header.putShort(channels.toShort())
    header.putInt(sampleRate)
    header.putInt(byteRate)
    header.putShort(blockAlign.toShort())
    header.putShort(16.toShort())
    header.put("data".toByteArray(Charsets.US_ASCII))
    header.putInt(pcm.size)
    return header.array() + pcm
}

/** 音量倍数显示文案：1.0× / 1.25× / 2.5×，固定用 Locale.US 避免小数逗号。 */
fun volumeBoostLabel(multiplier: Float): String {
    val raw = String.format(Locale.US, "%.2f", multiplier).trimEnd('0').trimEnd('.')
    val text = if ('.' in raw) raw else "$raw.0"
    return "$text×"
}
