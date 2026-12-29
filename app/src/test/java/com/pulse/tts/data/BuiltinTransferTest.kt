package com.pulse.tts.data

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BuiltinTransferTest {

    private val builtin = builtinNode()
    private val normal = TtsNode(
        id = "n1",
        baseUrl = "https://a.example.com/tts",
        label = "普通节点",
        group = "默认",
    )

    @Test
    fun `导出排除内置节点且计数为过滤后的数量`() {
        val json = exportNodesJson(listOf(builtin, normal), AppSettings(), "2026-12-29T00:00:00Z")
        val root = Json.parseToJsonElement(json).jsonObject
        assertEquals(1, root["count"]!!.jsonPrimitive.content.toInt())
        val nodes = root["nodes"]!!.jsonArray
        assertEquals(1, nodes.size)
        assertEquals(
            "https://a.example.com/tts",
            nodes[0].jsonObject["url"]!!.jsonPrimitive.content,
        )
        assertFalse(json.contains(BUILTIN_NODE_URL))
    }

    @Test
    fun `仅内置节点时导出为空列表`() {
        val json = exportNodesJson(listOf(builtin), AppSettings(), "2026-12-29T00:00:00Z")
        val root = Json.parseToJsonElement(json).jsonObject
        assertEquals(0, root["count"]!!.jsonPrimitive.content.toInt())
        assertTrue(root["nodes"]!!.jsonArray.isEmpty())
    }

    @Test
    fun `导入遇到内置占位地址按非法地址忽略`() {
        val settings = AppJson.encodeToString(AppSettings.serializer(), AppSettings())
        val bundle = "{\"version\":1,\"exportedAt\":\"x\",\"count\":1,\"settings\":$settings," +
            "\"nodes\":[{\"name\":\"内置兜底\",\"url\":\"$BUILTIN_NODE_URL\"," +
            "\"group\":\"内置\",\"health\":\"UNKNOWN\",\"keyless\":true}]}"
        assertTrue(parseNodeBundle(bundle).drafts.isEmpty())
        assertTrue(parseNodeImport("$BUILTIN_NODE_URL|内置兜底|内置").isEmpty())
    }

    @Test
    fun `音色刷新候选排除内置与停用节点`() {
        val disabled = TtsNode(id = "off", baseUrl = "https://off.example.com", disabled = true)
        val selected = selectVoiceSourceNodes(listOf(builtin, normal, disabled))
        assertEquals(listOf("n1"), selected.map { it.id })
    }

    private fun callLog(nodeUrl: String, fromNode: String? = null) = CallLog(
        nodeUrl = nodeUrl,
        mode = CallMode.AUTO,
        textLen = 2,
        attempt = 1,
        success = true,
        latencyMs = 120,
        fromNode = fromNode,
        textPreview = "你好",
    )

    @Test
    fun `日志复制文本与导出把内置占位地址显示为内置兜底`() {
        val log = callLog(BUILTIN_NODE_URL, BUILTIN_NODE_URL)
        val text = formatLogForCopy(log)
        assertTrue(text.contains("节点：内置兜底"))
        assertTrue(text.contains("切换来源：内置兜底"))
        assertFalse(text.contains("builtin://"))

        val exported = exportLogsJson(listOf(log), "2026-12-29T00:00:00Z")
        assertTrue(exported.contains("\"nodeUrl\": \"内置兜底\""))
        assertTrue(exported.contains("\"fromNode\": \"内置兜底\""))
        assertFalse(exported.contains("builtin://"))
    }

    @Test
    fun `普通地址日志保持原样显示`() {
        val url = "https://a.example.com/tts"
        val text = formatLogForCopy(callLog(url, "https://b.example.com"))
        assertTrue(text.contains("节点：$url"))
        assertTrue(text.contains("切换来源：https://b.example.com"))
    }
}
