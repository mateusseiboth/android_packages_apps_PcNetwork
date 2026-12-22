package org.lineageos.pcnetwork.core

/**
 * The speed limit of the whole device (kilobytes per second, 0 is no limit): every app, background work and
 * system service together. An app's own limit still applies when it is lower. The values stay when it is off.
 */
data class GlobalLimit(val isEnabled: Boolean = false, val downKBps: Int = 0, val upKBps: Int = 0) {
    val activeDownKBps: Int get() = downKBps.takeIf { isEnabled } ?: 0
    val activeUpKBps: Int get() = upKBps.takeIf { isEnabled } ?: 0
    val hasLimit: Boolean get() = activeDownKBps > 0 || activeUpKBps > 0
}

/** The global limit as one tab separated line: on (1 or 0), download, upload. */
object GlobalLimitCodec {
    private const val SEPARATOR = "\t"

    fun encode(limit: GlobalLimit): String =
        listOf(if (limit.isEnabled) "1" else "0", limit.downKBps.toString(), limit.upKBps.toString())
            .joinToString(SEPARATOR)

    fun decode(text: String): GlobalLimit {
        val fields = text.trim().split(SEPARATOR)
        return GlobalLimit(
            isEnabled = fields.getOrNull(0) == "1",
            downKBps = fields.getOrNull(1)?.toIntOrNull()?.coerceAtLeast(0) ?: 0,
            upKBps = fields.getOrNull(2)?.toIntOrNull()?.coerceAtLeast(0) ?: 0,
        )
    }
}

/**
 * The rules of one user's apps by uid, as the shaper in the system user keeps them: one line per uid, then
 * the rule as [RuleCodec] writes it. Only what the shaper applies is kept (limits and the background block).
 */
object UidRuleCodec {
    private const val SEPARATOR = "\t"

    fun encode(rules: Map<Int, AppRule>): String =
        rules.mapValues { it.value.copy(blocks = emptySet()) }
            .filterValues { !it.isEmpty }
            .toSortedMap().entries
            .joinToString("\n") { it.key.toString() + SEPARATOR + RuleCodec.encode(it.value) }

    fun decode(text: String): Map<Int, AppRule> =
        text.lines().filter { it.isNotBlank() }.mapNotNull { line ->
            line.substringBefore(SEPARATOR).toIntOrNull()?.let { it to RuleCodec.decode(line.substringAfter(SEPARATOR, "")) }
        }.toMap()
}
