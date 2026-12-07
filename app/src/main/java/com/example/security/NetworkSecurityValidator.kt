package com.example.security

import com.example.diagnostics.DiagnosticCode
import java.net.InetAddress
import java.net.URI
import java.util.Locale

sealed class UrlValidationResult {
    data class Valid(val normalizedUrl: String, val host: String) : UrlValidationResult()
    data class Blocked(val code: DiagnosticCode, val reason: String) : UrlValidationResult()
}

object NetworkSecurityValidator {

    private val blockedSchemes = setOf("file", "javascript", "data", "content", "ftp", "jar", "intent")

    private val blockedHostLiterals = setOf(
        "localhost",
        "127.0.0.1",
        "0.0.0.0",
        "169.254.169.254",
        "::1",
        "[::1]",
        "metadata.google.internal",
        "metadata"
    )

    /**
     * Validates a user-provided or redirect URL against HTTPS requirements,
     * scheme restrictions, and SSRF / private IP / loopback ranges.
     */
    fun validateUrl(
        rawInput: String,
        allowCleartextForLocalTestServer: Boolean = false
    ): UrlValidationResult {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) {
            return UrlValidationResult.Blocked(
                DiagnosticCode.UNSUPPORTED_SOURCE,
                "Please enter a valid video or cloud share URL."
            )
        }

        val uri = try {
            URI(trimmed)
        } catch (e: Exception) {
            return UrlValidationResult.Blocked(
                DiagnosticCode.UNSUPPORTED_SOURCE,
                "Malformed URL syntax."
            )
        }

        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return UrlValidationResult.Blocked(
            DiagnosticCode.UNSUPPORTED_SOURCE,
            "URL must include https:// scheme."
        )

        if (scheme in blockedSchemes) {
            return UrlValidationResult.Blocked(
                DiagnosticCode.UNSUPPORTED_SOURCE,
                "Blocked unsafe URL scheme ($scheme://)."
            )
        }

        if (scheme != "https" && !(allowCleartextForLocalTestServer && scheme == "http")) {
            return UrlValidationResult.Blocked(
                DiagnosticCode.UNSUPPORTED_SOURCE,
                "Only encrypted HTTPS URLs are permitted for security."
            )
        }

        val host = uri.host?.lowercase(Locale.ROOT)?.trim() ?: return UrlValidationResult.Blocked(
            DiagnosticCode.DNS_FAILURE,
            "URL is missing a valid hostname."
        )

        if (!allowCleartextForLocalTestServer) {
            if (host in blockedHostLiterals || host.endsWith(".local") || host.endsWith(".internal")) {
                return UrlValidationResult.Blocked(
                    DiagnosticCode.UNSUPPORTED_SOURCE,
                    "SSRF protection blocked loopback, link-local, or internal host ($host)."
                )
            }

            if (isPrivateOrReservedIpLiteral(host)) {
                return UrlValidationResult.Blocked(
                    DiagnosticCode.UNSUPPORTED_SOURCE,
                    "SSRF protection blocked private or reserved IP range ($host)."
                )
            }
        }

        return UrlValidationResult.Valid(normalizedUrl = trimmed, host = host)
    }

    /**
     * Checks resolved IP addresses at connection time to defend against DNS rebinding to internal networks.
     */
    fun validateResolvedAddress(address: InetAddress, allowLoopbackForTests: Boolean = false): Boolean {
        if (allowLoopbackForTests) return true
        if (address.isLoopbackAddress ||
            address.isAnyLocalAddress ||
            address.isLinkLocalAddress ||
            address.isSiteLocalAddress
        ) {
            return false
        }
        val bytes = address.address
        if (bytes.size == 4) {
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            // 10.0.0.0/8, 127.0.0.0/8, 169.254.0.0/16, 172.16.0.0/12, 192.168.0.0/16, 100.64.0.0/10
            if (b0 == 10 || b0 == 127) return false
            if (b0 == 169 && b1 == 254) return false
            if (b0 == 172 && b1 in 16..31) return false
            if (b0 == 192 && b1 == 168) return false
            if (b0 == 100 && b1 in 64..127) return false
        }
        return true
    }

    fun isPrivateOrReservedIpLiteral(host: String): Boolean {
        val cleanHost = host.removeSurrounding("[", "]")
        if (cleanHost.startsWith("fe80:", ignoreCase = true) ||
            cleanHost.startsWith("fc00:", ignoreCase = true) ||
            cleanHost.startsWith("fd00:", ignoreCase = true)
        ) {
            return true
        }
        val parts = cleanHost.split(".")
        if (parts.size == 4 && parts.all { it.toIntOrNull() != null }) {
            val octets = parts.map { it.toInt() }
            if (octets.any { it !in 0..255 }) return true
            val b0 = octets[0]
            val b1 = octets[1]
            if (b0 == 0 || b0 == 10 || b0 == 127) return true
            if (b0 == 169 && b1 == 254) return true
            if (b0 == 172 && b1 in 16..31) return true
            if (b0 == 192 && b1 == 168) return true
            if (b0 == 100 && b1 in 64..127) return true
        }
        return false
    }

    /**
     * Sanitizes an untrusted video title or filename so it cannot escape target directories
     * or create invalid characters on Android / FAT32 / exFAT / ext4 filesystems.
     */
    fun sanitizeFileName(rawName: String, defaultExtension: String = "mp4"): String {
        val stripped = rawName
            .replace("\u0000", "")
            .replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_")
            .replace("..", "_")
            .trim()
            .trimStart('.')
            .replace(Regex("\\s+"), "_")
            .replace(Regex("_+"), "_")

        val base = stripped
            .substringBeforeLast(".", stripped)
            .take(96)
            .ifBlank { "Universal_HD_Video_${System.currentTimeMillis()}" }

        val ext = stripped
            .substringAfterLast(".", "")
            .lowercase(Locale.ROOT)
            .takeIf { it in setOf("mp4", "mkv", "webm", "m4a", "ts") }
            ?: defaultExtension

        val reserved = setOf("CON", "PRN", "AUX", "NUL", "COM1", "LPT1")
        val safeBase = if (base.uppercase(Locale.ROOT) in reserved) "${base}_video" else base
        return "$safeBase.$ext"
    }
}
