package org.lineageos.pcnetwork

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.util.Log
import org.lineageos.pcnetwork.core.AppRule
import org.lineageos.pcnetwork.core.DnsBatch
import org.lineageos.pcnetwork.core.DnsEvent
import org.lineageos.pcnetwork.core.GlobalLimit
import org.lineageos.pcnetwork.core.GlobalLimitCodec
import org.lineageos.pcnetwork.core.HostName
import org.lineageos.pcnetwork.core.HostsFile
import org.lineageos.pcnetwork.core.UidDomainRule
import org.lineageos.pcnetwork.core.UidDomainRuleCodec
import org.lineageos.pcnetwork.core.UidRuleCodec

/**
 * What the system side of the system user answered: the global limit, whether the last apply worked, whether
 * the DNS filter's rules file was written, and the device's host names and whether their file was written.
 */
data class ShapingState(
    val global: GlobalLimit,
    val isShapingOk: Boolean,
    val isDomainFileOk: Boolean,
    val hostNames: List<HostName>,
    val isHostFileOk: Boolean,
)

/** The bytes a uid sent and received since boot, -1 when the system has no counters for it. */
data class UidTraffic(val sent: Long, val received: Long)

/** The engine's side of ShapingProvider: the same calls from every user, the system user's included. */
class ShapingClient(context: Context) {
    private val resolver = context.contentResolver
    private val uri = Uri.parse("content://${ShapingProvider.AUTHORITY}")

    fun setRules(rules: Map<Int, AppRule>): ShapingState? =
        call(ShapingProvider.METHOD_SET_RULES, ShapingProvider.KEY_RULES, UidRuleCodec.encode(rules))

    fun setGlobal(limit: GlobalLimit): ShapingState? =
        call(ShapingProvider.METHOD_SET_GLOBAL, ShapingProvider.KEY_GLOBAL, GlobalLimitCodec.encode(limit))

    /** This user's domain rules: uid -1 for every app, otherwise a uid of this user. */
    fun setDomainRules(rules: Collection<UidDomainRule>): ShapingState? =
        call(ShapingProvider.METHOD_SET_DOMAINS, ShapingProvider.KEY_DOMAINS, UidDomainRuleCodec.encode(rules))

    /** The host names of the whole device, replacing the ones saved. */
    fun setHostNames(entries: List<HostName>): ShapingState? =
        call(ShapingProvider.METHOD_SET_HOSTS, ShapingProvider.KEY_HOST_NAMES, HostsFile.build(entries))

    fun readState(): ShapingState? = call(ShapingProvider.METHOD_GET_STATE, null, null)

    /** The counters of this user's [uids], read by the system user's process, or null when it did not answer. */
    fun readTraffic(uids: IntArray): Map<Int, UidTraffic>? {
        val reply = callRaw(ShapingProvider.METHOD_GET_TRAFFIC, Bundle().apply { putIntArray(ShapingProvider.KEY_UIDS, uids) }) ?: return null
        val sent = reply.getLongArray(ShapingProvider.KEY_SENT)?.takeIf { it.size == uids.size } ?: return null
        val received = reply.getLongArray(ShapingProvider.KEY_RECEIVED)?.takeIf { it.size == uids.size } ?: return null
        return uids.indices.associate { uids[it] to UidTraffic(sent[it], received[it]) }
    }

    /** This user's DNS lookups after [afterSeq], received by the system user's process, or null when it did not answer. */
    fun readDns(afterSeq: Long): DnsBatch? {
        val reply = callRaw(ShapingProvider.METHOD_GET_DNS, Bundle().apply { putLong(ShapingProvider.KEY_AFTER, afterSeq) }) ?: return null
        val uids = reply.getIntArray(ShapingProvider.KEY_UIDS) ?: return null
        val hosts = reply.getStringArray(ShapingProvider.KEY_HOSTS)?.takeIf { it.size == uids.size } ?: return null
        val addresses = reply.getStringArray(ShapingProvider.KEY_ADDRESSES)?.takeIf { it.size == uids.size } ?: return null
        val times = reply.getLongArray(ShapingProvider.KEY_TIMES)?.takeIf { it.size == uids.size } ?: return null
        val oks = reply.getBooleanArray(ShapingProvider.KEY_OKS)?.takeIf { it.size == uids.size } ?: return null
        val events = uids.indices.map { i ->
            DnsEvent(uids[i], hosts[i].orEmpty(), addresses[i].orEmpty().split(' ').filter { it.isNotEmpty() }, times[i], oks[i])
        }
        return DnsBatch(events, reply.getLong(ShapingProvider.KEY_LAST))
    }

    /** The text of a new snapshot, or null when none came. */
    fun readSnapshot(): String? =
        runCatching {
            resolver.openFileDescriptor(Uri.withAppendedPath(uri, ShapingProvider.PATH_SNAPSHOT), "r")?.let { descriptor ->
                ParcelFileDescriptor.AutoCloseInputStream(descriptor).bufferedReader().use { it.readText() }
            }
        }.getOrNull()

    private fun call(method: String, key: String?, value: String?): ShapingState? {
        val reply = callRaw(method, Bundle().apply { key?.let { putString(it, value) } }) ?: return null
        return ShapingState(
            GlobalLimitCodec.decode(reply.getString(ShapingProvider.KEY_GLOBAL).orEmpty()),
            reply.getBoolean(ShapingProvider.KEY_SHAPING_OK, true),
            reply.getBoolean(ShapingProvider.KEY_DOMAINS_OK, true),
            HostsFile.parse(reply.getString(ShapingProvider.KEY_HOST_NAMES).orEmpty()),
            reply.getBoolean(ShapingProvider.KEY_HOST_NAMES_OK, true),
        )
    }

    private fun callRaw(method: String, extras: Bundle): Bundle? =
        runCatching { resolver.call(uri, method, null, extras) }
            .onFailure { Log.w(TAG, "$method refused", it) }
            .getOrNull()

    private companion object {
        const val TAG = "PcNetwork"
    }
}
