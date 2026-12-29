package org.lineageos.pcnetwork.vpn

import com.wireguard.config.BadConfigException
import com.wireguard.config.Config
import com.wireguard.crypto.Key
import com.wireguard.crypto.KeyPair
import org.lineageos.pcnetwork.core.AppScope
import org.lineageos.pcnetwork.core.PeerDraft
import org.lineageos.pcnetwork.core.TunnelDraft

/** Between WireGuard's Config and the editor's fields, and the keys the editor makes and shows. */
object TunnelDrafts {
    /** A new tunnel: a fresh private key and one empty peer. */
    fun createNew(name: String): TunnelDraft = TunnelDraft(name = name, privateKey = KeyPair().privateKey.toBase64())

    fun fromConfig(name: String, config: Config): TunnelDraft {
        val face = config.`interface`
        val scope = listOf(
            AppScope.ONLY to face.includedApplications,
            AppScope.EXCEPT to face.excludedApplications,
        ).firstOrNull { it.second.isNotEmpty() }
        return TunnelDraft(
            name = name,
            privateKey = face.keyPair.privateKey.toBase64(),
            addresses = face.addresses.joinToString(", "),
            dns = (face.dnsServers.map { it.hostAddress.orEmpty() } + face.dnsSearchDomains).joinToString(", "),
            listenPort = face.listenPort.map { it.toString() }.orElse(""),
            mtu = face.mtu.map { it.toString() }.orElse(""),
            appScope = scope?.first ?: AppScope.ALL,
            packages = scope?.second.orEmpty().toSet(),
            peers = config.peers.map { peer ->
                PeerDraft(
                    publicKey = peer.publicKey.toBase64(),
                    presharedKey = peer.preSharedKey.map { it.toBase64() }.orElse(""),
                    endpoint = peer.endpoint.map { it.toString() }.orElse(""),
                    allowedIps = peer.allowedIps.joinToString(", "),
                    keepalive = peer.persistentKeepalive.map { it.toString() }.orElse(""),
                )
            },
        )
    }

    /** The public key of [privateKey] (base64), to give to the server; null while the text is not a key. */
    fun findPublicKey(privateKey: String): String? =
        runCatching { KeyPair(Key.fromBase64(privateKey.trim())).publicKey.toBase64() }.getOrNull()

    fun generatePrivateKey(): String = KeyPair().privateKey.toBase64()

    /** Which field the parser stopped at, or null when it stopped somewhere else (the file's layout). */
    fun findBadField(problem: Throwable?): BadConfigException.Location? =
        (problem as? BadConfigException)?.location?.takeIf { it != BadConfigException.Location.TOP_LEVEL }
}
