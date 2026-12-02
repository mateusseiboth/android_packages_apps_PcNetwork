package org.lineageos.pcnetwork

import android.content.Context
import android.net.NetworkPolicyManager
import org.lineageos.pcnetwork.core.NetBlock
import org.lineageos.pcnetwork.core.PolicyCodec

/**
 * The system's own per-app restrictions (the same ones Settings > App > Mobile data & Wi-Fi sets). The manager
 * reads and writes the bits it owns and leaves the others (Data Saver's) alone.
 */
class PolicyGateway(context: Context) {
    private val manager = context.getSystemService(NetworkPolicyManager::class.java)

    fun readAll(): Map<Int, Set<NetBlock>> =
        NetBlock.values()
            .flatMap { block -> manager.getUidsWithPolicy(block.policyBit).map { it to block } }
            .groupBy({ it.first }, { it.second })
            .mapValues { it.value.toSet() }

    fun write(uid: Int, blocks: Set<NetBlock>) {
        val current = manager.getUidPolicy(uid)
        val merged = PolicyCodec.merge(current, blocks)
        if (merged != current) manager.setUidPolicy(uid, merged)
    }
}
