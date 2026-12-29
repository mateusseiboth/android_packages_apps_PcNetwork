package org.lineageos.pcnetwork.ui

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.text.format.DateUtils
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.FileOpen
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.SyncAlt
import androidx.compose.material.icons.outlined.Update
import androidx.compose.material.icons.outlined.VpnKey
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.lineageos.pcnetwork.NetworkEngine
import org.lineageos.pcnetwork.R
import org.lineageos.pcnetwork.core.PeerStatus
import org.lineageos.pcnetwork.core.TunnelNames
import org.lineageos.pcnetwork.core.TunnelPhase
import org.lineageos.pcnetwork.vpn.TunnelBoard
import org.lineageos.pcnetwork.vpn.TunnelConfigs
import org.lineageos.pcnetwork.vpn.TunnelDrafts
import org.lineageos.pcnetwork.vpn.TunnelOverview
import org.lineageos.pcnetwork.vpn.TunnelProblem

private val PHASE_LABELS = mapOf(
    TunnelPhase.DOWN to R.string.vpn_state_down,
    TunnelPhase.CONNECTING to R.string.vpn_state_connecting,
    TunnelPhase.UP to R.string.vpn_state_up,
)

private val PHASE_ACCENTS = mapOf(
    TunnelPhase.CONNECTING to Accent.SECONDARY,
    TunnelPhase.UP to Accent.PRIMARY,
)

private val FAILURE_MESSAGES = mapOf(
    TunnelPhase.FAILED_CONFIG to R.string.vpn_failed_config,
    TunnelPhase.FAILED_ENDPOINT to R.string.vpn_failed_endpoint,
    TunnelPhase.FAILED_START to R.string.vpn_failed_start,
)

private val PROBLEM_MESSAGES = mapOf(
    TunnelProblem.UNAVAILABLE to R.string.vpn_unavailable,
    TunnelProblem.OTHER_USER to R.string.vpn_other_user,
    TunnelProblem.NOT_SAVED to R.string.vpn_not_saved,
)

/** The largest .conf file read; a WireGuard file is a few hundred bytes. */
private const val MAX_FILE_BYTES = 64 * 1024

/**
 * WireGuard tunnels on the kernel's interface: the list with a switch each, the peers of the one up, the tunnel that
 * is always on and the lockdown, and the editor over the page when a tunnel is opened, added or imported.
 */
@Composable
fun VpnPage(engine: NetworkEngine) {
    val board = engine.tunnels
    var target by remember { mutableStateOf<EditorTarget?>(null) }
    BackHandler(enabled = target != null) { target = null }
    target?.let { TunnelEditor(engine, it, onClose = { target = null }) }
        ?: TunnelList(board) { target = it }
}

@Composable
private fun TunnelList(board: TunnelBoard, onOpen: (EditorTarget) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val overview by board.overview.collectAsState()
    val peers by board.peers.collectAsState()
    val problem by board.problem.collectAsState()
    var importError by remember { mutableStateOf<Int?>(null) }
    var isScanning by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { board.watch() }

    val openText: (String, String?) -> Unit = { fileName, text ->
        val config = text?.let(TunnelConfigs::parse)
        importError = R.string.vpn_import_failed.takeIf { config == null }
        config?.let { onOpen(EditorTarget(TunnelDrafts.fromConfig(findFreeName(TunnelNames.fromText(fileName), overview.names), it), null, overview.names)) }
    }
    val fileLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let { scope.launchRead(context, it, openText) }
    }
    val imageLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let {
            scope.launch {
                val text = withContext(Dispatchers.IO) { QrReader.decodeImage(context, it) }?.takeIf { found -> TunnelConfigs.parse(found) != null }
                importError = R.string.vpn_qr_failed.takeIf { text == null }
                text?.let { found -> openText("", found) }
            }
        }
    }
    val onAdd = { onOpen(EditorTarget(TunnelDrafts.createNew(findFreeName("wg", overview.names)), null, overview.names)) }
    val onEdit: (String) -> Unit = { name ->
        scope.launch {
            board.read(name)?.let(TunnelConfigs::parse)?.let { onOpen(EditorTarget(TunnelDrafts.fromConfig(name, it), name, overview.names)) }
        }
    }

    ScrollingPage {
        PageHeader(
            title = stringResource(R.string.tab_vpn),
            subtitle = stringResource(R.string.vpn_subtitle),
            leading = { IconTile(Icons.Outlined.VpnKey, Accent.PRIMARY, size = 56.dp) },
            actions = {
                HeaderButton(stringResource(R.string.vpn_scan_qr), Icons.Outlined.QrCodeScanner) { isScanning = true }
                HeaderButton(stringResource(R.string.vpn_import_file), Icons.Outlined.FileOpen) { fileLauncher.launch(arrayOf("*/*")) }
                Button(onClick = onAdd, contentPadding = ButtonDefaults.ButtonWithIconContentPadding) {
                    Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                    Text(stringResource(R.string.vpn_add), Modifier.padding(start = ButtonDefaults.IconSpacing))
                }
            },
        )
        problem?.let { ProblemBanner(stringResource(PROBLEM_MESSAGES.getValue(it))) { board.clearProblem() } }
        importError?.let { ProblemBanner(stringResource(it)) { importError = null } }
        FAILURE_MESSAGES[overview.phase]?.let { message -> Banner(Icons.Outlined.ErrorOutline, stringResource(message, overview.active.orEmpty())) }
        if (overview.isOtherUserActive) Banner(Icons.Outlined.ErrorOutline, stringResource(R.string.vpn_other_user), accent = Accent.NEUTRAL)
        if (overview.names.isEmpty()) {
            ContentCard {
                EmptyState(Icons.Outlined.VpnKey, stringResource(R.string.vpn_empty_title), body = stringResource(R.string.vpn_empty_body))
            }
        }
        if (overview.names.isNotEmpty()) {
            ContentCard(title = stringResource(R.string.vpn_section_tunnels), icon = Icons.Outlined.VpnKey, inset = 12.dp) {
                overview.names.forEach { name -> TunnelRow(name, overview, board, onEdit) }
            }
        }
        if (peers.isNotEmpty()) {
            ContentCard(title = stringResource(R.string.vpn_section_status), icon = Icons.Outlined.SyncAlt, accent = Accent.SECONDARY, inset = 12.dp) {
                peers.forEach { PeerRow(context, it) }
            }
        }
        if (overview.names.isNotEmpty()) AlwaysOnCard(overview, board)
    }
    if (isScanning) {
        QrScanDialog(
            onFound = { text ->
                isScanning = false
                openText("", text)
            },
            onChooseImage = {
                isScanning = false
                imageLauncher.launch(arrayOf("image/*"))
            },
            onDismiss = { isScanning = false },
        )
    }
}

@Composable
private fun HeaderButton(label: String, icon: ImageVector, onClick: () -> Unit) {
    FilledTonalButton(onClick = onClick, contentPadding = ButtonDefaults.ButtonWithIconContentPadding) {
        Icon(icon, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
        Text(label, Modifier.padding(start = ButtonDefaults.IconSpacing))
    }
}

@Composable
private fun ProblemBanner(text: String, onDismiss: () -> Unit) {
    Banner(Icons.Outlined.ErrorOutline, text) {
        TextButton(onClick = onDismiss) { Text(stringResource(R.string.vpn_dismiss)) }
    }
}

/** A tunnel: its state, the always on label, the switch that connects it. A click opens the editor. */
@Composable
private fun TunnelRow(name: String, overview: TunnelOverview, board: TunnelBoard, onEdit: (String) -> Unit) {
    val phase = overview.phase.takeIf { overview.active == name } ?: TunnelPhase.DOWN
    val isOn = phase == TunnelPhase.UP || phase == TunnelPhase.CONNECTING
    val label = PHASE_LABELS[phase] ?: R.string.vpn_state_failed
    HoverRow(onClick = { onEdit(name) }, padding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)) {
        IconTile(Icons.Outlined.VpnKey, PHASE_ACCENTS[phase] ?: Accent.NEUTRAL, size = 40.dp, shape = RoundedCornerShape(12.dp))
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.bodyLarge)
            Text(stringResource(label), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (overview.alwaysOn == name) TonalLabel(stringResource(R.string.vpn_always_on_label), Accent.SECONDARY)
        Switch(checked = isOn, onCheckedChange = { on -> TOGGLE_ACTIONS.getValue(on)(board, name) })
    }
}

private val TOGGLE_ACTIONS: Map<Boolean, (TunnelBoard, String) -> Unit> = mapOf(
    true to { board, name -> board.connect(name) },
    false to { board, _ -> board.disconnect() },
)

/** A peer of the tunnel that is up: where it is, its last handshake, the traffic so far. */
@Composable
private fun PeerRow(context: Context, peer: PeerStatus) {
    val handshake = peer.handshakeEpochSeconds.takeIf { it > 0 }?.let {
        stringResource(R.string.vpn_peer_handshake, DateUtils.getRelativeTimeSpanString(it * 1000, System.currentTimeMillis(), DateUtils.SECOND_IN_MILLIS))
    } ?: stringResource(R.string.vpn_peer_never)
    HoverRow(padding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)) {
        IconTile(Icons.Outlined.SyncAlt, Accent.SECONDARY, size = 40.dp, shape = RoundedCornerShape(12.dp))
        Column(Modifier.weight(1f)) {
            Text(peer.endpoint ?: peer.publicKey, style = MaterialTheme.typography.bodyLarge)
            Text(handshake, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                stringResource(R.string.vpn_peer_traffic, formatBytes(context, peer.receivedBytes), formatBytes(context, peer.sentBytes)),
                style = MaterialTheme.typography.bodySmall.tabular(),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** Which tunnel comes up on its own (or none), and the lockdown while it is down. */
@Composable
private fun AlwaysOnCard(overview: TunnelOverview, board: TunnelBoard) {
    ContentCard(
        title = stringResource(R.string.vpn_section_always_on),
        subtitle = stringResource(R.string.vpn_always_on_note),
        icon = Icons.Outlined.Update,
        accent = Accent.TERTIARY,
        inset = 12.dp,
    ) {
        (listOf<String?>(null) + overview.names).forEach { choice ->
            HoverRow(onClick = { board.setAlwaysOn(choice, overview.isLockdown) }, padding = PaddingValues(horizontal = 12.dp, vertical = 4.dp)) {
                RadioButton(selected = overview.alwaysOn == choice, onClick = null)
                Text(choice ?: stringResource(R.string.vpn_always_on_none), style = MaterialTheme.typography.bodyLarge)
            }
        }
        overview.alwaysOn?.let { name ->
            SwitchRow(stringResource(R.string.vpn_lockdown), stringResource(R.string.vpn_lockdown_hint), Icons.Outlined.Block, overview.isLockdown) {
                board.setAlwaysOn(name, it)
            }
        }
    }
}

/** [base], or base-2, base-3... when a tunnel already has that name. */
private fun findFreeName(base: String, taken: List<String>): String =
    (sequenceOf(base) + generateSequence(2) { it + 1 }.map { "${base.take(29)}-$it" }).first { it !in taken }

// A .conf file the person picked: its name (for the tunnel's) and its text.
private fun CoroutineScope.launchRead(context: Context, uri: Uri, onRead: (String, String?) -> Unit) {
    launch {
        val name = withContext(Dispatchers.IO) { readDisplayName(context, uri) }
        val text = withContext(Dispatchers.IO) {
            runCatching {
                context.contentResolver.openInputStream(uri)?.use { stream ->
                    stream.readNBytes(MAX_FILE_BYTES).toString(Charsets.UTF_8)
                }
            }.getOrNull()
        }
        onRead(name, text)
    }
}

private fun readDisplayName(context: Context, uri: Uri): String =
    runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            cursor.takeIf { it.moveToFirst() }?.getString(0)
        }
    }.getOrNull() ?: "wg"
