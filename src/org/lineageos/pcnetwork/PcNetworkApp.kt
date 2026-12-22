package org.lineageos.pcnetwork

import android.app.Application
import android.os.Process

/**
 * Persistent: the engine runs from boot, so new apps get the defaults and the DNS lookups are logged. The
 * shaper runs only in the system user's process, the one alive from boot and allowed into /data/misc/pcnet;
 * with a headless system user the person's screens run in another process (user 10) and reach it through
 * ShapingProvider.
 */
class PcNetworkApp : Application() {
    lateinit var engine: NetworkEngine
        private set

    var shaper: Shaper? = null
        private set

    override fun onCreate() {
        super.onCreate()
        shaper = Shaper(this).takeIf { Process.myUserHandle().isSystem }?.also(Shaper::start)
        engine = NetworkEngine(this).also(NetworkEngine::start)
    }
}
