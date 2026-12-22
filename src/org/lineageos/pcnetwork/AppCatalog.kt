package org.lineageos.pcnetwork

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Process

/**
 * One entry of the manager: one uid. Apps that share a uid (Android system, Phone services) are one entry,
 * named after the group, with the names of its apps in [members]: a limit on it limits them together.
 */
data class AppEntry(
    val uid: Int,
    val packageName: String,
    val label: String,
    val isSystem: Boolean,
    val members: List<String> = emptyList(),
) {
    /** An app uid. The system's per-app restrictions refuse other uids: those only get a speed limit. */
    val isApp: Boolean get() = Process.isApplicationUid(uid)

    fun matches(query: String): Boolean =
        label.contains(query, ignoreCase = true) || members.any { it.contains(query, ignoreCase = true) }
}

/**
 * The apps of this user that can use the network (the uid holds INTERNET), once per uid, system uids
 * included: System updates runs as the system uid, and so do Settings and the other system apps.
 */
class AppCatalog(private val context: Context) {
    private val pm: PackageManager = context.packageManager

    @Volatile
    private var cached: List<AppEntry>? = null

    fun findApps(): List<AppEntry> = cached ?: buildApps().also { cached = it }

    /** A package came, went or changed its components: the next [findApps] reads the list again. */
    fun invalidate() {
        cached = null
    }

    fun findEntry(packageName: String): AppEntry? =
        findApps().firstOrNull { it.packageName == packageName }
            ?: runCatching { toEntry(pm.getApplicationInfo(packageName, 0)) }.getOrNull()

    /** Any uid, system ones included: the listed entry, or the first package that runs in it. */
    fun findEntryForUid(uid: Int): AppEntry? =
        findApps().firstOrNull { it.uid == uid } ?: pm.getPackagesForUid(uid)?.firstOrNull()?.let(::findEntry)

    fun findUid(packageName: String): Int? =
        runCatching { pm.getApplicationInfo(packageName, 0).uid }.getOrNull()

    fun findIcon(packageName: String): Drawable? = runCatching { pm.getApplicationIcon(packageName) }.getOrNull()

    private fun buildApps(): List<AppEntry> {
        val launcherNames = findLauncherNames()
        return pm.getInstalledApplications(PackageManager.MATCH_DISABLED_COMPONENTS)
            .groupBy { it.uid }
            .values
            .filter { apps -> apps.any { hasInternet(it.packageName) } }
            .map { apps -> toGroupEntry(apps, launcherNames) }
            .sortedBy { it.label.lowercase() }
    }

    // The names people see in the launcher: System updates is an entry of the installer's package.
    private fun findLauncherNames(): Map<String, List<String>> =
        pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .groupBy({ it.activityInfo.packageName }, { it.loadLabel(pm).toString() })

    private fun toGroupEntry(apps: List<ApplicationInfo>, launcherNames: Map<String, List<String>>): AppEntry {
        val sharedName = findSharedName(apps.first().uid) ?: return toEntry(apps.first())
        val main = apps.firstOrNull { it.packageName == FRAMEWORK_PACKAGE } ?: apps.minBy { it.packageName }
        val names = apps.associate { it.packageName to launcherNames[it.packageName].orEmpty() }
        val launcherMembers = names.values.flatten().sorted()
        val otherMembers = apps.filter { names[it.packageName].isNullOrEmpty() }.map { it.loadLabel(pm).toString() }.sorted()
        return toEntry(main).copy(
            label = SHARED_LABELS[sharedName]?.let(context::getString) ?: main.loadLabel(pm).toString(),
            isSystem = true,
            members = (launcherMembers + otherMembers).distinct(),
        )
    }

    // "android.uid.system:1000" for a shared uid; a uid of its own answers with its package name.
    private fun findSharedName(uid: Int): String? =
        pm.getNameForUid(uid)?.takeIf { SHARED_SEPARATOR in it }?.substringBefore(SHARED_SEPARATOR)

    private fun hasInternet(packageName: String): Boolean =
        pm.checkPermission(Manifest.permission.INTERNET, packageName) == PackageManager.PERMISSION_GRANTED

    private fun toEntry(info: ApplicationInfo): AppEntry =
        AppEntry(
            uid = info.uid,
            packageName = info.packageName,
            label = info.loadLabel(pm).toString(),
            isSystem = info.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0,
        )

    private companion object {
        const val FRAMEWORK_PACKAGE = "android"
        const val SHARED_SEPARATOR = ':'

        /** The groups people meet; any other shared uid is named after its first app. */
        val SHARED_LABELS = mapOf(
            "android.uid.system" to R.string.group_system,
            "android.uid.phone" to R.string.group_phone,
            "android.uid.bluetooth" to R.string.group_bluetooth,
            "android.uid.nfc" to R.string.group_nfc,
            "android.uid.networkstack" to R.string.group_network,
            "android.media" to R.string.group_media,
            "android.uid.shared" to R.string.group_contacts,
            "android.uid.shell" to R.string.group_shell,
        )
    }
}
