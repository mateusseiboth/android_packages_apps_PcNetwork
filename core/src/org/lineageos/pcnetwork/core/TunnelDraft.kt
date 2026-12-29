package org.lineageos.pcnetwork.core

/** Which apps a tunnel carries: every app, only the chosen ones, or every app but the chosen ones. */
enum class AppScope(val key: String?) {
    ALL(null),
    ONLY("IncludedApplications"),
    EXCEPT("ExcludedApplications"),
}

/** One peer as the editor shows it: the texts of its fields. */
data class PeerDraft(
    val publicKey: String = "",
    val presharedKey: String = "",
    val endpoint: String = "",
    val allowedIps: String = "0.0.0.0/0, ::/0",
    val keepalive: String = "",
)

/**
 * A tunnel as the editor shows it: the texts of its fields, written back as a wg-quick file (the format of .conf
 * files and QR codes). WireGuard's parser checks the result before it is saved.
 */
data class TunnelDraft(
    val name: String = "",
    val privateKey: String = "",
    val addresses: String = "",
    val dns: String = "",
    val listenPort: String = "",
    val mtu: String = "",
    val appScope: AppScope = AppScope.ALL,
    val packages: Set<String> = emptySet(),
    val peers: List<PeerDraft> = listOf(PeerDraft()),
) {
    fun buildText(): String = buildString {
        appendLine("[Interface]")
        appendField("PrivateKey", privateKey)
        appendField("Address", addresses)
        appendField("DNS", dns)
        appendField("ListenPort", listenPort)
        appendField("MTU", mtu)
        appScope.key?.let { key -> appendField(key, packages.sorted().joinToString(", ")) }
        peers.forEach { peer ->
            appendLine()
            appendLine("[Peer]")
            appendField("PublicKey", peer.publicKey)
            appendField("PresharedKey", peer.presharedKey)
            appendField("AllowedIPs", peer.allowedIps)
            appendField("Endpoint", peer.endpoint)
            appendField("PersistentKeepalive", peer.keepalive)
        }
    }

    private fun StringBuilder.appendField(key: String, value: String) {
        value.trim().takeIf { it.isNotEmpty() }?.let { appendLine("$key = $it") }
    }
}
