package com.wallhub.android.data.steamaccess

import java.io.IOException
import java.net.InetAddress
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * The CM transport-loss reading depends on these redaction and classification rules: the bridge direction
 * line, the maintenance tick line and the exception-close line must never carry a cookie, a token, a URL
 * query or an unbounded message. These are pure JVM checks of the string/class rules only.
 */
class SteamTransportDiagnosticsTest {
    @Test
    fun `sanitizeHost masks host-specific labels and keeps the service suffix`() {
        assertEquals("cm******.**.steamcontent.com", SteamTransportDiagnostics.sanitizeHost("cm0-sin1.cm.steamcontent.com"))
        assertEquals("cl***********.steampowered.com", SteamTransportDiagnostics.sanitizeHost("client-quilt1.steampowered.com"))
        // A single-label or two-label host keeps its shape masked, never the raw value verbatim.
        assertEquals("**", SteamTransportDiagnostics.sanitizeHost("cn"))
        assertEquals("**.steamcontent.com", SteamTransportDiagnostics.sanitizeHost("cm.steamcontent.com"))
        assertEquals("unknown", SteamTransportDiagnostics.sanitizeHost(""))
        assertFalse(SteamTransportDiagnostics.sanitizeHost("cm0-sin1.cm.steamcontent.com").contains("sin1"))
    }

    @Test
    fun `sanitizeText masks credentials, drops URL queries, strips control characters and bounds length`() {
        val raw =
            "GET https://steamcommunity.com/media/x?sig=abc123&client_id=99 HTTP/1.1\r\n" +
                "Cookie: sessionid=SESSSECRET; steamLogin=LOGSECRET; wgt=WGTSECRET\r\n" +
                "access_token=TOKSECRET password=PWSECRET\u0007"
        val cleaned = SteamTransportDiagnostics.sanitizeText(raw, maxChars = 400)
        assertFalse(cleaned.contains("SESSSECRET"), "session id leaked: $cleaned")
        assertFalse(cleaned.contains("LOGSECRET"), "login cookie leaked: $cleaned")
        assertFalse(cleaned.contains("TOKSECRET"), "token leaked: $cleaned")
        assertFalse(cleaned.contains("PWSECRET"), "password leaked: $cleaned")
        assertFalse(cleaned.contains("LOGSECRET"), "steamLogin leaked: $cleaned")
        assertFalse(cleaned.contains("WGTSECRET"), "wgt leaked: $cleaned")
        assertFalse(cleaned.contains("sig=abc123"), "URL query leaked: $cleaned")
        assertFalse(cleaned.contains("\u0007"), "control character leaked")
        assertTrue(cleaned.contains("sessionid=***"), "masked key expected: $cleaned")
        assertTrue(cleaned.contains("access_token=***"), "masked token key expected: $cleaned")

        val bounded = SteamTransportDiagnostics.sanitizeText("x".repeat(500), maxChars = 160)
        assertEquals(163, bounded.length, "bounded text should be exactly maxChars plus the ellipsis")
        assertEquals("", SteamTransportDiagnostics.sanitizeText(null))
        assertEquals("", SteamTransportDiagnostics.sanitizeText("   "))
    }

    @Test
    fun `classifyTransport names the failure family`() {
        assertEquals("timeout", SteamTransportDiagnostics.classifyTransport(SocketTimeoutException("read timed out")))
        assertEquals("transport", SteamTransportDiagnostics.classifyTransport(SocketException("Connection reset by peer")))
        assertEquals("transport", SteamTransportDiagnostics.classifyTransport(IOException("Broken pipe")))
        assertEquals("tls", SteamTransportDiagnostics.classifyTransport(SSLException("handshake failure")))
        assertEquals("dns", SteamTransportDiagnostics.classifyTransport(UnknownHostException("cm0-sin1.cm.steamcontent.com")))
        assertEquals("other", SteamTransportDiagnostics.classifyTransport(IllegalStateException("attempt gate rejected the rebuild")))
        assertEquals("none", SteamTransportDiagnostics.classifyTransport(null))
        // A wrapped transport failure is still classified by its cause chain.
        assertEquals(
            "transport",
            SteamTransportDiagnostics.classifyTransport(IOException("maintain failed", SocketException("EOF"))),
        )
    }

    @Test
    fun `classifyRelayTermination names the first closing direction and its reason`() {
        val reset = SocketException("Connection reset by peer")
        assertEquals(
            "client-read reason=Connection reset by peer",
            SteamTransportDiagnostics.classifyRelayTermination("client-to-upstream", reset, false, false),
        )
        assertEquals(
            "client-read reason=eof",
            SteamTransportDiagnostics.classifyRelayTermination("client-to-upstream", null, true, false),
        )
        assertEquals(
            "upstream-write reason=write-failed-or-peer-closed",
            SteamTransportDiagnostics.classifyRelayTermination("client-to-upstream", null, false, false),
        )
        assertEquals(
            "upstream-read reason=Connection reset by peer",
            SteamTransportDiagnostics.classifyRelayTermination("upstream-to-client", reset, false, false),
        )
        assertEquals(
            "upstream-read reason=eof",
            SteamTransportDiagnostics.classifyRelayTermination("upstream-to-client", null, false, true),
        )
        assertEquals(
            "client-write reason=write-failed-or-peer-closed",
            SteamTransportDiagnostics.classifyRelayTermination("upstream-to-client", null, false, false),
        )
        // A secret-bearing message is redacted inside the reason token.
        val secretCause = IOException("TLS alert cookie=ALERTSECRET")
        val line = SteamTransportDiagnostics.classifyRelayTermination("upstream-to-client", secretCause, false, false)
        assertFalse(line.contains("ALERTSECRET"), "secret leaked into direction line: $line")
        assertTrue(line.startsWith("upstream-read reason="), line)
    }

    @Test
    fun `familyOf reports the upstream address family`() {
        assertEquals("v4", SteamTransportDiagnostics.familyOf(InetAddress.getByName("96.16.0.1")))
        assertEquals(
            "v6",
            SteamTransportDiagnostics.familyOf(
                InetAddress.getByAddress(
                    byteArrayOf(0x20, 1, 0x0d, 0xb8.toByte(), 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0, 1),
                ),
            ),
        )
        assertEquals("unknown", SteamTransportDiagnostics.familyOf(null))
    }
}