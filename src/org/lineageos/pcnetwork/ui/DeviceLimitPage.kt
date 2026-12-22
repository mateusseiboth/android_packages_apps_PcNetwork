package org.lineageos.pcnetwork.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import org.lineageos.pcnetwork.NetworkEngine
import org.lineageos.pcnetwork.R

/** The speed limit of the whole device: on or off, download and upload. Saving values turns it on. */
@Composable
fun DeviceLimitPage(engine: NetworkEngine) {
    val global by engine.global.collectAsState()
    val status by engine.status.collectAsState()
    ScrollingPage {
        PageHeader(
            title = stringResource(R.string.tab_device),
            subtitle = stringResource(R.string.device_subtitle),
            leading = { IconTile(Icons.Outlined.Speed, Accent.TERTIARY, size = 56.dp) },
        )
        ContentCard(
            title = stringResource(R.string.section_device_limit),
            subtitle = stringResource(R.string.device_limit_note),
            icon = Icons.Outlined.Speed,
            accent = Accent.TERTIARY,
        ) {
            SwitchRow(stringResource(R.string.device_limit_on), stringResource(R.string.device_limit_hint), Icons.Outlined.Public, global.isEnabled) {
                engine.saveGlobal(global.copy(isEnabled = it))
            }
            LimitForm(global.downKBps, global.upKBps) { down, up ->
                engine.saveGlobal(global.copy(isEnabled = down > 0 || up > 0, downKBps = down, upKBps = up))
            }
            if (!status.isShapingOk) Banner(Icons.Outlined.ErrorOutline, stringResource(R.string.limit_failed), Modifier.padding(top = 16.dp))
        }
    }
}
