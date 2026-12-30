package com.cinewall.tv.data

import com.google.gson.JsonParser
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL

/**
 * DNS over HTTPS 解析。
 *
 * 为什么必须要有它：平板所在网络的 DNS 被污染，同一个域名会给出**错误但连通**的地址——
 * 实测同一台平板把 `api.ukuapi.com` 解到 `108.160.166.62`、`caiji.dyttzyapi.com` 解到
 * `199.59.150.43`，连上去必定 10s 超时；换 UDP 直问 223.5.5.5 拿到的还是 108.160.x
 * （53 端口同样被劫持）。只有走 HTTPS 的查询才拿得到真实地址（doh.pub 给出
 * `23.225.145.238` / Cloudflare Anycast 段）。
 *
 * 端点选型：`1.1.1.1` 与 `223.5.5.5` 是 IP 直连，不依赖系统 DNS；`doh.pub` 作首选是因为
 * 国内可达性最好。三个都失败才返回空，交由上层继续兜底。
 */
internal object DohDns {

    private val endpoints = listOf(
        "https://doh.pub/dns-query?name=%s&type=A",
        "https://1.1.1.1/dns-query?name=%s&type=A",
        "https://223.5.5.5/resolve?name=%s&type=A"
    )

    fun lookup(host: String): List<InetAddress> {
        if (host.isBlank()) return emptyList()
        for (fmt in endpoints) {
            val answer = runCatching { query(fmt.format(host)) }.getOrNull()
            if (!answer.isNullOrEmpty()) return answer
        }
        // A 记录为空时再问 AAAA（部分站点只有 v6）
        for (fmt in endpoints) {
            val ipv6 = fmt.replace("type=A", "type=AAAA")
            val answer = runCatching { query(ipv6.format(host)) }.getOrNull()
            if (!answer.isNullOrEmpty()) return answer
        }
        return emptyList()
    }

    private fun query(url: String): List<InetAddress> {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 4000
            readTimeout = 4000
            requestMethod = "GET"
            setRequestProperty("accept", "application/dns-json")
        }
        return try {
            if (conn.responseCode !in 200..299) return emptyList()
            val text = conn.inputStream.bufferedReader().use { it.readText() }
            parse(text)
        } finally {
            conn.disconnect()
        }
    }

    private fun parse(json: String): List<InetAddress> {
        val root = runCatching { JsonParser.parseString(json) }.getOrNull() ?: return emptyList()
        val answers = root.asJsonObject.getAsJsonArray("Answer") ?: return emptyList()
        return answers.mapNotNull { element ->
            if (!element.isJsonObject) return@mapNotNull null
            val o = element.asJsonObject
            val type = o.get("type")?.asInt ?: 0
            if (type != 1 && type != 28) return@mapNotNull null
            val data = o.get("data")?.asString?.trim().orEmpty()
            if (data.isEmpty()) return@mapNotNull null
            runCatching { InetAddress.getByName(data) }.getOrNull()
        }
    }
}
