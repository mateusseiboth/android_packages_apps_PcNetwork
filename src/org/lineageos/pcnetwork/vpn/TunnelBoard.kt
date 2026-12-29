package org.lineageos.pcnetwork.vpn

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.lineageos.pcnetwork.core.PeerStatus
import org.lineageos.pcnetwork.core.TunnelPhase
import org.lineageos.pcnetwork.core.WgDump

/** What a call could not do, for the VPN page to say. */
enum class TunnelProblem { UNAVAILABLE, OTHER_USER, NOT_SAVED }

/**
 * The VPN page's model in each user's process: this user's tunnels and the peers of the one up, read from the system
 * user's side (TunnelClient) off the main thread.
 */
class TunnelBoard(context: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val client = TunnelClient(context)
    private val overviewState = MutableStateFlow(TunnelOverview())
    private val peersState = MutableStateFlow<List<PeerStatus>>(emptyList())
    private val problemState = MutableStateFlow<TunnelProblem?>(null)

    val overview: StateFlow<TunnelOverview> = overviewState
    val peers: StateFlow<List<PeerStatus>> = peersState
    val problem: StateFlow<TunnelProblem?> = problemState

    /** Reads the overview, and the peers while the tunnel is up, until the page leaves. */
    suspend fun watch() = withContext(Dispatchers.IO) {
        while (isActive) {
            val reply = client.readOverview()
            accept(reply)
            peersState.value = reply?.takeIf { it.overview.phase == TunnelPhase.UP }
                ?.let { client.readStatus()?.dump }?.let(WgDump::parse).orEmpty()
            delay(REFRESH_MS)
        }
    }

    suspend fun read(name: String): String? = withContext(Dispatchers.IO) { client.read(name)?.config }

    /** True when the system user's side kept it. */
    suspend fun save(name: String, text: String, oldName: String?): Boolean = withContext(Dispatchers.IO) {
        val reply = client.save(name, text, oldName)
        accept(reply)
        val isSaved = reply?.isSaved == true
        problemState.value = TunnelProblem.NOT_SAVED.takeUnless { isSaved }
        isSaved
    }

    fun delete(name: String) = launchCall { client.delete(name) }

    fun connect(name: String) = launchCall {
        val reply = client.connect(name)
        problemState.value = TunnelProblem.OTHER_USER.takeIf { reply != null && !reply.isAccepted }
        reply
    }

    fun disconnect() = launchCall { client.disconnect() }

    fun setAlwaysOn(name: String?, isLockdown: Boolean) = launchCall { client.setAlwaysOn(name, isLockdown) }

    fun clearProblem() {
        problemState.value = null
    }

    private fun launchCall(call: () -> TunnelReply?) {
        scope.launch { accept(call()) }
    }

    private fun accept(reply: TunnelReply?) {
        reply?.let { overviewState.value = it.overview }
        problemState.value = TunnelProblem.UNAVAILABLE.takeIf { reply == null } ?: problemState.value.takeUnless { it == TunnelProblem.UNAVAILABLE }
    }

    private companion object {
        const val REFRESH_MS = 2000L
    }
}
