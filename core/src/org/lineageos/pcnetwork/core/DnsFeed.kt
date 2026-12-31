package org.lineageos.pcnetwork.core

/** One lookup as the system user's process keeps it for the engines of every user. */
data class DnsEvent(val uid: Int, val host: String, val addresses: List<String>, val timeMs: Long, val isOk: Boolean)

/** The lookups after a number, and the number of the last one kept (which the next read starts after). */
data class DnsBatch(val events: List<DnsEvent>, val lastSeq: Long)

/**
 * The recent DNS lookups of every user. Only the system user's process receives them (DnsListener); each user's
 * engine reads the ones after the last number it saw. Bounded; the oldest go first.
 */
class DnsFeed(private val maxEvents: Int = 2000) {
    private val events = ArrayDeque<Pair<Long, DnsEvent>>()
    private var lastSeq = 0L

    @Synchronized
    fun record(event: DnsEvent) {
        if (event.host.isBlank()) return
        lastSeq++
        events.addLast(lastSeq to event)
        while (events.size > maxEvents) events.removeFirst()
    }

    /** The lookups after [afterSeq] whose uid [isWanted] keeps, oldest first, with the last number. */
    @Synchronized
    fun readAfter(afterSeq: Long, isWanted: (Int) -> Boolean): DnsBatch =
        DnsBatch(events.filter { (seq, event) -> seq > afterSeq && isWanted(event.uid) }.map { it.second }, lastSeq)
}
