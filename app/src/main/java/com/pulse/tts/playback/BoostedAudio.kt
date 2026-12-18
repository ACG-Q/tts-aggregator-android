package com.pulse.tts.playback

import com.pulse.tts.tts.Mp3Decoder
import java.io.File

/**
 * 为应用内播放生成带音量增益的临时 WAV 文件。
 *
 * 倍数为 1 或更低时返回 null（调用方直接播放原始 MP3）；解码或写入失败时
 * 通过 [onError] 上报并返回 null，让调用方回退到原始 MP3，而不是让播放失败。
 */
internal fun writeBoostedWav(
    mp3: ByteArray,
    multiplier: Float,
    outFile: File,
    decode: (ByteArray) -> Mp3Decoder.PcmResult = Mp3Decoder::decode,
    onError: (Throwable) -> Unit = {},
): File? {
    if (multiplier <= 1f) return null
    return runCatching {
        val pcm = decode(mp3)
        val wav = encodeWav(applyGain(pcm.pcm, multiplier), pcm.sampleRate, pcm.channelCount)
        outFile.parentFile?.mkdirs()
        outFile.writeBytes(wav)
        outFile
    }.onFailure(onError).getOrNull()
}
