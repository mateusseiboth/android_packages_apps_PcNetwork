package org.lineageos.pcnetwork

import android.app.Application
import android.os.Process
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.lineageos.pcnetwork.core.DnsFeed
import org.lineageos.pcnetwork.vpn.TunnelController

/**
 * What only the system user's process runs: the shaper, the writers of the DNS filter's rules file and of the host
 * names file, the WireGuard tunnels and the DNS lookups of every user (only uid 1000 may receive them, DnsListener).
 * That process is alive from boot and allowed into /data/misc/pcnet and /data/misc/pc-dnsfilter.
 */
class SystemSide(val shaper: Shaper, val dnsRules: DnsRuleWriter, val hostNames: HostNameWriter, val tunnels: TunnelController) {
    val dnsFeed = DnsFeed()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    fun start() {
        shaper.start()
        dnsRules.start()
        hostNames.start()
        tunnels.start()
        DnsListener(dnsFeed).keepRegistered(scope)
    }
}

/**
 * Persistent: the engine runs from boot, so new apps get the defaults and the DNS lookups are logged. With a
 * headless system user the person's screens run in another process (user 10) and reach the system side through
 * ShapingProvider.
 */
class PcNetworkApp : Application() {
    lateinit var engine: NetworkEngine
        private set

    var systemSide: SystemSide? = null
        private set

    override fun onCreate() {
        super.onCreate()
        systemSide = Process.myUserHandle().takeIf { it.isSystem }
            ?.let { SystemSide(Shaper(this), DnsRuleWriter(this), HostNameWriter(this), TunnelController(this, NetCtl())) }
            ?.also(SystemSide::start)
        engine = NetworkEngine(this).also(NetworkEngine::start)
    }
}
