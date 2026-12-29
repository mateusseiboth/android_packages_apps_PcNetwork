package org.lineageos.pcnetwork.vpn

import android.content.Context
import android.net.IpPrefix
import android.net.LinkAddress
import android.net.LinkProperties
import android.net.NetworkAgent
import android.net.NetworkAgentConfig
import android.net.NetworkCapabilities
import android.net.NetworkScore
import android.net.RouteInfo
import android.net.VpnManager
import android.net.VpnTransportInfo
import android.os.Looper
import android.util.Range
import com.wireguard.config.Config
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import org.lineageos.pcnetwork.core.WgFiles

/**
 * The tunnel as the system sees it: a VPN network on the kernel's WireGuard interface, registered by this app
 * the way OEM VPNs are (VpnManager.TYPE_VPN_OEM, "created by OEM code through other means than VpnService"),
 * with the same capabilities, uid ranges and routes the system's own VPNs get (Vpn.agentConnect and
 * Vpn.makeLinkProperties in frameworks/base).
 */
object TunnelNetwork {
    // Vpn.VPN_DEFAULT_SCORE.
    private const val SCORE = 101
    private const val LOG_TAG = "PcNetworkVpn"

    /**
     * Registers the network; [onUnwanted] runs when the system drops it. The caller holds NETWORK_FACTORY
     * (platform signature).
     */
    fun register(context: Context, looper: Looper, session: String, ownUid: Int, ranges: List<IntRange>, config: Config, onUnwanted: () -> Unit): NetworkAgent {
        val agentConfig = NetworkAgentConfig.Builder()
            .setLegacyType(TYPE_VPN)
            .setLegacyTypeName("VPN")
            .setBypassableVpn(false)
            .setLegacyExtraInfo("VPN:WireGuard")
            .build()
        val agent = Agent(context, looper, buildCapabilities(session, ownUid, ranges), buildLinkProperties(config), agentConfig, onUnwanted)
        agent.register()
        agent.markConnected()
        return agent
    }

    private fun buildCapabilities(session: String, ownUid: Int, ranges: List<IntRange>): NetworkCapabilities =
        NetworkCapabilities.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_VPN)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VCN_MANAGED)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            // Metered when the network under it is (the system's rule for VPNs that do not say otherwise).
            .addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
            .setOwnerUid(ownUid)
            .setAdministratorUids(intArrayOf(ownUid))
            .setUids(ranges.map { Range(it.first, it.last) }.toSet())
            .setTransportInfo(VpnTransportInfo(VpnManager.TYPE_VPN_OEM, session, false, false))
            // No list: the tunnel runs over whichever network is the default.
            .setUnderlyingNetworks(null)
            .build()

    /** Addresses, a route per allowed range of every peer, DNS, MTU; a family the tunnel does not carry is unreachable. */
    private fun buildLinkProperties(config: Config): LinkProperties {
        val face = config.`interface`
        val addresses = face.addresses.map { LinkAddress(it.address, it.mask) }
        val routes = config.peers.flatMap { it.allowedIps }.distinct().map { RouteInfo(IpPrefix(it.address, it.mask), null, WgFiles.INTERFACE, RouteInfo.RTN_UNICAST) }
        val dns = face.dnsServers.toList()
        val used = addresses.map { it.address } + routes.map { it.destination.address } + dns
        val blocked = FAMILIES.filterNot { family -> used.any { family.isOf(it) } }
            .map { RouteInfo(IpPrefix(it.any, 0), null, null, RouteInfo.RTN_UNREACHABLE) }
        return LinkProperties().apply {
            interfaceName = WgFiles.INTERFACE
            addresses.forEach { addLinkAddress(it) }
            (routes + blocked).forEach { addRoute(it) }
            setDnsServers(dns)
            domains = face.dnsSearchDomains.joinToString(" ").ifEmpty { null }
            mtu = face.mtu.orElse(WgFiles.DEFAULT_MTU)
        }
    }

    private class Family(val any: InetAddress, val isOf: (InetAddress) -> Boolean)

    private val FAMILIES = listOf(
        Family(InetAddress.getByAddress(ByteArray(4))) { it is Inet4Address },
        Family(InetAddress.getByAddress(ByteArray(16))) { it is Inet6Address },
    )

    // ConnectivityManager.TYPE_VPN, deprecated in the API but what the system's VPNs still report.
    private const val TYPE_VPN = 17

    private class Agent(
        context: Context,
        looper: Looper,
        capabilities: NetworkCapabilities,
        properties: LinkProperties,
        config: NetworkAgentConfig,
        private val onUnwanted: () -> Unit,
    ) : NetworkAgent(context, looper, LOG_TAG, capabilities, properties, NetworkScore.Builder().setLegacyInt(SCORE).build(), config, null) {
        override fun onNetworkUnwanted() = onUnwanted()
    }
}
