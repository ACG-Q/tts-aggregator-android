package com.pulse.tts.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NodeSaveTest {

    private val runtimeState = TtsNode(
        id = "keep-id",
        baseUrl = "http://old.example",
        label = "旧标签",
        keyless = true,
        apiKey = "old-key",
        health = TtsNode.Health.OK,
        lastChecked = 1234L,
        defaultVoice = "zh-CN-XiaoxiaoNeural",
        voiceCount = 42,
        failCount = 3,
        cooldownUntil = 9999L,
        disabled = true,
        group = "旧分组",
        apiVersion = ApiVersion.V1,
        lastSpeedMs = 321L,
        lastSpeedAt = 456L,
    )

    @Test
    fun `新节点生成新 ID 规范化 URL 并写入元信息`() {
        val node = mergeSavedNode(
            existing = null,
            url = "http://new.example///",
            label = "新节点",
            apiKey = "key-1",
            group = "新分组",
            newId = { "generated-id" },
        )

        assertEquals("generated-id", node.id)
        assertEquals("http://new.example", node.baseUrl)
        assertEquals("新节点", node.label)
        assertEquals("key-1", node.apiKey)
        assertEquals("新分组", node.group)
        assertEquals(TtsNode.Health.UNKNOWN, node.health)
        assertEquals(0L, node.lastChecked)
        assertEquals(0, node.failCount)
        assertEquals(0L, node.cooldownUntil)
    }

    @Test
    fun `已有同 URL 节点复用 ID 并保留运行期状态`() {
        val node = mergeSavedNode(
            existing = runtimeState,
            url = "http://old.example/",
            label = "新标签",
            apiKey = "new-key",
            group = "新分组",
            newId = { "unused-id" },
        )

        assertEquals(runtimeState.copy(label = "新标签", apiKey = "new-key", group = "新分组"), node)
        assertEquals("keep-id", node.id)
        assertEquals("http://old.example", node.baseUrl)
        assertEquals(TtsNode.Health.OK, node.health)
        assertEquals(1234L, node.lastChecked)
        assertTrue(node.keyless)
        assertEquals("zh-CN-XiaoxiaoNeural", node.defaultVoice)
        assertEquals(42, node.voiceCount)
        assertEquals(3, node.failCount)
        assertEquals(9999L, node.cooldownUntil)
        assertTrue(node.disabled)
        assertEquals(ApiVersion.V1, node.apiVersion)
        assertEquals(321L, node.lastSpeedMs)
        assertEquals(456L, node.lastSpeedAt)
    }

    @Test
    fun `已有同 URL 节点空白元信息与空密钥保留旧值`() {
        val node = mergeSavedNode(
            existing = runtimeState,
            url = "http://old.example",
            label = "  ",
            apiKey = null,
            group = "",
            newId = { "unused-id" },
        )

        assertEquals(runtimeState, node)
    }

    @Test
    fun `批量保存批内重复 URL 最后一条生效并共用同一 ID`() {
        var seq = 0
        val nodes = mergeSavedNodes(
            existing = emptyList(),
            drafts = listOf(
                NodeDraft(url = "http://dup.example/", label = "第一条", apiKey = "k1", group = "组一"),
                NodeDraft(url = "http://other.example", label = "其他", apiKey = null, group = "组二"),
                NodeDraft(url = "http://dup.example", label = "最后一条", apiKey = "k2", group = "组三"),
            ),
            newId = { "id-${++seq}" },
        )

        assertEquals(listOf("id-1", "id-2"), nodes.map { it.id })
        assertEquals(listOf("http://dup.example", "http://other.example"), nodes.map { it.baseUrl })
        assertEquals(2, nodes.size)
        val dup = nodes.first { it.baseUrl == "http://dup.example" }
        assertEquals("最后一条", dup.label)
        assertEquals("k2", dup.apiKey)
        assertEquals("组三", dup.group)
        assertEquals(TtsNode.Health.UNKNOWN, dup.health)
    }

    @Test
    fun `批量保存已有 URL 复用 ID 并保留运行期状态`() {
        val nodes = mergeSavedNodes(
            existing = listOf(runtimeState),
            drafts = listOf(
                NodeDraft(url = "http://old.example/", label = "改名", apiKey = null, group = "默认"),
                NodeDraft(url = "http://new.example", label = "", apiKey = "fresh", group = "默认"),
            ),
            newId = { "new-id" },
        )

        assertEquals(2, nodes.size)
        val old = nodes.first { it.baseUrl == "http://old.example" }
        assertEquals("keep-id", old.id)
        assertEquals("改名", old.label)
        assertEquals("默认", old.group)
        assertEquals("old-key", old.apiKey)
        assertEquals(TtsNode.Health.OK, old.health)
        assertEquals(3, old.failCount)
        assertEquals(9999L, old.cooldownUntil)
        assertTrue(old.disabled)
        assertEquals(321L, old.lastSpeedMs)
        val fresh = nodes.first { it.baseUrl == "http://new.example" }
        assertEquals("new-id", fresh.id)
        assertEquals("fresh", fresh.apiKey)
        assertEquals(TtsNode.Health.UNKNOWN, fresh.health)
    }
}
