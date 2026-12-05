package org.lineageos.pcnetwork.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.ErrorOutline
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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.lineageos.pcnetwork.NetworkEngine
import org.lineageos.pcnetwork.R
import org.lineageos.pcnetwork.core.DomainNames
import org.lineageos.pcnetwork.core.DomainRule

/** The domains blocked for [packageName] (or for every app, [DomainRule.ALL_APPS]), with a field to add one. */
@Composable
fun DomainRulesSection(engine: NetworkEngine, packageName: String, subtitle: String? = null) {
    val book by engine.store.domains.collectAsState()
    val status by engine.status.collectAsState()
    var text by rememberSaveable { mutableStateOf("") }
    var isInvalid by rememberSaveable { mutableStateOf(false) }
    val rules = book.rulesFor(packageName)
    val add = {
        val domain = DomainNames.normalize(text)
        isInvalid = !DomainNames.isValid(domain)
        if (!isInvalid) {
            engine.blockDomain(DomainRule(packageName, domain))
            text = ""
        }
    }

    ContentCard(Modifier.animateContentSize(), title = stringResource(R.string.section_domains), subtitle = subtitle, icon = Icons.Outlined.Dns, accent = Accent.TERTIARY, inset = 12.dp) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it; isInvalid = false },
                label = { Text(stringResource(R.string.domain_add_label)) },
                leadingIcon = { Icon(Icons.Outlined.Public, contentDescription = null) },
                isError = isInvalid,
                supportingText = { if (isInvalid) Text(stringResource(R.string.domain_invalid)) },
                singleLine = true,
                shape = MaterialTheme.shapes.large,
                modifier = Modifier.weight(1f),
            )
            FilledTonalButton(onClick = add, modifier = Modifier.padding(top = 8.dp), contentPadding = ButtonDefaults.ButtonWithIconContentPadding) {
                Icon(Icons.Outlined.Add, contentDescription = null, modifier = Modifier.size(ButtonDefaults.IconSize))
                Text(stringResource(R.string.domain_add), Modifier.padding(start = ButtonDefaults.IconSpacing))
            }
        }
        if (rules.isEmpty()) EmptyState(Icons.Outlined.Block, stringResource(R.string.domain_none), accent = Accent.TERTIARY, isCompact = true)
        rules.forEach { rule ->
            HoverRow(padding = PaddingValues(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)) {
                IconTile(Icons.Outlined.Block, Accent.ERROR, size = 36.dp, shape = RoundedCornerShape(10.dp))
                Text(rule.domain, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                TextButton(onClick = { engine.unblockDomain(rule) }) { Text(stringResource(R.string.domain_remove)) }
            }
        }
        if (!status.isDomainFileOk) {
            Banner(Icons.Outlined.ErrorOutline, stringResource(R.string.domain_save_failed), Modifier.padding(start = 12.dp, end = 12.dp, top = 12.dp))
        }
    }
}
