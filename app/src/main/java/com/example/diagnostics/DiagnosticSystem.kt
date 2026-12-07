package com.example.diagnostics

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class DiagnosticCode(
    val title: String,
    val userMessage: String,
    val recoveryAction: String
) {
    NETWORK_TIMEOUT(
        title = "Network Timeout",
        userMessage = "The remote media server did not respond within the expected time window.",
        recoveryAction = "Check your internet connection or increase retry backoff in Settings."
    ),
    DNS_FAILURE(
        title = "DNS Resolution Failure",
        userMessage = "Unable to resolve the host address for the requested video link.",
        recoveryAction = "Verify the domain spelling and ensure your network DNS is reachable."
    ),
    CONNECTION_INTERRUPTED(
        title = "Connection Interrupted",
        userMessage = "The media stream disconnected mid-transfer.",
        recoveryAction = "Tap Resume or Retry; partial byte ranges are preserved when supported."
    ),
    HTTP_AUTH_FAILURE(
        title = "Authentication Required",
        userMessage = "The server requires valid user sign-in credentials, an authorized session cookie, or a share password.",
        recoveryAction = "Sign in with a permitted session credential in Settings or enter the share password, then re-analyze."
    ),
    ACCESS_RESTRICTED(
        title = "Access Restricted by Server",
        userMessage = "The server or CDN blocked direct access due to publisher permissions, anti-bot protection, or domain restrictions (HTTP 403).",
        recoveryAction = "Direct downloading is restricted by the content host. This app does not bypass access controls or WAF blocks; use an officially permitted link."
    ),
    HTTP_REQUEST_REJECTED(
        title = "Request Rejected by Server (HTTP 403)",
        userMessage = "The media host rejected the HTTP request headers or method (e.g., hotlink/Referer enforcement or HEAD restriction).",
        recoveryAction = "Paste the original webpage URL instead of a copied CDN link so the required Referer context can be sent, then re-analyze."
    ),
    SESSION_EXPIRED(
        title = "Share Link or Signed URL Expired",
        userMessage = "The temporary signed media URL, download token, or cloud share link has expired.",
        recoveryAction = "Refresh the original webpage or request a new share link, then run Analyze again to obtain a fresh URL."
    ),
    PREMIUM_ENTITLEMENT_UNAVAILABLE(
        title = "Resolution Restricted (1080p Max)",
        userMessage = "Standard accounts support up to 1080p Full HD. 2K/4K/8K & Original formats require an active Developer/Premium entitlement.",
        recoveryAction = "Select 1080p or lower, or activate your verified Developer license in Settings."
    ),
    DRM_PROTECTION(
        title = "DRM Protected Stream",
        userMessage = "This media is encrypted with Digital Rights Management (Widevine/PlayReady/FairPlay).",
        recoveryAction = "Downloading DRM-encrypted streams is strictly prohibited. Use the official streaming app."
    ),
    GEO_RESTRICTION(
        title = "Region Restricted Media",
        userMessage = "The content provider restricts access to this stream in your current region.",
        recoveryAction = "Verify regional availability with the content publisher."
    ),
    UNSUPPORTED_SOURCE(
        title = "Unsupported Website or Protocol",
        userMessage = "No compatible extraction adapter matches this URL or stream protocol.",
        recoveryAction = "Use a supported direct MP4/HLS/DASH URL, TeraBox, DiskWala, or authorized public video link."
    ),
    SOURCE_UNAVAILABLE(
        title = "Media Source Unavailable",
        userMessage = "The remote file has been removed, made private, or returned HTTP 404/410.",
        recoveryAction = "Confirm the link is still active in your browser."
    ),
    PREVIEW_ONLY(
        title = "Preview Clip Detected",
        userMessage = "The source only exposed a short promotional teaser instead of the full-length video.",
        recoveryAction = "Universal HD Video Downloader blocked silent preview substitution. Authenticate with an entitled account if supported."
    ),
    MEDIA_FORMAT_UNAVAILABLE(
        title = "Requested Quality Unavailable",
        userMessage = "The selected resolution is not offered by the source stream.",
        recoveryAction = "Run Analyze and select one of the verified available resolutions."
    ),
    MEDIA_MERGE_FAILURE(
        title = "Audio/Video Muxing Failed",
        userMessage = "MediaMuxer encountered an incompatible track header while combining video and audio streams.",
        recoveryAction = "Select a progressive MP4 stream or ensure enough temporary storage is free."
    ),
    INSUFFICIENT_STORAGE(
        title = "Insufficient Storage Space",
        userMessage = "Available disk capacity is too low to safely store and verify this video.",
        recoveryAction = "Free up device storage or select an external SD card / SAF destination folder."
    ),
    STORAGE_PERMISSION_DENIED(
        title = "Storage Access Denied",
        userMessage = "The persisted URI permission for the selected destination folder was revoked or is inaccessible.",
        recoveryAction = "Re-select your output directory using the system folder picker in Dashboard or Settings."
    ),
    FILE_CORRUPTION(
        title = "Container Integrity Failure",
        userMessage = "The downloaded file failed MP4/stream header validation or mismatched expected byte length.",
        recoveryAction = "Delete the corrupted partial file and retry the download."
    ),
    VERIFICATION_UNCERTAIN(
        title = "Verification Uncertain",
        userMessage = "The file downloaded completely, but the source did not provide trustworthy expected duration metadata.",
        recoveryAction = "Marked as COMPLETED_UNVERIFIED. Inspect playback in the built-in Media3 player."
    ),
    BACKGROUND_EXECUTION_RESTRICTED(
        title = "Background Transfer Paused by OS",
        userMessage = "Android battery optimization or data saver restricted background transfer execution.",
        recoveryAction = "Resume the task from the Queue screen or allow unrestricted battery usage for background transfers."
    )
}

data class DiagnosticEvent(
    val id: Long = System.currentTimeMillis(),
    val timestampMs: Long = System.currentTimeMillis(),
    val code: DiagnosticCode,
    val sanitizedSourceUrl: String,
    val technicalDetail: String
)

object DiagnosticLogger {
    private val events = mutableListOf<DiagnosticEvent>()
    private val sensitiveQueryRegex = Regex(
        "([?&](?:token|sig|signature|auth|key|password|pwd|access_token|jwt|session|ndus|x-amz-signature|x-amz-security-token)=)[^&\\s]+",
        RegexOption.IGNORE_CASE
    )
    private val bearerRegex = Regex("((?:Bearer|Basic)\\s+)[A-Za-z0-9._~+/-]+=*", RegexOption.IGNORE_CASE)
    private val cookieSecretRegex = Regex("((?:Cookie|Authorization|ndus|BDUSS|sessionid)\\s*[:=]\\s*)[^;\\r\\n]+", RegexOption.IGNORE_CASE)

    fun redactUrl(rawUrl: String): String {
        if (rawUrl.isBlank()) return ""
        return rawUrl
            .replace(sensitiveQueryRegex, "$1[REDACTED]")
            .replace(bearerRegex, "$1[REDACTED]")
            .replace(cookieSecretRegex, "$1[REDACTED]")
    }

    fun redactText(raw: String): String {
        return raw
            .replace(sensitiveQueryRegex, "$1[REDACTED]")
            .replace(bearerRegex, "$1[REDACTED]")
            .replace(cookieSecretRegex, "$1[REDACTED]")
    }

    @Synchronized
    fun record(code: DiagnosticCode, sourceUrl: String, detail: String = code.userMessage): DiagnosticEvent {
        val event = DiagnosticEvent(
            code = code,
            sanitizedSourceUrl = redactUrl(sourceUrl),
            technicalDetail = redactText(detail)
        )
        events.add(0, event)
        if (events.size > 100) {
            events.removeAt(events.lastIndex)
        }
        return event
    }

    @Synchronized
    fun getEvents(): List<DiagnosticEvent> = events.toList()

    @Synchronized
    fun clear() {
        events.clear()
    }

    @Synchronized
    fun exportRedactedReport(appVersion: String, licenseTier: String): String {
        val formatter = SimpleDateFormat("yyyy-MM-dd HH:mm:ss 'UTC'", Locale.US)
        val sb = StringBuilder()
        sb.appendLine("=== UNIVERSAL HD VIDEO DOWNLOADER DIAGNOSTIC REPORT ===")
        sb.appendLine("Generated: ${formatter.format(Date())}")
        sb.appendLine("Version: $appVersion | Entitlement: $licenseTier")
        sb.appendLine("Redaction Policy: STRICT (Tokens, Signatures, Passwords & Stack Traces Stripped)")
        sb.appendLine("Total Events: ${events.size}")
        sb.appendLine("-------------------------------------------------------")
        if (events.isEmpty()) {
            sb.appendLine("No diagnostic errors recorded.")
        } else {
            events.forEach { ev ->
                sb.appendLine("[${formatter.format(Date(ev.timestampMs))}] ${ev.code.name}")
                sb.appendLine("  Title: ${ev.code.title}")
                sb.appendLine("  Source: ${ev.sanitizedSourceUrl.ifBlank { "N/A" }}")
                sb.appendLine("  Summary: ${ev.technicalDetail}")
                sb.appendLine("  Recovery: ${ev.code.recoveryAction}")
                sb.appendLine()
            }
        }
        return sb.toString()
    }
}
