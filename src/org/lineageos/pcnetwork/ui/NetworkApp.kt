package org.lineageos.pcnetwork.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Timeline
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VpnKey
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Timeline
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.VpnKey
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import org.lineageos.pcnetwork.NetworkEngine
import org.lineageos.pcnetwork.R

private class PageSpec(
    val titleRes: Int,
    val icon: ImageVector,
    val selectedIcon: ImageVector,
    val content: @Composable (NetworkEngine, (String) -> Unit) -> Unit,
)

private val PAGES = listOf(
    PageSpec(R.string.tab_apps, Icons.Outlined.Apps, Icons.Filled.Apps) { engine, onOpen -> AppsPage(engine, onOpen) },
    PageSpec(R.string.tab_activity, Icons.Outlined.Timeline, Icons.Filled.Timeline) { engine, _ -> ActivityPage(engine) },
    PageSpec(R.string.tab_defaults, Icons.Outlined.Tune, Icons.Filled.Tune) { engine, _ -> DefaultsPage(engine) },
    PageSpec(R.string.tab_device, Icons.Outlined.Speed, Icons.Filled.Speed) { engine, _ -> DeviceLimitPage(engine) },
    PageSpec(R.string.tab_hosts, Icons.Outlined.Dns, Icons.Filled.Dns) { engine, _ -> HostNamesPage(engine) },
    PageSpec(R.string.tab_vpn, Icons.Outlined.VpnKey, Icons.Filled.VpnKey) { engine, _ -> VpnPage(engine) },
)

/** The page the VPN intent (the tunnel's notification, Settings) opens. */
val VPN_PAGE = PAGES.lastIndex

/** What fills the page area: one of the pages, or an app opened from the list over it. */
private data class Screen(val page: Int, val packageName: String?)

/** The sidebar with the pages, and one app's page over them when an app is opened. */
@Composable
fun NetworkApp(engine: NetworkEngine, startPackage: String?, startPage: Int = 0) {
    var openPackage by rememberSaveable { mutableStateOf(startPackage) }
    var page by rememberSaveable { mutableIntStateOf(startPage) }
    BackHandler(enabled = openPackage != null) { openPackage = null }

    AppWindow(
        modifier = Modifier.windowInsetsPadding(WindowInsets.safeDrawing),
        sidebar = { isCompact ->
            Sidebar(stringResource(R.string.app_name), Icons.Filled.Hub, isCompact) {
                PAGES.forEachIndexed { index, spec ->
                    NavItem(stringResource(spec.titleRes), spec.icon, spec.selectedIcon, isSelected = page == index, isCompact = isCompact) {
                        page = index
                        openPackage = null
                    }
                }
            }
        },
    ) {
        AnimatedContent(
            targetState = Screen(page, openPackage),
            modifier = Modifier.fillMaxSize(),
            transitionSpec = { (fadeIn(tween(220)) + slideInVertically(tween(220)) { it / 40 }) togetherWith fadeOut(tween(120)) },
            label = "page",
        ) { screen ->
            screen.packageName?.let { AppDetailPage(engine, it, onBack = { openPackage = null }) }
                ?: PAGES[screen.page].content(engine) { openPackage = it }
        }
    }
}
