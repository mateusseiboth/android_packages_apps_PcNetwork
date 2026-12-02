package org.lineageos.pcnetwork.core

/** A connection of an app, as the monitor sees it. [sent] and [received] are bytes from the app's side. */
data class Flow(
    val key: String,
    val uid: Int,
    val protocol: String,
    val remoteIp: String,
    val remotePort: Int,
    val host: String?,
    val sent: Long,
    val received: Long,
    val firstSeenMs: Long,
    val lastSeenMs: Long,
    val isOpen: Boolean,
)

/** Joins the socket table (who), conntrack (how much) and the DNS log (which name) into [Flow]s. */
object FlowJoiner {
    private val CLOSED_STATES = setOf("TIME_WAIT", "CLOSE", "CLOSING", "LAST_ACK")

    fun join(
        sockets: List<SocketEntry>,
        entries: List<ConntrackEntry>,
        dns: DnsLog,
        nowMs: Long,
    ): List<Flow> {
        val byPort = sockets.filter { it.localPort != 0 }.groupBy { it.protocol to it.localPort }
        return entries.mapNotNull { entry ->
            val outbound = findOwner(byPort, entry.protocol, entry.srcIp, entry.srcPort)
            val inbound = if (outbound == null) findOwner(byPort, entry.protocol, entry.dstIp, entry.dstPort) else null
            val owner = outbound ?: inbound ?: return@mapNotNull null
            val isOutbound = outbound != null
            val remoteIp = if (isOutbound) entry.dstIp else entry.srcIp
            val remotePort = if (isOutbound) entry.dstPort else entry.srcPort
            if (IpText.isLoopback(remoteIp)) return@mapNotNull null
            val localPort = if (isOutbound) entry.srcPort else entry.dstPort
            Flow(
                key = "${entry.protocol}|$localPort|$remoteIp|$remotePort",
                uid = owner.uid,
                protocol = entry.protocol,
                remoteIp = remoteIp,
                remotePort = remotePort,
                host = dns.findHost(owner.uid, remoteIp),
                sent = if (isOutbound) entry.originBytes else entry.replyBytes,
                received = if (isOutbound) entry.replyBytes else entry.originBytes,
                firstSeenMs = nowMs,
                lastSeenMs = nowMs,
                isOpen = entry.state !in CLOSED_STATES,
            )
        }
    }

    /** Without a connection tracking table: the connected sockets, with no byte counts. */
    fun joinSockets(sockets: List<SocketEntry>, dns: DnsLog, nowMs: Long): List<Flow> =
        sockets.filter { it.remotePort != 0 && !IpText.isWildcard(it.remoteIp) && !IpText.isLoopback(it.remoteIp) }
            .map { socket ->
                Flow(
                    key = "${socket.protocol}|${socket.localPort}|${socket.remoteIp}|${socket.remotePort}",
                    uid = socket.uid,
                    protocol = socket.protocol,
                    remoteIp = socket.remoteIp,
                    remotePort = socket.remotePort,
                    host = dns.findHost(socket.uid, socket.remoteIp),
                    sent = 0,
                    received = 0,
                    firstSeenMs = nowMs,
                    lastSeenMs = nowMs,
                    isOpen = true,
                )
            }

    private fun findOwner(
        byPort: Map<Pair<String, Int>, List<SocketEntry>>,
        protocol: String,
        localIp: String,
        localPort: Int,
    ): SocketEntry? =
        byPort[protocol to localPort]?.firstOrNull {
            IpText.isWildcard(it.localIp) || IpText.normalize(it.localIp) == localIp
        }
}

/**
 * Keeps the flows between readings: counters add up when a tuple restarts, a flow that disappears moves
 * to the history, and the history is bounded.
 */
class FlowTracker(private val maxHistory: Int = 500) {
    private companion object {
        const val MAX_FINISHED_KEYS = 2000
    }

    private val active = LinkedHashMap<String, Flow>()
    private val history = ArrayDeque<Flow>()
    private val finished = LinkedHashSet<String>()

    @Synchronized
    fun update(samples: List<Flow>, nowMs: Long) {
        val seen = samples.associateBy { it.key }
        seen.values.filter { it.isOpen }.forEach { sample ->
            finished.remove(sample.key)
            active[sample.key] = merge(active[sample.key], sample)
        }
        seen.values.filterNot { it.isOpen }.forEach { sample -> finishClosed(sample, nowMs) }
        (active.keys - seen.keys).toList().forEach { key -> finish(active.remove(key)!!, nowMs) }
    }

    @Synchronized
    fun findActive(uid: Int? = null): List<Flow> =
        active.values.filter { uid == null || it.uid == uid }.sortedByDescending { it.sent + it.received }

    @Synchronized
    fun findHistory(uid: Int? = null): List<Flow> =
        history.filter { uid == null || it.uid == uid }.reversed()

    @Synchronized
    fun loadHistory(flows: List<Flow>) {
        history.clear()
        history.addAll(flows.takeLast(maxHistory))
    }

    private fun merge(old: Flow?, sample: Flow): Flow =
        if (old == null) sample
        else sample.copy(
            host = sample.host ?: old.host,
            firstSeenMs = old.firstSeenMs,
            sent = maxOf(old.sent, sample.sent),
            received = maxOf(old.received, sample.received),
        )

    // A closed connection stays in conntrack for minutes: it goes to the history once.
    private fun finishClosed(sample: Flow, nowMs: Long) {
        if (!finished.add(sample.key)) return
        finish(merge(active.remove(sample.key), sample), nowMs)
        while (finished.size > MAX_FINISHED_KEYS) finished.remove(finished.first())
    }

    private fun finish(flow: Flow, nowMs: Long) {
        history.addLast(flow.copy(isOpen = false, lastSeenMs = nowMs))
        while (history.size > maxHistory) history.removeFirst()
    }
}

/** Bytes per second from two readings of a counter. */
class RateMeter {
    private data class Reading(val sent: Long, val received: Long, val timeMs: Long)
    data class Rate(val sentPerSecond: Long, val receivedPerSecond: Long) {
        val isBusy: Boolean get() = sentPerSecond + receivedPerSecond > 0
    }

    private val last = HashMap<Int, Reading>()

    fun update(uid: Int, sent: Long, received: Long, timeMs: Long): Rate {
        val before = last.put(uid, Reading(sent, received, timeMs)) ?: return Rate(0, 0)
        val seconds = (timeMs - before.timeMs).coerceAtLeast(1) / 1000.0
        return Rate(
            ((sent - before.sent).coerceAtLeast(0) / seconds).toLong(),
            ((received - before.received).coerceAtLeast(0) / seconds).toLong(),
        )
    }
}

/** The history as text: one line per flow, tab separated. */
object FlowCodec {
    fun encode(flows: List<Flow>): String =
        flows.joinToString("\n") {
            listOf(it.key, it.uid, it.protocol, it.remoteIp, it.remotePort, it.host.orEmpty(), it.sent, it.received,
                it.firstSeenMs, it.lastSeenMs).joinToString("\t")
        }

    fun decode(text: String): List<Flow> = text.lines().mapNotNull(::decodeLine)

    private fun decodeLine(line: String): Flow? {
        val f = line.split("\t")
        if (f.size < 10) return null
        return Flow(
            key = f[0], uid = f[1].toIntOrNull() ?: return null, protocol = f[2], remoteIp = f[3],
            remotePort = f[4].toIntOrNull() ?: return null, host = f[5].ifEmpty { null },
            sent = f[6].toLongOrNull() ?: 0, received = f[7].toLongOrNull() ?: 0,
            firstSeenMs = f[8].toLongOrNull() ?: 0, lastSeenMs = f[9].toLongOrNull() ?: 0, isOpen = false,
        )
    }
}
