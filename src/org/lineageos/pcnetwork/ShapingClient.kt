package org.lineageos.pcnetwork

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.util.Log
import org.lineageos.pcnetwork.core.AppRule
import org.lineageos.pcnetwork.core.GlobalLimit
import org.lineageos.pcnetwork.core.GlobalLimitCodec
import org.lineageos.pcnetwork.core.UidDomainRule
import org.lineageos.pcnetwork.core.UidDomainRuleCodec
import org.lineageos.pcnetwork.core.UidRuleCodec

/**
 * What the system side of the system user answered: the global limit, whether the last apply worked and
 * whether the DNS filter's rules file was written.
 */
data class ShapingState(val global: GlobalLimit, val isShapingOk: Boolean, val isDomainFileOk: Boolean)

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

    fun readState(): ShapingState? = call(ShapingProvider.METHOD_GET_STATE, null, null)

    /** The text of a new snapshot, or null when none came. */
    fun readSnapshot(): String? =
        runCatching {
            resolver.openFileDescriptor(Uri.withAppendedPath(uri, ShapingProvider.PATH_SNAPSHOT), "r")?.let { descriptor ->
                ParcelFileDescriptor.AutoCloseInputStream(descriptor).bufferedReader().use { it.readText() }
            }
        }.getOrNull()

    private fun call(method: String, key: String?, value: String?): ShapingState? {
        val extras = Bundle().apply { key?.let { putString(it, value) } }
        val reply = runCatching { resolver.call(uri, method, null, extras) }
            .onFailure { Log.w(TAG, "$method refused", it) }
            .getOrNull() ?: return null
        return ShapingState(
            GlobalLimitCodec.decode(reply.getString(ShapingProvider.KEY_GLOBAL).orEmpty()),
            reply.getBoolean(ShapingProvider.KEY_SHAPING_OK, true),
            reply.getBoolean(ShapingProvider.KEY_DOMAINS_OK, true),
        )
    }

    private companion object {
        const val TAG = "PcNetwork"
    }
}
