package org.lineageos.pcnetwork

import android.content.Context
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.lineageos.pcnetwork.core.HostName
import org.lineageos.pcnetwork.core.HostNames
import org.lineageos.pcnetwork.core.HostsFile
import org.lineageos.pcnetwork.core.HostsFileWriter

/**
 * The one writer of the host names file (NetFiles.HOST_NAMES), in the system user's process: the screens of user 10
 * cannot write /data/misc/pc-dnsfilter. The names are for the whole device, so any user's screens set the same list
 * (ShapingProvider). The ad blocker watches the file and folds it into the hosts file it binds over
 * /system/etc/hosts, with ad blocking on or off; no entries removes the file, and the system's own file is used.
 */
class HostNameWriter(context: Context) {
    private val kept = File(context.filesDir, "host-names")
    private val entriesState = MutableStateFlow(readKept())
    private val fileOkState = MutableStateFlow(true)

    val entries: StateFlow<List<HostName>> = entriesState
    val isFileOk: StateFlow<Boolean> = fileOkState

    // At boot the file is written again from the kept list, only when it went missing or differs: every new file
    // makes the ad blocker rebuild.
    @Synchronized
    fun start() = writeShared()

    @Synchronized
    fun setEntries(entries: List<HostName>) {
        val valid = HostNames.keepValid(entries)
        if (valid == entriesState.value && fileOkState.value) return
        entriesState.value = valid
        HostsFileWriter(kept).write(valid)
        writeShared()
    }

    private fun writeShared() {
        val wanted = entriesState.value.takeIf { it.isNotEmpty() }?.let(HostsFile::build)
        val current = runCatching { NetFiles.HOST_NAMES.readText() }.getOrNull()
        if (wanted == current) return
        fileOkState.value = HostsFileWriter(NetFiles.HOST_NAMES).write(entriesState.value)
    }

    private fun readKept(): List<HostName> =
        runCatching { HostsFile.parse(kept.readText()) }.getOrDefault(emptyList())
}
