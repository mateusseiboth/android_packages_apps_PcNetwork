package org.lineageos.pcnetwork.vpn

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.util.Log
import org.lineageos.pcnetwork.core.TunnelPhase

/** This user's tunnels as the system user's side keeps them (TunnelProvider). */
data class TunnelOverview(
    val names: List<String> = emptyList(),
    val active: String? = null,
    val phase: TunnelPhase = TunnelPhase.DOWN,
    val isOtherUserActive: Boolean = false,
    val alwaysOn: String? = null,
    val isLockdown: Boolean = false,
)

/** An answer: the overview, and what the call itself returned. */
class TunnelReply(val overview: TunnelOverview, private val extras: Bundle) {
    val isSaved: Boolean get() = extras.getBoolean(TunnelProvider.KEY_SAVED)
    val isAccepted: Boolean get() = extras.getBoolean(TunnelProvider.KEY_ACCEPTED)
    val config: String? get() = extras.getString(TunnelProvider.KEY_CONFIG)
    val dump: String? get() = extras.getString(TunnelProvider.KEY_DUMP)
}

/** The screens' side of TunnelProvider. Binder calls: never on the main thread. Null when the system side is not there. */
class TunnelClient(context: Context) {
    private val resolver = context.contentResolver
    private val uri = Uri.parse("content://${TunnelProvider.AUTHORITY}")

    fun readOverview(): TunnelReply? = call(TunnelProvider.METHOD_OVERVIEW)

    fun read(name: String): TunnelReply? = call(TunnelProvider.METHOD_READ, name)

    fun save(name: String, config: String, oldName: String?): TunnelReply? =
        call(TunnelProvider.METHOD_SAVE, name, Bundle().apply {
            putString(TunnelProvider.KEY_CONFIG, config)
            putString(TunnelProvider.KEY_OLD_NAME, oldName)
        })

    fun delete(name: String): TunnelReply? = call(TunnelProvider.METHOD_DELETE, name)

    fun connect(name: String): TunnelReply? = call(TunnelProvider.METHOD_CONNECT, name)

    fun disconnect(): TunnelReply? = call(TunnelProvider.METHOD_DISCONNECT)

    fun setAlwaysOn(name: String?, isLockdown: Boolean): TunnelReply? =
        call(TunnelProvider.METHOD_ALWAYS_ON, null, Bundle().apply {
            putString(TunnelProvider.KEY_NAME, name)
            putBoolean(TunnelProvider.KEY_LOCKDOWN, isLockdown)
        })

    fun readStatus(): TunnelReply? = call(TunnelProvider.METHOD_STATUS)

    private fun call(method: String, arg: String? = null, extras: Bundle? = null): TunnelReply? {
        val reply = runCatching { resolver.call(uri, method, arg, extras) }
            .onFailure { Log.w(TAG, "$method refused", it) }
            .getOrNull() ?: return null
        return TunnelReply(toOverview(reply), reply)
    }

    private fun toOverview(reply: Bundle) = TunnelOverview(
        names = reply.getStringArrayList(TunnelProvider.KEY_NAMES).orEmpty(),
        active = reply.getString(TunnelProvider.KEY_ACTIVE),
        phase = TunnelPhase.parse(reply.getString(TunnelProvider.KEY_PHASE)),
        isOtherUserActive = reply.getBoolean(TunnelProvider.KEY_OTHER_USER),
        alwaysOn = reply.getString(TunnelProvider.KEY_ALWAYS_ON),
        isLockdown = reply.getBoolean(TunnelProvider.KEY_LOCKDOWN),
    )

    private companion object {
        const val TAG = "PcNetworkVpn"
    }
}
