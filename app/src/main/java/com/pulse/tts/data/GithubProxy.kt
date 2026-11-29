package com.pulse.tts.data

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

/** 内置加速源。[note] 只写稳定属性，不写实测耗时。 */
data class BuiltInGithubProxy(val url: String, val note: String)

val BUILT_IN_GITHUB_PROXIES: List<BuiltInGithubProxy> = listOf(
    BuiltInGithubProxy("https://gh-proxy.com/", "清单与下载较快"),
    BuiltInGithubProxy("https://gh-proxy.cc/", "下载快，清单偏慢"),
    BuiltInGithubProxy("https://gh-proxy.org/", "备用，速度中等"),
    BuiltInGithubProxy("https://ghfast.top/", "备用，不支持 API 列表"),
)

/** 用户最多保存的加速地址数量。 */
const val MAX_GITHUB_PROXIES = 10

/** 测速观察结果，只存在于内存。 */
sealed interface ProxyProbe {
    data object Testing : ProxyProbe
    data class Ok(val ms: Long) : ProxyProbe
    data class Failed(val reason: String) : ProxyProbe
}

/** 加速地址是否可接受：留空表示直连，否则只接受 http(s)。 */
fun isValidGithubProxy(raw: String): Boolean {
    val text = raw.trim()
    if (text.isEmpty()) return true
    val scheme = when {
        text.startsWith("https://", ignoreCase = true) -> "https://"
        text.startsWith("http://", ignoreCase = true) -> "http://"
        else -> return false
    }
    val rest = text.substring(scheme.length)
    return rest.isNotBlank() && rest.none { it.isWhitespace() }
}

/**
 * 规范化加速地址：留空返回空串，非法返回 null，合法时补尾部斜杠。
 */
fun normalizeGithubProxy(raw: String): String? {
    val text = raw.trim()
    if (text.isEmpty()) return ""
    if (!isValidGithubProxy(text)) return null
    return if (text.endsWith("/")) text else "$text/"
}

/**
 * 代理前缀拼接：`https://ghproxy.net/` + `https://github.com/...`
 * 留空代理原样返回，供直连场景复用。
 */
fun buildProxiedUrl(proxy: String, url: String): String {
    val prefix = proxy.trim().removeTrailingSlash()
    return if (prefix.isEmpty()) url else "$prefix/$url"
}

/** 去重键：忽略尾斜杠，scheme 与 host 大小写不敏感，路径保持原样。 */
internal fun githubProxyKey(normalized: String): String {
    val trimmed = normalized.trim().removeTrailingSlash()
    val schemeEnd = trimmed.indexOf("://")
    if (schemeEnd < 0) return trimmed.lowercase()
    val scheme = trimmed.substring(0, schemeEnd).lowercase()
    val rest = trimmed.substring(schemeEnd + 3)
    val slash = rest.indexOf('/')
    if (slash < 0) return "$scheme://${rest.lowercase()}"
    val host = rest.substring(0, slash).lowercase()
    val path = rest.substring(slash).removeTrailingSlash()
    return "$scheme://$host$path"
}

/** 校验、归一化、去重并截断到 [MAX_GITHUB_PROXIES]。 */
fun normalizeGithubProxyList(raw: List<String>): List<String> {
    val seen = mutableSetOf<String>()
    val result = mutableListOf<String>()
    for (item in raw) {
        if (result.size >= MAX_GITHUB_PROXIES) break
        val normalized = normalizeGithubProxy(item) ?: continue
        if (normalized.isBlank()) continue
        if (seen.add(githubProxyKey(normalized))) result += normalized
    }
    return result
}

internal fun hostOf(url: String): String? = url.trim().toHttpUrlOrNull()?.host

internal fun isGithubApiUrl(url: String): Boolean =
    hostOf(url)?.equals("api.github.com", ignoreCase = true) == true

/**
 * 生成请求候选：API 直连优先（多数加速源不代理 api.github.com），
 * 其余代理按用户顺序在前、直连兜底。
 */
fun candidateUrls(proxies: List<String>, url: String): List<String> {
    val list = normalizeGithubProxyList(proxies)
    if (list.isEmpty()) return listOf(url)
    val proxied = list.map { buildProxiedUrl(it, url) }
    return if (isGithubApiUrl(url)) listOf(url) + proxied else proxied + url
}

fun githubProxySummary(count: Int): String =
    if (count <= 0) "直连" else "$count 个地址"
