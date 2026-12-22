package org.lineageos.pcnetwork.core

/**
 * One app with a bandwidth limit. [slot] (1..[ShapingPlan.MAX_APPS]) is its number in the connection
 * mark and its class in the egress queue.
 */
data class ShapedApp(val uid: Int, val slot: Int, val downKBps: Int, val upKBps: Int) {
    val classMinor: String get() = (slot + ShapingPlan.FIRST_MINOR).toString(16)
    val connMark: String get() = "0x" + (slot.toLong() shl ShapingPlan.MARK_SHIFT).toString(16)
}

/** The local networks of one IP family: the global limit leaves them alone (a file copy in the LAN, casting). */
enum class IpFamily(val localNets: List<String>) {
    V4(listOf("10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16", "169.254.0.0/16", "224.0.0.0/4", "255.255.255.255/32")),
    V6(listOf("fe80::/10", "fc00::/7", "ff00::/8")),
}

/**
 * What the root script applies: iptables rules (one restore file per IP family) and the egress classes.
 *
 * Upload: the packets of the app's sockets (owner match) get the class 1:minor in mangle POSTROUTING and an
 * HTB class per interface shapes them. Download has no owner at the interface, so the same rule stamps the
 * app's connection (conntrack mark) and the replies are dropped above the rate in mangle PREROUTING, which
 * TCP reads as loss and slows down. The background block is a REJECT for the uid, set by the shaper while
 * the app is in the background.
 *
 * The global limit: upload is an HTB parent class 1:1 at the limit over every class (the apps' and the
 * default one for everything else), so the stricter of the two wins; download is one shared bucket after
 * the apps' rules. Traffic with the local networks goes to class 1:3 outside the parent and skips the
 * download bucket.
 */
object ShapingPlan {
    const val MAX_APPS = 4000
    const val FIRST_MINOR = 0x10
    const val MARK_SHIFT = 20
    const val MARK_MASK = "0xfff00000"
    private const val MIN_BURST_KB = 32
    private const val UNLIMITED_KBIT = 10_000_000
    private const val PARENT_MINOR = "1"
    private const val DEFAULT_MINOR = "2"
    private const val LOCAL_MINOR = "3"

    fun assign(rules: Map<Int, AppRule>): List<ShapedApp> =
        rules.filterValues { it.hasLimit }.toSortedMap().entries
            .take(MAX_APPS)
            .mapIndexed { index, (uid, rule) -> ShapedApp(uid, index + 1, rule.downKBps, rule.upKBps) }

    fun buildRestore(apps: List<ShapedApp>, backgroundUids: Set<Int>, global: GlobalLimit, family: IpFamily): String =
        (buildMangle(apps, global, family) + buildFilter(backgroundUids)).joinToString("\n", postfix = "\n")

    /**
     * The egress tree for the script, one line each: "root <default minor>", then "inner" and "leaf" lines
     * "<kind> <parent> <minor> <rate kbit> <ceil kbit>" (a leaf gets fq_codel under it). Empty: no queue.
     */
    fun buildClasses(apps: List<ShapedApp>, global: GlobalLimit): String {
        val uploads = apps.filter { it.upKBps > 0 }
        val totalKbit = global.activeUpKBps * 8
        if (uploads.isEmpty() && totalKbit == 0) return ""
        val tree = if (totalKbit > 0) buildCappedTree(uploads, totalKbit) else buildOpenTree(uploads)
        return tree.joinToString("\n")
    }

    // No global limit: unclassified traffic goes straight out (the default is the inner class).
    private fun buildOpenTree(uploads: List<ShapedApp>): List<String> =
        listOf("root $PARENT_MINOR", "inner 1: $PARENT_MINOR $UNLIMITED_KBIT $UNLIMITED_KBIT") +
            uploads.map { "leaf 1:$PARENT_MINOR ${it.classMinor} ${it.upKBps * 8} ${it.upKBps * 8}" }

    // Every class under the parent borrows from it, so together they never pass the global limit; each one is
    // guaranteed an even share, which keeps the sum of the guarantees under the parent's rate.
    private fun buildCappedTree(uploads: List<ShapedApp>, totalKbit: Int): List<String> {
        val share = maxOf(1, totalKbit / (uploads.size + 1))
        return listOf(
            "root $DEFAULT_MINOR",
            "inner 1: $PARENT_MINOR $totalKbit $totalKbit",
            "leaf 1:$PARENT_MINOR $DEFAULT_MINOR $share $totalKbit",
            "leaf 1: $LOCAL_MINOR $UNLIMITED_KBIT $UNLIMITED_KBIT",
        ) + uploads.map { app ->
            val ceil = minOf(app.upKBps * 8, totalKbit)
            "leaf 1:$PARENT_MINOR ${app.classMinor} ${minOf(share, ceil)} $ceil"
        }
    }

    private fun buildMangle(apps: List<ShapedApp>, global: GlobalLimit, family: IpFamily): List<String> =
        listOf("*mangle", ":pcnet_out - [0:0]", ":pcnet_in - [0:0]", "-A pcnet_out -o lo -j RETURN",
            "-A pcnet_in -i lo -j RETURN") +
            buildLocalUpload(global, family) +
            apps.flatMap(::buildAppRules) +
            buildGlobalDownload(global, family) +
            "COMMIT"

    // Before the apps' rules: an app's own class, set after it, still wins for its local traffic.
    private fun buildLocalUpload(global: GlobalLimit, family: IpFamily): List<String> =
        if (global.activeUpKBps <= 0) emptyList()
        else family.localNets.map { "-A pcnet_out -d $it -j CLASSIFY --set-class 1:$LOCAL_MINOR" }

    private fun buildGlobalDownload(global: GlobalLimit, family: IpFamily): List<String> =
        if (global.activeDownKBps <= 0) emptyList()
        else family.localNets.map { "-A pcnet_in -s $it -j RETURN" } +
            ("-A pcnet_in -m hashlimit --hashlimit-name pcnet_dl_all --hashlimit-above ${global.activeDownKBps}kb/s " +
                "--hashlimit-burst ${buildBurst(global.activeDownKBps)}kb -j DROP")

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
                "--hashlimit-burst ${buildBurst(app.downKBps)}kb -j DROP",
        )

    private fun buildBurst(kBps: Int): Int = maxOf(MIN_BURST_KB, kBps)

    private fun buildFilter(backgroundUids: Set<Int>): List<String> =
        listOf("*filter", ":pcnet_bg - [0:0]", "-A pcnet_bg -o lo -j RETURN") +
            backgroundUids.sorted().map { "-A pcnet_bg -m owner --uid-owner $it -j REJECT" } +
            "COMMIT"
}
