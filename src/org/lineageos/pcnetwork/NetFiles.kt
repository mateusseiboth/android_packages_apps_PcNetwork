package org.lineageos.pcnetwork

import android.system.Os
import java.io.File

/** The files the app shares with pc-netctl.sh (root) and with the DNS filter. */
object NetFiles {
    val DIR = File("/data/misc/pcnet")

    /**
     * Read by the ad blocker (hosts file); only rules for every app (uid -1) are applied. Written only by the
     * system user's process (DnsRuleWriter): the directory is 0775 system.
     */
    val DNS_RULES = File("/data/misc/pc-dnsfilter/app-rules.json")

    /**
     * The person's host names, a hosts file (the stock localhost lines, then one line per name), read by the ad
     * blocker, which binds it over /system/etc/hosts. Written only by the system user's process (HostNameWriter);
     * absent when the list is empty.
     */
    val HOST_NAMES = File("/data/misc/pc-dnsfilter/host-names")

    /**
     * Temp file and rename, so a reader never sees half a file. Returns false when the folder refuses it.
     * [isForRoot]: pc-netctl.sh reads it. The script runs as root in group system without dac_override (SELinux
     * leaves that capability to a few platform daemons), so the file must be readable by the group: 0640.
     */
    fun writeAtomic(target: File, text: String, isForRoot: Boolean = false): Boolean =
        runCatching {
            val temp = File(target.parentFile, target.name + ".tmp")
            temp.writeText(text)
            if (isForRoot) Os.chmod(temp.path, ROOT_READABLE_MODE)
            temp.renameTo(target)
        }.getOrDefault(false)

    private const val ROOT_READABLE_MODE = 0b110_100_000 // 0640
}
