package org.lineageos.pcnetwork.vpn

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.net.Uri
import android.os.Binder
import android.os.Bundle
import android.os.Process
import android.os.UserHandle
import kotlinx.coroutines.runBlocking
import org.lineageos.pcnetwork.PcNetworkApp
import org.lineageos.pcnetwork.core.TunnelNames
import org.lineageos.pcnetwork.core.TunnelPhase

/**
 * The WireGuard tunnels of the system user's process (TunnelController) for the screens of every user (singleUser:
 * with a headless system user the person is user 10 or later and calls as that user's system uid). Only the system
 * app id may call it; each user sees and changes only its own tunnels.
 *   overview                     the names, the user's tunnel and its phase, the one always on, lockdown
 *   read(name)                   + config: the wg-quick text
 *   save(name; config, old_name) + saved: false when the name or the text is not valid
 *   delete(name)
 *   connect(name)                + accepted: false when another user's tunnel is up
 *   disconnect
 *   always_on(; name, lockdown)  no name: none
 *   status                       + dump: the peers' lines of `wg show dump` while the user's tunnel is up
 * Every answer carries the overview.
 */
class TunnelProvider : ContentProvider() {
    private val controller: TunnelController? get() = (context?.applicationContext as? PcNetworkApp)?.systemSide?.tunnels

    private val methods: Map<String, (TunnelController, Int, String?, Bundle?, Bundle) -> Unit> = mapOf(
        METHOD_OVERVIEW to { _, _, _, _, _ -> },
        METHOD_READ to { tunnels, userId, name, _, reply ->
            reply.putString(KEY_CONFIG, name?.let { tunnels.store.read(userId, it) })
        },
        METHOD_SAVE to { tunnels, userId, name, extras, reply ->
            reply.putBoolean(KEY_SAVED, save(tunnels, userId, name.orEmpty(), extras))
        },
        METHOD_DELETE to { tunnels, userId, name, _, _ ->
            name?.takeIf { tunnels.store.delete(userId, it) }?.let { tunnels.onDeleted(userId, it) }
        },
        METHOD_CONNECT to { tunnels, userId, name, _, reply ->
            reply.putBoolean(KEY_ACCEPTED, name?.takeIf { it in tunnels.store.list(userId) }?.let { tunnels.connect(userId, it) } ?: false)
        },
        METHOD_DISCONNECT to { tunnels, userId, _, _, _ -> tunnels.disconnect(userId) },
        METHOD_ALWAYS_ON to { tunnels, userId, _, extras, _ ->
            val name = extras?.getString(KEY_NAME)?.takeIf { it in tunnels.store.list(userId) }
            tunnels.setAlwaysOn(userId, name, extras?.getBoolean(KEY_LOCKDOWN) == true)
        },
        METHOD_STATUS to { tunnels, userId, _, _, reply ->
            reply.putString(KEY_DUMP, runBlocking { tunnels.readDump(userId) })
        },
    )

    override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
        val tunnels = controller ?: return null
        val action = methods[method] ?: return null
        val caller = Binder.getCallingUid()
        if (UserHandle.getAppId(caller) != Process.SYSTEM_UID) return null
        val userId = UserHandle.getUserId(caller)
        val reply = Bundle()
        action(tunnels, userId, arg, extras, reply)
        return reply.apply { putAll(buildOverview(tunnels, userId)) }
    }

    // The text must read as a WireGuard configuration; the name must be a valid file name.
    private fun save(tunnels: TunnelController, userId: Int, name: String, extras: Bundle?): Boolean {
        val text = extras?.getString(KEY_CONFIG) ?: return false
        val oldName = extras.getString(KEY_OLD_NAME)
        if (!TunnelNames.isValid(name) || TunnelConfigs.parse(text) == null) return false
        val isSaved = tunnels.store.save(userId, name, text, oldName)
        if (isSaved) tunnels.onSaved(userId, name, oldName)
        return isSaved
    }

    private fun buildOverview(tunnels: TunnelController, userId: Int): Bundle {
        val state = tunnels.state.value
        val isOwn = state.userId == userId
        val alwaysOn = tunnels.store.readAlwaysOn()?.takeIf { it.userId == userId }
        return Bundle().apply {
            putStringArrayList(KEY_NAMES, ArrayList(tunnels.store.list(userId)))
            putString(KEY_ACTIVE, state.name.takeIf { isOwn })
            putString(KEY_PHASE, (state.phase.takeIf { isOwn } ?: TunnelPhase.DOWN).name)
            putBoolean(KEY_OTHER_USER, !isOwn && state.isBusy)
            putString(KEY_ALWAYS_ON, alwaysOn?.name)
            putBoolean(KEY_LOCKDOWN, alwaysOn?.isLockdown == true)
        }
    }

    override fun onCreate() = true
    override fun query(uri: Uri, p: Array<String>?, s: String?, a: Array<String>?, o: String?): Cursor? = null
    override fun getType(uri: Uri): String? = null
    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, s: String?, a: Array<String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<String>?) = 0

    companion object {
        const val AUTHORITY = "org.lineageos.pcnetwork.tunnels"
        const val METHOD_OVERVIEW = "overview"
        const val METHOD_READ = "read"
        const val METHOD_SAVE = "save"
        const val METHOD_DELETE = "delete"
        const val METHOD_CONNECT = "connect"
        const val METHOD_DISCONNECT = "disconnect"
        const val METHOD_ALWAYS_ON = "always_on"
        const val METHOD_STATUS = "status"
        const val KEY_CONFIG = "config"
        const val KEY_OLD_NAME = "old_name"
        const val KEY_SAVED = "saved"
        const val KEY_ACCEPTED = "accepted"
        const val KEY_NAME = "name"
        const val KEY_LOCKDOWN = "lockdown"
        const val KEY_DUMP = "dump"
        const val KEY_NAMES = "names"
        const val KEY_ACTIVE = "active"
        const val KEY_PHASE = "phase"
        const val KEY_OTHER_USER = "other_user"
        const val KEY_ALWAYS_ON = "always_on"
    }
}
