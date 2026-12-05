package org.lineageos.pcnetwork.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.lineageos.pcnetwork.NetworkEngine
import org.lineageos.pcnetwork.R
import org.lineageos.pcnetwork.core.DnsQuery
import org.lineageos.pcnetwork.core.DomainRule
import org.lineageos.pcnetwork.core.Flow

/** What the person clicked: a domain seen for an app. [host] is null when no lookup explains the address. */
data class BlockTarget(val host: String?, val packageName: String?, val appLabel: String)

private val TRAFFIC_WIDTH = 96.dp
private val LEADING_WIDTH = 40.dp

/** The column titles above the connection rows. */
@Composable
fun FlowColumnsHeader() {
    val style = MaterialTheme.typography.labelLarge
    val color = MaterialTheme.colorScheme.onSurfaceVariant
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Spacer(Modifier.width(LEADING_WIDTH + 14.dp))
        Text(stringResource(R.string.column_destination), Modifier.weight(1f), style = style, color = color)
        Text(stringResource(R.string.column_sent), Modifier.width(TRAFFIC_WIDTH), style = style, color = color, textAlign = TextAlign.End)
        Text(stringResource(R.string.column_received), Modifier.width(TRAFFIC_WIDTH), style = style, color = color, textAlign = TextAlign.End)
    }
}

/**
 * One connection: the app's icon (a globe on an app's own page, [appLabel] null), where it goes, the app and the
 * protocol, then the bytes sent and received in their columns.
 */
@Composable
fun FlowRow(engine: NetworkEngine, flow: Flow, appLabel: String?, onClick: () -> Unit) {
    val context = LocalContext.current
    val where = flow.host ?: "${flow.remoteIp}:${flow.remotePort}"
    val sent = formatBytes(context, flow.sent)
    val received = formatBytes(context, flow.received)
    val traffic = stringResource(R.string.traffic_line, sent, received)
    val detail = listOfNotNull(appLabel, "${flow.protocol.uppercase()} ${flow.remotePort}").joinToString(" · ")
    HoverRow(onClick = onClick) {
        appLabel?.let { label -> UidIcon(engine, flow.uid, label) } ?: IconTile(Icons.Outlined.Public, Accent.SECONDARY, size = LEADING_WIDTH, shape = RoundedCornerShape(12.dp))
        Column(Modifier.weight(1f)) {
            Text(where, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Row(Modifier.clearAndSetSemantics { contentDescription = traffic }) {
            TrafficCell(sent)
            TrafficCell(received)
        }
    }
}

@Composable
private fun TrafficCell(text: String) {
    Text(text, Modifier.width(TRAFFIC_WIDTH), style = MaterialTheme.typography.bodyMedium.tabular(), textAlign = TextAlign.End, maxLines = 1)
}

/** The icon of the app that runs in [uid], or its letter. */
@Composable
private fun UidIcon(engine: NetworkEngine, uid: Int, label: String) {
    val packageName = remember(uid) { engine.catalog.findEntryForUid(uid)?.packageName }
    packageName?.let { AppIcon(engine.catalog, it, label, LEADING_WIDTH) } ?: LetterAvatar(label, LEADING_WIDTH)
}

/** One lookup: the domain, the app that asked, and a red label when it failed. */
@Composable
fun LookupRow(engine: NetworkEngine, query: DnsQuery, onClick: () -> Unit) {
    val label = remember(query.uid) { engine.catalog.findEntryForUid(query.uid)?.label ?: "uid ${query.uid}" }
    HoverRow(onClick = onClick) {
        UidIcon(engine, query.uid, label)
        Column(Modifier.weight(1f)) {
            Text(query.host, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (!query.isOk) TonalLabel(stringResource(R.string.lookup_failed), Accent.ERROR)
    }
}

/** Block the domain of [target] for every app (the DNS filter only applies rules for all apps). */
@Composable
fun BlockDialog(engine: NetworkEngine, target: BlockTarget, onDismiss: () -> Unit) {
    val host = target.host
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Outlined.Block, contentDescription = null) },
        title = { Text(stringResource(R.string.block_dialog_title, host ?: target.appLabel), textAlign = TextAlign.Center) },
        text = { if (host == null) Text(stringResource(R.string.block_dialog_no_domain)) },
        confirmButton = {
            if (host != null) {
                FilledTonalButton(onClick = { engine.blockDomain(DomainRule(DomainRule.ALL_APPS, host)); onDismiss() }) {
                    Text(stringResource(R.string.block_dialog_all))
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
