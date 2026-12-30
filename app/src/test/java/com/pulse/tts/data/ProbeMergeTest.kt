package com.pulse.tts.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ProbeMergeTest {

    private fun node(
        id: String = "id",
        baseUrl: String = "http://n",
        health: TtsNode.Health = TtsNode.Health.UNKNOWN,
        label: String = "",
        apiKey: String? = null,
        disabled: Boolean = false,
        cooldownUntil: Long = 0,
        failCount: Int = 0,
        voiceCount: Int = 0,
        lastChecked: Long = 0,
        group: String = "默认",
        lastSpeedMs: Long = 0,
        lastSpeedAt: Long = 0,
        lastLatencyMs: Long = 0,
        lastLatencyTcpMs: Long = 0,
        lastSpeedTcpMs: Long = 0,
        lastSpeedRounds: Int = 0,
        defaultVoice: String = "",
        apiVersion: ApiVersion = ApiVersion.UNKNOWN,
    ) = TtsNode(
        id = id,
        baseUrl = baseUrl,
        label = label,
        apiKey = apiKey,
        health = health,
        disabled = disabled,
        cooldownUntil = cooldownUntil,
        failCount = failCount,
        voiceCount = voiceCount,
        lastChecked = lastChecked,
        group = group,
        lastSpeedMs = lastSpeedMs,
        lastSpeedAt = lastSpeedAt,
        lastLatencyMs = lastLatencyMs,
        lastLatencyTcpMs = lastLatencyTcpMs,
        lastSpeedTcpMs = lastSpeedTcpMs,
        lastSpeedRounds = lastSpeedRounds,
        defaultVoice = defaultVoice,
        apiVersion = apiVersion,
    )

    @Test
    fun `探测成功清除冷却与失败计数并保留用户配置`() {
        val previous = node(
            id = "keep",
            label = "旧标签",
            apiKey = "k",
            disabled = true,
            cooldownUntil = 123,
            failCount = 2,
            lastSpeedMs = 320,
            lastSpeedAt = 456,
        )
        val probed = node(
            id = "new",
            health = TtsNode.Health.OK,
            label = "",
            apiKey = null,
            voiceCount = 7,
            lastChecked = 999,
        )

        val merged = probed.mergeProbe(previous)

        assertEquals("keep", merged.id)
        assertEquals("旧标签", merged.label)
        assertEquals("k", merged.apiKey)
        assertTrue(merged.disabled)
        assertEquals(0L, merged.cooldownUntil)
        assertEquals(0, merged.failCount)
        assertEquals(TtsNode.Health.OK, merged.health)
        assertEquals(7, merged.voiceCount)
        assertEquals(999L, merged.lastChecked)
        assertEquals(320L, merged.lastSpeedMs)
        assertEquals(456L, merged.lastSpeedAt)
    }

    @Test
    fun `探测失败保留冷却与失败计数`() {
        val previous = node(id = "keep", cooldownUntil = 123, failCount = 2)
        val probed = node(id = "new", health = TtsNode.Health.FAIL)

        val merged = probed.mergeProbe(previous)

        assertEquals(123L, merged.cooldownUntil)
        assertEquals(2, merged.failCount)
    }

    @Test
    fun `探测结果保留原分组`() {
        val previous = node(id = "keep", group = "离线")
        val probed = node(id = "new", health = TtsNode.Health.OK, group = "默认")

        val merged = probed.mergeProbe(previous)

        assertEquals("离线", merged.group)
    }

    @Test
    fun `探测结果保留当前节点密钥与地址`() {
        val previous = node(id = "keep", baseUrl = "http://previous", apiKey = "previous-key")
        val probed = node(
            id = "new",
            baseUrl = "http://probed",
            health = TtsNode.Health.OK,
            apiKey = "probed-key",
        )

        val merged = probed.mergeProbe(previous)

        assertSame(previous.apiKey, merged.apiKey)
        assertSame(previous.baseUrl, merged.baseUrl)
    }

    @Test
    fun `探测快照凭据过期时保留最新节点`() {
        val snapshot = node(id = "keep", baseUrl = "http://old", apiKey = "old-key")
        val latestNewKey = node(id = "keep", baseUrl = "http://old", apiKey = "new-key")
        val probed = node(id = "new", baseUrl = "http://old", apiKey = "old-key", health = TtsNode.Health.OK)

        assertSame(latestNewKey, mergeProbeUpdate(snapshot, latestNewKey, probed))

        val latestClearedKey = node(id = "keep", baseUrl = "http://old", apiKey = null)
        assertSame(latestClearedKey, mergeProbeUpdate(snapshot, latestClearedKey, probed))

        val latestNewUrl = node(id = "keep", baseUrl = "http://new", apiKey = "old-key")
        assertSame(latestNewUrl, mergeProbeUpdate(snapshot, latestNewUrl, probed))

        val latestSame = node(id = "keep", baseUrl = "http://old", apiKey = "old-key", failCount = 2)
        assertEquals(probed.mergeProbe(latestSame), mergeProbeUpdate(snapshot, latestSame, probed))
    }

    @Test
    fun `探测保留测速明细并更新延迟字段`() {
        val previous = node(
            lastSpeedMs = 320,
            lastSpeedAt = 456,
            lastSpeedTcpMs = 40,
            lastSpeedRounds = 3,
            voiceCount = 12,
            defaultVoice = "zh-CN-XiaoxiaoNeural",
            apiVersion = ApiVersion.V1,
        )
        val probed = node(
            health = TtsNode.Health.OK,
            lastLatencyMs = 88,
            lastLatencyTcpMs = 21,
            voiceCount = 0,
            defaultVoice = "",
            apiVersion = ApiVersion.UNKNOWN,
        )

        val merged = probed.mergeProbe(previous)

        assertEquals(88L, merged.lastLatencyMs)
        assertEquals(21L, merged.lastLatencyTcpMs)
        assertEquals(320L, merged.lastSpeedMs)
        assertEquals(456L, merged.lastSpeedAt)
        assertEquals(40L, merged.lastSpeedTcpMs)
        assertEquals(3, merged.lastSpeedRounds)
        assertEquals(12, merged.voiceCount)
        assertEquals("zh-CN-XiaoxiaoNeural", merged.defaultVoice)
        assertEquals(ApiVersion.V1, merged.apiVersion)
    }

    @Test
    fun `探测失败清零延迟并保留原能力信息`() {
        val previous = node(
            health = TtsNode.Health.OK,
            voiceCount = 9,
            apiVersion = ApiVersion.LEGACY,
            lastLatencyMs = 70,
        )
        val probed = node(health = TtsNode.Health.FAIL, lastLatencyMs = 0, lastLatencyTcpMs = 0)

        val merged = probed.mergeProbe(previous)

        assertEquals(TtsNode.Health.FAIL, merged.health)
        assertEquals(0L, merged.lastLatencyMs)
        assertEquals(0L, merged.lastLatencyTcpMs)
        assertEquals(9, merged.voiceCount)
        assertEquals(ApiVersion.LEGACY, merged.apiVersion)
    }

    @Test
    fun `authUrl 仅在提供 Key 时挂 api_key`() {
        val signed = authUrl("http://n/api/v1/health", "abc")
        assertEquals("abc", signed?.queryParameter("api_key"))

        val unsigned = authUrl("http://n/api/v1/health", null)
        assertNull(unsigned?.queryParameter("api_key"))
        assertNull(authUrl("not-a-url", "abc"))
    }
}
