package org.lineageos.pcnetwork.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HostNamesTest {
    @Test
    fun normalizesNameAndAddress() {
        assertEquals("nas.home", HostNames.normalizeName("  NAS.Home. "))
        assertEquals("fd00::1", HostNames.normalizeAddress(" FD00::1 "))
    }

    @Test
    fun acceptsHostNames() {
        listOf("nas", "nas.test", "my-server.lan", "a.b.c.d.e", "x1", "1nas.example.com", "a".repeat(63) + ".com")
            .forEach { assertTrue(it, HostNames.isValidName(it)) }
    }

    @Test
    fun refusesBadHostNames() {
        listOf("", "-nas", "nas-", "na s", "nas..test", ".nas", "nas_1", "nas/x", "*.nas", "a".repeat(64) + ".com",
            (1..127).joinToString(".") { "a" } + ".bc")
            .forEach { assertFalse(it, HostNames.isValidName(it)) }
    }

    @Test
    fun refusesAnAddressAsName() {
        assertFalse(HostNames.isValidName("10.0.2.2"))
        assertFalse(HostNames.isValidName("::1"))
    }

    @Test
    fun acceptsIpv4AndIpv6() {
        listOf("10.0.2.2", "192.168.1.254", "0.0.0.0", "255.255.255.255", "::1", "fd00::1", "2001:db8:0:0:0:0:0:1",
            "fe80::a:b:c:d", "::", "::ffff:10.0.0.1", "2001:db8::")
            .forEach { assertTrue(it, HostNames.isValidAddress(it)) }
    }

    @Test
    fun refusesBadAddresses() {
        listOf("", "10.0.2", "10.0.2.256", "10.0.02.2", "10.0.2.2.1", "a.b.c.d", "1:2:3:4:5:6:7:8:9", "1::2::3",
            "fe80::1%eth0", "12345::1", "g::1", "nas.test", ":1", "1:")
            .forEach { assertFalse(it, HostNames.isValidAddress(it)) }
    }

    @Test
    fun findsTheProblemOfAnEntry() {
        val others = listOf(HostName("nas.test", "10.0.2.2"))
        assertNull(HostNames.findProblem(HostName("nas.test", "fd00::2"), others))
        assertNull(HostNames.findProblem(HostName("git.test", "10.0.2.2"), others))
        assertEquals(HostNameProblem.NAME, HostNames.findProblem(HostName("bad name", "10.0.2.2"), others))
        assertEquals(HostNameProblem.ADDRESS, HostNames.findProblem(HostName("git.test", "10.0.2"), others))
        assertEquals(HostNameProblem.RESERVED, HostNames.findProblem(HostName("localhost", "10.0.2.3"), others))
        assertEquals(HostNameProblem.RESERVED, HostNames.findProblem(HostName("ip6-localhost", "fd00::3"), others))
        assertEquals(HostNameProblem.DUPLICATE, HostNames.findProblem(HostName("nas.test", "10.0.2.2"), others))
    }

    @Test
    fun keepsOnlyTheEntriesThatCheckOut() {
        val entries = listOf(
            HostName("nas.test", "10.0.2.2"),
            HostName("nas.test", "10.0.2.2"),
            HostName("localhost", "10.0.2.3"),
            HostName("bad name", "10.0.2.4"),
            HostName("git.test", "fd00::5"),
        )
        assertEquals(listOf(HostName("nas.test", "10.0.2.2"), HostName("git.test", "fd00::5")), HostNames.keepValid(entries))
    }
}
