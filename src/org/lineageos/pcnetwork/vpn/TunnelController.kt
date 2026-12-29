package org.lineageos.pcnetwork.vpn

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkAgent
import android.os.HandlerThread
import android.os.Process
import android.os.UserHandle
import android.util.Log
import android.util.Range
import com.wireguard.config.Config
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.lineageos.pcnetwork.NetCtl
import org.lineageos.pcnetwork.NetFiles
import org.lineageos.pcnetwork.core.TunnelPhase
import org.lineageos.pcnetwork.core.VpnUids
import org.lineageos.pcnetwork.core.WgFiles

/** The device's tunnel: whose it is, which one, and how far it got. One tunnel at a time on the device. */
data class TunnelState(val userId: Int = NO_USER, val name: String? = null, val phase: TunnelPhase = TunnelPhase.DOWN) {
    val isBusy: Boolean get() = phase == TunnelPhase.CONNECTING || phase == TunnelPhase.UP

    companion object {
        const val NO_USER = -10000
    }
}

/**
 * WireGuard on the kernel's interface, in the system user's process (alive from boot, the only one allowed into
 * /data/misc/pcnet). Connecting resolves the servers, has pc-netctl.sh set up wg0 (NetCtl.upTunnel) and registers
 * it with the system as a VPN network for the user's apps (TunnelNetwork). The tunnel that comes up on its own is
 * connected at boot and whenever the default network comes back; "block connections without VPN" is the system's
 * own lockdown (ConnectivityManager.setRequireVpnForUids, what the platform's always-on VPN calls) over the
 * tunnel's apps. Nothing happens on a device without tunnels.
 */
class TunnelController(private val context: Context, private val netCtl: NetCtl) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lock = Mutex()
    private val looper by lazy { HandlerThread("PcNetworkVpn").apply { start() }.looper }
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val notice = TunnelNotice(context)
    private val generations = AtomicInteger(0)
    private val stateFlow = MutableStateFlow(TunnelState())
    private val lockdownFile = File(context.filesDir, "wireguard/lockdown-applied")
    private var agent: NetworkAgent? = null
    private var lockdownRanges: List<IntRange> = emptyList()

    val store = TunnelStore(context)
    val state: StateFlow<TunnelState> = stateFlow

    fun start() {
        scope.launch {
            lock.withLock {
                removeLeftover()
                lockdownRanges = readAppliedLockdown()
                applyLockdown(store.readAlwaysOn())
            }
        }
        watchDefaultNetwork()
    }

    /**
     * The person connects [name]. False when another user's tunnel is up: one tunnel at a time on the device.
     * Another tunnel of this user that comes up on its own stops doing so: only one tunnel is always on.
     */
    fun connect(userId: Int, name: String): Boolean {
        val current = stateFlow.value
        if (current.isBusy && current.userId != userId) return false
        store.readAlwaysOn()?.takeIf { it.userId == userId && it.name != name }?.let { clearAlwaysOn() }
        return requestConnect(userId, name)
    }

    /** The person disconnects: a tunnel that comes up on its own stops doing so, or it would come right back. */
    fun disconnect(userId: Int) {
        stateFlow.value.takeIf { it.userId == userId } ?: return
        store.readAlwaysOn()?.takeIf { it.userId == userId }?.let { clearAlwaysOn() }
        scope.launch {
            lock.withLock {
                stopLocked()
                stateFlow.value = TunnelState()
            }
        }
    }

    /** [name] comes up on its own for [userId] (null: none); [isLockdown] blocks its apps while it is down. */
    fun setAlwaysOn(userId: Int, name: String?, isLockdown: Boolean) {
        val previous = store.readAlwaysOn()
        // Clearing touches only this user's choice.
        if (name == null && previous?.userId != userId) return
        val alwaysOn = name?.let { AlwaysOn(userId, it, isLockdown) }
        store.saveAlwaysOn(alwaysOn)
        scope.launch { lock.withLock { applyLockdown(alwaysOn) } }
        alwaysOn?.takeUnless { isUp(it.userId, it.name) }?.let { requestConnect(it.userId, it.name) }
    }

    /** A tunnel was saved: the one up comes up again with its new settings, under its new name. */
    fun onSaved(userId: Int, name: String, oldName: String?) {
        val previousName = oldName ?: name
        store.readAlwaysOn()?.takeIf { it.userId == userId && it.name == previousName }?.let { setAlwaysOn(userId, name, it.isLockdown) }
        stateFlow.value.takeIf { it.isBusy && it.userId == userId && it.name == previousName }?.let { requestConnect(userId, name) }
    }

    fun onDeleted(userId: Int, name: String) {
        stateFlow.value.takeIf { it.userId == userId && it.name == name }?.let { disconnect(userId) }
        store.readAlwaysOn()?.takeIf { it.userId == userId && it.name == name }?.let { setAlwaysOn(userId, null, false) }
    }

    /** The peers' lines of `wg show dump` while [userId]'s tunnel is up. */
    suspend fun readDump(userId: Int): String? =
        stateFlow.value.takeIf { it.phase == TunnelPhase.UP && it.userId == userId }?.let { netCtl.readTunnelDump() }

    private fun requestConnect(userId: Int, name: String): Boolean {
        val current = stateFlow.value
        if (current.isBusy && current.userId != userId) return false
        stateFlow.value = TunnelState(userId, name, TunnelPhase.CONNECTING)
        scope.launch { lock.withLock { connectLocked(userId, name) } }
        return true
    }

    private fun clearAlwaysOn() {
        store.saveAlwaysOn(null)
        scope.launch { lock.withLock { applyLockdown(null) } }
    }

    private fun isUp(userId: Int, name: String): Boolean = stateFlow.value.let { it.isBusy && it.userId == userId && it.name == name }

    private suspend fun connectLocked(userId: Int, name: String) {
        stopLocked()
        stateFlow.value = TunnelState(userId, name, TunnelPhase.CONNECTING)
        val config = store.read(userId, name)?.let(TunnelConfigs::parse) ?: return fail(userId, name, TunnelPhase.FAILED_CONFIG)
        val setup = withContext(Dispatchers.IO) { TunnelConfigs.toSetup(config) } ?: return fail(userId, name, TunnelPhase.FAILED_ENDPOINT)
        val isUp = netCtl.upTunnel(WgFiles.buildConf(setup), WgFiles.buildLink(setup))
        if (!isUp) return fail(userId, name, TunnelPhase.FAILED_START)
        val generation = generations.incrementAndGet()
        val registered = runCatching {
            TunnelNetwork.register(context, looper, name, Process.myUid(), buildRanges(userId, config), config) { onUnwanted(generation) }
        }.onFailure { Log.w(TAG, "the system refused the tunnel's network", it) }.getOrNull()
        registered ?: run {
            netCtl.downTunnel()
            return fail(userId, name, TunnelPhase.FAILED_START)
        }
        agent = registered
        stateFlow.value = TunnelState(userId, name, TunnelPhase.UP)
        notice.show(userId, name)
    }

    private suspend fun stopLocked() {
        val hadAgent = agent != null
        agent?.let { runCatching { it.unregister() } }
        agent = null
        generations.incrementAndGet()
        notice.hide(stateFlow.value.userId)
        if (hadAgent || hasInterface()) netCtl.downTunnel()
    }

    private fun fail(userId: Int, name: String, phase: TunnelPhase) {
        Log.w(TAG, "tunnel $name of user $userId: $phase")
        stateFlow.value = TunnelState(userId, name, phase)
        store.readAlwaysOn()?.takeIf { it.userId == userId && it.name == name }?.let { scheduleRetry() }
    }

    // The system dropped the network of this connection (not of a later one): the tunnel goes down.
    private fun onUnwanted(generation: Int) {
        scope.launch {
            lock.withLock {
                if (generation != generations.get()) return@withLock
                val state = stateFlow.value
                stopLocked()
                fail(state.userId, state.name.orEmpty(), TunnelPhase.FAILED_START)
            }
        }
    }

    // A tunnel left by a previous run of this process (it crashed or was restarted) has no network any more.
    private suspend fun removeLeftover() {
        if (hasInterface()) netCtl.downTunnel()
    }

    private fun hasInterface(): Boolean = File("/sys/class/net/${WgFiles.INTERFACE}").exists()

    // The tunnel that comes up on its own follows the default network: connected when one comes (at boot too).
    private fun watchDefaultNetwork() {
        connectivity.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                scope.launch { lock.withLock { connectAlwaysOn() } }
            }
        })
    }

    private suspend fun connectAlwaysOn() {
        val alwaysOn = store.readAlwaysOn() ?: return
        val current = stateFlow.value
        if (current.phase == TunnelPhase.UP && current.userId == alwaysOn.userId && current.name == alwaysOn.name) return
        if (current.isBusy && current.userId != alwaysOn.userId) return
        connectLocked(alwaysOn.userId, alwaysOn.name)
    }

    private fun scheduleRetry() {
        scope.launch {
            delay(RETRY_MS)
            lock.withLock { connectAlwaysOn() }
        }
    }

    // The ranges the system blocks keep their count across a restart of this process, not across a reboot: the
    // file says which ones are in place, for this boot.
    private fun applyLockdown(alwaysOn: AlwaysOn?) {
        val wanted = alwaysOn?.takeIf { it.isLockdown }?.let { buildLockdownRanges(it) }.orEmpty()
        if (wanted == lockdownRanges) return
        setRequireVpn(false, lockdownRanges)
        setRequireVpn(true, wanted)
        lockdownRanges = wanted
        NetFiles.writeAtomic(lockdownFile, readBootId() + "\n" + wanted.joinToString("\n") { "${it.first} ${it.last}" })
    }

    private fun readAppliedLockdown(): List<IntRange> {
        val lines = runCatching { lockdownFile.readLines() }.getOrNull().orEmpty()
        val isThisBoot = lines.firstOrNull()?.let { it.isNotEmpty() && it == readBootId() } == true
        return lines.drop(1).takeIf { isThisBoot }.orEmpty()
            .mapNotNull { line -> line.split(' ').mapNotNull { it.toIntOrNull() }.takeIf { it.size == 2 }?.let { it[0]..it[1] } }
    }

    private fun readBootId(): String = runCatching { File(BOOT_ID).readText().trim() }.getOrDefault("")

    private fun setRequireVpn(isRequired: Boolean, ranges: List<IntRange>) {
        if (ranges.isEmpty()) return
        runCatching { connectivity.setRequireVpnForUids(isRequired, ranges.map { Range(it.first, it.last) }) }
            .onFailure { Log.w(TAG, "lockdown $isRequired refused", it) }
    }

    // The tunnel's apps, the same ranges its network covers.
    private fun buildLockdownRanges(alwaysOn: AlwaysOn): List<IntRange> =
        VpnUids.buildLockdown(buildRanges(alwaysOn.userId, store.read(alwaysOn.userId, alwaysOn.name)?.let(TunnelConfigs::parse)))

    // IncludedApplications or ExcludedApplications of the file, by package name, as uids of that user. Listed apps
    // that are not installed are skipped; when none of the included ones is, the tunnel covers every app.
    private fun buildRanges(userId: Int, config: Config?): List<IntRange> {
        val face = config?.`interface`
        val included = findUids(userId, face?.includedApplications.orEmpty())
        val excluded = findUids(userId, face?.excludedApplications.orEmpty())
        return VpnUids.build(userId, included, excluded, listOf(Process.myUid()))
    }

    private fun findUids(userId: Int, packages: Collection<String>): List<Int> {
        if (packages.isEmpty()) return emptyList()
        val packageManager = runCatching { context.createContextAsUser(UserHandle.of(userId), 0).packageManager }.getOrNull() ?: return emptyList()
        return packages.mapNotNull { runCatching { packageManager.getPackageUid(it, 0) }.getOrNull() }
    }

    private companion object {
        const val TAG = "PcNetworkVpn"
        const val RETRY_MS = 30_000L
        const val BOOT_ID = "/proc/sys/kernel/random/boot_id"
    }
}
