package com.pulse.tts.data

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class VolumeBoostSettingsTest {

    private val json = Json {
        encodeDefaults = true
        ignoreUnknownKeys = true
    }

    @Test
    fun `默认倍数为 1`() {
        assertEquals(1f, AppSettings().volumeBoost, 0f)
    }

    @Test
    fun `非法与越界倍数被夹到合法范围`() {
        assertEquals(1f, sanitizeVolumeBoost(Float.NaN), 0f)
        assertEquals(1f, sanitizeVolumeBoost(Float.POSITIVE_INFINITY), 0f)
        assertEquals(1f, sanitizeVolumeBoost(0.5f), 0f)
        assertEquals(10f, sanitizeVolumeBoost(99f), 0f)
        assertEquals(10f, sanitizeVolumeBoost(10f), 0f)
        assertEquals(2.25f, sanitizeVolumeBoost(2.25f), 0f)
    }

    @Test
    fun `步进按 0_25 增减并在边界夹住`() {
        assertEquals(1f, volumeBoostAfterStep(1f, -1), 0f)
        assertEquals(1.25f, volumeBoostAfterStep(1f, 1), 0f)
        assertEquals(5.25f, volumeBoostAfterStep(5f, 1), 0f)
        assertEquals(4.75f, volumeBoostAfterStep(5f, -1), 0f)
        assertEquals(10f, volumeBoostAfterStep(10f, 1), 0f)
        assertEquals(9.75f, volumeBoostAfterStep(10f, -1), 0f)
        assertEquals(10f, volumeBoostAfterStep(9.75f, 1), 0f)
        assertEquals(1f, volumeBoostAfterStep(1.25f, -1), 0f)
    }

    @Test
    fun `连续步进不累积浮点误差`() {
        var value = 1f
        repeat(3) { value = volumeBoostAfterStep(value, 1) }
        assertEquals(1.75f, value, 0f)
        repeat(3) { value = volumeBoostAfterStep(value, -1) }
        assertEquals(1f, value, 0f)
    }

    @Test
    fun `旧 JSON 缺少倍数字段时取默认 1`() {
        val decoded = decodeAppSettings(json, """{"cooldownMinutes":10}""")
        assertEquals(1f, decoded?.volumeBoost ?: -1f, 0f)
    }

    @Test
    fun `JSON 中的越界倍数读取时被夹紧`() {
        val high = decodeAppSettings(json, """{"volumeBoost":42.0}""")
        val low = decodeAppSettings(json, """{"volumeBoost":0.1}""")
        assertEquals(10f, high?.volumeBoost ?: -1f, 0f)
        assertEquals(1f, low?.volumeBoost ?: -1f, 0f)
    }

    @Test
    fun `导出后再导入保留倍数`() {
        val encoded = json.encodeToString(AppSettings.serializer(), AppSettings(volumeBoost = 2.25f))
        val decoded = decodeAppSettings(json, encoded)
        assertEquals(2.25f, decoded?.volumeBoost ?: -1f, 0f)
    }
}
