package com.pulse.tts.data.lansync

import com.pulse.tts.data.BUILTIN_NODE_URL
import com.pulse.tts.data.TtsNode
import com.pulse.tts.data.builtinNode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BuiltinSyncTest {

    @Test
    fun `同步节点列表排除内置节点`() {
        val nodes = listOf(
            TtsNode(id = "a", baseUrl = "https://a.example.com"),
            builtinNode(),
        )

        val synced = toSyncedNodes(nodes)

        assertEquals(listOf("https://a.example.com"), synced.map { it.url })
        assertTrue(synced.none { it.url == BUILTIN_NODE_URL })
    }

    @Test
    fun `收到的内置占位地址按非法地址跳过`() {
        val local = listOf(TtsNode(id = "local", baseUrl = "https://local.example.com"))
        val remote = listOf(
            SyncedNode(url = BUILTIN_NODE_URL, label = "内置兜底"),
            SyncedNode(url = "https://remote.example.com", label = "远端"),
        )

        val (nodes, stats) = mergeSyncedNodes(local, remote)

        assertEquals(MergeStats(added = 1, updated = 0, skipped = 1, total = 1), stats)
        assertEquals(
            listOf("https://local.example.com", "https://remote.example.com"),
            nodes.map { it.baseUrl },
        )
    }
}
