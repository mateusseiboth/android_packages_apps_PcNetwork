package org.lineageos.pcnetwork.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.SearchOff
import androidx.compose.material.icons.outlined.Sensors
import androidx.compose.material.icons.outlined.Upload
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.lineageos.pcnetwork.AppEntry
import org.lineageos.pcnetwork.NetworkEngine
import org.lineageos.pcnetwork.R
import org.lineageos.pcnetwork.core.AppRule
import org.lineageos.pcnetwork.core.RateMeter

/** How many readings of the total traffic the stat cards' sparklines keep. */
private const val TREND_CAPACITY = 30

/** The apps: a summary of the traffic, then the ones using the network now first, then the rest by name. */
@Composable
fun AppsPage(engine: NetworkEngine, onOpen: (String) -> Unit) {
    val context = LocalContext.current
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
    val restricted = remember(apps, findRule) { apps.count { isRestricted(findRule(it.packageName)) } }
    val down = rates.values.sumOf { it.receivedPerSecond }
    val up = rates.values.sumOf { it.sentPerSecond }
    var downTrend by remember { mutableStateOf(emptyList<Long>()) }
    var upTrend by remember { mutableStateOf(emptyList<Long>()) }
    LaunchedEffect(rates) {
        downTrend = (downTrend + down).takeLast(TREND_CAPACITY)
        upTrend = (upTrend + up).takeLast(TREND_CAPACITY)
    }

    LazyPage {
        item {
            PageHeader(
                title = stringResource(R.string.tab_apps),
                subtitle = stringResource(R.string.apps_subtitle),
                leading = { IconTile(Icons.Outlined.Apps, Accent.PRIMARY, size = 56.dp) },
                actions = { SystemAppsChip(isShowingSystem) { isShowingSystem = it } },
            )
        }
        gap()
        item {
            val colors = MaterialTheme.colorScheme
            StatGrid(
                listOf<@Composable (Modifier) -> Unit>(
                    { modifier ->
                        StatCard(
                            stringResource(R.string.stat_active), busy.size.toString(), Icons.Outlined.Sensors, Accent.PRIMARY, modifier,
                            caption = stringResource(R.string.stat_of_total, apps.size),
                        )
                    },
                    { modifier ->
                        StatCard(
                            stringResource(R.string.stat_restricted), restricted.toString(), Icons.Outlined.Block, Accent.ERROR, modifier,
                            caption = stringResource(R.string.stat_of_total, apps.size),
                        )
                    },
                    { modifier ->
                        StatCard(stringResource(R.string.stat_download), formatRate(context, down), Icons.Outlined.Download, Accent.SECONDARY, modifier) {
                            Sparkline(buildTrendPoints(downTrend, TREND_CAPACITY), colors.secondary)
                        }
                    },
                    { modifier ->
                        StatCard(stringResource(R.string.stat_upload), formatRate(context, up), Icons.Outlined.Upload, Accent.TERTIARY, modifier) {
                            Sparkline(buildTrendPoints(upTrend, TREND_CAPACITY), colors.tertiary)
                        }
                    },
                ),
            )
        }
        gap()
        item { CardSegment(isFirst = true, isLast = false) { SearchField(query) { query = it } } }
        if (busyByTraffic.isNotEmpty()) {
            stickyHeader(key = "now-header") { CardSegment(isFirst = false, isLast = false) { ListSection(stringResource(R.string.section_now), busyByTraffic.size) } }
            appItems(busyByTraffic, "now", engine, findRule, rates, onOpen)
        }
        stickyHeader(key = "all-header") { CardSegment(isFirst = false, isLast = false) { ListSection(stringResource(R.string.section_all_apps), idle.size) } }
        if (idle.isEmpty()) {
            item {
                CardSegment(isFirst = false, isLast = false) {
                    EmptyState(Icons.Outlined.SearchOff, stringResource(R.string.no_apps), body = stringResource(R.string.no_apps_body), isCompact = true)
                }
            }
        }
        appItems(idle, "all", engine, findRule, emptyMap(), onOpen)
        item { CardSegment(isFirst = false, isLast = true) { Spacer(Modifier.height(4.dp)) } }
    }
}

private fun LazyListScope.appItems(
    apps: List<AppEntry>,
    section: String,
    engine: NetworkEngine,
    findRule: (String) -> AppRule,
    rates: Map<Int, RateMeter.Rate>,
    onOpen: (String) -> Unit,
) {
    items(apps, key = { "$section-${it.uid}" }) { app ->
        CardSegment(isFirst = false, isLast = false) { AppRow(engine, app, findRule(app.packageName), rates[app.uid], onOpen) }
    }
}

@Composable
private fun SystemAppsChip(isOn: Boolean, onChange: (Boolean) -> Unit) {
    FilterChip(
        selected = isOn,
        onClick = { onChange(!isOn) },
        label = { Text(stringResource(R.string.show_system_apps)) },
        leadingIcon = { if (isOn) Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(FilterChipDefaults.IconSize)) },
    )
}

/** The rounded search field at the top of the list. */
@Composable
private fun SearchField(query: String, onChange: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    TextField(
        value = query,
        onValueChange = onChange,
        placeholder = { Text(stringResource(R.string.search_apps)) },
        leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
        trailingIcon = {
            if (query.isNotEmpty()) {
                IconButton(onClick = { onChange("") }) { Icon(Icons.Outlined.Close, contentDescription = stringResource(R.string.search_clear)) }
            }
        },
        singleLine = true,
        shape = PILL_SHAPE,
        colors = TextFieldDefaults.colors(
            focusedContainerColor = colors.surfaceContainerHigh,
            unfocusedContainerColor = colors.surfaceContainerHigh,
            focusedIndicatorColor = Color.Transparent,
            unfocusedIndicatorColor = Color.Transparent,
        ),
        modifier = Modifier.fillMaxWidth().padding(8.dp),
    )
}

/** A list section's title and how many rows it has; it stays on top while its rows scroll under it. */
@Composable
fun ListSection(title: String, count: Int) {
    Row(
        Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 14.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
        Text(
            count.toString(),
            Modifier.clip(PILL_SHAPE).background(MaterialTheme.colorScheme.secondaryContainer).padding(horizontal = 8.dp, vertical = 1.dp),
            style = MaterialTheme.typography.labelMedium.tabular(),
            color = MaterialTheme.colorScheme.onSecondaryContainer,
        )
    }
}

@Composable
private fun AppRow(engine: NetworkEngine, app: AppEntry, rule: AppRule, rate: RateMeter.Rate?, onOpen: (String) -> Unit) {
    HoverRow(onClick = { onOpen(app.packageName) }) {
        AppIcon(engine.catalog, app.packageName, app.label)
        Column(Modifier.weight(1f)) {
            Text(app.label, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(app.packageName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        rate?.takeIf { it.isBusy }?.let { RateColumns(it) }
        TonalLabel(summarizeRule(rule), accentOf(rule), Modifier.widthIn(max = 240.dp))
        Icon(Icons.Outlined.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.outline)
    }
}

/** Download and upload per second, right aligned with even digits; read out as one sentence. */
@Composable
private fun RateColumns(rate: RateMeter.Rate) {
    val context = LocalContext.current
    val sentence = stringResource(R.string.rate_line, formatBytes(context, rate.receivedPerSecond), formatBytes(context, rate.sentPerSecond))
    Row(Modifier.clearAndSetSemantics { contentDescription = sentence }, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        RateCell(Icons.Outlined.ArrowDownward, formatRate(context, rate.receivedPerSecond), MaterialTheme.colorScheme.secondary)
        RateCell(Icons.Outlined.ArrowUpward, formatRate(context, rate.sentPerSecond), MaterialTheme.colorScheme.tertiary)
    }
}

@Composable
private fun RateCell(icon: ImageVector, text: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(16.dp))
        Text(
            text,
            Modifier.widthIn(min = 76.dp),
            style = MaterialTheme.typography.bodyMedium.tabular(),
            textAlign = TextAlign.End,
            maxLines = 1,
        )
    }
}
