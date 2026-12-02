package org.lineageos.pcnetwork.core

/** One name lookup an app made. */
data class DnsQuery(val uid: Int, val host: String, val timeMs: Long, val isOk: Boolean)

/**
 * What the resolver reported: the recent lookups, and which name an address came from, so a connection
 * to an address can say the domain the app asked for. Bounded; the oldest entries go first.
 */
class DnsLog(private val maxQueries: Int = 500, private val maxAddresses: Int = 4096) {
    private val queries = ArrayDeque<DnsQuery>()
    private val hostByAddress = object : LinkedHashMap<String, String>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>): Boolean =
            size > maxAddresses
    }

    @Synchronized
    fun record(uid: Int, host: String, addresses: List<String>, timeMs: Long, isOk: Boolean) {
        if (host.isBlank()) return
        queries.addLast(DnsQuery(uid, host.lowercase().trimEnd('.'), timeMs, isOk))
        while (queries.size > maxQueries) queries.removeFirst()
        addresses.map(IpText::normalize).forEach { address ->
            hostByAddress[key(uid, address)] = host.lowercase().trimEnd('.')
            hostByAddress[key(ANY_UID, address)] = host.lowercase().trimEnd('.')
        }
    }

    /** The name the uid asked for when it got this address, else the last name anyone got it for. */
    @Synchronized
    fun findHost(uid: Int, address: String): String? =
        hostByAddress[key(uid, address)] ?: hostByAddress[key(ANY_UID, address)]

    @Synchronized
    fun recentQueries(uid: Int? = null): List<DnsQuery> =
        queries.filter { uid == null || it.uid == uid }.reversed()

    private fun key(uid: Int, address: String) = "$uid|$address"

    private companion object {
        const val ANY_UID = -1
    }
}
