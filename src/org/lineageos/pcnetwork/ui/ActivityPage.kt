package org.lineageos.pcnetwork.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SyncAlt
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.lineageos.pcnetwork.NetworkEngine
import org.lineageos.pcnetwork.R
import org.lineageos.pcnetwork.core.DnsQuery
import org.lineageos.pcnetwork.core.Flow

private class ActivityView(val titleRes: Int)

private val VIEWS = listOf(
    ActivityView(R.string.activity_now),
    ActivityView(R.string.activity_history),
    ActivityView(R.string.activity_lookups),
)

/** Who connects to what: the open connections, the recent ones and the lookups. Tap a row to block its domain. */
@Composable
fun ActivityPage(engine: NetworkEngine) {
    val active by engine.activeFlows.collectAsState()
    val history by engine.history.collectAsState()
    val lookups by engine.lookups.collectAsState()
    var view by rememberSaveable { mutableIntStateOf(0) }
    var target by remember { mutableStateOf<BlockTarget?>(null) }

    fun labelOf(uid: Int): String = engine.catalog.findEntryForUid(uid)?.label ?: "uid $uid"
    fun targetOf(uid: Int, host: String?) =
        BlockTarget(host, engine.catalog.findEntryForUid(uid)?.packageName, labelOf(uid))

    PageFrame {
        Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 12.dp, start = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            VIEWS.forEachIndexed { index, spec ->
                FilterChip(selected = view == index, onClick = { view = index }, label = { Text(stringResource(spec.titleRes)) })
            }
        }
        Panel(Modifier.weight(1f).padding(bottom = 16.dp)) {
            LazyColumn(contentPadding = PaddingValues(vertical = 8.dp)) {
                when (view) {
                    0 -> flowItems(engine, active, ::labelOf) { target = targetOf(it.uid, it.host) }
                    1 -> flowItems(engine, history, ::labelOf) { target = targetOf(it.uid, it.host) }
                    else -> items(lookups, key = { "${it.uid}-${it.timeMs}-${it.host}" }) { query ->
                        LookupRow(query, labelOf(query.uid)) { target = targetOf(query.uid, query.host) }
                    }
                }
            }
        }
    }
    target?.let { BlockDialog(engine, it) { target = null } }
}

private fun androidx.compose.foundation.lazy.LazyListScope.flowItems(
    engine: NetworkEngine,
    flows: List<Flow>,
    labelOf: (Int) -> String,
    onClick: (Flow) -> Unit,
) {
    if (flows.isEmpty()) item { EmptyNote(Icons.Filled.SyncAlt, stringResource(R.string.connections_none)) }
    items(flows, key = { "${it.key}-${it.uid}-${it.firstSeenMs}" }) { flow ->
        FlowRow(engine, flow, labelOf(flow.uid)) { onClick(flow) }
    }
}

@Composable
private fun LookupRow(query: DnsQuery, appLabel: String, onClick: () -> Unit) {
    val failed = if (query.isOk) null else stringResource(R.string.lookup_failed)
    FlowTextRow(query.host, listOfNotNull(appLabel, failed).joinToString(" · "), onClick)
}
