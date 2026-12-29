package com.pulse.tts.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BuiltinNodeModelTest {

    @Test
    fun `内置节点工厂使用固定身份与默认值`() {
        val node = builtinNode()
        assertEquals("builtin-azure-tts", node.id)
        assertEquals("builtin://azure-tts", node.baseUrl)
        assertEquals("内置兜底", node.label)
        assertEquals("内置", node.group)
        assertEquals("zh-CN-XiaoxiaoNeural", node.defaultVoice)
        assertEquals(TtsNode.Health.UNKNOWN, node.health)
        assertFalse(node.disabled)
        assertTrue(node.builtin)
        assertTrue(node.keyless)
    }

    @Test
    fun `旧 JSON 缺少 builtin 字段时解码为 false`() {
        val node = AppJson.decodeFromString(
            TtsNode.serializer(),
            """{"id":"x","baseUrl":"https://a.example.com"}""",
        )
        assertFalse(node.builtin)
    }

    @Test
    fun `builtin 字段序列化往返保持一致`() {
        val json = AppJson.encodeToString(TtsNode.serializer(), builtinNode())
        assertTrue(json.contains("\"builtin\":true"))
        assertTrue(AppJson.decodeFromString(TtsNode.serializer(), json).builtin)
    }

    @Test
    fun `节点显示名把内置占位地址映射为内置兜底`() {
        assertEquals("内置兜底", nodeDisplayName("builtin://azure-tts"))
        assertEquals("https://a.example.com/tts", nodeDisplayName("https://a.example.com/tts"))
    }

    @Test
    fun `内置节点手选失败与成功都不改变计数`() {
        val cfg = PoolConfig(manualId = "builtin-azure-tts", manualFailCount = 2)
        assertEquals(cfg, cfg.recordManualFailure("builtin-azure-tts", isBuiltin = true))
        assertEquals(cfg, cfg.recordManualSuccess("builtin-azure-tts", isBuiltin = true))
        assertEquals(3, cfg.recordManualFailure("builtin-azure-tts").manualFailCount)
        assertEquals(0, cfg.recordManualSuccess("builtin-azure-tts").manualFailCount)
    }

    private fun node(
        id: String,
        builtin: Boolean = false,
        health: TtsNode.Health = TtsNode.Health.OK,
        lastChecked: Long = 0,
        baseUrl: String = if (builtin) BUILTIN_NODE_URL else "https://$id.example.com",
    ) = TtsNode(
        id = id,
        baseUrl = baseUrl,
        builtin = builtin,
        health = health,
        lastChecked = lastChecked,
    )

    @Test
    fun `排序把内置节点固定在最后`() {
        val list = listOf(
            node("builtin-azure-tts", builtin = true, health = TtsNode.Health.OK, lastChecked = 999),
            node("fail", health = TtsNode.Health.FAIL, lastChecked = 1),
            node("ok", health = TtsNode.Health.OK, lastChecked = 100),
        )
        val sorted = list.sortedWith(NodeOrder)
        assertEquals(listOf("ok", "fail", "builtin-azure-tts"), sorted.map { it.id })
    }

    @Test
    fun `增量 upsert 后内置节点仍排最后`() {
        val normal = node("a", health = TtsNode.Health.OK, lastChecked = 10)
        val builtin = node("builtin-azure-tts", builtin = true, lastChecked = 10)
        val updated = listOf(normal, builtin).withUpserted(builtin.copy(lastChecked = 500))
        assertEquals(listOf("a", "builtin-azure-tts"), updated.map { it.id })
        val updatedNormal = updated.withUpserted(normal.copy(health = TtsNode.Health.FAIL))
        assertEquals(listOf("a", "builtin-azure-tts"), updatedNormal.map { it.id })
    }
}
