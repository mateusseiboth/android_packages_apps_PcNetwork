package org.lineageos.pcnetwork.ui

import android.widget.Toast
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.SyncAlt
import androidx.compose.material.icons.outlined.Upload
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import org.lineageos.pcnetwork.NetworkEngine
import org.lineageos.pcnetwork.R
import org.lineageos.pcnetwork.core.AppRule

private const val MAX_FLOW_ROWS = 30

/** One app: what it uses now, the restrictions, the bandwidth limit and its connections. */
@Composable
fun AppDetailPage(engine: NetworkEngine, packageName: String, onBack: () -> Unit) {
    val context = LocalContext.current
    val entry = remember(packageName) { engine.catalog.findEntry(packageName) }
    val rules by engine.store.rules.collectAsState()
    val blocks by engine.blocks.collectAsState()
    val active by engine.activeFlows.collectAsState()
    val history by engine.history.collectAsState()
    val rates by engine.rates.collectAsState()
    val rule = remember(rules, blocks) { engine.findRule(packageName) }
    val label = entry?.label ?: packageName
    var target by remember { mutableStateOf<BlockTarget?>(null) }
    val uid = entry?.uid
    val rate = uid?.let { rates[it] }
    val flows = (active + history).filter { it.uid == uid }.take(MAX_FLOW_ROWS)

    ScrollingPage {
        PageHeader(
            title = label,
            subtitle = packageName,
            leading = {
                FilledTonalIconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.back))
                }
                AppIcon(engine.catalog, packageName, label, size = 56.dp)
            },
            actions = { TonalLabel(summarizeRule(rule), accentOf(rule)) },
        )
        StatGrid(
            listOf<@Composable (Modifier) -> Unit>(
                { modifier ->
                    StatCard(stringResource(R.string.stat_download), formatRate(context, rate?.receivedPerSecond ?: 0L), Icons.Outlined.Download, Accent.SECONDARY, modifier)
                },
                { modifier ->
                    StatCard(stringResource(R.string.stat_upload), formatRate(context, rate?.sentPerSecond ?: 0L), Icons.Outlined.Upload, Accent.TERTIARY, modifier)
                },
                { modifier ->
                    StatCard(stringResource(R.string.stat_connections), active.count { it.uid == uid }.toString(), Icons.Outlined.SyncAlt, Accent.PRIMARY, modifier)
                },
            ),
        )
        CardColumns(
            listOf<@Composable () -> Unit>(
                {
                    ContentCard(title = stringResource(R.string.section_restrictions), icon = Icons.Outlined.Shield, accent = Accent.ERROR, inset = 12.dp) {
                        ToggleList(rule) { engine.saveRule(packageName, it) }
                    }
                },
                { BandwidthCard(engine, packageName, rule) },
                {
                    ContentCard(Modifier.animateContentSize(), title = stringResource(R.string.section_connections), icon = Icons.Outlined.SyncAlt, accent = Accent.SECONDARY, inset = 12.dp) {
                        if (flows.isEmpty()) {
                            EmptyState(Icons.Outlined.SyncAlt, stringResource(R.string.connections_none), body = stringResource(R.string.connections_none_body), isCompact = true)
                        }
                        flows.forEach { flow -> FlowRow(engine, flow, null) { target = BlockTarget(flow.host, packageName, label) } }
                    }
                },
            ),
        )
    }
    target?.let { BlockDialog(engine, it) { target = null } }
}

@Composable
private fun BandwidthCard(engine: NetworkEngine, packageName: String, rule: AppRule) {
    val context = LocalContext.current
    val status by engine.status.collectAsState()
    var down by remember(rule.downKBps) { mutableStateOf(rule.downKBps.takeIf { it > 0 }?.toString().orEmpty()) }
    var up by remember(rule.upKBps) { mutableStateOf(rule.upKBps.takeIf { it > 0 }?.toString().orEmpty()) }
    val savedText = stringResource(R.string.limit_saved)

    ContentCard(title = stringResource(R.string.section_bandwidth), subtitle = stringResource(R.string.limit_hint), icon = Icons.Outlined.Speed, accent = Accent.TERTIARY) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            LimitField(stringResource(R.string.limit_download), down, Icons.Outlined.Download, Modifier.weight(1f)) { down = it }
            LimitField(stringResource(R.string.limit_upload), up, Icons.Outlined.Upload, Modifier.weight(1f)) { up = it }
        }
        Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            FilledTonalButton(
                onClick = {
                    engine.saveRule(packageName, rule.copy(downKBps = down.toIntOrNull() ?: 0, upKBps = up.toIntOrNull() ?: 0))
                    Toast.makeText(context, savedText, Toast.LENGTH_SHORT).show()
                },
                contentPadding = ButtonDefaults.ButtonWithIconContentPadding,
            ) {
                Icon(Icons.Outlined.Save, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                Text(stringResource(R.string.limit_save), Modifier.padding(start = ButtonDefaults.IconSpacing))
            }
        }
        if (!status.isShapingOk) Banner(Icons.Outlined.ErrorOutline, stringResource(R.string.limit_failed), Modifier.padding(top = 16.dp))
    }
}

@Composable
private fun LimitField(label: String, value: String, icon: ImageVector, modifier: Modifier, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = { onChange(it.filter(Char::isDigit).take(7)) },
        label = { Text(label) },
        leadingIcon = { Icon(icon, contentDescription = null) },
        singleLine = true,
        shape = MaterialTheme.shapes.large,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = modifier,
    )
}
