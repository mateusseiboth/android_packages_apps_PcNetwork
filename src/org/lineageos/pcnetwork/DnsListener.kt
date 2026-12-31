package org.lineageos.pcnetwork

import android.net.IIpConnectivityMetrics
import android.net.INetdEventCallback
import android.os.IBinder
import android.os.ServiceManager
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.lineageos.pcnetwork.core.DnsEvent
import org.lineageos.pcnetwork.core.DnsFeed

/**
 * The DNS lookups of every app, as system_server passes them on: its NetdEventListenerService is one of the
 * resolver's listeners and calls each callback added through IIpConnectivityMetrics. Only the system uid itself
 * (1000, the system user's process) may add one, in one of three slots; ConnectivityService's slot has no other
 * user. Registering with the resolver directly would mean binder calls with netd, which SELinux keeps from apps.
 */
class DnsListener(private val feed: DnsFeed) : INetdEventCallback.Stub() {
    override fun onDnsEvent(
        netId: Int,
        eventType: Int,
        returnCode: Int,
        hostname: String?,
        ipAddresses: Array<String>?,
        ipAddressesCount: Int,
        timestamp: Long,
        uid: Int,
    ) {
        feed.record(DnsEvent(uid, hostname.orEmpty(), ipAddresses?.toList().orEmpty(), timestamp, returnCode == 0))
    }

    override fun onNat64PrefixEvent(netId: Int, added: Boolean, prefixString: String?, prefixLength: Int) = Unit

    override fun onPrivateDnsValidationEvent(netId: Int, ipAddress: String?, hostname: String?, validated: Boolean) = Unit

    override fun onConnectEvent(ipAddr: String?, port: Int, timestamp: Long, uid: Int) = Unit

    /** Tries until the metrics service is up, and again if it goes away. */
    fun keepRegistered(scope: CoroutineScope) {
        scope.launch {
            while (isActive) {
                val binder = findMetrics()
                val isRegistered = binder != null && register(binder)
                if (isRegistered) waitForDeath(binder!!)
                delay(RETRY_MS)
            }
        }
    }

    private fun findMetrics(): IBinder? = runCatching { ServiceManager.getService(METRICS_SERVICE) }.getOrNull()

    private fun register(binder: IBinder): Boolean =
        runCatching {
            IIpConnectivityMetrics.Stub.asInterface(binder)
                .addNetdEventCallback(INetdEventCallback.CALLBACK_CALLER_CONNECTIVITY_SERVICE, this)
        }
            .onFailure { Log.w(TAG, "DNS listener not registered", it) }
            .getOrDefault(false)

    private suspend fun waitForDeath(binder: IBinder) {
        while (binder.isBinderAlive) delay(RETRY_MS)
    }

    private companion object {
        const val TAG = "PcNetwork"
        const val METRICS_SERVICE = "connmetrics"
        const val RETRY_MS = 5000L
    }
}
