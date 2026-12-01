package com.legion.orion.rebuild.runtime

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.FileTime

class GuestResolverTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun changesNetworksWithoutLosingIpv6ScopeOrServerOrder() {
        val config = File(folder.root, "resolv.conf")
        updateGuestResolver(config, listOf("192.0.2.1"))
        updateGuestResolver(config, listOf("fe80::53%wlan0", "198.51.100.1", "fe80::53%wlan0"))
        assertEquals("nameserver fe80::53%wlan0\nnameserver 198.51.100.1\n", config.readText())
    }

    @Test fun handoverAndRepeatedNotificationsPreserveWorkingConfiguration() {
        val config = File(folder.root, "resolv.conf")
        val servers = listOf("192.0.2.1")
        updateGuestResolver(config, servers)
        val time = Files.setLastModifiedTime(config.toPath(), FileTime.fromMillis(1600000000000)).toFile().lastModified()
        updateGuestResolver(config, emptyList())
        updateGuestResolver(config, servers)
        assertEquals("nameserver 192.0.2.1\n", config.readText())
        assertEquals(time, config.lastModified())
    }
}
