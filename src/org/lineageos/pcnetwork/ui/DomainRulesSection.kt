package org.lineageos.pcnetwork.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Block
import androidx.compose.material3.FilledTonalButton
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.lineageos.pcnetwork.NetworkEngine
import org.lineageos.pcnetwork.R
import org.lineageos.pcnetwork.core.DomainNames
import org.lineageos.pcnetwork.core.DomainRule

/** The domains blocked for [packageName] (or for every app, [DomainRule.ALL_APPS]), with a field to add one. */
@Composable
fun DomainRulesSection(engine: NetworkEngine, packageName: String) {
    val book by engine.store.domains.collectAsState()
    val status by engine.status.collectAsState()
    val context = LocalContext.current
    var text by rememberSaveable { mutableStateOf("") }
    var isInvalid by rememberSaveable { mutableStateOf(false) }
    val rules = book.rulesFor(packageName)

    SectionCard(stringResource(R.string.section_domains)) {
        if (rules.isEmpty()) EmptyNote(Icons.Filled.Block, stringResource(R.string.domain_none), padding = 16.dp)
        rules.forEach { rule ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text(rule.domain, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                TextButton(onClick = { engine.unblockDomain(rule) }) { Text(stringResource(R.string.domain_remove)) }
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it; isInvalid = false },
                label = { Text(stringResource(R.string.domain_add_label)) },
                isError = isInvalid,
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            FilledTonalButton(onClick = {
                val domain = DomainNames.normalize(text)
                isInvalid = !DomainNames.isValid(domain)
                if (isInvalid) return@FilledTonalButton
                engine.blockDomain(DomainRule(packageName, domain))
                text = ""
            }) { Text(stringResource(R.string.domain_add)) }
        }
    }
    if (isInvalid) Text(stringResource(R.string.domain_invalid), color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(start = 8.dp, top = 4.dp))
    if (!status.isDomainFileOk) {
        Text(stringResource(R.string.domain_save_failed), color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(start = 8.dp, top = 4.dp))
    }
}
