package org.lineageos.pcnetwork.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Shield
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.lineageos.pcnetwork.NetworkEngine
import org.lineageos.pcnetwork.R
import org.lineageos.pcnetwork.core.DomainRule

/** What apps installed from now on start with, and the domains blocked for every app, side by side. */
@Composable
fun DefaultsPage(engine: NetworkEngine) {
    val defaults by engine.store.defaults.collectAsState()
    ScrollingPage {
        PageHeader(
            title = stringResource(R.string.tab_defaults),
            subtitle = stringResource(R.string.defaults_intro),
            leading = { IconTile(Icons.Outlined.Tune, Accent.PRIMARY, size = 56.dp) },
        )
        CardColumns(
            listOf<@Composable () -> Unit>(
                {
                    ContentCard(title = stringResource(R.string.section_restrictions), icon = Icons.Outlined.Shield, accent = Accent.ERROR, inset = 12.dp) {
                        ToggleList(defaults) { engine.setDefaults(it) }
                    }
                },
                { DomainRulesSection(engine, DomainRule.ALL_APPS, subtitle = stringResource(R.string.defaults_domains_note)) },
            ),
        )
    }
}
