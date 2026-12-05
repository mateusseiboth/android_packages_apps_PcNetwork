package org.lineageos.pcnetwork.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material3.Icon
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.lineageos.pcnetwork.AppEntry
import org.lineageos.pcnetwork.NetworkEngine
import org.lineageos.pcnetwork.R
import org.lineageos.pcnetwork.core.AppRule
import org.lineageos.pcnetwork.core.RateMeter

/** The apps: the ones using the network now first, then the rest by name. */
@Composable
fun AppsPage(engine: NetworkEngine, onOpen: (String) -> Unit) {
    val apps = remember { engine.catalog.findApps() }
    val rates by engine.rates.collectAsState()
    val rules by engine.store.rules.collectAsState()
    val blocks by engine.blocks.collectAsState()
    // A new lambda whenever a rule or a system restriction changes, so the rows read the rules again.
    val findRule = remember(rules, blocks) { { packageName: String -> engine.findRule(packageName) } }
    var query by rememberSaveable { mutableStateOf("") }
    var isShowingSystem by rememberSaveable { mutableStateOf(false) }

    val visible = apps.filter { (isShowingSystem || !it.isSystem) && it.label.contains(query, ignoreCase = true) }
    val (busy, idle) = visible.partition { rates[it.uid]?.isBusy == true }
    val busyByTraffic = busy.sortedByDescending { rates[it.uid]!!.let { rate -> rate.sentPerSecond + rate.receivedPerSecond } }

    PageFrame {
        OutlinedTextField(
            value = query,
            onValueChange = { query = it },
            label = { Text(stringResource(R.string.search_apps)) },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            singleLine = true,
            shape = RoundedCornerShape(28.dp),
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
        )
        Box(Modifier.padding(horizontal = 8.dp)) {
            SwitchRow(stringResource(R.string.show_system_apps), null, isShowingSystem) { isShowingSystem = it }
        }
        Panel(Modifier.weight(1f).padding(bottom = 16.dp)) {
            LazyColumn(contentPadding = PaddingValues(bottom = 8.dp)) {
                if (busyByTraffic.isNotEmpty()) {
                    item { SectionTitle(stringResource(R.string.section_now), start = 16.dp) }
                    items(busyByTraffic, key = { "now-${it.uid}" }) { AppRow(engine, it, findRule, rates[it.uid], onOpen) }
                }
                item { SectionTitle(stringResource(R.string.section_all_apps), start = 16.dp) }
                if (idle.isEmpty()) item { EmptyNote(Icons.Filled.SearchOff, stringResource(R.string.no_apps)) }
                items(idle, key = { it.uid }) { AppRow(engine, it, findRule, null, onOpen) }
            }
        }
    }
}

@Composable
private fun AppRow(
    engine: NetworkEngine,
    app: AppEntry,
    findRule: (String) -> AppRule,
    rate: RateMeter.Rate?,
    onOpen: (String) -> Unit,
) {
    val context = LocalContext.current
    Row(
        Modifier.fillMaxWidth().clickable { onOpen(app.packageName) }.padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        AppIcon(engine.catalog, app.packageName)
        Column(Modifier.weight(1f)) {
            Text(app.label, style = MaterialTheme.typography.bodyLarge)
            Text(summarizeRule(findRule(app.packageName)), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            rate?.takeIf { it.isBusy }?.let {
                Text(
                    stringResource(R.string.rate_line, formatBytes(context, it.receivedPerSecond), formatBytes(context, it.sentPerSecond)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
        Icon(Icons.Filled.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.outline)
    }
}
