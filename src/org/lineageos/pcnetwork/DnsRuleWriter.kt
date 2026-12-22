package org.lineageos.pcnetwork

import android.content.Context
import android.os.UserHandle
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.lineageos.pcnetwork.core.DomainRulesJson
import org.lineageos.pcnetwork.core.UidDomainRule
import org.lineageos.pcnetwork.core.UidDomainRuleCodec

/**
 * The one writer of the DNS filter's rules file, in the system user's process: with a headless system user the
 * screens run as uid 1001000, which cannot write /data/misc/pc-dnsfilter (0775 system). Each user's engine hands
 * it that user's domain rules (ShapingProvider); it keeps them per user in its own files and writes every user's
 * rules into the one file the ad blocker watches, which rebuilds the hosts file when that file changes.
 */
class DnsRuleWriter(context: Context) {
    private val dir = File(context.filesDir, "domains").apply { mkdirs() }
    private val userRules = readUserRules().toMutableMap()
    private val fileOkState = MutableStateFlow(true)

    val isFileOk: StateFlow<Boolean> = fileOkState

    // At boot the file is written again from the kept rules, in case it went missing.
    @Synchronized
    fun start() = writeMerged()

    /** The domain rules of one user: rules for every app, and rules of that user's own uids only. */
    @Synchronized
    fun setUserRules(userId: Int, rules: Collection<UidDomainRule>) {
        val own = rules.filter { it.isForAllApps || UserHandle.getUserId(it.uid) == userId }.toSet()
        if (userRules[userId] == own && fileOkState.value) return
        userRules[userId] = own
        NetFiles.writeAtomic(File(dir, USER_PREFIX + userId), UidDomainRuleCodec.encode(own))
        writeMerged()
    }

    // Nothing is written on a device that never had a rule.
    private fun writeMerged() {
        val rules = userRules.values.flatten()
        if (rules.isEmpty() && !NetFiles.DNS_RULES.exists()) return
        fileOkState.value = NetFiles.writeAtomic(NetFiles.DNS_RULES, DomainRulesJson.build(rules))
    }

    private fun readUserRules(): Map<Int, Set<UidDomainRule>> =
        dir.listFiles().orEmpty()
            .filter { it.name.startsWith(USER_PREFIX) }
            .mapNotNull { file -> file.name.removePrefix(USER_PREFIX).toIntOrNull()?.let { it to readRules(file) } }
            .toMap()

    private fun readRules(file: File): Set<UidDomainRule> =
        runCatching { UidDomainRuleCodec.decode(file.readText()) }.getOrDefault(emptySet())

    private companion object {
        const val USER_PREFIX = "user-"
    }
}
