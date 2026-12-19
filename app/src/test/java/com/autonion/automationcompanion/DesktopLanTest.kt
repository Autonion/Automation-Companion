package com.autonion.automationcompanion

import com.autonion.automationcompanion.features.cross_device_automation.networking.DesktopLan
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DesktopLanTest {
    @Test fun acceptsPrivateIpv4Only() {
        for (ip in listOf("10.0.2.2", "172.16.0.1", "172.31.255.250", "192.168.1.21")) {
            assertTrue(ip, DesktopLan.validAddress(ip))
        }
    }

    @Test fun rejectsUrlsPublicAddressesAndAmbiguousNumbers() {
        for (ip in listOf("", "10.1", "10.02.0.1", "192.168.-1.5", "10.1.2.256", "10.0.0.2:4546",
            "http://192.168.1.2", "agent.local", "127.0.0.1", "172.15.255.255", "172.32.0.1",
            "169.254.1.1", "224.0.0.251", "8.8.8.8", "::1", "0.0.0.0", "10.1.2.3\n")) {
            assertFalse(ip, DesktopLan.validAddress(ip))
        }
    }
}
