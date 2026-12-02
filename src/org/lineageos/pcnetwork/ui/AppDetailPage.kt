package org.lineageos.pcnetwork.ui

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import org.lineageos.pcnetwork.NetworkEngine
import org.lineageos.pcnetwork.R
import org.lineageos.pcnetwork.core.AppRule

private const val MAX_FLOW_ROWS = 30

/** One app: the restrictions, the bandwidth limit, the blocked domains and its connections. */
@Composable
fun AppDetailPage(engine: NetworkEngine, packageName: String, onBack: () -> Unit) {
    val entry = remember(packageName) { engine.catalog.findEntry(packageName) }
    val rules by engine.store.rules.collectAsState()
    val blocks by engine.blocks.collectAsState()
    val active by engine.activeFlows.collectAsState()
    val history by engine.history.collectAsState()
    val rule = remember(rules, blocks) { engine.findRule(packageName) }
    val label = entry?.label ?: packageName
    var target by remember { mutableStateOf<BlockTarget?>(null) }
    val uid = entry?.uid

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
            }
            AppIcon(engine.catalog, packageName, size = 48)
            Column {
                Text(label, style = MaterialTheme.typography.titleLarge)
                Text(packageName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        SectionTitle(stringResource(R.string.section_restrictions))
        ToggleList(rule) { engine.saveRule(packageName, it) }
        BandwidthSection(engine, packageName, rule)
        DomainRulesSection(engine, packageName)
        SectionTitle(stringResource(R.string.section_connections))
        val flows = (active + history).filter { it.uid == uid }.take(MAX_FLOW_ROWS)
        if (flows.isEmpty()) Text(stringResource(R.string.connections_none), color = MaterialTheme.colorScheme.onSurfaceVariant)
        flows.forEach { flow -> FlowRow(engine, flow, null) { target = BlockTarget(flow.host, packageName, label) } }
    }
    target?.let { BlockDialog(engine, it) { target = null } }
}

@Composable
private fun BandwidthSection(engine: NetworkEngine, packageName: String, rule: AppRule) {
    val context = LocalContext.current
    val status by engine.status.collectAsState()
    var down by remember(rule.downKBps) { mutableStateOf(rule.downKBps.takeIf { it > 0 }?.toString().orEmpty()) }
    var up by remember(rule.upKBps) { mutableStateOf(rule.upKBps.takeIf { it > 0 }?.toString().orEmpty()) }
    val savedText = stringResource(R.string.limit_saved)

    SectionTitle(stringResource(R.string.section_bandwidth))
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        LimitField(stringResource(R.string.limit_download), down, Modifier.weight(1f)) { down = it }
        LimitField(stringResource(R.string.limit_upload), up, Modifier.weight(1f)) { up = it }
    }
    Text(stringResource(R.string.limit_hint), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Button(
        onClick = {
            engine.saveRule(packageName, rule.copy(downKBps = down.toIntOrNull() ?: 0, upKBps = up.toIntOrNull() ?: 0))
            Toast.makeText(context, savedText, Toast.LENGTH_SHORT).show()
        },
        modifier = Modifier.padding(top = 8.dp),
    ) { Text(stringResource(R.string.limit_save)) }
    if (!status.isShapingOk) Text(stringResource(R.string.limit_failed), color = MaterialTheme.colorScheme.error)
}

@Composable
private fun LimitField(label: String, value: String, modifier: Modifier, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = { onChange(it.filter(Char::isDigit).take(7)) },
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = modifier,
    )
}
