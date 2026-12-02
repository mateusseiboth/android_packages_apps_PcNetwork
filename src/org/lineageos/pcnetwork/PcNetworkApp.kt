package org.lineageos.pcnetwork

import android.app.Application

/** Persistent: the engine runs from boot, so new apps get the defaults and the DNS lookups are logged. */
class PcNetworkApp : Application() {
    lateinit var engine: NetworkEngine
        private set

    override fun onCreate() {
        super.onCreate()
        engine = NetworkEngine(this).also(NetworkEngine::start)
    }
}
