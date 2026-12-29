package org.lineageos.pcnetwork.core

/**
 * The WireGuard tunnels' plain logic: names, the uid ranges a tunnel covers, the files pc-netctl.sh reads to set up
 * the kernel's interface, and the peers' status it writes back. The wg-quick file itself is parsed by WireGuard's
 * own classes (wireguard-config) in src/.
 */
object TunnelNames {
    // A file name in the system user's files: letters, digits and - _ . = +, starting with a letter or a digit.
    private val VALID = Regex("^[A-Za-z0-9][A-Za-z0-9_=+.-]{0,31}$")

    fun isValid(name: String): Boolean = VALID.matches(name)

    /** A valid name made of [text] (a file's name without .conf), or "wg" when nothing usable is left. */
    fun fromText(text: String): String =
        text.substringBeforeLast(".conf").filter { it.isLetterOrDigit() && it.code < 128 || it in "_=+.-" }
            .dropWhile { !it.isLetterOrDigit() }.take(32).ifEmpty { "wg" }
}

/** The uids a tunnel covers, the same ranges the system's VPNs use (Vpn.addUserToRanges). */
object VpnUids {
    const val PER_USER_RANGE = 100_000

    fun userRange(userId: Int): IntRange = userId * PER_USER_RANGE until (userId + 1) * PER_USER_RANGE

    /**
     * Only [included] when it is not empty, otherwise every uid of [userId] but [excluded] and [exempt] (the
     * manager's own uid, whose sockets reach the server). Uids of other users are ignored.
     */
    fun build(userId: Int, included: Collection<Int>, excluded: Collection<Int>, exempt: Collection<Int> = emptyList()): List<IntRange> {
        val user = userRange(userId)
        val chosen = included.filter { it in user && it !in exempt }
        return toRanges(chosen).takeIf { included.isNotEmpty() } ?: subtract(user, excluded + exempt)
    }

    /** What "block connections without VPN" blocks: the tunnel's uids without uid 0, the kernel's own sockets. */
    fun buildLockdown(ranges: List<IntRange>): List<IntRange> =
        ranges.flatMap { range -> subtract(range, listOf(0)) }

    // Consecutive uids become one range.
    private fun toRanges(uids: Collection<Int>): List<IntRange> {
        val sorted = uids.distinct().sorted()
        val starts = sorted.indices.filter { it == 0 || sorted[it] != sorted[it - 1] + 1 }
        return starts.mapIndexed { n, start -> sorted[start]..sorted[(starts.getOrNull(n + 1) ?: sorted.size) - 1] }
    }

    private fun subtract(range: IntRange, holes: Collection<Int>): List<IntRange> {
        val cuts = holes.filter { it in range }.distinct().sorted()
        val starts = listOf(range.first) + cuts.map { it + 1 }
        val ends = cuts.map { it - 1 } + range.last
        return starts.zip(ends).map { (start, end) -> start..end }.filterNot { it.isEmpty() }
    }
}

/** One peer, with its endpoint already resolved to an address ("203.0.113.5:51820", "[2001:db8::1]:51820"). */
data class TunnelPeer(
    val publicKey: String,
    val presharedKey: String?,
    val endpoint: String?,
    val allowedIps: List<String>,
    val keepaliveSeconds: Int?,
)

/** What the kernel's interface needs: keys in base64, addresses as "10.0.0.2/32". */
data class TunnelSetup(
    val privateKey: String,
    val listenPort: Int?,
    val mtu: Int?,
    val addresses: List<String>,
    val peers: List<TunnelPeer>,
)

/** The files the system user's process hands to pc-netctl.sh (wgup) in /data/misc/pcnet. */
object WgFiles {
    /** The kernel interface of the tunnel: one tunnel at a time on the device. */
    const val INTERFACE = "wg0"

    /** WireGuard's own default (the kernel's and wg-quick's when nothing is measured). */
    const val DEFAULT_MTU = 1420

    /**
     * The mark of the tunnel's own UDP packets, so they leave through the real network and never through the tunnel:
     * netd's protectedFromVpn bit (0x20000, what VpnService.protect() sets) skips the VPN's rules, and the system
     * permission bits (0xc0000) with no network id match netd's rule for the default network, which asks for them
     * (RouteController::modifyDefaultNetwork). So the packets follow whichever network is the default.
     */
    const val FWMARK = "0xe0000"

    /** wg(8) setconf: the interface's key, port and mark, then the peers. */
    fun buildConf(setup: TunnelSetup): String = buildString {
        appendLine("[Interface]")
        appendLine("PrivateKey = ${setup.privateKey}")
        setup.listenPort?.let { appendLine("ListenPort = $it") }
        appendLine("FwMark = $FWMARK")
        setup.peers.forEach { peer -> append(buildPeer(peer)) }
    }

    /** "mtu N", then "addr4 A/N" or "addr6 A/N" per address. */
    fun buildLink(setup: TunnelSetup): String = buildString {
        appendLine("mtu ${setup.mtu ?: DEFAULT_MTU}")
        setup.addresses.forEach { address -> appendLine("${familyOf(address)} $address") }
    }

    private fun buildPeer(peer: TunnelPeer): String = buildString {
        appendLine()
        appendLine("[Peer]")
        appendLine("PublicKey = ${peer.publicKey}")
        peer.presharedKey?.let { appendLine("PresharedKey = $it") }
        peer.endpoint?.let { appendLine("Endpoint = $it") }
        peer.allowedIps.takeIf { it.isNotEmpty() }?.let { appendLine("AllowedIPs = ${it.joinToString(", ")}") }
        peer.keepaliveSeconds?.takeIf { it > 0 }?.let { appendLine("PersistentKeepalive = $it") }
    }

    private fun familyOf(address: String): String = "addr6".takeIf { ':' in address } ?: "addr4"
}

/** A peer as the kernel reports it: the last handshake (seconds since 1970, 0 for never) and the bytes so far. */
data class PeerStatus(
    val publicKey: String,
    val endpoint: String?,
    val handshakeEpochSeconds: Long,
    val receivedBytes: Long,
    val sentBytes: Long,
)

/** `wg show wg0 dump` without its first line (the interface's, with the private key): one line per peer. */
object WgDump {
    private const val FIELDS = 8

    fun parse(text: String): List<PeerStatus> =
        text.lineSequence().map { it.split('\t') }.filter { it.size == FIELDS }.map { fields ->
            PeerStatus(
                publicKey = fields[0],
                endpoint = fields[2].takeIf { it != NONE },
                handshakeEpochSeconds = fields[4].toLongOrNull() ?: 0L,
                receivedBytes = fields[5].toLongOrNull() ?: 0L,
                sentBytes = fields[6].toLongOrNull() ?: 0L,
            )
        }.toList()

    private const val NONE = "(none)"
}

/** Where the tunnel of a user is. The failures say which step stopped it. */
enum class TunnelPhase {
    DOWN,
    CONNECTING,
    UP,

    /** The saved file no longer reads as a WireGuard configuration. */
    FAILED_CONFIG,

    /** A server's name did not resolve (no network, or a wrong name). */
    FAILED_ENDPOINT,

    /** The system could not set up the interface or the network. */
    FAILED_START,
    ;

    val isFailure: Boolean get() = name.startsWith("FAILED_")

    companion object {
        fun parse(text: String?): TunnelPhase = entries.firstOrNull { it.name == text } ?: DOWN
    }
}
