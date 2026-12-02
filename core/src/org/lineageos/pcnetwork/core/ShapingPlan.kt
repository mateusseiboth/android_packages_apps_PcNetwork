package org.lineageos.pcnetwork.core

/**
 * One app with a bandwidth limit. [slot] (1..[ShapingPlan.MAX_APPS]) is its number in the connection
 * mark and its class in the egress queue.
 */
data class ShapedApp(val uid: Int, val slot: Int, val downKBps: Int, val upKBps: Int) {
    val classMinor: String get() = (slot + ShapingPlan.FIRST_MINOR).toString(16)
    val connMark: String get() = "0x" + (slot.toLong() shl ShapingPlan.MARK_SHIFT).toString(16)
}

/**
 * What the root script applies: iptables rules (one restore file for IPv4 and IPv6) and the egress classes.
 *
 * Upload: the packets of the app's sockets (owner match) get the class 1:minor in mangle POSTROUTING and an
 * HTB class per interface shapes them. Download has no owner at the interface, so the same rule stamps the
 * app's connection (conntrack mark) and the replies are dropped above the rate in mangle PREROUTING, which
 * TCP reads as loss and slows down. The background block is a REJECT for the uid, set by the engine while
 * the app is in the background.
 */
object ShapingPlan {
    const val MAX_APPS = 4000
    const val FIRST_MINOR = 0x10
    const val MARK_SHIFT = 20
    const val MARK_MASK = "0xfff00000"
    private const val MIN_BURST_KB = 32

    fun assign(rules: Map<Int, AppRule>): List<ShapedApp> =
        rules.filterValues { it.hasLimit }.toSortedMap().entries
            .take(MAX_APPS)
            .mapIndexed { index, (uid, rule) -> ShapedApp(uid, index + 1, rule.downKBps, rule.upKBps) }

    fun buildRestore(apps: List<ShapedApp>, backgroundUids: Set<Int>): String =
        (buildMangle(apps) + buildFilter(backgroundUids)).joinToString("\n", postfix = "\n")

    /** One line per class for the script: "class <minor in hex> <kbit>". */
    fun buildClasses(apps: List<ShapedApp>): String =
        apps.filter { it.upKBps > 0 }
            .joinToString("\n") { "class ${it.classMinor} ${it.upKBps * 8}" }

    private fun buildMangle(apps: List<ShapedApp>): List<String> =
        listOf("*mangle", ":pcnet_out - [0:0]", ":pcnet_in - [0:0]", "-A pcnet_out -o lo -j RETURN",
            "-A pcnet_in -i lo -j RETURN") +
            apps.flatMap(::buildAppRules) + "COMMIT"

    private fun buildAppRules(app: ShapedApp): List<String> =
        listOf(
            "-A pcnet_out -m owner --uid-owner ${app.uid} -j CONNMARK --set-xmark ${app.connMark}/$MARK_MASK",
        ) + buildUpload(app) + buildDownload(app)

    private fun buildUpload(app: ShapedApp): List<String> =
        if (app.upKBps <= 0) emptyList()
        else listOf("-A pcnet_out -m owner --uid-owner ${app.uid} -j CLASSIFY --set-class 1:${app.classMinor}")

    private fun buildDownload(app: ShapedApp): List<String> =
        if (app.downKBps <= 0) emptyList()
        else listOf(
            "-A pcnet_in -m connmark --mark ${app.connMark}/$MARK_MASK -m hashlimit " +
                "--hashlimit-name pcnet_dl_${app.slot} --hashlimit-above ${app.downKBps}kb/s " +
                "--hashlimit-burst ${maxOf(MIN_BURST_KB, app.downKBps)}kb -j DROP",
        )

    private fun buildFilter(backgroundUids: Set<Int>): List<String> =
        listOf("*filter", ":pcnet_bg - [0:0]", "-A pcnet_bg -o lo -j RETURN") +
            backgroundUids.sorted().map { "-A pcnet_bg -m owner --uid-owner $it -j REJECT" } +
            "COMMIT"
}
