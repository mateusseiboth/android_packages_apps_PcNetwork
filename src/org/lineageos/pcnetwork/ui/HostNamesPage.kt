package org.lineageos.pcnetwork.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Lan
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.lineageos.pcnetwork.NetworkEngine
import org.lineageos.pcnetwork.R
import org.lineageos.pcnetwork.core.HostName
import org.lineageos.pcnetwork.core.HostNameProblem
import org.lineageos.pcnetwork.core.HostNames

/** What each problem says, and under which field: the address field for a bad address, the name field otherwise. */
private val PROBLEM_TEXT = mapOf(
    HostNameProblem.NAME to R.string.host_name_invalid,
    HostNameProblem.RESERVED to R.string.host_name_reserved,
    HostNameProblem.DUPLICATE to R.string.host_name_duplicate,
    HostNameProblem.ADDRESS to R.string.host_address_invalid,
)
private val ADDRESS_PROBLEMS = setOf(HostNameProblem.ADDRESS)

/**
 * The device's host names, like /etc/hosts: a name answers with the address the person typed (a server on the
 * network with a certificate for that name). A form to add one or edit the chosen one, and the saved list. No
 * names is the system's usual resolution.
 */
@Composable
fun HostNamesPage(engine: NetworkEngine) {
    val entries by engine.hostNames.collectAsState()
    val status by engine.status.collectAsState()
    var name by rememberSaveable { mutableStateOf("") }
    var address by rememberSaveable { mutableStateOf("") }
    var editedName by rememberSaveable { mutableStateOf<String?>(null) }
    var editedAddress by rememberSaveable { mutableStateOf("") }
    var problem by rememberSaveable { mutableStateOf<HostNameProblem?>(null) }
    val edited = editedName?.let { HostName(it, editedAddress) }
    val clear = {
        name = ""
        address = ""
        editedName = null
        problem = null
    }
    val save = save@{
        val entry = HostName(HostNames.normalizeName(name), HostNames.normalizeAddress(address))
        problem = HostNames.findProblem(entry, entries - setOfNotNull(edited))
        if (problem != null) return@save
        engine.saveHostNames(edited?.let { old -> entries.map { it.takeIf { it != old } ?: entry } } ?: (entries + entry))
        clear()
    }

    ScrollingPage {
        PageHeader(
            title = stringResource(R.string.tab_hosts),
            subtitle = stringResource(R.string.hosts_subtitle),
            leading = { IconTile(Icons.Outlined.Dns, Accent.SECONDARY, size = 56.dp) },
        )
        ContentCard(
            title = stringResource(edited?.let { R.string.host_edit_title } ?: R.string.host_new),
            icon = Icons.Outlined.Edit.takeIf { edited != null } ?: Icons.Outlined.Lan,
            accent = Accent.SECONDARY,
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                HostField(name, R.string.host_name_label, Icons.Outlined.Public, problem.takeIf { it !in ADDRESS_PROBLEMS }, Modifier.weight(1f)) {
                    name = it
                    problem = null
                }
                HostField(address, R.string.host_address_label, Icons.Outlined.Lan, problem.takeIf { it in ADDRESS_PROBLEMS }, Modifier.weight(1f)) {
                    address = it
                    problem = null
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                edited?.let { TextButton(onClick = clear) { Text(stringResource(R.string.host_cancel)) } }
                FilledTonalButton(onClick = save, contentPadding = ButtonDefaults.ButtonWithIconContentPadding) {
                    Text(stringResource(edited?.let { R.string.host_save } ?: R.string.host_add))
                }
            }
        }
        ContentCard(Modifier.animateContentSize(), title = stringResource(R.string.section_hosts), icon = Icons.Outlined.Dns, accent = Accent.SECONDARY, inset = 12.dp) {
            if (entries.isEmpty()) EmptyState(Icons.Outlined.Dns, stringResource(R.string.host_none), accent = Accent.SECONDARY, isCompact = true)
            entries.forEach { entry ->
                HostRow(
                    entry,
                    isSelected = entry == edited,
                    onEdit = {
                        name = entry.name
                        address = entry.address
                        editedName = entry.name
                        editedAddress = entry.address
                        problem = null
                    },
                    onRemove = {
                        engine.saveHostNames(entries - entry)
                        if (entry == edited) clear()
                    },
                )
            }
            if (!status.isHostFileOk) {
                Banner(Icons.Outlined.ErrorOutline, stringResource(R.string.host_save_failed), Modifier.padding(start = 12.dp, end = 12.dp, top = 12.dp))
            }
        }
    }
}

@Composable
private fun HostField(value: String, labelRes: Int, icon: ImageVector, problem: HostNameProblem?, modifier: Modifier, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(stringResource(labelRes)) },
        leadingIcon = { Icon(icon, contentDescription = null) },
        isError = problem != null,
        supportingText = { problem?.let { Text(stringResource(PROBLEM_TEXT.getValue(it))) } },
        singleLine = true,
        shape = MaterialTheme.shapes.large,
        modifier = modifier,
    )
}

@Composable
private fun HostRow(entry: HostName, isSelected: Boolean, onEdit: () -> Unit, onRemove: () -> Unit) {
    HoverRow(onClick = onEdit, isSelected = isSelected, padding = PaddingValues(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)) {
        IconTile(Icons.Outlined.Lan, Accent.SECONDARY, size = 36.dp, shape = RoundedCornerShape(10.dp))
        Column(Modifier.weight(1f)) {
            Text(entry.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(entry.address, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        TextButton(onClick = onEdit) { Text(stringResource(R.string.host_edit)) }
        TextButton(onClick = onRemove) { Text(stringResource(R.string.host_remove)) }
    }
}
