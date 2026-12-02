package org.lineageos.pcnetwork.core

/** A domain one app (or every app, [ALL_APPS]) may not reach. Subdomains are included. */
data class DomainRule(val packageName: String, val domain: String) {
    val isForAllApps: Boolean get() = packageName == ALL_APPS

    companion object {
        const val ALL_APPS = "*"
    }
}

object DomainNames {
    private val VALID = Regex("^[a-z0-9]([a-z0-9._-]*[a-z0-9])?$")

    /** "https://www.Example.com/x" and "*.example.com" both give the name the rules match on. */
    fun normalize(raw: String): String =
        raw.trim().lowercase()
            .substringAfter("://")
            .substringBefore("/")
            .removePrefix("*.")
            .trim('.')

    fun isValid(domain: String): Boolean = domain.length <= 253 && VALID.matches(domain)

    fun isMatch(ruleDomain: String, host: String): Boolean {
        val name = host.lowercase().trimEnd('.')
        return name == ruleDomain || name.endsWith(".$ruleDomain")
    }
}

/** The domain rules, immutable: every change returns a new book. */
class DomainRuleBook(val rules: List<DomainRule> = emptyList()) {
    fun withRule(rule: DomainRule): DomainRuleBook =
        if (rule in rules) this else DomainRuleBook(rules + rule)

    fun withoutRule(rule: DomainRule): DomainRuleBook = DomainRuleBook(rules - rule)

    fun withoutPackage(packageName: String): DomainRuleBook =
        DomainRuleBook(rules.filterNot { it.packageName == packageName })

    fun rulesFor(packageName: String): List<DomainRule> =
        rules.filter { it.packageName == packageName }

    fun isBlocked(packageName: String, host: String): Boolean =
        rules.any {
            (it.isForAllApps || it.packageName == packageName) && DomainNames.isMatch(it.domain, host)
        }
}

/** The rules as text: one line per rule, tab separated. */
object DomainRuleCodec {
    fun encode(book: DomainRuleBook): String =
        book.rules.joinToString("\n") { "${it.packageName}\t${it.domain}" }

    fun decode(text: String): DomainRuleBook =
        DomainRuleBook(
            text.lines().mapNotNull { line ->
                val fields = line.split("\t")
                val domain = fields.getOrNull(1)?.takeIf(DomainNames::isValid)
                // Rules of one app are dropped: the ad blocker's hosts file only applies rules for every app.
                domain?.takeIf { fields[0] == DomainRule.ALL_APPS }?.let { DomainRule(fields[0], it) }
            },
        )
}

/**
 * The file the DNS filter reads (/data/misc/pc-dnsfilter/app-rules.json):
 * {"version":1,"rules":[{"uid":-1,"domain":"example.com","action":"block"}]}. Only uid -1 (every app) is
 * written: the ad blocker builds a hosts file, which cannot tell which app asked, and ignores any other uid.
 */
object DomainRulesJson {
    const val ALL_UIDS = -1

    fun build(rules: List<DomainRule>): String {
        val items = rules.filter { it.isForAllApps }.map {
            """{"uid":$ALL_UIDS,"domain":"${it.domain}","action":"block"}"""
        }
        return """{"version":1,"rules":[${items.joinToString(",")}]}"""
    }
}
