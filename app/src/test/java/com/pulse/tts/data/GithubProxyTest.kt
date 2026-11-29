package com.pulse.tts.data

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GithubProxyTest {

    @Test
    fun `空与非字符串输入被丢弃`() {
        assertEquals(emptyList<String>(), normalizeGithubProxyList(emptyList()))
        assertEquals(emptyList<String>(), normalizeGithubProxyList(listOf("", "   ")))
        assertEquals(emptyList<String>(), normalizeGithubProxyList(listOf("ftp://a.com", "ghproxy.net")))
    }

    @Test
    fun `补齐尾部斜杠并保留路径`() {
        assertEquals(
            listOf("https://a.com/", "https://b.com/gh/"),
            normalizeGithubProxyList(listOf(" https://a.com ", "https://b.com/gh")),
        )
    }

    @Test
    fun `同前缀大小写与尾斜杠视为重复`() {
        assertEquals(
            listOf("https://GHProxy.com/"),
            normalizeGithubProxyList(
                listOf("https://GHProxy.com/", "https://ghproxy.com", " https://ghproxy.com/ "),
            ),
        )
    }

    @Test
    fun `同主机不同路径不合并`() {
        assertEquals(
            listOf("https://a.com/", "https://a.com/gh/"),
            normalizeGithubProxyList(listOf("https://a.com/", "https://a.com/gh/")),
        )
    }

    @Test
    fun `超过上限截断`() {
        val many = (0 until 15).map { "https://p$it.com/" }
        assertEquals(MAX_GITHUB_PROXIES, normalizeGithubProxyList(many).size)
    }

    @Test
    fun `无代理只有直连`() {
        assertEquals(
            listOf("https://github.com/a"),
            candidateUrls(emptyList(), "https://github.com/a"),
        )
    }

    @Test
    fun `普通地址代理优先直连兜底`() {
        assertEquals(
            listOf(
                "https://p1.com/https://github.com/a",
                "https://p2.com/https://github.com/a",
                "https://github.com/a",
            ),
            candidateUrls(listOf("https://p1.com/", "https://p2.com/"), "https://github.com/a"),
        )
    }

    @Test
    fun `API 地址直连优先`() {
        assertEquals(
            listOf(
                "https://api.github.com/repos/x",
                "https://p1.com/https://api.github.com/repos/x",
            ),
            candidateUrls(listOf("https://p1.com/"), "https://api.github.com/repos/x"),
        )
    }

    @Test
    fun `摘要文案`() {
        assertEquals("直连", githubProxySummary(0))
        assertEquals("1 个地址", githubProxySummary(1))
        assertEquals("3 个地址", githubProxySummary(3))
    }

    @Test
    fun `内置源全部合法且带主机名`() {
        assertEquals(4, BUILT_IN_GITHUB_PROXIES.size)
        BUILT_IN_GITHUB_PROXIES.forEach { source ->
            assertEquals(source.url, normalizeGithubProxy(source.url))
            assertTrue(hostOf(source.url)!!.isNotBlank())
            assertTrue(source.note.isNotBlank())
        }
    }

    @Test
    fun `旧校验函数保持行为`() {
        assertTrue(isValidGithubProxy(""))
        assertFalse(isValidGithubProxy("https://a b.com"))
        assertNull(normalizeGithubProxy("ftp://a.com"))
    }

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        encodeDefaults = true
    }

    @Test
    fun `旧单地址迁移为列表`() {
        val decoded = decodeAppSettings(json, """{"githubProxy":"https://ghproxy.net"}""")
        assertEquals(listOf("https://ghproxy.net/"), decoded!!.githubProxies)
    }

    @Test
    fun `旧地址为空时迁移为空列表`() {
        val decoded = decodeAppSettings(json, """{"githubProxy":"  "}""")
        assertEquals(emptyList<String>(), decoded!!.githubProxies)
    }

    @Test
    fun `旧地址非法时丢弃`() {
        val decoded = decodeAppSettings(json, """{"githubProxy":"ftp://a.com"}""")
        assertEquals(emptyList<String>(), decoded!!.githubProxies)
    }

    @Test
    fun `新列表存在时不读旧键`() {
        val raw = """{"githubProxy":"https://old.com/","githubProxies":["https://new.com/"]}"""
        val decoded = decodeAppSettings(json, raw)
        assertEquals(listOf("https://new.com/"), decoded!!.githubProxies)
    }

    @Test
    fun `同时含旧主题与旧地址时两者都迁移`() {
        val raw = """{"theme":"DARK","githubProxy":"https://ghproxy.net/"}"""
        val decoded = decodeAppSettings(json, raw)!!
        assertEquals(ThemeStyle.DARK, decoded.themeStyle)
        assertEquals(listOf("https://ghproxy.net/"), decoded.githubProxies)
    }

    @Test
    fun `新配置的列表也会归一化去重`() {
        val raw = """{"githubProxies":["https://A.com","https://a.com/","ftp://b.com"]}"""
        assertEquals(listOf("https://A.com/"), decodeAppSettings(json, raw)!!.githubProxies)
    }
}
