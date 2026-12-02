package org.lineageos.pcnetwork.ui

import org.lineageos.pcnetwork.R
import org.lineageos.pcnetwork.core.AppRule
import org.lineageos.pcnetwork.core.NetBlock

/** One switch of a rule: its texts and how it reads and writes the rule. The same table feeds the app page and the defaults. */
data class Toggle(
    val titleRes: Int,
    val shortRes: Int,
    val hintRes: Int?,
    val isOn: (AppRule) -> Boolean,
    val withValue: (AppRule, Boolean) -> AppRule,
)

private fun blockToggle(block: NetBlock, titleRes: Int, shortRes: Int, hintRes: Int? = null) =
    Toggle(titleRes, shortRes, hintRes, { it.isBlocking(block) }, { rule, isOn -> rule.withBlock(block, isOn) })

val TOGGLES: List<Toggle> = listOf(
    blockToggle(NetBlock.WIFI, R.string.block_wifi, R.string.short_wifi),
    blockToggle(NetBlock.MOBILE, R.string.block_mobile, R.string.short_mobile),
    blockToggle(NetBlock.ETHERNET, R.string.block_ethernet, R.string.short_ethernet),
    blockToggle(NetBlock.VPN, R.string.block_vpn, R.string.short_vpn),
    blockToggle(NetBlock.ALL, R.string.block_all, R.string.short_all, R.string.hint_block_all),
    Toggle(
        R.string.block_background, R.string.short_background, R.string.hint_block_background,
        { it.isBackgroundBlocked }, { rule, isOn -> rule.copy(isBackgroundBlocked = isOn) },
    ),
)
