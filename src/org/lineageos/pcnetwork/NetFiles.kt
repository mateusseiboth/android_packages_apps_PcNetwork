package org.lineageos.pcnetwork

import java.io.File
import org.lineageos.pcnetwork.core.AtomicText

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

    /** Temp file and rename, so a reader never sees half a file. Returns false when the folder refuses it. */
    fun writeAtomic(target: File, text: String): Boolean = AtomicText.write(target, text)
}
