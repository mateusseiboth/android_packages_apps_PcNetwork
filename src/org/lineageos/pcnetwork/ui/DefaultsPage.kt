package org.lineageos.pcnetwork.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.lineageos.pcnetwork.NetworkEngine
import org.lineageos.pcnetwork.R
import org.lineageos.pcnetwork.core.DomainRule

/** What apps installed from now on start with, and the domains blocked for every app. */
@Composable
fun DefaultsPage(engine: NetworkEngine) {
    val defaults by engine.store.defaults.collectAsState()
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(
            stringResource(R.string.defaults_intro),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 12.dp),
        )
        SectionTitle(stringResource(R.string.section_restrictions))
        ToggleList(defaults) { engine.setDefaults(it) }
        DomainRulesSection(engine, DomainRule.ALL_APPS)
        Text(
            stringResource(R.string.defaults_domains_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}
