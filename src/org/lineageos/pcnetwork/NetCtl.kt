package org.lineageos.pcnetwork

import android.os.SystemProperties
import android.util.Log
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * Talks to pc-netctl.sh, the root side: the app writes the files in /data/misc/pcnet and starts the init
 * service with ctl.start; the script answers with a status file (apply) or a snapshot file (snap).
 */
class NetCtl(private val dir: File = NetFiles.DIR) {
    private val applyLock = Mutex()
    private val snapLock = Mutex()

    /** True when the script reports success for this version of the rules. */
    suspend fun apply(restore: String, classes: String): Boolean = applyLock.withLock {
        withContext(Dispatchers.IO) {
            val version = System.currentTimeMillis().toString()
            val isWritten = NetFiles.writeAtomic(File(dir, "rules.restore"), restore) &&
                NetFiles.writeAtomic(File(dir, "classes.conf"), classes) &&
                NetFiles.writeAtomic(File(dir, "version"), version)
            isWritten && runUntilStatus(version)
        }
    }

    /** The text of a new snapshot of the socket and connection tracking tables, or null when none came. */
    suspend fun readSnapshot(): String? = snapLock.withLock {
        withContext(Dispatchers.IO) {
            val file = File(dir, "snapshot")
            val before = file.lastModified()
            start(SERVICE_SNAP)
            waitFor { file.lastModified() != before }
            file.takeIf { it.lastModified() != before }?.readText()
        }
    }

    // ctl.start is ignored while the service still runs, so it is repeated until the answer for this version shows.
    private suspend fun runUntilStatus(version: String): Boolean {
        val status = File(dir, "status")
        repeat(START_ATTEMPTS) {
            start(SERVICE_APPLY)
            val isAnswered = waitFor { status.readFirstLine().startsWith("$version ") }
            if (isAnswered) return status.readFirstLine() == "$version ok"
        }
        return false
    }

    private suspend fun waitFor(isDone: () -> Boolean): Boolean {
        repeat(WAIT_TICKS) {
            if (isDone()) return true
            delay(TICK_MS)
        }
        return isDone()
    }

    private fun start(service: String) {
        runCatching { SystemProperties.set("ctl.start", service) }
            .onFailure { Log.w(TAG, "ctl.start $service refused", it) }
    }

    private fun File.readFirstLine(): String = runCatching { readText().lineSequence().first() }.getOrDefault("")

    private companion object {
        const val TAG = "PcNetwork"
        const val SERVICE_APPLY = "pc_netapply"
        const val SERVICE_SNAP = "pc_netsnap"
        const val START_ATTEMPTS = 4
        const val WAIT_TICKS = 30
        const val TICK_MS = 100L
    }
}
