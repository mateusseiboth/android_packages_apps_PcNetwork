package org.lineageos.pcnetwork

import android.content.Context
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.lineageos.pcnetwork.core.AppRule
import org.lineageos.pcnetwork.core.DomainRule
import org.lineageos.pcnetwork.core.DomainRuleBook
import org.lineageos.pcnetwork.core.DomainRuleCodec
import org.lineageos.pcnetwork.core.Flow
import org.lineageos.pcnetwork.core.FlowCodec
import org.lineageos.pcnetwork.core.RuleCodec

/** What the person chose, kept in the app's files: rules per app, the defaults, the domain rules, the known apps. */
class RuleStore(context: Context) {
    private val dir = context.filesDir
    private val rulesState = MutableStateFlow(read("rules.tsv", RuleCodec::decodeBook, emptyMap()))
    private val defaultsState = MutableStateFlow(read("defaults.tsv", RuleCodec::decode, AppRule()))
    private val domainsState = MutableStateFlow(read("domains.tsv", DomainRuleCodec::decode, DomainRuleBook()))

    val rules: StateFlow<Map<String, AppRule>> = rulesState
    val defaults: StateFlow<AppRule> = defaultsState
    val domains: StateFlow<DomainRuleBook> = domainsState

    /** Apps present when the manager first ran: only apps installed after that get the defaults. */
    val knownPackages: MutableSet<String> =
        runCatching { File(dir, "known.txt").readLines().filter(String::isNotBlank).toMutableSet() }
            .getOrDefault(mutableSetOf())

    val isFirstRun: Boolean = !File(dir, "known.txt").exists()

    fun findRule(packageName: String): AppRule = rulesState.value[packageName] ?: AppRule()

    fun setRule(packageName: String, rule: AppRule) {
        rulesState.value = rulesState.value + (packageName to rule)
        write("rules.tsv", RuleCodec.encodeBook(rulesState.value))
    }

    fun setDefaults(rule: AppRule) {
        defaultsState.value = rule
        write("defaults.tsv", RuleCodec.encode(rule))
    }

    fun addDomain(rule: DomainRule) = setDomains(domainsState.value.withRule(rule))

    fun removeDomain(rule: DomainRule) = setDomains(domainsState.value.withoutRule(rule))

    fun markKnown(packageNames: Collection<String>) {
        knownPackages.addAll(packageNames)
        write("known.txt", knownPackages.sorted().joinToString("\n"))
    }

    fun readHistory(): List<Flow> = read("history.tsv", FlowCodec::decode, emptyList())

    fun writeHistory(flows: List<Flow>) = write("history.tsv", FlowCodec.encode(flows))

    private fun setDomains(book: DomainRuleBook) {
        domainsState.value = book
        write("domains.tsv", DomainRuleCodec.encode(book))
    }

    private fun <T> read(name: String, decode: (String) -> T, fallback: T): T =
        runCatching { decode(File(dir, name).readText()) }.getOrDefault(fallback)

    private fun write(name: String, text: String) {
        NetFiles.writeAtomic(File(dir, name), text)
    }
}
