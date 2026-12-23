package com.wallhub.android.data.steamaccess

import java.io.IOException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/**
 * Minimal redaction for the CM transport-loss diagnosis.
 *
 * The device reading needs to know which side of the loopback bridge closed first, whether the upstream leg
 * is IPv4 or IPv6, and what the maintenance loop saw - without carrying request headers, cookies, tokens or
 * full URLs into logcat. Everything here is a pure string/class operation so a JVM test can pin it.
 */
internal object SteamTransportDiagnostics {
    private val SECRET_KEY_VALUE =
        Regex("(?i)\\b(token|cookie|password|passwd|secret|authorization|sessionid|sessid|access_token|refresh_token|steamlogin|steamloginsecure|wgt|openid|signature|sig)=([^\\s;&=\\u0000-\\u001F]+)")
    private val URL_QUERY = Regex("\\b(https?://[^\\s?]+)\\?[^\\s]*")

    /** Keeps the last two labels (the service suffix) and masks the host-specific labels before them. */
    fun sanitizeHost(host: String): String {
        val trimmed = host.trim().trimEnd('.')
        if (trimmed.isEmpty()) return "unknown"
        val labels = trimmed.split('.')
        if (labels.size <= 2) return labels.joinToString(".") { maskLabel(it) }
        val suffix = labels.takeLast(2).joinToString(".")
        val prefix = labels.dropLast(2).joinToString(".") { maskLabel(it) }
        return "$prefix.$suffix"
    }

    private fun maskLabel(label: String): String =
        if (label.length <= 2) "*".repeat(label.length) else label.take(2) + "*".repeat(label.length - 2)

    /**
     * Bounded, redacted summary of an error message or SDK text: control characters removed, credential-shaped
     * key=value pairs masked, URL queries dropped, length capped. Never carries a header block or a token body.
     */
    fun sanitizeText(text: String?, maxChars: Int = 160): String {
        if (text.isNullOrBlank()) return ""
        // Secrets are masked before control characters are stripped: stripping first would join adjacent
        // lines and let one greedy value swallow the next key=value pair whole.
        val cleaned =
            text
                .replace(SECRET_KEY_VALUE) { "${it.groupValues[1]}=***" }
                .replace(URL_QUERY) { it.groupValues[1] }
                .filter { !it.isISOControl() }
                .trim()
        if (cleaned.isEmpty()) return ""
        return if (cleaned.length <= maxChars) cleaned else cleaned.take(maxChars) + "..."
    }

    /** Coarse failure family for the maintenance loop: transport-shaped, timeout, TLS, unknown host, other. */
    fun classifyTransport(error: Throwable?): String {
        if (error == null) return "none"
        val chain = generateSequence(error) { it.cause }.take(4).toList()
        val message = chain.joinToString(" ") { it.message.orEmpty() }.lowercase()
        return when {
            chain.any { it is SocketTimeoutException } || message.contains("timeout") || message.contains("timed out") ->
                "timeout"
            chain.any { it is SSLException } || message.contains("ssl") || message.contains("tls") || message.contains("certificate") ->
                "tls"
            chain.any { it is UnknownHostException } -> "dns"
            chain.any { it is SocketException } ||
                message.contains("connection reset") ||
                message.contains("broken pipe") ||
                message.contains("eof") ||
                message.contains("closed") ||
                message.contains("transport") ->
                "transport"
            else -> "other"
        }
    }

    /** Which bridge direction terminated first and why, from the raw relay outcomes. */
    fun classifyRelayTermination(
        firstDirection: String,
        cause: IOException?,
        clientReadEof: Boolean,
        upstreamReadEof: Boolean,
    ): String =
        when (firstDirection) {
            "client-to-upstream" ->
                when {
                    cause != null -> "client-read reason=${sanitizeText(cause.message).ifEmpty { cause.javaClass.simpleName }}"
                    clientReadEof -> "client-read reason=eof"
                    else -> "upstream-write reason=write-failed-or-peer-closed"
                }
            else ->
                when {
                    cause != null -> "upstream-read reason=${sanitizeText(cause.message).ifEmpty { cause.javaClass.simpleName }}"
                    upstreamReadEof -> "upstream-read reason=eof"
                    else -> "client-write reason=write-failed-or-peer-closed"
                }
        }

    /** Address family token for a connected upstream leg. */
    fun familyOf(address: java.net.InetAddress?): String =
        when (address?.address?.size) {
            4 -> "v4"
            16 -> "v6"
            else -> "unknown"
        }
}