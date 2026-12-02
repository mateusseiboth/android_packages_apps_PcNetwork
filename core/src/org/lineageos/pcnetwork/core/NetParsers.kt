package org.lineageos.pcnetwork.core

import java.net.InetAddress

object IpText {
    /** The same text for the same address, whatever wrote it (conntrack, /proc/net, a DNS event). */
    fun normalize(text: String): String {
        val literal = text.trim().substringBefore('%')
        val isLiteral = literal.isNotEmpty() && literal.all { it.isDigit() || it == '.' || it == ':' || it in 'a'..'f' || it in 'A'..'F' }
        if (!isLiteral) return literal.lowercase()
        return runCatching { InetAddress.getByName(literal).hostAddress ?: literal }.getOrDefault(literal)
    }

    fun isLoopback(text: String): Boolean =
        runCatching { InetAddress.getByName(text).isLoopbackAddress }.getOrDefault(false)

    fun isWildcard(text: String): Boolean =
        runCatching { InetAddress.getByName(text).isAnyLocalAddress }.getOrDefault(false)

    /** "0100007F" (IPv4) or 32 hex digits (IPv6) as /proc/net/tcp prints them: words in host (little endian) order. */
    fun fromProcHex(hex: String): String? {
        if (hex.length != 8 && hex.length != 32) return null
        val bytes = ByteArray(hex.length / 2)
        for (i in bytes.indices) {
            bytes[i] = hex.substring(i * 2, i * 2 + 2).toIntOrNull(16)?.toByte() ?: return null
        }
        for (word in 0 until bytes.size / 4) bytes.reverse(word * 4, word * 4 + 4)
        return runCatching { InetAddress.getByAddress(bytes).hostAddress }.getOrNull()
    }
}

/** One line of /proc/net/{tcp,tcp6,udp,udp6}: who (uid) holds the socket. */
data class SocketEntry(
    val protocol: String,
    val localIp: String,
    val localPort: Int,
    val remoteIp: String,
    val remotePort: Int,
    val stateCode: Int,
    val uid: Int,
)

object SocketTableParser {
    private const val TCP_LISTEN = 0x0A

    fun parse(protocol: String, text: String): List<SocketEntry> =
        text.lineSequence().drop(1).mapNotNull { parseLine(protocol, it) }.toList()

    fun isListening(entry: SocketEntry): Boolean = entry.protocol == "tcp" && entry.stateCode == TCP_LISTEN

    private fun parseLine(protocol: String, line: String): SocketEntry? {
        val fields = line.trim().split(Regex("\\s+"))
        if (fields.size < 8) return null
        val (localIp, localPort) = splitAddress(fields[1]) ?: return null
        val (remoteIp, remotePort) = splitAddress(fields[2]) ?: return null
        return SocketEntry(
            protocol, localIp, localPort, remoteIp, remotePort,
            fields[3].toIntOrNull(16) ?: return null,
            fields[7].toIntOrNull() ?: return null,
        )
    }

    private fun splitAddress(field: String): Pair<String, Int>? {
        val ip = IpText.fromProcHex(field.substringBefore(':')) ?: return null
        val port = field.substringAfter(':').toIntOrNull(16) ?: return null
        return ip to port
    }
}

/** One line of /proc/net/nf_conntrack. The counters need net.netfilter.nf_conntrack_acct=1. */
data class ConntrackEntry(
    val protocol: String,
    val state: String,
    val srcIp: String,
    val dstIp: String,
    val srcPort: Int,
    val dstPort: Int,
    val originBytes: Long,
    val replyBytes: Long,
)

object ConntrackParser {
    private val WORD = Regex("^[A-Z_]+$")

    fun parse(text: String): List<ConntrackEntry> = text.lineSequence().mapNotNull(::parseLine).toList()

    private fun parseLine(line: String): ConntrackEntry? {
        val tokens = line.trim().split(Regex("\\s+"))
        val protocol = tokens.getOrNull(2)?.takeIf { it == "tcp" || it == "udp" } ?: return null
        val sources = tokens.indices.filter { tokens[it].startsWith("src=") }
        val replyStart = sources.getOrNull(1) ?: return null
        val origin = readPairs(tokens.subList(0, replyStart))
        val reply = readPairs(tokens.subList(replyStart, tokens.size))
        return ConntrackEntry(
            protocol = protocol,
            state = tokens.firstOrNull { WORD.matches(it) } ?: "",
            srcIp = IpText.normalize(origin["src"] ?: return null),
            dstIp = IpText.normalize(origin["dst"] ?: return null),
            srcPort = origin["sport"]?.toIntOrNull() ?: 0,
            dstPort = origin["dport"]?.toIntOrNull() ?: 0,
            originBytes = origin["bytes"]?.toLongOrNull() ?: 0L,
            replyBytes = reply["bytes"]?.toLongOrNull() ?: 0L,
        )
    }

    // The first value of a key wins: an entry can repeat "src=" only in its reply half, which is read apart.
    private fun readPairs(tokens: List<String>): Map<String, String> =
        tokens.filter { it.contains('=') }
            .map { it.substringBefore('=') to it.substringAfter('=') }
            .reversed().toMap()
}

/** What pc-netctl.sh snap writes: sections "#tcp", "#tcp6", "#udp", "#udp6" and "#conntrack". */
data class Snapshot(val sockets: List<SocketEntry>, val conntrack: List<ConntrackEntry>)

object SnapshotParser {
    private val SOCKET_SECTIONS = setOf("tcp", "tcp6", "udp", "udp6")

    fun parse(text: String): Snapshot {
        val sections = splitSections(text)
        val sockets = SOCKET_SECTIONS.flatMap { name ->
            SocketTableParser.parse(name.removeSuffix("6"), sections[name].orEmpty())
        }
        return Snapshot(sockets, ConntrackParser.parse(sections["conntrack"].orEmpty()))
    }

    private fun splitSections(text: String): Map<String, String> {
        val result = LinkedHashMap<String, StringBuilder>()
        var current: StringBuilder? = null
        text.lineSequence().forEach { line ->
            if (line.startsWith("#")) current = StringBuilder().also { result[line.drop(1)] = it }
            else current?.append(line)?.append('\n')
        }
        return result.mapValues { it.value.toString() }
    }
}
