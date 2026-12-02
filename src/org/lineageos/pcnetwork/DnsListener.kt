package org.lineageos.pcnetwork

import android.net.IDnsResolver
import android.net.metrics.INetdEventListener
import android.os.IBinder
import android.os.ServiceManager
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.lineageos.pcnetwork.core.DnsLog

/**
 * Registers with the DNS resolver for its lookup events: the resolver reports every lookup with the app's
 * uid, the name and the addresses to each registered listener (ConnectivityService is another one).
 */
class DnsListener(private val log: DnsLog) : INetdEventListener.Stub() {
    // INetdEventListener is a stable AIDL interface: its stub asks the version and hash it was built with.
    override fun getInterfaceVersion(): Int = INetdEventListener.VERSION

    override fun getInterfaceHash(): String = INetdEventListener.HASH

    override fun onDnsEvent(
        netId: Int,
        eventType: Int,
        returnCode: Int,
        latencyMs: Int,
        hostname: String,
        ipAddresses: Array<String>,
        ipAddressesCount: Int,
        uid: Int,
    ) {
        log.record(uid, hostname, ipAddresses.toList(), System.currentTimeMillis(), returnCode == 0)
    }

    override fun onPrivateDnsValidationEvent(netId: Int, ipAddress: String, hostname: String, validated: Boolean) = Unit

    override fun onConnectEvent(netId: Int, error: Int, latencyMs: Int, ipAddr: String, port: Int, uid: Int) = Unit

    override fun onWakeupEvent(
        prefix: String,
        uid: Int,
        ethertype: Int,
        ipNextHeader: Int,
        dstHw: ByteArray,
        srcIp: String,
        dstIp: String,
        srcPort: Int,
        dstPort: Int,
        timestampNs: Long,
    ) = Unit

    override fun onTcpSocketStatsEvent(
        networkIds: IntArray,
        sentPackets: IntArray,
        lostPackets: IntArray,
        rttUs: IntArray,
        sentAckDiffMs: IntArray,
    ) = Unit

    override fun onNat64PrefixEvent(netId: Int, added: Boolean, prefixString: String, prefixLength: Int) = Unit

    /** Tries until the resolver is up, and again whenever it dies (the resolver restarts with netd). */
    fun keepRegistered(scope: CoroutineScope) {
        scope.launch {
            while (isActive) {
                val binder = findResolver()
                val isRegistered = binder != null && register(binder)
                if (isRegistered) waitForDeath(binder!!)
                delay(RETRY_MS)
            }
        }
    }

    private fun findResolver(): IBinder? = runCatching { ServiceManager.getService("dnsresolver") }.getOrNull()

    private fun register(binder: IBinder): Boolean =
        runCatching { IDnsResolver.Stub.asInterface(binder).registerEventListener(this) }
            .onFailure { Log.w(TAG, "DNS listener not registered", it) }
            .isSuccess

    private suspend fun waitForDeath(binder: IBinder) {
        while (binder.isBinderAlive) delay(RETRY_MS)
    }

    private companion object {
        const val TAG = "PcNetwork"
        const val RETRY_MS = 5000L
    }
}
