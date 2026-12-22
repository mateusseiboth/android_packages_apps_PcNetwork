package org.lineageos.pcnetwork

import android.app.ActivityManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkRequest
import android.os.UserHandle
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import org.lineageos.pcnetwork.core.AppRule
import org.lineageos.pcnetwork.core.GlobalLimit
import org.lineageos.pcnetwork.core.GlobalLimitCodec
import org.lineageos.pcnetwork.core.IpFamily
import org.lineageos.pcnetwork.core.ShapingPlan
import org.lineageos.pcnetwork.core.UidRuleCodec

/**
 * The one place that applies the bandwidth limits and the background block, in the system user's process
 * (alive from boot). Each user's engine hands it the rules of its apps by uid (ShapingProvider); it keeps
 * them with the global limit in its own files, so everything is in place again at boot before anyone signs
 * in, and applies them again when a network or its interfaces change.
 */
class Shaper(private val context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val netCtl = NetCtl()
    private val dir = File(context.filesDir, "shaping").apply { mkdirs() }
    private val importances = ConcurrentHashMap<Int, Int>()
    private val applyRequests = Channel<Unit>(Channel.CONFLATED)
    private val userRules = ConcurrentHashMap(readUserRules())
    private val globalState = MutableStateFlow(read(GLOBAL_FILE, GlobalLimitCodec::decode, GlobalLimit()))
    private val okState = MutableStateFlow(true)
    private var hasApplied = false

    val global: StateFlow<GlobalLimit> = globalState
    val isShapingOk: StateFlow<Boolean> = okState

    fun start() {
        watchNetworks()
        watchImportance()
        scope.launch { runApplyLoop() }
        requestApply()
    }

    /** The rules of one user's apps; only uids of that user are kept. */
    fun setUserRules(userId: Int, rules: Map<Int, AppRule>) {
        val own = rules.filterKeys { UserHandle.getUserId(it) == userId }
        if (userRules[userId] == own) return
        userRules[userId] = own
        write(File(dir, USER_PREFIX + userId), UidRuleCodec.encode(own))
        requestApply()
    }

    fun setGlobal(limit: GlobalLimit) {
        globalState.value = limit
        write(File(dir, GLOBAL_FILE), GlobalLimitCodec.encode(limit))
        requestApply()
    }

    suspend fun takeSnapshot(): File? = netCtl.takeSnapshot()

    private fun requestApply() {
        applyRequests.trySend(Unit)
    }

    private fun readUserRules(): Map<Int, Map<Int, AppRule>> =
        dir.listFiles().orEmpty()
            .filter { it.name.startsWith(USER_PREFIX) }
            .mapNotNull { file -> file.name.removePrefix(USER_PREFIX).toIntOrNull()?.let { it to read(file.name, UidRuleCodec::decode, emptyMap<Int, AppRule>()) } }
            .toMap()

    // Any network, VPNs and networks without internet included; a change of its interfaces (a stacked
    // interface such as clat's, a VPN's tunnel) needs the queues on the new interface too.
    private fun watchNetworks() {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        val request = NetworkRequest.Builder().clearCapabilities().build()
        connectivity.registerNetworkCallback(request, object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = requestApply()

            override fun onLost(network: Network) = requestApply()

            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) = requestApply()
        })
    }

    // The background block of every user's apps: the listener reports the uids of all users.
    private fun watchImportance() {
        val manager = context.getSystemService(ActivityManager::class.java)
        manager.addOnUidImportanceListener({ uid, importance ->
            importances[uid] = importance
            if (!isBackgroundRule(uid)) return@addOnUidImportanceListener
            requestApply()
        }, BACKGROUND_IMPORTANCE)
    }

    private fun isBackgroundRule(uid: Int): Boolean = userRules.values.any { it[uid]?.isBackgroundBlocked == true }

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

    // Nothing is touched on a device that never had a rule.
    private suspend fun applyOnce() {
        val rulesByUid = userRules.values.fold(emptyMap<Int, AppRule>()) { all, rules -> all + rules }
        val shaped = ShapingPlan.assign(rulesByUid)
        val inBackground = rulesByUid.filter { (uid, rule) -> rule.isBackgroundBlocked && isInBackground(uid) }.keys
        val global = globalState.value
        val hasWork = shaped.isNotEmpty() || inBackground.isNotEmpty() || global.hasLimit
        if (!hasApplied && !hasWork) return
        okState.value = netCtl.apply(
            ShapingPlan.buildRestore(shaped, inBackground, global, IpFamily.V4),
            ShapingPlan.buildRestore(shaped, inBackground, global, IpFamily.V6),
            ShapingPlan.buildClasses(shaped, global),
        )
        hasApplied = true
    }

    private fun <T> read(name: String, decode: (String) -> T, fallback: T): T =
        runCatching { decode(File(dir, name).readText()) }.getOrDefault(fallback)

    private fun write(file: File, text: String) {
        NetFiles.writeAtomic(file, text)
    }

    private companion object {
        const val BACKGROUND_IMPORTANCE = ActivityManager.RunningAppProcessInfo.IMPORTANCE_PERCEPTIBLE
        const val DEBOUNCE_MS = 400L
        const val GLOBAL_FILE = "global.tsv"
        const val USER_PREFIX = "user-"
    }
}
