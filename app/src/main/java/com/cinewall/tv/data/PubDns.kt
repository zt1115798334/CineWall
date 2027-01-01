package com.cinewall.tv.data

import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import kotlin.random.Random

/**
 * 公共 DNS 兜底。
 *
 * 为什么需要它：电视盒子的系统 DNS 经常被污染或干脆解不了 `.cf` 这类域名——
 * 实测在盒子上 `fty.xxooo.cf`、`cdn.qiaoji8.com`、`gh-proxy.net` 全是
 * `Unable to resolve host ...: No address associated with hostname`，
 * 而同样地址在电脑上正常。这类失败跟站点无关，换一台 DNS 就能解决。
 *
 * 做法：系统解析失败时，直接用 UDP 向 223.5.5.5 / 119.29.29.29 / 8.8.8.8 发 A（必要时 AAAA）查询。
 * 不引入任何第三方库，只解析需要用到的两段（answer 区的 A/AAAA 记录）。
 */
internal object PubDns {

    /**
     * 只列国内可达的公共 DNS，顺序就是优先级。
     * 1.1.1.1 / 8.8.8.8 在境内大量网络里被拦，排进列表等于每次解析先白等 3 秒。
     */
    private val servers = listOf("223.5.5.5", "119.29.29.29", "114.114.114.114")

    /** 单台等待上限：弱网 1.2s 足够拿到应答，3s 会让一次解析吃掉十几秒。 */
    private const val SO_TIMEOUT_MS = 1200

    fun lookup(host: String): List<InetAddress> {
        if (host.isBlank()) return emptyList()
        for (server in servers.take(2)) {
            val a = runCatching { query(server, host, 1) }.getOrNull()
            if (!a.isNullOrEmpty()) return a
        }
        for (server in servers.take(1)) {
            val aaaa = runCatching { query(server, host, 28) }.getOrNull()
            if (!aaaa.isNullOrEmpty()) return aaaa
        }
        return emptyList()
    }

    private fun query(server: String, host: String, qtype: Int): List<InetAddress> {
        val id = Random.nextInt(1, 0xFFFF)
        val payload = buildQuery(id, host, qtype)
        DatagramSocket().use { socket ->
            socket.soTimeout = SO_TIMEOUT_MS
            socket.send(DatagramPacket(payload, payload.size, InetAddress.getByName(server), 53))
            val buffer = ByteArray(2048)
            val packet = DatagramPacket(buffer, buffer.size)
            socket.receive(packet)
            return parseAnswers(packet.data, packet.length, id)
        }
    }

    private fun buildQuery(id: Int, host: String, qtype: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        out.write(id shr 8); out.write(id and 0xFF)
        out.write(0x01); out.write(0x00) // 标准查询，期望递归
        repeat(8) { out.write(0) }        // qdcount/ancount/nscount/arcount 共 8 字节，qdcount 下面补
        val labels = host.split('.')
        for (label in labels) {
            out.write(label.length)
            label.forEach { out.write(it.code) }
        }
        out.write(0)
        out.write(qtype shr 8); out.write(qtype and 0xFF)
        out.write(0); out.write(1) // IN
        val bytes = out.toByteArray()
        bytes[4] = 0; bytes[5] = 1 // qdcount = 1
        return bytes
    }

    private fun parseAnswers(data: ByteArray, length: Int, id: Int): List<InetAddress> {
        if (length < 12) return emptyList()
        if ((data[0].toInt() and 0xFF) != (id shr 8) ||
            (data[1].toInt() and 0xFF) != (id and 0xFF)
        ) return emptyList()
        val ancount = ((data[6].toInt() and 0xFF) shl 8) or (data[7].toInt() and 0xFF)
        if (ancount <= 0) return emptyList()

        var offset = 12
        offset = skipName(data, offset, length) // question 的 qname
        offset += 4                              // qtype + qclass

        val result = mutableListOf<InetAddress>()
        repeat(ancount) {
            if (offset >= length) return result
            offset = skipName(data, offset, length) // answer 的 name（可能是压缩指针）
            if (offset + 10 > length) return result
            val type = ((data[offset].toInt() and 0xFF) shl 8) or (data[offset + 1].toInt() and 0xFF)
            val rdLength = ((data[offset + 8].toInt() and 0xFF) shl 8) or (data[offset + 9].toInt() and 0xFF)
            offset += 10
            if (offset + rdLength > length) return result
            when {
                type == 1 && rdLength == 4 -> {
                    val ip = ByteArray(4) { i -> data[offset + i] }
                    runCatching { InetAddress.getByAddress(ip) }.getOrNull()?.let { result += it }
                }
                type == 28 && rdLength == 16 -> {
                    val ip = ByteArray(16) { i -> data[offset + i] }
                    runCatching { InetAddress.getByAddress(ip) }.getOrNull()?.let { result += it }
                }
            }
            offset += rdLength
        }
        return result
    }

    /** 跳过域名（含 0xC0 压缩指针），返回下一个字段的偏移。 */
    private fun skipName(data: ByteArray, start: Int, length: Int): Int {
        var offset = start
        while (offset < length) {
            val len = data[offset].toInt() and 0xFF
            if (len == 0) return offset + 1
            if (len and 0xC0 == 0xC0) return offset + 2 // 指针即结尾
            offset += len + 1
        }
        return length
    }
}
