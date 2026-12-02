package org.lineageos.pcnetwork.core

/**
 * The rule of one app. [blocks] go to the system's uid policy; [isBackgroundBlocked] and the two limits
 * (kilobytes per second, 0 is no limit) are applied by the shaping plan.
 */
data class AppRule(
    val blocks: Set<NetBlock> = emptySet(),
    val isBackgroundBlocked: Boolean = false,
    val downKBps: Int = 0,
    val upKBps: Int = 0,
) {
    val hasLimit: Boolean get() = downKBps > 0 || upKBps > 0
    val isEmpty: Boolean get() = blocks.isEmpty() && !isBackgroundBlocked && !hasLimit

    fun isBlocking(block: NetBlock): Boolean = block in blocks

    fun withBlock(block: NetBlock, isOn: Boolean): AppRule =
        copy(blocks = if (isOn) blocks + block else blocks - block)
}

/** Rules as text: one line per app, tab separated. The same line shape (without the name) holds the defaults. */
object RuleCodec {
    private const val SEPARATOR = "\t"

    fun encode(rule: AppRule): String = listOf(
        rule.blocks.joinToString(",") { it.name },
        if (rule.isBackgroundBlocked) "1" else "0",
        rule.downKBps.toString(),
        rule.upKBps.toString(),
    ).joinToString(SEPARATOR)

    fun decode(text: String): AppRule {
        val fields = text.split(SEPARATOR)
        return AppRule(
            blocks = fields.getOrElse(0) { "" }.split(",").mapNotNull(::findBlock).toSet(),
            isBackgroundBlocked = fields.getOrNull(1) == "1",
            downKBps = fields.getOrNull(2)?.toIntOrNull()?.coerceAtLeast(0) ?: 0,
            upKBps = fields.getOrNull(3)?.toIntOrNull()?.coerceAtLeast(0) ?: 0,
        )
    }

    fun encodeBook(rules: Map<String, AppRule>): String =
        rules.filterValues { !it.isEmpty }.entries
            .sortedBy { it.key }
            .joinToString("\n") { it.key + SEPARATOR + encode(it.value) }

    fun decodeBook(text: String): Map<String, AppRule> =
        text.lines().filter { it.isNotBlank() }.associate { line ->
            val name = line.substringBefore(SEPARATOR)
            name to decode(line.substringAfter(SEPARATOR, ""))
        }

    private fun findBlock(name: String): NetBlock? = NetBlock.values().firstOrNull { it.name == name }
}
