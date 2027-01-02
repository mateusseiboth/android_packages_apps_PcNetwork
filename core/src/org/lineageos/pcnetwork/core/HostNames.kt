package org.lineageos.pcnetwork.core

import java.io.File

/** One of the person's host names: [name] answers with [address] (IPv4 or IPv6), like a line of /etc/hosts. */
data class HostName(val name: String, val address: String)

/** Why an entry cannot be saved. */
enum class HostNameProblem { NAME, ADDRESS, RESERVED, DUPLICATE }

/** The checks an entry passes before it reaches the hosts file. */
object HostNames {
    /** The two names Android's own hosts file answers: they stay as the system has them. */
    val RESERVED = setOf("localhost", "ip6-localhost")

    private val LABEL = Regex("^[a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?$")
    private val IPV4 = Regex("^(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)(\\.(25[0-5]|2[0-4]\\d|1\\d\\d|[1-9]?\\d)){3}$")
    private val HEX_GROUP = Regex("^[0-9a-f]{1,4}$")

    fun normalizeName(raw: String): String = raw.trim().lowercase().trimEnd('.')

    fun normalizeAddress(raw: String): String = raw.trim().lowercase()

    // A name, not an address: labels of letters, digits and hyphens, and a last label that is not only digits.
    fun isValidName(name: String): Boolean {
        val labels = name.split('.')
        return name.length <= 253 && labels.all(LABEL::matches) && !labels.last().all(Char::isDigit)
    }

    fun isValidAddress(address: String): Boolean = IPV4.matches(address) || isIpv6(address)

    /** The first problem of [entry] among the [others] already saved, or null when it can be saved. */
    fun findProblem(entry: HostName, others: List<HostName>): HostNameProblem? = listOf(
        HostNameProblem.NAME to { !isValidName(entry.name) },
        HostNameProblem.ADDRESS to { !isValidAddress(entry.address) },
        HostNameProblem.RESERVED to { entry.name in RESERVED },
        HostNameProblem.DUPLICATE to { entry in others },
    ).firstOrNull { (_, isProblem) -> isProblem() }?.first

    /** The entries that can be saved, in order; of two equal ones the first stays. */
    fun keepValid(entries: List<HostName>): List<HostName> =
        entries.fold(emptyList()) { kept, entry -> if (findProblem(entry, kept) == null) kept + entry else kept }

    // Eight groups of up to four hex digits, one "::" for a run of zero groups, and an IPv4 address in place of
    // the last two. No zone ("%eth0"): the hosts file has no use for it.
    private fun isIpv6(text: String): Boolean {
        val halves = text.split("::")
        if (halves.size > 2) return false
        val groups = halves.flatMap { half -> if (half.isEmpty()) emptyList() else half.split(':') }
        val hasIpv4Tail = groups.lastOrNull()?.let(IPV4::matches) == true
        val hexGroups = if (hasIpv4Tail) groups.dropLast(1) else groups
        if (!hexGroups.all(HEX_GROUP::matches)) return false
        val count = hexGroups.size + if (hasIpv4Tail) 2 else 0
        return if (halves.size == 2) count <= 7 else count == 8
    }
}

/** The host names file: the lines of Android's own hosts file, then one line per entry. */
object HostsFile {
    /** /system/etc/hosts as Android ships it (system/core/rootdir/etc/hosts). */
    const val STOCK = "127.0.0.1       localhost\n::1             ip6-localhost\n"

    private val SPACES = Regex("\\s+")

    fun build(entries: List<HostName>): String =
        STOCK + entries.joinToString("") { "${it.address}\t${it.name}\n" }

    /** The entries of a hosts file, one per name; comments, the stock names and lines that do not check out are left out. */
    fun parse(text: String): List<HostName> = text.lineSequence().flatMap(::parseLine).toList()

    private fun parseLine(line: String): List<HostName> {
        val fields = line.substringBefore('#').trim().split(SPACES)
        val address = HostNames.normalizeAddress(fields.first())
        if (fields.size < 2 || !HostNames.isValidAddress(address)) return emptyList()
        return fields.drop(1).map(HostNames::normalizeName)
            .filter { HostNames.isValidName(it) && it !in HostNames.RESERVED }
            .map { HostName(it, address) }
    }
}

/** Writes the host names file whole (a temp file renamed over it); no entries removes it, so the system's file is used. */
class HostsFileWriter(private val target: File) {
    fun write(entries: List<HostName>): Boolean =
        if (entries.isEmpty()) runCatching { !target.exists() || target.delete() }.getOrDefault(false)
        else AtomicText.write(target, HostsFile.build(entries))
}

/** A text file replaced whole: temp file and rename, so a reader never sees half a file. */
object AtomicText {
    /** Returns false when the folder refuses it. */
    fun write(target: File, text: String): Boolean =
        runCatching {
            val temp = File(target.parentFile, target.name + ".tmp")
            temp.writeText(text)
            temp.renameTo(target)
        }.getOrDefault(false)
}
