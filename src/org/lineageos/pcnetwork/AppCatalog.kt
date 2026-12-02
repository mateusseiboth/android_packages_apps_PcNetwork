package org.lineageos.pcnetwork

import android.Manifest
import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Process

/** One app as the manager lists it. Apps that share a uid are one entry, named after the first. */
data class AppEntry(val uid: Int, val packageName: String, val label: String, val isSystem: Boolean)

/** The apps that can use the network (they hold INTERNET), once per uid. */
class AppCatalog(private val context: Context) {
    private val pm: PackageManager = context.packageManager

    fun findApps(): List<AppEntry> =
        pm.getInstalledApplications(PackageManager.MATCH_DISABLED_COMPONENTS)
            .filter { Process.isApplicationUid(it.uid) && hasInternet(it.packageName) }
            .groupBy { it.uid }
            .map { (_, apps) -> toEntry(apps.first()) }
            .sortedBy { it.label.lowercase() }

    fun findEntry(packageName: String): AppEntry? =
        runCatching { toEntry(pm.getApplicationInfo(packageName, 0)) }.getOrNull()

    /** Any uid, system ones included: the first package that runs in it. */
    fun findEntryForUid(uid: Int): AppEntry? =
        pm.getPackagesForUid(uid)?.firstOrNull()?.let(::findEntry)

    fun findUid(packageName: String): Int? =
        runCatching { pm.getApplicationInfo(packageName, 0).uid }.getOrNull()

    fun findIcon(packageName: String): Drawable? = runCatching { pm.getApplicationIcon(packageName) }.getOrNull()

    private fun hasInternet(packageName: String): Boolean =
        pm.checkPermission(Manifest.permission.INTERNET, packageName) == PackageManager.PERMISSION_GRANTED

    private fun toEntry(info: ApplicationInfo): AppEntry =
        AppEntry(
            uid = info.uid,
            packageName = info.packageName,
            label = info.loadLabel(pm).toString(),
            isSystem = info.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0,
        )
}
