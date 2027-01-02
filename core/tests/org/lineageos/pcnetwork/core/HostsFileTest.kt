package org.lineageos.pcnetwork.core

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HostsFileTest {
    private val entries = listOf(HostName("nas.test", "10.0.2.2"), HostName("nas.test", "fd00::2"), HostName("git.lan", "192.168.0.9"))

    @Test
    fun buildsTheStockLinesThenTheEntries() {
        assertEquals(
            "127.0.0.1       localhost\n::1             ip6-localhost\n" +
                "10.0.2.2\tnas.test\nfd00::2\tnas.test\n192.168.0.9\tgit.lan\n",
            HostsFile.build(entries),
        )
    }

    @Test
    fun parsesWhatItBuilds() {
        assertEquals(entries, HostsFile.parse(HostsFile.build(entries)))
    }

    @Test
    fun parsesAHandWrittenFile() {
        val text = "# mine\n127.0.0.1 localhost\n\n10.0.0.5  a.lan b.lan # two names\n  fd00::9\tc.lan\nbogus\n10.0.0.300 d.lan\n"
        assertEquals(
            listOf(HostName("a.lan", "10.0.0.5"), HostName("b.lan", "10.0.0.5"), HostName("c.lan", "fd00::9")),
            HostsFile.parse(text),
        )
    }

    @Test
    fun writesTheFileAtomically() {
        val dir = Files.createTempDirectory("hosts").toFile()
        val target = File(dir, "host-names")
        assertTrue(HostsFileWriter(target).write(entries))
        assertEquals(HostsFile.build(entries), target.readText())
        assertEquals(listOf("host-names"), dir.list()!!.toList())
        assertTrue(HostsFileWriter(target).write(entries.take(1)))
        assertEquals(HostsFile.build(entries.take(1)), target.readText())
        dir.deleteRecursively()
    }

    @Test
    fun anEmptyListRemovesTheFile() {
        val dir = Files.createTempDirectory("hosts").toFile()
        val target = File(dir, "host-names")
        HostsFileWriter(target).write(entries)
        assertTrue(HostsFileWriter(target).write(emptyList()))
        assertFalse(target.exists())
        assertTrue(HostsFileWriter(target).write(emptyList()))
        dir.deleteRecursively()
    }

    @Test
    fun saysWhenTheFolderRefuses() {
        assertFalse(HostsFileWriter(File("/nonexistent-folder/host-names")).write(entries))
    }
}
