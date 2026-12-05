package org.lineageos.pcnetwork.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.res.stringResource
import org.lineageos.pcnetwork.NetworkEngine
import org.lineageos.pcnetwork.R

private class TabSpec(val titleRes: Int, val content: @Composable (NetworkEngine, (String) -> Unit) -> Unit)

private val TABS = listOf(
    TabSpec(R.string.tab_apps) { engine, onOpen -> AppsPage(engine, onOpen) },
    TabSpec(R.string.tab_activity) { engine, _ -> ActivityPage(engine) },
    TabSpec(R.string.tab_defaults) { engine, _ -> DefaultsPage(engine) },
)

/** The three tabs, and one app's page over them when an app is opened. */
@Composable
fun NetworkApp(engine: NetworkEngine, startPackage: String?) {
    var openPackage by rememberSaveable { mutableStateOf(startPackage) }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    BackHandler(enabled = openPackage != null) { openPackage = null }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            val current = openPackage
            if (current != null) {
                AppDetailPage(engine, current, onBack = { openPackage = null })
                return@Column
            }
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
                Column(Modifier.widthIn(max = 880.dp).fillMaxWidth()) {
                    Text(
                        stringResource(R.string.app_name),
                        style = MaterialTheme.typography.titleLarge,
                        modifier = Modifier.padding(start = 24.dp, top = 16.dp, bottom = 8.dp),
                    )
                    PrimaryTabRow(selectedTabIndex = tab, containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                        TABS.forEachIndexed { index, spec ->
                            Tab(selected = tab == index, onClick = { tab = index }, text = { Text(stringResource(spec.titleRes)) })
                        }
                    }
                }
            }
            TABS[tab].content(engine) { openPackage = it }
        }
    }
}
