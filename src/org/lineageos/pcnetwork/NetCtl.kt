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
 * service with ctl.start; the script answers with a status file (apply, wgup, wgdown) or a file of data (snap,
 * wgstat).
 * Only the system user's process uses it (Shaper, ShapingProvider): with a headless system user the person's
 * process runs as that user's system uid (1001000 for user 10), which cannot open the folder (system, 0770).
 */
class NetCtl(private val dir: File = NetFiles.DIR) {
    private val applyLock = Mutex()
    private val snapLock = Mutex()
    private val wgLock = Mutex()

    /** True when the script reports success for this version of the rules (one restore file per IP family). */
    suspend fun apply(restore: String, restore6: String, classes: String): Boolean = applyLock.withLock {
        withContext(Dispatchers.IO) {
            val version = System.currentTimeMillis().toString()
            val isWritten = NetFiles.writeAtomic(File(dir, "rules.restore"), restore, isForRoot = true) &&
                NetFiles.writeAtomic(File(dir, "rules6.restore"), restore6, isForRoot = true) &&
                NetFiles.writeAtomic(File(dir, "classes.conf"), classes, isForRoot = true) &&
                NetFiles.writeAtomic(File(dir, "version"), version, isForRoot = true)
            isWritten && runUntilStatus(SERVICE_APPLY, File(dir, "status"), version)
        }
    }

    /**
     * Sets up the kernel's WireGuard interface (wgup): [conf] for wg setconf, [link] for its MTU and addresses
     * (core/Tunnels.kt, WgFiles). The script removes the conf file, which holds the private key, once read.
     */
    suspend fun upTunnel(conf: String, link: String): Boolean = wgLock.withLock {
        withContext(Dispatchers.IO) {
            val version = System.currentTimeMillis().toString()
            val isWritten = NetFiles.writeAtomic(File(dir, "wg.conf"), conf, isForRoot = true) &&
                NetFiles.writeAtomic(File(dir, "wg.link"), link, isForRoot = true) &&
                NetFiles.writeAtomic(File(dir, "wg.version"), version, isForRoot = true)
            isWritten && runUntilStatus(SERVICE_WG_UP, File(dir, "wg.status"), version)
        }
    }

    /** Removes the interface (wgdown). */
    suspend fun downTunnel(): Boolean = wgLock.withLock {
        withContext(Dispatchers.IO) {
            val version = System.currentTimeMillis().toString()
            NetFiles.writeAtomic(File(dir, "wg.version"), version, isForRoot = true) && runUntilStatus(SERVICE_WG_DOWN, File(dir, "wg.status"), version)
        }
    }

    /** The peers' lines of `wg show wg0 dump` (wgstat), or null when none came. */
    suspend fun readTunnelDump(): String? = wgLock.withLock {
        withContext(Dispatchers.IO) {
            val file = File(dir, "wg.dump")
            val before = file.lastModified()
            start(SERVICE_WG_STAT)
            waitFor { file.lastModified() != before }
            file.takeIf { it.lastModified() != before }?.let { runCatching { it.readText() }.getOrNull() }
        }
    }

    /** A new snapshot of the socket and connection tracking tables, or null when none came. */
    suspend fun takeSnapshot(): File? = snapLock.withLock {
        withContext(Dispatchers.IO) {
            val file = File(dir, "snapshot")
            val before = file.lastModified()
            start(SERVICE_SNAP)
            waitFor { file.lastModified() != before }
            file.takeIf { it.lastModified() != before }
        }
    }

    // ctl.start is ignored while the service still runs, so it is repeated until the answer for this version shows.
    private suspend fun runUntilStatus(service: String, status: File, version: String): Boolean {
        repeat(START_ATTEMPTS) {
            start(service)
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
        const val SERVICE_WG_UP = "pc_wgup"
        const val SERVICE_WG_DOWN = "pc_wgdown"
        const val SERVICE_WG_STAT = "pc_wgstat"
        const val START_ATTEMPTS = 4
        const val WAIT_TICKS = 30
        const val TICK_MS = 100L
    }
}
