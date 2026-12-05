package org.lineageos.pcnetwork.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Block
import androidx.compose.material.icons.outlined.SettingsEthernet
import androidx.compose.material.icons.outlined.SignalCellularAlt
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material.icons.outlined.VpnKey
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.ui.graphics.vector.ImageVector
import org.lineageos.pcnetwork.R
import org.lineageos.pcnetwork.core.AppRule
import org.lineageos.pcnetwork.core.NetBlock

/** One switch of a rule: its texts, its icon and how it reads and writes the rule. The same table feeds the app page and the defaults. */
data class Toggle(
    val titleRes: Int,
    val shortRes: Int,
    val hintRes: Int?,
    val icon: ImageVector,
    val isOn: (AppRule) -> Boolean,
    val withValue: (AppRule, Boolean) -> AppRule,
)

private fun blockToggle(block: NetBlock, titleRes: Int, shortRes: Int, icon: ImageVector, hintRes: Int? = null) =
    Toggle(titleRes, shortRes, hintRes, icon, { it.isBlocking(block) }, { rule, isOn -> rule.withBlock(block, isOn) })

val TOGGLES: List<Toggle> = listOf(
    blockToggle(NetBlock.WIFI, R.string.block_wifi, R.string.short_wifi, Icons.Outlined.Wifi),
    blockToggle(NetBlock.MOBILE, R.string.block_mobile, R.string.short_mobile, Icons.Outlined.SignalCellularAlt),
    blockToggle(NetBlock.ETHERNET, R.string.block_ethernet, R.string.short_ethernet, Icons.Outlined.SettingsEthernet),
    blockToggle(NetBlock.VPN, R.string.block_vpn, R.string.short_vpn, Icons.Outlined.VpnKey),
    blockToggle(NetBlock.ALL, R.string.block_all, R.string.short_all, Icons.Outlined.Block, R.string.hint_block_all),
    Toggle(
        R.string.block_background, R.string.short_background, R.string.hint_block_background, Icons.Outlined.VisibilityOff,
        { it.isBackgroundBlocked }, { rule, isOn -> rule.copy(isBackgroundBlocked = isOn) },
    ),
)
