package org.lineageos.pcnetwork

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Process
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.lineageos.pcnetwork.core.AppRule
import org.lineageos.pcnetwork.core.DnsLog
import org.lineageos.pcnetwork.core.DnsQuery
import org.lineageos.pcnetwork.core.DomainRule
import org.lineageos.pcnetwork.core.DomainRulesJson
import org.lineageos.pcnetwork.core.Flow
import org.lineageos.pcnetwork.core.FlowJoiner
import org.lineageos.pcnetwork.core.FlowTracker
import org.lineageos.pcnetwork.core.GlobalLimit
import org.lineageos.pcnetwork.core.HostName
import org.lineageos.pcnetwork.core.NetBlock
import org.lineageos.pcnetwork.core.RateMeter
import org.lineageos.pcnetwork.core.SnapshotParser
import org.lineageos.pcnetwork.core.UidDomainRule
import org.lineageos.pcnetwork.vpn.TunnelBoard

/** What the last apply achieved, for the screens to say. */
data class EngineStatus(val isShapingOk: Boolean = true, val isDomainFileOk: Boolean = true, val isHostFileOk: Boolean = true)

/**
 * The manager's brain in each user's process (the system user's is alive from boot, PcNetworkApp). It writes
 * the system's per-app restrictions, hands the rules of this user's apps, its domain rules and the global limit
 * to the system side of the system user (ShapingProvider), watches the connections and the DNS lookups, and
 * gives new apps the defaults.
 */
class NetworkEngine(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val gateway = PolicyGateway(context)
    private val shaping = ShapingClient(context)
    private val meter = RateMeter()
    private val viewers = AtomicInteger(0)
    private val applyRequests = Channel<Unit>(Channel.CONFLATED)
    private var dnsSeq = 0L

    val store = RuleStore(context)
    val catalog = AppCatalog(context)
    val dns = DnsLog()
    val tracker = FlowTracker()

    /** This user's WireGuard tunnels, kept by the system user's process (VPN page). */
    val tunnels = TunnelBoard(context)

    private val blocksState = MutableStateFlow<Map<Int, Set<NetBlock>>>(emptyMap())
    private val ratesState = MutableStateFlow<Map<Int, RateMeter.Rate>>(emptyMap())
    private val activeState = MutableStateFlow<List<Flow>>(emptyList())
    private val historyState = MutableStateFlow<List<Flow>>(emptyList())
    private val lookupsState = MutableStateFlow<List<DnsQuery>>(emptyList())
    private val statusState = MutableStateFlow(EngineStatus())
    private val globalState = MutableStateFlow(GlobalLimit())
    private val hostNamesState = MutableStateFlow<List<HostName>>(emptyList())

    /** The system's restrictions per uid (they also change from Settings > App info). */
    val blocks: StateFlow<Map<Int, Set<NetBlock>>> = blocksState
    val rates: StateFlow<Map<Int, RateMeter.Rate>> = ratesState
    val activeFlows: StateFlow<List<Flow>> = activeState
    val history: StateFlow<List<Flow>> = historyState
    val lookups: StateFlow<List<DnsQuery>> = lookupsState
    val status: StateFlow<EngineStatus> = statusState

    /** The speed limit of the whole device, as the shaper of the system user keeps it. */
    val global: StateFlow<GlobalLimit> = globalState

    /** The host names of the whole device (name to address), as the system user's process keeps them. */
    val hostNames: StateFlow<List<HostName>> = hostNamesState

    fun start() {
        giveFirstRunBaseline()
        tracker.loadHistory(store.readHistory())
        watchPackages()
        scope.launch { runApplyLoop() }
        scope.launch { runMonitorLoop() }
        refreshBlocks()
        requestApply()
    }

    /** The rule the screens show: what the person saved, with the restrictions as the system has them now. */
    fun findRule(packageName: String): AppRule {
        val uid = catalog.findUid(packageName) ?: return store.findRule(packageName)
        return store.findRule(packageName).copy(blocks = blocksState.value[uid].orEmpty())
    }

    fun saveRule(packageName: String, rule: AppRule) {
        val uid = catalog.findUid(packageName) ?: return
        store.setRule(packageName, rule)
        scope.launch(Dispatchers.IO) { writeBlocks(uid, rule) }
        requestApply()
    }

    fun saveGlobal(limit: GlobalLimit) {
        globalState.value = limit
        scope.launch(Dispatchers.IO) { shaping.setGlobal(limit)?.let(::onShapingState) }
    }

    fun setDefaults(rule: AppRule) = store.setDefaults(rule)

    fun saveHostNames(entries: List<HostName>) {
        hostNamesState.value = entries
        scope.launch(Dispatchers.IO) { shaping.setHostNames(entries)?.let(::onShapingState) }
    }

    fun blockDomain(rule: DomainRule) {
        store.addDomain(rule)
        requestApply()
    }

    fun unblockDomain(rule: DomainRule) {
        store.removeDomain(rule)
        requestApply()
    }

    fun onViewerStarted() {
        viewers.incrementAndGet()
    }

    fun onViewerStopped() {
        viewers.decrementAndGet()
    }

    fun refreshBlocks() {
        blocksState.value = runCatching { gateway.readAll() }.getOrDefault(blocksState.value)
    }

    private fun requestApply() {
        applyRequests.trySend(Unit)
    }

    // The system refuses restrictions on uids that are not apps (Android system and the other shared groups).
    private fun writeBlocks(uid: Int, rule: AppRule) {
        if (!Process.isApplicationUid(uid)) return
        gateway.write(uid, rule.blocks)
        refreshBlocks()
    }

    private fun giveFirstRunBaseline() {
        if (!store.isFirstRun) return
        store.markKnown(catalog.findApps().map { it.packageName })
    }

    // Any change reads the app list again (System updates appears when its launcher entry is turned on at
    // boot) and hands the rules again (a reinstalled app has a new uid).
    private fun watchPackages() {
        val filter = IntentFilter().apply {
            PACKAGE_ACTIONS.forEach(::addAction)
            addDataScheme("package")
        }
        context.registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                catalog.invalidate()
                requestApply()
                if (intent.action != Intent.ACTION_PACKAGE_ADDED || intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return
                intent.data?.schemeSpecificPart?.let(::onPackageAdded)
            }
        }, filter)
    }

    // Only apps installed after the manager first ran get the defaults; the ones already there keep their rules.
    private fun onPackageAdded(packageName: String) {
        if (packageName in store.knownPackages) return
        store.markKnown(listOf(packageName))
        val defaults = store.defaults.value
        if (defaults.isEmpty || catalog.findEntry(packageName)?.isApp != true) return
        saveRule(packageName, defaults)
    }

    private suspend fun runApplyLoop() {
        for (request in applyRequests) {
            delay(DEBOUNCE_MS)
            withContext(Dispatchers.IO) { applyOnce() }
        }
    }

    private fun applyOnce() {
        val state = shaping.setRules(buildRulesByUid())?.let { shaping.setDomainRules(buildDomainRules()) }
        state?.let(::onShapingState) ?: run { statusState.value = EngineStatus(false, false, statusState.value.isHostFileOk) }
    }

    private fun onShapingState(state: ShapingState) {
        globalState.value = state.global
        hostNamesState.value = state.hostNames
        statusState.value = EngineStatus(state.isShapingOk, state.isDomainFileOk, state.isHostFileOk)
    }

    private fun buildRulesByUid(): Map<Int, AppRule> =
        store.rules.value.mapNotNull { (name, rule) -> catalog.findUid(name)?.let { it to rule } }.toMap()

    // Only the system user's process may write the DNS filter's file: the rules go there by uid, -1 for every
    // app and an app's uid in this user otherwise (1010xxx for user 10), so two users' apps never collide.
    private fun buildDomainRules(): List<UidDomainRule> =
        store.domains.value.rules.mapNotNull { rule -> findDomainUid(rule)?.let { UidDomainRule(it, rule.domain) } }

    private fun findDomainUid(rule: DomainRule): Int? =
        DomainRulesJson.ALL_UIDS.takeIf { rule.isForAllApps } ?: catalog.findUid(rule.packageName)

    private suspend fun runMonitorLoop() {
        var ticks = 0
        while (scope.isActive) {
            val isWatched = viewers.get() > 0
            if (isWatched) withContext(Dispatchers.IO) { sampleRates() }
            if (isWatched) withContext(Dispatchers.IO) { shaping.readState() }?.let(::onShapingState)
            withContext(Dispatchers.IO) { readDns() }
            sampleFlows()
            if (ticks % HISTORY_SAVE_TICKS == 0) store.writeHistory(tracker.findHistory().reversed())
            ticks++
            delay(if (isWatched) FAST_MS else SLOW_MS)
        }
    }

    // TrafficStats answers other uids only to the system uid of the system user (1000): this user's process (uid
    // 1001000 for user 10) got -1 for every app, so no rates. The system user's process reads them for every user.
    private fun sampleRates() {
        val uids = catalog.findApps().map { it.uid }.distinct().toIntArray()
        val traffic = shaping.readTraffic(uids) ?: return
        val now = System.currentTimeMillis()
        ratesState.value = traffic.mapValues { (uid, bytes) ->
            meter.update(uid, bytes.sent.coerceAtLeast(0), bytes.received.coerceAtLeast(0), now)
        }
    }

    // Only the system user's process receives the lookups (DnsListener): this user's come from there, after the last
    // one read. A smaller last number means that process started again, so the next read starts over.
    private fun readDns() {
        val batch = shaping.readDns(dnsSeq) ?: return
        if (batch.lastSeq < dnsSeq) {
            dnsSeq = 0L
            return
        }
        batch.events.forEach { dns.record(it.uid, it.host, it.addresses, it.timeMs, it.isOk) }
        dnsSeq = batch.lastSeq
    }

    private suspend fun sampleFlows() {
        val text = withContext(Dispatchers.IO) { shaping.readSnapshot() } ?: return
        val now = System.currentTimeMillis()
        val snapshot = SnapshotParser.parse(text)
        val flows = if (snapshot.conntrack.isEmpty()) FlowJoiner.joinSockets(snapshot.sockets, dns, now)
        else FlowJoiner.join(snapshot.sockets, snapshot.conntrack, dns, now)
        tracker.update(flows, now)
        activeState.value = tracker.findActive()
        historyState.value = tracker.findHistory()
        lookupsState.value = dns.recentQueries()
    }

    private companion object {
        val PACKAGE_ACTIONS = listOf(Intent.ACTION_PACKAGE_ADDED, Intent.ACTION_PACKAGE_REMOVED, Intent.ACTION_PACKAGE_CHANGED)
        const val DEBOUNCE_MS = 400L
        const val FAST_MS = 2500L
        const val SLOW_MS = 30000L
        const val HISTORY_SAVE_TICKS = 10
    }
}
