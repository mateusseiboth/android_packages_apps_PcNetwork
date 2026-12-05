package org.lineageos.pcnetwork.ui

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.SyncAlt
import androidx.compose.material.icons.outlined.Timeline
import androidx.compose.material.icons.outlined.TravelExplore
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.lineageos.pcnetwork.NetworkEngine
import org.lineageos.pcnetwork.R
import org.lineageos.pcnetwork.core.DnsQuery
import org.lineageos.pcnetwork.core.Flow

private class ActivityView(val titleRes: Int, val icon: ImageVector)

private val VIEWS = listOf(
    ActivityView(R.string.activity_now, Icons.Outlined.SyncAlt),
    ActivityView(R.string.activity_history, Icons.Outlined.History),
    ActivityView(R.string.activity_lookups, Icons.Outlined.TravelExplore),
)

/** Who connects to what: the open connections, the recent ones and the lookups. Click a row to block its domain. */
@Composable
fun ActivityPage(engine: NetworkEngine) {
    val active by engine.activeFlows.collectAsState()
    val history by engine.history.collectAsState()
    val lookups by engine.lookups.collectAsState()
    var view by rememberSaveable { mutableIntStateOf(0) }
    var target by remember { mutableStateOf<BlockTarget?>(null) }
    val onFlow = { flow: Flow -> target = buildTarget(engine, flow.uid, flow.host) }

    LazyPage {
        item {
            PageHeader(
                title = stringResource(R.string.tab_activity),
                subtitle = stringResource(R.string.activity_subtitle),
                leading = { IconTile(Icons.Outlined.Timeline, Accent.PRIMARY, size = 56.dp) },
            )
        }
        gap()
        item { ActivityStats(active, lookups) }
        gap()
        item {
            CardSegment(isFirst = true, isLast = false) {
                CardHeader(
                    stringResource(VIEWS[view].titleRes),
                    Modifier.padding(start = 16.dp, top = 16.dp, end = 16.dp, bottom = 8.dp),
                    icon = VIEWS[view].icon,
                    accent = Accent.SECONDARY,
                    actions = { ViewSwitch(view) { view = it } },
                )
            }
        }
        when (view) {
            0 -> flowItems(engine, active, onFlow)
            1 -> flowItems(engine, history, onFlow)
            else -> lookupItems(engine, lookups) { target = buildTarget(engine, it.uid, it.host) }
        }
        item { CardSegment(isFirst = false, isLast = true) { Spacer(Modifier.height(4.dp)) } }
    }
    target?.let { BlockDialog(engine, it) { target = null } }
}

private fun buildTarget(engine: NetworkEngine, uid: Int, host: String?): BlockTarget {
    val entry = engine.catalog.findEntryForUid(uid)
    return BlockTarget(host, entry?.packageName, entry?.label ?: "uid $uid")
}

@Composable
private fun ActivityStats(active: List<Flow>, lookups: List<DnsQuery>) {
    StatGrid(
        listOf<@Composable (Modifier) -> Unit>(
            { modifier -> StatCard(stringResource(R.string.stat_connections), active.size.toString(), Icons.Outlined.SyncAlt, Accent.PRIMARY, modifier) },
            { modifier ->
                StatCard(stringResource(R.string.stat_apps_connected), active.map { it.uid }.distinct().size.toString(), Icons.Outlined.Apps, Accent.SECONDARY, modifier)
            },
            { modifier -> StatCard(stringResource(R.string.activity_lookups), lookups.size.toString(), Icons.Outlined.TravelExplore, Accent.TERTIARY, modifier) },
            { modifier ->
                StatCard(stringResource(R.string.stat_failed_lookups), lookups.count { !it.isOk }.toString(), Icons.Outlined.ErrorOutline, Accent.ERROR, modifier)
            },
        ),
    )
}

@Composable
private fun ViewSwitch(view: Int, onChange: (Int) -> Unit) {
    SingleChoiceSegmentedButtonRow {
        VIEWS.forEachIndexed { index, spec ->
            SegmentedButton(
                selected = view == index,
                onClick = { onChange(index) },
                shape = SegmentedButtonDefaults.itemShape(index, VIEWS.size),
                label = { Text(stringResource(spec.titleRes)) },
            )
        }
    }
}

private fun LazyListScope.flowItems(engine: NetworkEngine, flows: List<Flow>, onClick: (Flow) -> Unit) {
    if (flows.isEmpty()) {
        item {
            CardSegment(isFirst = false, isLast = false) {
                EmptyState(Icons.Outlined.SyncAlt, stringResource(R.string.connections_none), body = stringResource(R.string.connections_none_body), isCompact = true)
            }
        }
        return
    }
    stickyHeader(key = "flow-columns") { CardSegment(isFirst = false, isLast = false) { FlowColumnsHeader() } }
    items(flows, key = { "${it.key}-${it.uid}-${it.firstSeenMs}" }) { flow ->
        CardSegment(isFirst = false, isLast = false) {
            val label = remember(flow.uid) { engine.catalog.findEntryForUid(flow.uid)?.label ?: "uid ${flow.uid}" }
            FlowRow(engine, flow, label) { onClick(flow) }
        }
    }
}

private fun LazyListScope.lookupItems(engine: NetworkEngine, lookups: List<DnsQuery>, onClick: (DnsQuery) -> Unit) {
    if (lookups.isEmpty()) {
        item {
            CardSegment(isFirst = false, isLast = false) {
                EmptyState(Icons.Outlined.TravelExplore, stringResource(R.string.lookups_none), isCompact = true)
            }
        }
        return
    }
    items(lookups, key = { "${it.uid}-${it.timeMs}-${it.host}" }) { query ->
        CardSegment(isFirst = false, isLast = false) { LookupRow(engine, query) { onClick(query) } }
    }
}
