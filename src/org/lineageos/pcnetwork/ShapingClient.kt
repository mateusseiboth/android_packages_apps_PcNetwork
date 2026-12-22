package org.lineageos.pcnetwork

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.util.Log
import org.lineageos.pcnetwork.core.AppRule
import org.lineageos.pcnetwork.core.GlobalLimit
import org.lineageos.pcnetwork.core.GlobalLimitCodec
import org.lineageos.pcnetwork.core.UidRuleCodec

/** What the shaper of the system user answered: the global limit and whether the last apply worked. */
data class ShapingState(val global: GlobalLimit, val isShapingOk: Boolean)

/** The engine's side of ShapingProvider: the same calls from every user, the system user's included. */
class ShapingClient(context: Context) {
    private val resolver = context.contentResolver
    private val uri = Uri.parse("content://${ShapingProvider.AUTHORITY}")

    fun setRules(rules: Map<Int, AppRule>): ShapingState? =
        call(ShapingProvider.METHOD_SET_RULES, ShapingProvider.KEY_RULES, UidRuleCodec.encode(rules))

    fun setGlobal(limit: GlobalLimit): ShapingState? =
        call(ShapingProvider.METHOD_SET_GLOBAL, ShapingProvider.KEY_GLOBAL, GlobalLimitCodec.encode(limit))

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
        )
    }

    private companion object {
        const val TAG = "PcNetwork"
    }
}
