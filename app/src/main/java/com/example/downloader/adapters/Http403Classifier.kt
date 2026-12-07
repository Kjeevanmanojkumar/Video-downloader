package com.example.downloader.adapters

import com.example.diagnostics.DiagnosticCode
import com.example.domain.download.VerificationStatus
import java.net.URI
import java.util.Locale

enum class Http403Cause(val badge: String) {
    AUTHENTICATION_REQUIRED("AUTH REQUIRED"),
    EXPIRED_LINK("EXPIRED LINK"),
    INCORRECT_REQUEST("REQUEST REJECTED"),
    GEO_RESTRICTED("GEO RESTRICTED"),
    ACCESS_RESTRICTED("ACCESS RESTRICTED")
}

data class Http403Diagnosis(
    val cause: Http403Cause,
    val diagnosticCode: DiagnosticCode,
    val verificationStatus: VerificationStatus,
    val title: String,
    val message: String,
    val recoveryHint: String,
    val shouldRetryWithGetRange: Boolean = false,
    val shouldRetryWithReferer: Boolean = false,
    val requiresCredentials: Boolean = false,
    val requiresPassword: Boolean = false,
    val isLinkExpired: Boolean = false
)

/**
 * Classifies HTTP 401/403 responses into their genuine root cause instead of automatically
 * treating every HTTP 403 as "Authentication Required".
 *
 * Distinguishes:
 * 1. Expired signed URL / presigned token (S3/CloudFront/GCS/CDN expiry params or error body)
 * 2. Incorrectly constructed request (HEAD blocked on signed GET URL, missing Referer/hotlink header, missing User-Agent/Accept)
 * 3. Authentication required (HTTP 401, WWW-Authenticate challenge, login/password/session required)
 * 4. Region / Geo restriction (country/region block markers)
 * 5. Server/CDN/WAF/Publisher access restriction (Cloudflare, Akamai, DataDome, domain-embed lock, AccessDenied policy)
 */
object Http403Classifier {

    fun classify(
        statusCode: Int,
        requestUrl: String,
        requestMethod: String = "GET",
        wwwAuthenticateHeader: String? = null,
        serverHeader: String? = null,
        cfMitigatedHeader: String? = null,
        cfRayHeader: String? = null,
        errorBodySnippet: String? = null,
        hadRefererHeader: Boolean = false,
        hadAuthorizationHeader: Boolean = false,
        nowEpochSeconds: Long = System.currentTimeMillis() / 1000L
    ): Http403Diagnosis {
        val host = runCatching { URI(requestUrl).host ?: "remote host" }.getOrDefault("remote host")
        val body = (errorBodySnippet ?: "").lowercase(Locale.ROOT)
        val server = (serverHeader ?: "").lowercase(Locale.ROOT)
        val wwwAuth = wwwAuthenticateHeader?.trim().orEmpty()

        // 1. Check for expired presigned URLs or expired token timestamps (S3, CloudFront, GCS, Akamai, cloud shares)
        val urlExpiredEpoch = detectExpiredQueryTimestamp(requestUrl, nowEpochSeconds)
        val bodyIndicatesExpiry = body.contains("request has expired") ||
            body.contains("url has expired") ||
            body.contains("link has expired") ||
            body.contains("token expired") ||
            body.contains("signature expired") ||
            body.contains("signaturedoesnotmatch") ||
            body.contains("expiredtoken") ||
            body.contains("expired signature") ||
            (body.contains("accessdenied") && body.contains("expired"))

        if (urlExpiredEpoch || bodyIndicatesExpiry) {
            return Http403Diagnosis(
                cause = Http403Cause.EXPIRED_LINK,
                diagnosticCode = DiagnosticCode.SESSION_EXPIRED,
                verificationStatus = VerificationStatus.FAILED,
                title = "Signed Link Expired (HTTP $statusCode)",
                message = "The signed media URL or temporary access token on $host has expired and is no longer valid.",
                recoveryHint = "Re-open the original video webpage or request a fresh share link, then tap Analyze again.",
                isLinkExpired = true
            )
        }

        // 2. Check for incorrectly constructed request: HEAD blocked on signed GET URLs or missing Referer/hotlink protection
        val bodyMentionsRefererOrMethod = body.contains("hotlink") ||
            body.contains("referer") ||
            body.contains("referrer") ||
            body.contains("origin not allowed") ||
            body.contains("missing referer") ||
            body.contains("head not allowed") ||
            body.contains("method not allowed") ||
            body.contains("invalid user-agent") ||
            body.contains("user agent")

        if (statusCode == 403 && requestMethod.equals("HEAD", ignoreCase = true)) {
            return Http403Diagnosis(
                cause = Http403Cause.INCORRECT_REQUEST,
                diagnosticCode = DiagnosticCode.HTTP_REQUEST_REJECTED,
                verificationStatus = VerificationStatus.FAILED,
                title = "HEAD Request Rejected by Host (HTTP 403)",
                message = "$host rejected the HTTP HEAD metadata probe. Many CDNs and signed URLs only authorize GET requests.",
                recoveryHint = "Retry with an HTTP GET byte-range request (bytes=0-0) and browser headers.",
                shouldRetryWithGetRange = true,
                shouldRetryWithReferer = !hadRefererHeader
            )
        }

        if (statusCode == 403 && bodyMentionsRefererOrMethod) {
            return Http403Diagnosis(
                cause = Http403Cause.INCORRECT_REQUEST,
                diagnosticCode = DiagnosticCode.HTTP_REQUEST_REJECTED,
                verificationStatus = VerificationStatus.FAILED,
                title = "Request Header / Referer Rejected (HTTP 403)",
                message = "$host rejected the request because it requires a valid Referer/Origin header or browser request context.",
                recoveryHint = if (!hadRefererHeader) {
                    "Paste the originating video webpage URL instead of a direct CDN link so the app can send the required Referer header."
                } else {
                    "This CDN enforces strict hotlink protection tied to its originating website player and blocks standalone downloads."
                },
                shouldRetryWithReferer = !hadRefererHeader
            )
        }

        // 3. Check for Geo / Regional blocking
        val bodyIndicatesGeoBlock = body.contains("not available in your country") ||
            body.contains("not available in your region") ||
            body.contains("geo-restricted") ||
            body.contains("geoblocked") ||
            body.contains("region blocked") ||
            body.contains("territory restriction")

        if (statusCode == 451 || bodyIndicatesGeoBlock) {
            return Http403Diagnosis(
                cause = Http403Cause.GEO_RESTRICTED,
                diagnosticCode = DiagnosticCode.GEO_RESTRICTION,
                verificationStatus = VerificationStatus.ACCESS_REQUIRED,
                title = "Region Restricted Media (HTTP $statusCode)",
                message = "$host restricts playback and downloading of this video in your current region.",
                recoveryHint = "Check regional availability with the content publisher."
            )
        }

        // 4. Check for Password-Protected Share responses
        val bodyIndicatesPassword = body.contains("extraction code") ||
            body.contains("share password") ||
            body.contains("password required") ||
            body.contains("incorrect password") ||
            body.contains("invalid passcode")

        if (bodyIndicatesPassword) {
            return Http403Diagnosis(
                cause = Http403Cause.AUTHENTICATION_REQUIRED,
                diagnosticCode = DiagnosticCode.HTTP_AUTH_FAILURE,
                verificationStatus = VerificationStatus.ACCESS_REQUIRED,
                title = "Share Password Required (HTTP $statusCode)",
                message = "$host requires a valid share extraction password before files can be accessed.",
                recoveryHint = "Enter the share password provided by the link owner and tap Unlock.",
                requiresCredentials = true,
                requiresPassword = true
            )
        }

        // 5. Check for genuine Authentication Required (HTTP 401, WWW-Authenticate header, explicit login/auth-token body)
        val bodyIndicatesAuth = body.contains("login required") ||
            body.contains("sign in required") ||
            body.contains("please sign in") ||
            body.contains("please log in") ||
            body.contains("authentication required") ||
            body.contains("invalid credentials") ||
            body.contains("invalid token") ||
            body.contains("unauthorized") ||
            body.contains("session cookie") ||
            body.contains("members only") ||
            body.contains("subscription required") ||
            body.contains("private video")

        if (statusCode == 401 || wwwAuth.isNotBlank() || bodyIndicatesAuth) {
            val authDetail = if (hadAuthorizationHeader) {
                "$host rejected the supplied session credentials (HTTP $statusCode). Your token or account may not have access to this video."
            } else {
                "$host requires legitimate user authentication (HTTP $statusCode) before this media can be accessed."
            }
            return Http403Diagnosis(
                cause = Http403Cause.AUTHENTICATION_REQUIRED,
                diagnosticCode = DiagnosticCode.HTTP_AUTH_FAILURE,
                verificationStatus = VerificationStatus.ACCESS_REQUIRED,
                title = "Authentication Required (HTTP $statusCode)",
                message = authDetail,
                recoveryHint = "Open Settings to configure your authorized session credential (Bearer token or Cookie) for this host, or verify account access.",
                requiresCredentials = true
            )
        }

        // 6. Check for Anti-Bot / WAF / Cloudflare / CDN Protection
        val isWafOrBotChallenge = !cfMitigatedHeader.isNullOrBlank() ||
            body.contains("attention required") ||
            body.contains("just a moment") ||
            body.contains("cf-browser-verification") ||
            body.contains("cloudflare") && (body.contains("ray id") || body.contains("blocked")) ||
            body.contains("captcha") ||
            body.contains("datadome") ||
            body.contains("perimeterx") ||
            body.contains("incapsula") ||
            body.contains("akamai") && body.contains("reference #") ||
            (server.contains("cloudflare") && !cfRayHeader.isNullOrBlank() && body.contains("sorry, you have been blocked"))

        if (isWafOrBotChallenge) {
            return Http403Diagnosis(
                cause = Http403Cause.ACCESS_RESTRICTED,
                diagnosticCode = DiagnosticCode.ACCESS_RESTRICTED,
                verificationStatus = VerificationStatus.ACCESS_REQUIRED,
                title = "Anti-Bot / WAF Access Restriction (HTTP 403)",
                message = "$host blocked automated extraction with a security/WAF challenge (e.g. Cloudflare/CAPTCHA). This is an access restriction, not a missing login.",
                recoveryHint = "This app does not bypass WAF/CAPTCHA protections. Open the link in your browser or use an officially downloadable media URL."
            )
        }

        // 7. Default for plain HTTP 403 Forbidden (AccessDenied / Publisher Policy / Domain Restriction)
        // Crucially: do NOT blindly call this "Authentication Required"!
        val hasSignedParams = hasSignedQueryParameters(requestUrl)
        val detailMessage = if (hasSignedParams) {
            "$host returned HTTP 403 Forbidden for this signed URL. The signature may be bound to a specific browser session, IP address, or Referer, or may have been revoked."
        } else {
            "$host returned HTTP 403 Forbidden. The server restricts direct downloading of this resource by policy, domain permission, or IP/rate limit."
        }
        val hint = if (!hadRefererHeader && !hasSignedParams) {
            "If you copied a direct CDN link from a webpage, paste the webpage URL instead. Otherwise, the host prohibits direct downloads."
        } else if (hasSignedParams) {
            "Obtain a fresh link from the original source page, or verify whether the host permits direct downloads."
        } else {
            "The server explicitly denies direct access to this file. Verify the video is publicly downloadable or check publisher permissions."
        }

        return Http403Diagnosis(
            cause = Http403Cause.ACCESS_RESTRICTED,
            diagnosticCode = DiagnosticCode.ACCESS_RESTRICTED,
            verificationStatus = VerificationStatus.ACCESS_REQUIRED,
            title = "Access Restricted by Server (HTTP 403)",
            message = detailMessage,
            recoveryHint = hint,
            shouldRetryWithReferer = !hadRefererHeader
        )
    }

    /**
     * Checks common signed-URL expiration query parameters (`Expires`, `exp`, `e`, `expire`, `X-Amz-Date` + `X-Amz-Expires`)
     * to reliably detect expired presigned links.
     */
    fun detectExpiredQueryTimestamp(url: String, nowEpochSeconds: Long = System.currentTimeMillis() / 1000L): Boolean {
        val query = runCatching { URI(url).rawQuery }.getOrNull() ?: return false
        val params = query.split("&")
            .mapNotNull { part ->
                val eq = part.indexOf('=')
                if (eq <= 0) null else part.substring(0, eq).lowercase(Locale.ROOT) to part.substring(eq + 1)
            }
            .toMap()

        val epochKeys = listOf("expires", "exp", "expire", "validto", "deadline", "t_exp")
        for (key in epochKeys) {
            val raw = params[key]?.toLongOrNull() ?: continue
            // Normalize milliseconds -> seconds if 13-digit epoch
            val epochSec = if (raw > 10_000_000_000L) raw / 1000L else raw
            if (epochSec in 1_000_000_000L until nowEpochSeconds) {
                return true
            }
        }

        // AWS SigV4: X-Amz-Date=20250101T120000Z & X-Amz-Expires=3600
        val amzDate = params["x-amz-date"]
        val amzExpires = params["x-amz-expires"]?.toLongOrNull()
        if (amzDate != null && amzExpires != null) {
            val parsedEpoch = parseAmzIsoBasicEpochSeconds(amzDate)
            if (parsedEpoch != null && (parsedEpoch + amzExpires) < nowEpochSeconds) {
                return true
            }
        }

        return false
    }

    fun hasSignedQueryParameters(url: String): Boolean {
        val lower = url.lowercase(Locale.ROOT)
        return lower.contains("signature=") ||
            lower.contains("sig=") ||
            lower.contains("x-amz-signature=") ||
            lower.contains("expires=") ||
            lower.contains("token=") ||
            lower.contains("policy=") ||
            lower.contains("key-pair-id=")
    }

    private fun parseAmzIsoBasicEpochSeconds(raw: String): Long? {
        return runCatching {
            val sdf = java.text.SimpleDateFormat("yyyyMMdd'T'HHmmss'Z'", Locale.US).apply {
                timeZone = java.util.TimeZone.getTimeZone("UTC")
            }
            sdf.parse(raw)?.time?.div(1000L)
        }.getOrNull()
    }
}
