package org.lineageos.pcnetwork

import android.app.ActivityManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkRequest
import android.net.TrafficStats
import java.util.concurrent.ConcurrentHashMap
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
import org.lineageos.pcnetwork.core.AppRule
import org.lineageos.pcnetwork.core.DnsLog
import org.lineageos.pcnetwork.core.DnsQuery
import org.lineageos.pcnetwork.core.DomainRule
import org.lineageos.pcnetwork.core.DomainRulesJson
import org.lineageos.pcnetwork.core.Flow
import org.lineageos.pcnetwork.core.FlowJoiner
import org.lineageos.pcnetwork.core.FlowTracker
import org.lineageos.pcnetwork.core.NetBlock
import org.lineageos.pcnetwork.core.RateMeter
import org.lineageos.pcnetwork.core.ShapingPlan
import org.lineageos.pcnetwork.core.SnapshotParser

/** What the last apply achieved, for the screens to say. */
data class EngineStatus(val isShapingOk: Boolean = true, val isDomainFileOk: Boolean = true)

/**
 * The manager's brain, alive from boot (PcNetworkApp). It writes the system's per-app restrictions, builds
 * the bandwidth and background rules and hands them to the root script, watches the connections and the
 * DNS lookups, and gives new apps the defaults.
 */
class NetworkEngine(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val gateway = PolicyGateway(context)
    private val netCtl = NetCtl()
    private val meter = RateMeter()
    private val importances = ConcurrentHashMap<Int, Int>()
    private val viewers = AtomicInteger(0)
    private val applyRequests = Channel<Unit>(Channel.CONFLATED)
    private var hasApplied = false

    val store = RuleStore(context)
    val catalog = AppCatalog(context)
    val dns = DnsLog()
    val tracker = FlowTracker()

    private val blocksState = MutableStateFlow<Map<Int, Set<NetBlock>>>(emptyMap())
    private val ratesState = MutableStateFlow<Map<Int, RateMeter.Rate>>(emptyMap())
    private val activeState = MutableStateFlow<List<Flow>>(emptyList())
    private val historyState = MutableStateFlow<List<Flow>>(emptyList())
    private val lookupsState = MutableStateFlow<List<DnsQuery>>(emptyList())
    private val statusState = MutableStateFlow(EngineStatus())

    /** The system's restrictions per uid (they also change from Settings > App info). */
    val blocks: StateFlow<Map<Int, Set<NetBlock>>> = blocksState
    val rates: StateFlow<Map<Int, RateMeter.Rate>> = ratesState
    val activeFlows: StateFlow<List<Flow>> = activeState
    val history: StateFlow<List<Flow>> = historyState
    val lookups: StateFlow<List<DnsQuery>> = lookupsState
    val status: StateFlow<EngineStatus> = statusState

    fun start() {
        giveFirstRunBaseline()
        tracker.loadHistory(store.readHistory())
        DnsListener(dns).keepRegistered(scope)
        watchNewPackages()
        watchNetworks()
        watchImportance()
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
        scope.launch(Dispatchers.IO) {
            gateway.write(uid, rule.blocks)
            refreshBlocks()
        }
        requestApply()
    }

    fun setDefaults(rule: AppRule) = store.setDefaults(rule)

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

    private fun giveFirstRunBaseline() {
        if (!store.isFirstRun) return
        store.markKnown(catalog.findApps().map { it.packageName })
    }

    private fun watchNewPackages() {
        val filter = IntentFilter(Intent.ACTION_PACKAGE_ADDED).apply { addDataScheme("package") }
        context.registerReceiver(object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return
                intent.data?.schemeSpecificPart?.let(::onPackageAdded)
            }
        }, filter)
    }

    // Only apps installed after the manager first ran get the defaults; the ones already there keep their rules.
    private fun onPackageAdded(packageName: String) {
        if (packageName in store.knownPackages) return
        store.markKnown(listOf(packageName))
        val defaults = store.defaults.value
        if (defaults.isEmpty || catalog.findEntry(packageName) == null) return
        saveRule(packageName, defaults)
    }

    private fun watchNetworks() {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        connectivity.registerNetworkCallback(NetworkRequest.Builder().build(), object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = requestApply()

            override fun onLost(network: Network) = requestApply()
        })
    }

    private fun watchImportance() {
        val manager = context.getSystemService(ActivityManager::class.java)
        manager.addOnUidImportanceListener({ uid, importance ->
            importances[uid] = importance
            if (store.rules.value.isEmpty()) return@addOnUidImportanceListener
            requestApply()
        }, BACKGROUND_IMPORTANCE)
    }

    private fun isInBackground(uid: Int): Boolean {
        val manager = context.getSystemService(ActivityManager::class.java)
        val importance = importances.getOrPut(uid) { manager.getUidImportance(uid) }
        return importance >= BACKGROUND_IMPORTANCE
    }

    private suspend fun runApplyLoop() {
        for (request in applyRequests) {
            delay(DEBOUNCE_MS)
            applyOnce()
        }
    }

    private suspend fun applyOnce() {
        val rulesByUid = store.rules.value.mapNotNull { (name, rule) -> catalog.findUid(name)?.let { it to rule } }.toMap()
        val shaped = ShapingPlan.assign(rulesByUid)
        val inBackground = rulesByUid.filter { (uid, rule) -> rule.isBackgroundBlocked && isInBackground(uid) }.keys
        val isShapingOk = !hasApplied && shaped.isEmpty() && inBackground.isEmpty() ||
            netCtl.apply(ShapingPlan.buildRestore(shaped, inBackground), ShapingPlan.buildClasses(shaped))
        hasApplied = hasApplied || shaped.isNotEmpty() || inBackground.isNotEmpty()
        statusState.value = EngineStatus(isShapingOk, exportDomainRules())
    }

    private fun exportDomainRules(): Boolean {
        val rules = store.domains.value.rules
        if (rules.isEmpty() && !NetFiles.DNS_RULES.exists()) return true
        return NetFiles.writeAtomic(NetFiles.DNS_RULES, DomainRulesJson.build(rules, catalog::findUid))
    }

    private suspend fun runMonitorLoop() {
        var ticks = 0
        while (scope.isActive) {
            val isWatched = viewers.get() > 0
            if (isWatched) sampleRates()
            sampleFlows()
            if (ticks % HISTORY_SAVE_TICKS == 0) store.writeHistory(tracker.findHistory().reversed())
            ticks++
            delay(if (isWatched) FAST_MS else SLOW_MS)
        }
    }

    private fun sampleRates() {
        val now = System.currentTimeMillis()
        ratesState.value = catalog.findApps().associate { app ->
            val sent = TrafficStats.getUidTxBytes(app.uid).coerceAtLeast(0)
            val received = TrafficStats.getUidRxBytes(app.uid).coerceAtLeast(0)
            app.uid to meter.update(app.uid, sent, received, now)
        }
    }

    private suspend fun sampleFlows() {
        val text = netCtl.readSnapshot() ?: return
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
        const val BACKGROUND_IMPORTANCE = ActivityManager.RunningAppProcessInfo.IMPORTANCE_PERCEPTIBLE
        const val DEBOUNCE_MS = 400L
        const val FAST_MS = 2500L
        const val SLOW_MS = 30000L
        const val HISTORY_SAVE_TICKS = 10
    }
}
