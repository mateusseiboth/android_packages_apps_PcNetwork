package org.lineageos.pcnetwork.vpn

import android.content.Context
import java.io.File
import org.lineageos.pcnetwork.NetFiles
import org.lineageos.pcnetwork.core.TunnelNames

/** The tunnel that comes up on its own, for one user, and whether that user's apps are blocked while it is down. */
data class AlwaysOn(val userId: Int, val name: String, val isLockdown: Boolean)

/**
 * The tunnels of every user, as wg-quick files in the system user's own files (files/wireguard/user-<id>/<name>.conf,
 * readable only by the system uid, like the system's Wi-Fi networks), and the one tunnel that comes up on its own.
 * Only the system user's process (TunnelController) uses it.
 */
class TunnelStore(context: Context) {
    private val root = File(context.filesDir, "wireguard")
    private val alwaysOnFile = File(root, "always-on")

    fun list(userId: Int): List<String> =
        dirOf(userId).listFiles().orEmpty().map { it.name }.filter { it.endsWith(SUFFIX) }.map { it.removeSuffix(SUFFIX) }.sorted()

    fun read(userId: Int, name: String): String? =
        fileOf(userId, name)?.let { file -> runCatching { file.readText() }.getOrNull() }

    /** Writes [text] as [name]; a different [oldName] is the same tunnel renamed. False when a name is not valid. */
    fun save(userId: Int, name: String, text: String, oldName: String?): Boolean {
        val file = fileOf(userId, name) ?: return false
        file.parentFile?.mkdirs()
        val isSaved = NetFiles.writeAtomic(file, text)
        oldName?.takeIf { isSaved && it != name }?.let { delete(userId, it) }
        return isSaved
    }

    fun delete(userId: Int, name: String): Boolean = fileOf(userId, name)?.delete() == true

    fun readAlwaysOn(): AlwaysOn? =
        runCatching { alwaysOnFile.readText().trim().split('\t') }.getOrNull()
            ?.takeIf { it.size == 3 }
            ?.let { (user, name, lockdown) -> user.toIntOrNull()?.let { AlwaysOn(it, name, lockdown == "1") } }

    fun saveAlwaysOn(alwaysOn: AlwaysOn?) {
        root.mkdirs()
        alwaysOn?.let { NetFiles.writeAtomic(alwaysOnFile, "${it.userId}\t${it.name}\t${toFlag(it.isLockdown)}\n") }
            ?: alwaysOnFile.delete()
    }

    private fun toFlag(isOn: Boolean): String = "1".takeIf { isOn } ?: "0"

    private fun dirOf(userId: Int): File = File(root, "user-$userId")

    private fun fileOf(userId: Int, name: String): File? = File(dirOf(userId), name + SUFFIX).takeIf { TunnelNames.isValid(name) }

    private companion object {
        const val SUFFIX = ".conf"
    }
}
