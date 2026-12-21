package com.wallhub.android.data.steamaccess

import java.net.Inet4Address
import java.net.InetAddress
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Poisoning substitutes for blocked domains land in known ranges; they must never become dial candidates. */
class SteamPollutedAddressTest {
    private fun ipv4(text: String): Inet4Address = InetAddress.getByName(text) as Inet4Address

    @Test
    fun `known poisoning ranges are rejected`() {
        assertTrue(isPollutedCdnAddress(ipv4("31.13.75.10")))
        assertTrue(isPollutedCdnAddress(ipv4("66.220.148.145")))
        assertTrue(isPollutedCdnAddress(ipv4("157.240.1.2")))
    }

    @Test
    fun `cdn edges are kept`() {
        assertFalse(isPollutedCdnAddress(ipv4("23.53.169.19")))
        assertFalse(isPollutedCdnAddress(ipv4("23.205.151.66")))
    }
}