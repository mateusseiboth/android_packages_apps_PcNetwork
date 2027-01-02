package org.lineageos.pcnetwork

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.TrafficStats
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.UserHandle
import java.io.FileNotFoundException
import kotlinx.coroutines.runBlocking
import org.lineageos.pcnetwork.core.GlobalLimitCodec
import org.lineageos.pcnetwork.core.HostsFile
import org.lineageos.pcnetwork.core.UidDomainRuleCodec
import org.lineageos.pcnetwork.core.UidRuleCodec

/**
 * The system side (shaper, DNS rules and host names writers) of the system user for the engine of every user (singleUser:
 * with a headless system user the person is user 10 or later and calls as that user's system uid). Only the
 * system app id may call it.
 *   set_rules(rules)     the caller's user's rules by uid (UidRuleCodec)
 *   set_global(global)   the limit of the whole device (GlobalLimitCodec)
 *   set_domains(domains) the caller's user's domain rules by uid, -1 for every app (UidDomainRuleCodec)
 *   set_hosts(host_names) the host names of the whole device, a hosts file (HostsFile); any user may set them
 *   get_state            answers like the others: global, shaping_ok, domains_ok, host_names, host_names_ok
 *   get_traffic(uids)    the bytes each uid sent and received so far (sent, received; -1 for a uid of another
 *                        user): the system answers per uid traffic only to the system uid itself (1000), not to
 *                        the system uid of user 10 (1001000), so the person's screens read it through here
 *   get_dns(after)       the DNS lookups of the caller's user's uids numbered after [after] (uids, hosts, addresses
 *                        separated by spaces, times, oks) and the last number: only this process receives them
 *   openFile snapshot    a new snapshot of the socket and connection tracking tables, read only
 */
class ShapingProvider : ContentProvider() {
    private val systemSide: SystemSide? get() = (context?.applicationContext as? PcNetworkApp)?.systemSide

    private val methods: Map<String, (SystemSide, Int, Bundle?) -> Unit> = mapOf(
        METHOD_SET_RULES to { side, userId, extras ->
            side.shaper.setUserRules(userId, UidRuleCodec.decode(extras?.getString(KEY_RULES).orEmpty()))
        },
        METHOD_SET_GLOBAL to { side, _, extras ->
            side.shaper.setGlobal(GlobalLimitCodec.decode(extras?.getString(KEY_GLOBAL).orEmpty()))
        },
        METHOD_SET_DOMAINS to { side, userId, extras ->
            side.dnsRules.setUserRules(userId, UidDomainRuleCodec.decode(extras?.getString(KEY_DOMAINS).orEmpty()))
        },
        METHOD_SET_HOSTS to { side, _, extras ->
            side.hostNames.setEntries(HostsFile.parse(extras?.getString(KEY_HOST_NAMES).orEmpty()))
        },
        METHOD_GET_STATE to { _, _, _ -> },
    )

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        if (method == METHOD_GET_TRAFFIC) return readTraffic(extras)
        if (method == METHOD_GET_DNS) return readDns(extras)
        val side = systemSide ?: return null
        val action = methods[method] ?: return null
        val caller = Binder.getCallingUid()
        if (!isSystemApp(caller)) return null
        action(side, UserHandle.getUserId(caller), extras)
        return buildState(side)
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val side = systemSide ?: throw FileNotFoundException(uri.toString())
        if (!isSystemApp(Binder.getCallingUid()) || uri.lastPathSegment != PATH_SNAPSHOT) throw FileNotFoundException(uri.toString())
        val file = runBlocking { side.shaper.takeSnapshot() } ?: throw FileNotFoundException(uri.toString())
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
    }

    // Not a state answer: no system side is read, only the counters, with this process's uid (1000), the only
    // system uid NetworkStatsService.getUidStats answers for other uids.
    private fun readTraffic(extras: Bundle?): Bundle? {
        val caller = Binder.getCallingUid()
        if (!isSystemApp(caller)) return null
        val userId = UserHandle.getUserId(caller)
        val uids = extras?.getIntArray(KEY_UIDS)?.map { uid -> uid.takeIf { UserHandle.getUserId(it) == userId } } ?: return null
        return Bundle().apply {
            putLongArray(KEY_SENT, readBytes(uids, TrafficStats::getUidTxBytes))
            putLongArray(KEY_RECEIVED, readBytes(uids, TrafficStats::getUidRxBytes))
        }
    }

    // Only the caller's user's uids: the lookups of other users' apps stay with them.
    private fun readDns(extras: Bundle?): Bundle? {
        val side = systemSide ?: return null
        val caller = Binder.getCallingUid()
        if (!isSystemApp(caller)) return null
        val userId = UserHandle.getUserId(caller)
        val batch = side.dnsFeed.readAfter(extras?.getLong(KEY_AFTER) ?: 0L) { UserHandle.getUserId(it) == userId }
        return Bundle().apply {
            putLong(KEY_LAST, batch.lastSeq)
            putIntArray(KEY_UIDS, batch.events.map { it.uid }.toIntArray())
            putStringArray(KEY_HOSTS, batch.events.map { it.host }.toTypedArray())
            putStringArray(KEY_ADDRESSES, batch.events.map { it.addresses.joinToString(" ") }.toTypedArray())
            putLongArray(KEY_TIMES, batch.events.map { it.timeMs }.toLongArray())
            putBooleanArray(KEY_OKS, batch.events.map { it.isOk }.toBooleanArray())
        }
    }

    // A uid of another user (null here) reads as UNSUPPORTED, like a uid the system has no counters for.
    private fun readBytes(uids: List<Int?>, read: (Int) -> Long): LongArray =
        uids.map { uid -> uid?.let(read) ?: TrafficStats.UNSUPPORTED.toLong() }.toLongArray()

    private fun isSystemApp(uid: Int): Boolean = UserHandle.getAppId(uid) == Process.SYSTEM_UID

    private fun buildState(side: SystemSide): Bundle = Bundle().apply {
        putString(KEY_GLOBAL, GlobalLimitCodec.encode(side.shaper.global.value))
        putBoolean(KEY_SHAPING_OK, side.shaper.isShapingOk.value)
        putBoolean(KEY_DOMAINS_OK, side.dnsRules.isFileOk.value)
        putString(KEY_HOST_NAMES, HostsFile.build(side.hostNames.entries.value))
        putBoolean(KEY_HOST_NAMES_OK, side.hostNames.isFileOk.value)
    }

    override fun onCreate() = true
    override fun query(uri: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, s: String?, a: Array<String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0

    companion object {
        const val AUTHORITY = "org.lineageos.pcnetwork.shaping"
        const val METHOD_SET_RULES = "set_rules"
        const val METHOD_SET_GLOBAL = "set_global"
        const val METHOD_SET_DOMAINS = "set_domains"
        const val METHOD_SET_HOSTS = "set_hosts"
        const val METHOD_GET_STATE = "get_state"
        const val METHOD_GET_TRAFFIC = "get_traffic"
        const val METHOD_GET_DNS = "get_dns"
        const val PATH_SNAPSHOT = "snapshot"
        const val KEY_RULES = "rules"
        const val KEY_GLOBAL = "global"
        const val KEY_DOMAINS = "domains"
        const val KEY_SHAPING_OK = "shaping_ok"
        const val KEY_DOMAINS_OK = "domains_ok"
        const val KEY_HOST_NAMES = "host_names"
        const val KEY_HOST_NAMES_OK = "host_names_ok"
        const val KEY_UIDS = "uids"
        const val KEY_SENT = "sent"
        const val KEY_RECEIVED = "received"
        const val KEY_AFTER = "after"
        const val KEY_LAST = "last"
        const val KEY_HOSTS = "hosts"
        const val KEY_ADDRESSES = "addresses"
        const val KEY_TIMES = "times"
        const val KEY_OKS = "oks"
    }
}
