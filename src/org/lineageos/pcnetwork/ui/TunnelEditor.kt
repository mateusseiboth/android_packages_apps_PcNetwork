package org.lineageos.pcnetwork.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Computer
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.VpnKey
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.wireguard.config.BadConfigException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.lineageos.pcnetwork.AppEntry
import org.lineageos.pcnetwork.NetworkEngine
import org.lineageos.pcnetwork.R
import org.lineageos.pcnetwork.core.AppScope
import org.lineageos.pcnetwork.core.PeerDraft
import org.lineageos.pcnetwork.core.TunnelDraft
import org.lineageos.pcnetwork.core.TunnelNames
import org.lineageos.pcnetwork.vpn.TunnelConfigs
import org.lineageos.pcnetwork.vpn.TunnelDrafts

/** What the editor opens: the fields, the saved name (null for a new or imported tunnel) and the names in use. */
data class EditorTarget(val draft: TunnelDraft, val oldName: String?, val taken: List<String>)

private val FIELD_LABELS = mapOf(
    BadConfigException.Location.ADDRESS to R.string.vpn_field_addresses,
    BadConfigException.Location.ALLOWED_IPS to R.string.vpn_field_allowed_ips,
    BadConfigException.Location.DNS to R.string.vpn_field_dns,
    BadConfigException.Location.ENDPOINT to R.string.vpn_field_endpoint,
    BadConfigException.Location.EXCLUDED_APPLICATIONS to R.string.vpn_section_apps,
    BadConfigException.Location.INCLUDED_APPLICATIONS to R.string.vpn_section_apps,
    BadConfigException.Location.LISTEN_PORT to R.string.vpn_field_listen_port,
    BadConfigException.Location.MTU to R.string.vpn_field_mtu,
    BadConfigException.Location.PERSISTENT_KEEPALIVE to R.string.vpn_field_keepalive,
    BadConfigException.Location.PRE_SHARED_KEY to R.string.vpn_field_preshared_key,
    BadConfigException.Location.PRIVATE_KEY to R.string.vpn_field_private_key,
    BadConfigException.Location.PUBLIC_KEY to R.string.vpn_field_peer_public_key,
)

private val SCOPES = listOf(
    AppScope.ALL to R.string.vpn_scope_all,
    AppScope.ONLY to R.string.vpn_scope_only,
    AppScope.EXCEPT to R.string.vpn_scope_except,
)

private val PACKAGE_EDITS: Map<Boolean, (Set<String>, String) -> Set<String>> = mapOf(
    true to { packages, name -> packages + name },
    false to { packages, name -> packages - name },
)

private const val MAX_NUMBER_DIGITS = 5

/** A tunnel's fields: this computer's key and addresses, the apps it carries, its peers. Save checks them first. */
@Composable
fun TunnelEditor(engine: NetworkEngine, target: EditorTarget, onClose: () -> Unit) {
    val board = engine.tunnels
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var draft by remember(target) { mutableStateOf(target.draft) }
    var error by remember { mutableStateOf<String?>(null) }
    var isDeleting by remember { mutableStateOf(false) }

    val onSave: () -> Unit = save@{
        val name = draft.name.trim()
        val text = draft.buildText()
        error = findProblem(context, name, text, target)
        if (error != null) return@save
        scope.launch {
            val isSaved = board.save(name, text, target.oldName)
            error = context.getString(R.string.vpn_not_saved).takeUnless { isSaved }
            if (isSaved) onClose()
        }
    }
    val peerCards: List<@Composable () -> Unit> = draft.peers.mapIndexed { index, peer ->
        @Composable {
            PeerCard(
                index = index,
                peer = peer,
                canRemove = draft.peers.size > 1,
                onChange = { changed -> draft = draft.copy(peers = draft.peers.mapIndexed { i, old -> changed.takeIf { i == index } ?: old }) },
                onRemove = { draft = draft.copy(peers = draft.peers.filterIndexed { i, _ -> i != index }) },
            )
        }
    }

    ScrollingPage {
        PageHeader(
            title = target.oldName ?: stringResource(R.string.vpn_editor_new),
            subtitle = null,
            leading = {
                FilledTonalIconButton(onClick = onClose) {
                    Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = stringResource(R.string.back))
                }
                IconTile(Icons.Outlined.VpnKey, Accent.PRIMARY, size = 56.dp)
            },
            actions = {
                target.oldName?.let { TextButton(onClick = { isDeleting = true }) { Text(stringResource(R.string.vpn_delete)) } }
                Button(onClick = onSave, contentPadding = ButtonDefaults.ButtonWithIconContentPadding) {
                    Icon(Icons.Outlined.Save, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                    Text(stringResource(R.string.vpn_save), Modifier.padding(start = ButtonDefaults.IconSpacing))
                }
            },
        )
        error?.let { Banner(Icons.Outlined.ErrorOutline, it) }
        CardColumns(
            listOf<@Composable () -> Unit>(
                { InterfaceCard(draft) { draft = it } },
                { AppsCard(engine, draft) { draft = it } },
            ) + peerCards,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            FilledTonalButton(onClick = { draft = draft.copy(peers = draft.peers + PeerDraft()) }, contentPadding = ButtonDefaults.ButtonWithIconContentPadding) {
                Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                Text(stringResource(R.string.vpn_add_peer), Modifier.padding(start = ButtonDefaults.IconSpacing))
            }
        }
    }
    target.oldName?.takeIf { isDeleting }?.let { name ->
        DeleteDialog(name, onDismiss = { isDeleting = false }) {
            board.delete(name)
            onClose()
        }
    }
}

// The name first (a file name, not taken by another tunnel), then what WireGuard's parser says of the text.
private fun findProblem(context: Context, name: String, text: String, target: EditorTarget): String? =
    listOf(
        { context.getString(R.string.vpn_name_invalid).takeUnless { TunnelNames.isValid(name) } },
        { context.getString(R.string.vpn_name_taken).takeIf { name != target.oldName && name in target.taken } },
        { TunnelConfigs.findProblem(text)?.let { describeProblem(context, it) } },
    ).firstNotNullOfOrNull { check -> check() }

private fun describeProblem(context: Context, problem: Throwable): String =
    TunnelDrafts.findBadField(problem)?.let { FIELD_LABELS[it] }?.let { context.getString(R.string.vpn_check_field, context.getString(it)) }
        ?: context.getString(R.string.vpn_check_values)

@Composable
private fun InterfaceCard(draft: TunnelDraft, onChange: (TunnelDraft) -> Unit) {
    val publicKey = remember(draft.privateKey) { TunnelDrafts.findPublicKey(draft.privateKey) }
    ContentCard(title = stringResource(R.string.vpn_section_interface), icon = Icons.Outlined.Computer) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            EditorField(stringResource(R.string.vpn_field_name), draft.name, { onChange(draft.copy(name = it)) }, hint = stringResource(R.string.vpn_name_hint))
            EditorField(stringResource(R.string.vpn_field_private_key), draft.privateKey, { onChange(draft.copy(privateKey = it)) }, isSecret = true)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { onChange(draft.copy(privateKey = TunnelDrafts.generatePrivateKey())) }) { Text(stringResource(R.string.vpn_generate)) }
            }
            PublicKeyRow(publicKey)
            EditorField(stringResource(R.string.vpn_field_addresses), draft.addresses, { onChange(draft.copy(addresses = it)) }, hint = stringResource(R.string.vpn_addresses_hint))
            EditorField(stringResource(R.string.vpn_field_dns), draft.dns, { onChange(draft.copy(dns = it)) }, hint = stringResource(R.string.vpn_optional))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                EditorField(stringResource(R.string.vpn_field_listen_port), draft.listenPort, { onChange(draft.copy(listenPort = it)) }, Modifier.weight(1f), stringResource(R.string.vpn_optional), isNumber = true)
                EditorField(stringResource(R.string.vpn_field_mtu), draft.mtu, { onChange(draft.copy(mtu = it)) }, Modifier.weight(1f), stringResource(R.string.vpn_optional), isNumber = true)
            }
        }
    }
}

/** The public key to give to the server, with a copy button, once the private key is a key. */
@Composable
private fun PublicKeyRow(publicKey: String?) {
    val context = LocalContext.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.vpn_field_public_key), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(publicKey ?: stringResource(R.string.vpn_public_key_none), style = MaterialTheme.typography.bodyMedium)
        }
        publicKey?.let { key -> TextButton(onClick = { copyPublicKey(context, key) }) { Text(stringResource(R.string.vpn_copy)) } }
    }
}

private fun copyPublicKey(context: Context, key: String) {
    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(context.getString(R.string.vpn_field_public_key), key))
    Toast.makeText(context, R.string.vpn_copied, Toast.LENGTH_SHORT).show()
}

@Composable
private fun PeerCard(index: Int, peer: PeerDraft, canRemove: Boolean, onChange: (PeerDraft) -> Unit, onRemove: () -> Unit) {
    ContentCard(
        title = stringResource(R.string.vpn_section_peer, index + 1),
        icon = Icons.Outlined.Dns,
        accent = Accent.SECONDARY,
        actions = { if (canRemove) TextButton(onClick = onRemove) { Text(stringResource(R.string.vpn_remove_peer)) } },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            EditorField(stringResource(R.string.vpn_field_peer_public_key), peer.publicKey, { onChange(peer.copy(publicKey = it)) })
            EditorField(stringResource(R.string.vpn_field_preshared_key), peer.presharedKey, { onChange(peer.copy(presharedKey = it)) }, hint = stringResource(R.string.vpn_optional), isSecret = true)
            EditorField(stringResource(R.string.vpn_field_endpoint), peer.endpoint, { onChange(peer.copy(endpoint = it)) }, hint = stringResource(R.string.vpn_endpoint_hint))
            EditorField(stringResource(R.string.vpn_field_allowed_ips), peer.allowedIps, { onChange(peer.copy(allowedIps = it)) })
            EditorField(stringResource(R.string.vpn_field_keepalive), peer.keepalive, { onChange(peer.copy(keepalive = it)) }, hint = stringResource(R.string.vpn_optional), isNumber = true)
        }
    }
}

/** All apps, only the chosen ones or all but the chosen ones (the file's IncludedApplications or ExcludedApplications). */
@Composable
private fun AppsCard(engine: NetworkEngine, draft: TunnelDraft, onChange: (TunnelDraft) -> Unit) {
    val apps by produceState(emptyList<AppEntry>()) {
        value = withContext(Dispatchers.IO) { engine.catalog.findApps().filter { it.isApp }.sortedBy { it.label.lowercase() } }
    }
    var query by remember { mutableStateOf("") }
    ContentCard(title = stringResource(R.string.vpn_section_apps), icon = Icons.Outlined.Apps, accent = Accent.TERTIARY) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                SCOPES.forEachIndexed { index, (appScope, label) ->
                    SegmentedButton(
                        selected = draft.appScope == appScope,
                        onClick = { onChange(draft.copy(appScope = appScope)) },
                        shape = SegmentedButtonDefaults.itemShape(index, SCOPES.size),
                        label = { Text(stringResource(label)) },
                    )
                }
            }
            if (draft.appScope == AppScope.ONLY && draft.packages.isEmpty()) {
                Text(stringResource(R.string.vpn_scope_only_empty), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            if (draft.appScope != AppScope.ALL) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    placeholder = { Text(stringResource(R.string.search_apps)) },
                    leadingIcon = { Icon(Icons.Outlined.Search, contentDescription = null) },
                    singleLine = true,
                    shape = MaterialTheme.shapes.large,
                    modifier = Modifier.fillMaxWidth(),
                )
                Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                    apps.filter { it.matches(query) }.forEach { app ->
                        AppChoiceRow(engine, app, app.packageName in draft.packages) { isOn ->
                            onChange(draft.copy(packages = PACKAGE_EDITS.getValue(isOn)(draft.packages, app.packageName)))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AppChoiceRow(engine: NetworkEngine, app: AppEntry, isOn: Boolean, onChange: (Boolean) -> Unit) {
    HoverRow(onClick = { onChange(!isOn) }, padding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)) {
        Checkbox(checked = isOn, onCheckedChange = null)
        AppIcon(engine.catalog, app.packageName, app.label, size = 32.dp)
        Column(Modifier.weight(1f)) {
            Text(app.label, style = MaterialTheme.typography.bodyLarge)
            Text(describeEntry(app), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** A text field of the editor: numbers only for ports and seconds, hidden text for keys (with a show button). */
@Composable
private fun EditorField(
    label: String,
    value: String,
    onChange: (String) -> Unit,
    modifier: Modifier = Modifier.fillMaxWidth(),
    hint: String? = null,
    isNumber: Boolean = false,
    isSecret: Boolean = false,
) {
    var isShown by remember { mutableStateOf(!isSecret) }
    val toggle: @Composable () -> Unit = {
        IconButton(onClick = { isShown = !isShown }) {
            Icon(Icons.Outlined.VisibilityOff.takeIf { isShown } ?: Icons.Outlined.Visibility, contentDescription = stringResource(R.string.vpn_show_key))
        }
    }
    val supporting: (@Composable () -> Unit)? = hint?.let { text -> { Text(text) } }
    OutlinedTextField(
        value = value,
        onValueChange = { text -> onChange(text.filter(Char::isDigit).take(MAX_NUMBER_DIGITS).takeIf { isNumber } ?: text) },
        label = { Text(label) },
        supportingText = supporting,
        trailingIcon = toggle.takeIf { isSecret },
        singleLine = true,
        shape = MaterialTheme.shapes.large,
        visualTransformation = VisualTransformation.None.takeIf { isShown } ?: PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number.takeIf { isNumber } ?: KeyboardType.Text),
        modifier = modifier,
    )
}

@Composable
private fun DeleteDialog(name: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Outlined.Delete, contentDescription = null) },
        title = { Text(stringResource(R.string.vpn_delete_title, name)) },
        text = { Text(stringResource(R.string.vpn_delete_text)) },
        confirmButton = { FilledTonalButton(onClick = onConfirm) { Text(stringResource(R.string.vpn_delete)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
