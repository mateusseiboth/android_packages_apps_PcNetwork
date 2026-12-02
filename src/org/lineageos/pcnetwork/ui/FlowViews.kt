package org.lineageos.pcnetwork.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.lineageos.pcnetwork.NetworkEngine
import org.lineageos.pcnetwork.R
import org.lineageos.pcnetwork.core.DomainRule
import org.lineageos.pcnetwork.core.Flow

/** What the person tapped: a domain seen for an app. [host] is null when no lookup explains the address. */
data class BlockTarget(val host: String?, val packageName: String?, val appLabel: String)

@Composable
fun FlowRow(engine: NetworkEngine, flow: Flow, appLabel: String?, onClick: () -> Unit) {
    val context = LocalContext.current
    val where = flow.host ?: "${flow.remoteIp}:${flow.remotePort}"
    val traffic = stringResource(R.string.traffic_line, formatBytes(context, flow.sent), formatBytes(context, flow.received))
    val detail = listOfNotNull(appLabel, "${flow.protocol.uppercase()} ${flow.remotePort}").joinToString(" · ")
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp)) {
        Text(where, style = MaterialTheme.typography.bodyLarge)
        Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(traffic, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** Block the domain of [target] for its app or for every app. */
@Composable
fun BlockDialog(engine: NetworkEngine, target: BlockTarget, onDismiss: () -> Unit) {
    val host = target.host
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.block_dialog_title, host ?: target.appLabel)) },
        text = { if (host == null) Text(stringResource(R.string.block_dialog_no_domain)) },
        confirmButton = {
            Column {
                if (host != null && target.packageName != null) {
                    TextButton(onClick = { engine.blockDomain(DomainRule(target.packageName, host)); onDismiss() }) {
                        Text(stringResource(R.string.block_dialog_app, target.appLabel))
                    }
                }
                if (host != null) {
                    TextButton(onClick = { engine.blockDomain(DomainRule(DomainRule.ALL_APPS, host)); onDismiss() }) {
                        Text(stringResource(R.string.block_dialog_all))
                    }
                }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
fun FlowTextRow(title: String, detail: String, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp)) {
        Text(title, style = MaterialTheme.typography.bodyLarge)
        Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
