package org.lineageos.pcnetwork.vpn

import com.wireguard.config.Config
import com.wireguard.config.Peer
import java.io.BufferedReader
import java.io.StringReader
import org.lineageos.pcnetwork.core.TunnelPeer
import org.lineageos.pcnetwork.core.TunnelSetup

/**
 * WireGuard's own parser and writer (wireguard-config, the tunnel library of wireguard-android) for the tunnels'
 * wg-quick files, the format of .conf files and of the QR codes servers hand out.
 */
object TunnelConfigs {
    fun parse(text: String): Config? = runCatching { Config.parse(BufferedReader(StringReader(text))) }.getOrNull()

    /** The parser's complaint about [text], or null when it reads. */
    fun findProblem(text: String): Throwable? = runCatching { Config.parse(BufferedReader(StringReader(text))) }.exceptionOrNull()

    /**
     * What the kernel's interface needs. Resolves the servers' names (network I/O, never on the main thread);
     * null when one does not resolve.
     */
    fun toSetup(config: Config): TunnelSetup? {
        val peers = config.peers.map { peer -> toPeer(peer) ?: return null }
        val face = config.`interface`
        return TunnelSetup(
            privateKey = face.keyPair.privateKey.toBase64(),
            listenPort = face.listenPort.orElse(null),
            mtu = face.mtu.orElse(null),
            addresses = face.addresses.map { it.toString() },
            peers = peers,
        )
    }

    // A peer with no endpoint (one that calls us) is fine; one whose server name does not resolve is not.
    private fun toPeer(peer: Peer): TunnelPeer? {
        val endpoint = peer.endpoint.orElse(null)
        val resolved = endpoint?.let { it.resolved.orElse(null) ?: return null }
        return TunnelPeer(
            publicKey = peer.publicKey.toBase64(),
            presharedKey = peer.preSharedKey.orElse(null)?.toBase64(),
            endpoint = resolved?.toString(),
            allowedIps = peer.allowedIps.map { it.toString() },
            keepaliveSeconds = peer.persistentKeepalive.orElse(null),
        )
    }
}
