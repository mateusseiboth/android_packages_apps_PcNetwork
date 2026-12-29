package org.lineageos.pcnetwork

import android.content.Intent
import android.content.res.Configuration
import android.os.Bundle
import android.view.WindowInsetsController
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import org.lineageos.pcnetwork.ui.NetworkApp
import org.lineageos.pcnetwork.ui.NetworkTheme
import org.lineageos.pcnetwork.ui.VPN_PAGE
import org.lineageos.pcnetwork.vpn.TunnelNotice

class MainActivity : ComponentActivity() {
    private val engine: NetworkEngine get() = (application as PcNetworkApp).engine

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val startPackage = intent?.getStringExtra(EXTRA_PACKAGE)
        val startPage = VPN_PAGE.takeIf { intent?.action == TunnelNotice.ACTION_VPN } ?: 0
        setContent {
            NetworkTheme {
                NetworkApp(engine, startPackage, startPage)
            }
        }
    }

    // The monitor reads faster while a screen is open.
    override fun onStart() {
        super.onStart()
        engine.onViewerStarted()
        engine.refreshBlocks()
    }

    override fun onStop() {
        engine.onViewerStopped()
        super.onStop()
    }

    // uiMode is in configChanges: the caption the shell draws follows the theme only when set by hand.
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val isNight = newConfig.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
        val light = WindowInsetsController.APPEARANCE_LIGHT_CAPTION_BARS or
            WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
            WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        window.insetsController?.setSystemBarsAppearance(if (isNight) 0 else light, light)
    }

    private companion object {
        const val EXTRA_PACKAGE = Intent.EXTRA_PACKAGE_NAME
    }
}
