package org.lineageos.pcnetwork.core

/**
 * What one app can be kept off. [policyBit] is the matching NetworkPolicyManager.POLICY_REJECT_* value:
 * the system already enforces them (ConnectivityService leaves the app out of the networks of that
 * transport; ALL is a firewall rule), so the manager reuses them instead of a second firewall.
 */
enum class NetBlock(val policyBit: Int) {
    WIFI(0x8000),
    MOBILE(0x10000),
    VPN(0x20000),
    ALL(0x40000),
    ETHERNET(0x80000),
}

/** Maps a set of [NetBlock]s to the uid policy word and back, leaving the bits it does not own alone. */
object PolicyCodec {
    val MANAGED_MASK: Int = NetBlock.values().fold(0) { mask, block -> mask or block.policyBit }

    fun encode(blocks: Set<NetBlock>): Int = blocks.fold(0) { word, block -> word or block.policyBit }

    fun decode(policy: Int): Set<NetBlock> =
        NetBlock.values().filter { policy and it.policyBit != 0 }.toSet()

    fun merge(currentPolicy: Int, blocks: Set<NetBlock>): Int =
        (currentPolicy and MANAGED_MASK.inv()) or encode(blocks)
}
