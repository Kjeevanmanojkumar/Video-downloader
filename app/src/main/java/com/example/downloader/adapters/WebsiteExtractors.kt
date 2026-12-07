package com.example.downloader.adapters

import com.example.diagnostics.DiagnosticCode
import com.example.diagnostics.DiagnosticLogger
import com.example.domain.download.MediaAnalysisResult
import com.example.domain.download.StreamProtocol
import com.example.domain.download.UrlCategory
import com.example.domain.download.VerificationStatus
import com.example.domain.download.VideoFormatOption
import com.example.domain.download.VideoQuality
import com.example.security.NetworkSecurityValidator
import com.example.security.UrlValidationResult
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.roundToLong

private const val BROWSER_USER_AGENT =
    "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"

private const val MAX_HTML_FETCH_BYTES = 2 * 1024 * 1024 // 2 MB cap to prevent memory exhaustion
private const val MAX_ERROR_BODY_BYTES = 32 * 1024 // 32 KB cap for diagnosing HTTP 403/401 error causes

data class AuthorizedRequestContext(
    val refererUrl: String? = null,
    val authorizedCredential: String? = null,
    val credentialTargetHost: String? = null,
    val sharePassword: String? = null
)

data class SafeHttpResponse(
    val statusCode: Int,
    val finalUrl: String,
    val contentType: String,
    val contentLength: Long,
    val acceptRanges: Boolean,
    val bodyText: String?,
    val errorBodySnippet: String? = null,
    val wwwAuthenticate: String? = null,
    val serverHeader: String? = null,
    val cfMitigated: String? = null,
    val cfRay: String? = null,
    val contentRange: String? = null,
    val requestMethod: String = "GET",
    val hadRefererHeader: Boolean = false,
    val hadAuthHeader: Boolean = false
)

/**
 * Shared safe HTTP fetcher for webpage, manifest, cloud, and direct media extractors:
 * - Browser-compatible User-Agent, Accept, Accept-Language headers
 * - Automatic Referer / Origin context propagation for embedded media streams
 * - Legitimate user-supplied credentials (Bearer token / Basic / Cookie / Share Password)
 *   strictly sanitized against header injection and host-scoped so credentials never leak cross-origin
 * - Redirect target SSRF validation via NetworkSecurityValidator
 * - Automatic HEAD -> GET Range: bytes=0-0 fallback when CDNs reject HEAD with 403/405/501
 */
internal object SafeExtractorHttp {

    fun sanitizeHeaderValue(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val cleaned = raw.replace("\r", "").replace("\n", "").replace("\u0000", "").trim()
        return cleaned.takeIf { it.isNotEmpty() }
    }

    fun originFromUrl(url: String?): String? {
        if (url.isNullOrBlank()) return null
        return runCatching {
            val uri = URI(url)
            val scheme = uri.scheme ?: return null
            val host = uri.host ?: return null
            val portPart = if (uri.port != -1 && uri.port != 80 && uri.port != 443) ":${uri.port}" else ""
            "$scheme://$host$portPart"
        }.getOrNull()
    }

    fun isSameOrSubdomainHost(requestHost: String?, allowedHost: String?): Boolean {
        if (requestHost.isNullOrBlank() || allowedHost.isNullOrBlank()) return false
        val req = requestHost.lowercase(Locale.ROOT).removePrefix("www.")
        val allow = allowedHost.lowercase(Locale.ROOT).removePrefix("www.")
        return req == allow || req.endsWith(".$allow") || allow.endsWith(".$req")
    }

    fun applyStandardHeaders(
        builder: Request.Builder,
        targetUrl: String,
        acceptHeader: String,
        authContext: AuthorizedRequestContext? = null
    ): Pair<Boolean, Boolean> {
        builder
            .header("User-Agent", BROWSER_USER_AGENT)
            .header("Accept", acceptHeader)
            .header("Accept-Language", "en-US,en;q=0.9")

        var sentReferer = false
        val safeReferer = sanitizeHeaderValue(authContext?.refererUrl)
        if (safeReferer != null) {
            builder.header("Referer", safeReferer)
            originFromUrl(safeReferer)?.let { builder.header("Origin", it) }
            sentReferer = true
        }

        var sentAuth = false
        val safeCred = sanitizeHeaderValue(authContext?.authorizedCredential)
        val reqHost = runCatching { URI(targetUrl).host }.getOrNull()
        val allowedHost = authContext?.credentialTargetHost ?: reqHost
        if (safeCred != null && isSameOrSubdomainHost(reqHost, allowedHost)) {
            when {
                safeCred.startsWith("Cookie:", ignoreCase = true) -> {
                    val cookieVal = safeCred.substringAfter(":").trim()
                    if (cookieVal.isNotEmpty()) {
                        builder.header("Cookie", cookieVal)
                        sentAuth = true
                    }
                }
                safeCred.contains("=") && !safeCred.startsWith("Bearer ", ignoreCase = true) &&
                    !safeCred.startsWith("Basic ", ignoreCase = true) -> {
                    builder.header("Cookie", safeCred)
                    sentAuth = true
                }
                safeCred.startsWith("Bearer ", ignoreCase = true) ||
                    safeCred.startsWith("Basic ", ignoreCase = true) -> {
                    builder.header("Authorization", safeCred)
                    sentAuth = true
                }
                else -> {
                    builder.header("Authorization", "Bearer $safeCred")
                    sentAuth = true
                }
            }
        }

        val safePwd = sanitizeHeaderValue(authContext?.sharePassword)
        if (safePwd != null && isSameOrSubdomainHost(reqHost, allowedHost)) {
            builder.header("X-Share-Password", safePwd)
        }

        return sentReferer to sentAuth
    }

    fun fetchText(
        okHttpClient: OkHttpClient,
        url: String,
        allowCleartextForTests: Boolean = false,
        acceptHeader: String = "text/html,application/xhtml+xml,application/json;q=0.9,*/*;q=0.8",
        authContext: AuthorizedRequestContext? = null
    ): Result<SafeHttpResponse> {
        return runCatching {
            val builder = Request.Builder().url(url).get()
            val (sentReferer, sentAuth) = applyStandardHeaders(builder, url, acceptHeader, authContext)

            okHttpClient.newCall(builder.build()).execute().use { response ->
                val finalUrl = response.request.url.toString()
                val secCheck = NetworkSecurityValidator.validateUrl(finalUrl, allowCleartextForTests)
                if (secCheck is UrlValidationResult.Blocked) {
                    throw SecurityException(secCheck.reason)
                }

                val contentType = response.header("Content-Type") ?: ""
                val contentLength = response.header("Content-Length")?.toLongOrNull() ?: -1L
                val acceptRanges = response.header("Accept-Ranges")?.equals("none", ignoreCase = true) != true

                val bodyCap = if (response.isSuccessful) MAX_HTML_FETCH_BYTES else MAX_ERROR_BODY_BYTES
                val rawBody = readCappedText(response, bodyCap)

                SafeHttpResponse(
                    statusCode = response.code,
                    finalUrl = finalUrl,
                    contentType = contentType,
                    contentLength = contentLength,
                    acceptRanges = acceptRanges,
                    bodyText = if (response.isSuccessful) rawBody else null,
                    errorBodySnippet = if (!response.isSuccessful) rawBody else null,
                    wwwAuthenticate = response.header("WWW-Authenticate"),
                    serverHeader = response.header("Server"),
                    cfMitigated = response.header("cf-mitigated"),
                    cfRay = response.header("cf-ray"),
                    contentRange = response.header("Content-Range"),
                    requestMethod = "GET",
                    hadRefererHeader = sentReferer,
                    hadAuthHeader = sentAuth
                )
            }
        }
    }

    fun probeContentType(
        okHttpClient: OkHttpClient,
        url: String,
        allowCleartextForTests: Boolean = false,
        authContext: AuthorizedRequestContext? = null
    ): SafeHttpResponse? {
        return probeMediaStream(okHttpClient, url, allowCleartextForTests, authContext).getOrNull()
    }

    /**
     * Probes a media URL safely:
     * 1. Sends HTTP HEAD with browser headers (+ Referer/credentials if provided).
     * 2. If the host rejects HEAD with HTTP 403/405/501 (common on S3/CloudFront signed URLs & CDNs),
     *    automatically falls back to `GET` with `Range: bytes=0-0` and same-origin Referer.
     * 3. If a 403 occurs without a Referer header, retries once with the URL's origin as Referer.
     */
    fun probeMediaStream(
        okHttpClient: OkHttpClient,
        url: String,
        allowCleartextForTests: Boolean = false,
        authContext: AuthorizedRequestContext? = null
    ): Result<SafeHttpResponse> {
        return runCatching {
            val headResp = executeSingleProbe(
                okHttpClient = okHttpClient,
                url = url,
                method = "HEAD",
                allowCleartextForTests = allowCleartextForTests,
                authContext = authContext
            )

            if (headResp.statusCode in 200..299) {
                return@runCatching headResp
            }

            // If HEAD returned 403 / 405 / 501, retry using GET with Range: bytes=0-0
            // (and supply origin Referer if none was present)
            if (headResp.statusCode == 403 || headResp.statusCode == 405 || headResp.statusCode == 501) {
                val rangeResp = executeSingleProbe(
                    okHttpClient = okHttpClient,
                    url = url,
                    method = "GET_RANGE",
                    allowCleartextForTests = allowCleartextForTests,
                    authContext = authContext
                )
                if (rangeResp.statusCode in 200..299 || rangeResp.statusCode == 206) {
                    return@runCatching rangeResp
                }

                // If still 403 and no Referer header was sent yet, retry once with origin Referer
                if (rangeResp.statusCode == 403 && authContext?.refererUrl.isNullOrBlank()) {
                    val withOriginRef = (authContext ?: AuthorizedRequestContext()).copy(
                        refererUrl = originFromUrl(url)?.plus("/")
                    )
                    val refererResp = executeSingleProbe(
                        okHttpClient = okHttpClient,
                        url = url,
                        method = "GET_RANGE",
                        allowCleartextForTests = allowCleartextForTests,
                        authContext = withOriginRef
                    )
                    return@runCatching refererResp
                }
                return@runCatching rangeResp
            }

            headResp
        }
    }

    private fun executeSingleProbe(
        okHttpClient: OkHttpClient,
        url: String,
        method: String,
        allowCleartextForTests: Boolean,
        authContext: AuthorizedRequestContext?
    ): SafeHttpResponse {
        val builder = Request.Builder().url(url)
        val isHead = method == "HEAD"
        if (isHead) {
            builder.head()
        } else {
            builder.get()
            if (method == "GET_RANGE") {
                builder.header("Range", "bytes=0-0")
            }
        }
        val (sentReferer, sentAuth) = applyStandardHeaders(
            builder = builder,
            targetUrl = url,
            acceptHeader = "video/*,application/vnd.apple.mpegurl,application/dash+xml,*/*;q=0.8",
            authContext = authContext
        )

        okHttpClient.newCall(builder.build()).execute().use { response ->
            val finalUrl = response.request.url.toString()
            val secCheck = NetworkSecurityValidator.validateUrl(finalUrl, allowCleartextForTests)
            if (secCheck is UrlValidationResult.Blocked) {
                throw SecurityException(secCheck.reason)
            }

            val contentRange = response.header("Content-Range")
            val totalFromRange = contentRange
                ?.substringAfter("/", "")
                ?.trim()
                ?.toLongOrNull()
            val rawLength = response.header("Content-Length")?.toLongOrNull() ?: -1L
            val effectiveLength = when {
                totalFromRange != null && totalFromRange > 0L -> totalFromRange
                response.code == 206 -> -1L
                else -> rawLength
            }
            val acceptRanges = response.code == 206 ||
                response.header("Accept-Ranges")?.equals("none", ignoreCase = true) != true

            val errorSnippet = if (!response.isSuccessful && response.code != 206 && !isHead) {
                readCappedText(response, MAX_ERROR_BODY_BYTES)
            } else {
                null
            }

            return SafeHttpResponse(
                statusCode = response.code,
                finalUrl = finalUrl,
                contentType = response.header("Content-Type") ?: "",
                contentLength = effectiveLength,
                acceptRanges = acceptRanges,
                bodyText = null,
                errorBodySnippet = errorSnippet,
                wwwAuthenticate = response.header("WWW-Authenticate"),
                serverHeader = response.header("Server"),
                cfMitigated = response.header("cf-mitigated"),
                cfRay = response.header("cf-ray"),
                contentRange = contentRange,
                requestMethod = if (isHead) "HEAD" else "GET",
                hadRefererHeader = sentReferer,
                hadAuthHeader = sentAuth
            )
        }
    }

    private fun readCappedText(response: okhttp3.Response, maxBytes: Int): String? {
        return runCatching {
            response.body?.byteStream()?.use { stream ->
                val buffer = ByteArray(8 * 1024)
                val out = java.io.ByteArrayOutputStream()
                var total = 0
                while (total < maxBytes) {
                    val read = stream.read(buffer, 0, minOf(buffer.size, maxBytes - total))
                    if (read == -1) break
                    out.write(buffer, 0, read)
                    total += read
                }
                out.toString(Charsets.UTF_8.name())
            }
        }.getOrNull()
    }
}

/**
 * Classifies an incoming URL into Direct Media, Adaptive Manifest (HLS/DASH),
 * Cloud Share, or Website Page by inspecting patterns and HTTP Content-Type headers.
 */
class UrlTypeClassifier(
    private val okHttpClient: OkHttpClient,
    private val allowCleartextForTests: Boolean = false
) {
    private val directMediaExtensions = listOf(".mp4", ".webm", ".mkv", ".mov", ".m4v", ".ogv", ".ts")
    private val manifestExtensions = listOf(".m3u8", ".mpd")
    private val cloudHosts = setOf(
        "terabox.com", "www.terabox.com", "1024terabox.com", "www.1024terabox.com",
        "teraboxapp.com", "www.teraboxapp.com", "freeterabox.com", "www.freeterabox.com",
        "diskwala.com", "www.diskwala.com"
    )

    fun classify(
        url: String,
        authContext: AuthorizedRequestContext? = null
    ): Pair<UrlCategory, SafeHttpResponse?> {
        val cleanPath = url.substringBefore("?").substringBefore("#").lowercase(Locale.ROOT)
        val host = runCatching { URI(url).host?.lowercase(Locale.ROOT) }.getOrNull() ?: ""

        if (host in cloudHosts || host.endsWith(".terabox.com") || host.endsWith(".diskwala.com")) {
            return UrlCategory.CLOUD_SHARE to null
        }
        if (manifestExtensions.any { cleanPath.endsWith(it) }) {
            return UrlCategory.ADAPTIVE_MANIFEST to null
        }
        if (directMediaExtensions.any { cleanPath.endsWith(it) }) {
            return UrlCategory.DIRECT_MEDIA to null
        }

        // For URLs without an explicit file extension (e.g. CDN endpoints or website pages), probe Content-Type safely
        val probeInfo = SafeExtractorHttp.probeContentType(okHttpClient, url, allowCleartextForTests, authContext)
        val ct = probeInfo?.contentType?.lowercase(Locale.ROOT) ?: ""

        return when {
            ct.contains("mpegurl") || ct.contains("dash+xml") -> UrlCategory.ADAPTIVE_MANIFEST to probeInfo
            ct.startsWith("video/") -> UrlCategory.DIRECT_MEDIA to probeInfo
            else -> UrlCategory.WEBSITE_PAGE to probeInfo
        }
    }
}

/**
 * Internet Archive (`archive.org/details/<id>` or `/embed/<id>`) Extractor.
 * Uses the official public Internet Archive Metadata API (`https://archive.org/metadata/<id>`)
 * to retrieve verified public-domain / Creative Commons MP4/WebM/OGV video formats.
 */
class ArchiveOrgAdapter(
    private val okHttpClient: OkHttpClient,
    private val allowCleartextForTests: Boolean = false
) : VideoSourceAdapter {
    override val adapterId: String = "archive_org"
    override val displayName: String = "Internet Archive Video Extractor"

    override fun canHandle(url: String): Boolean {
        val host = runCatching { URI(url.trim()).host?.lowercase(Locale.ROOT) }.getOrNull() ?: return false
        val path = runCatching { URI(url.trim()).path?.lowercase(Locale.ROOT) }.getOrNull() ?: ""
        return (host == "archive.org" || host == "www.archive.org") &&
            (path.startsWith("/details/") || path.startsWith("/embed/"))
    }

    override fun analyze(
        url: String,
        sharePassword: String?,
        authorizedAccountToken: String?
    ): AdapterAnalysisOutcome {
        val cleanUrl = url.trim()
        val identifier = extractIdentifier(cleanUrl)
            ?: return AdapterAnalysisOutcome.Error(
                DiagnosticCode.SOURCE_UNAVAILABLE,
                "Could not identify the Internet Archive item ID in this URL."
            )

        val apiUrl = "https://archive.org/metadata/${URLEncoder.encode(identifier, "UTF-8")}"
        val httpResult = SafeExtractorHttp.fetchText(
            okHttpClient = okHttpClient,
            url = apiUrl,
            allowCleartextForTests = allowCleartextForTests,
            acceptHeader = "application/json"
        )

        val resp = httpResult.getOrElse { err ->
            val code = if (err is java.net.UnknownHostException) DiagnosticCode.DNS_FAILURE else DiagnosticCode.NETWORK_TIMEOUT
            DiagnosticLogger.record(code, cleanUrl, "Archive.org metadata fetch failed: ${err.message}")
            return AdapterAnalysisOutcome.Error(code, "Unable to reach Internet Archive metadata API (${err.message}).")
        }

        if (resp.statusCode == 404 || resp.statusCode == 410 || resp.bodyText.isNullOrBlank()) {
            DiagnosticLogger.record(DiagnosticCode.SOURCE_UNAVAILABLE, cleanUrl, "Archive.org item not found (${resp.statusCode}).")
            return AdapterAnalysisOutcome.Error(
                DiagnosticCode.SOURCE_UNAVAILABLE,
                "Internet Archive item \"$identifier\" was not found or has been removed."
            )
        }

        return parseArchiveMetadataJson(
            originalUrl = cleanUrl,
            identifier = identifier,
            jsonText = resp.bodyText,
            baseDownloadHost = "https://archive.org"
        )
    }

    fun parseArchiveMetadataJson(
        originalUrl: String,
        identifier: String,
        jsonText: String,
        baseDownloadHost: String
    ): AdapterAnalysisOutcome {
        return try {
            val root = JSONObject(jsonText)
            val metadata = root.optJSONObject("metadata")
            val title = metadata?.optString("title")?.takeIf { it.isNotBlank() } ?: identifier
            val filesArray = root.optJSONArray("files") ?: JSONArray()

            val formats = mutableListOf<VideoFormatOption>()
            var bestDuration: Long? = null
            val thumbUrl = "$baseDownloadHost/services/img/$identifier"

            for (i in 0 until filesArray.length()) {
                val fileObj = filesArray.optJSONObject(i) ?: continue
                val name = fileObj.optString("name")
                val lowerName = name.lowercase(Locale.ROOT)
                if (!lowerName.endsWith(".mp4") && !lowerName.endsWith(".webm") && !lowerName.endsWith(".ogv")) {
                    continue
                }
                val sizeBytes = fileObj.optString("size").toLongOrNull() ?: fileObj.optLong("size", 0L)
                val height = fileObj.optString("height").toIntOrNull()
                    ?: fileObj.optInt("height", 0).takeIf { it > 0 }
                    ?: inferHeightFromFilename(lowerName)
                val width = fileObj.optString("width").toIntOrNull()
                    ?: fileObj.optInt("width", 0).takeIf { it > 0 }
                    ?: ((height * 16) / 9)
                val lengthSec = parseArchiveLengthSeconds(fileObj.optString("length"))
                if (lengthSec != null && (bestDuration == null || lengthSec > bestDuration)) {
                    bestDuration = lengthSec
                }

                val encodedPath = name.split("/").joinToString("/") { URLEncoder.encode(it, "UTF-8").replace("+", "%20") }
                val downloadUrl = "$baseDownloadHost/download/$identifier/$encodedPath"
                val container = lowerName.substringAfterLast(".").uppercase(Locale.ROOT)

                formats.add(
                    VideoFormatOption(
                        formatId = "ia_${i}_${height}p",
                        quality = VideoQuality.fromHeight(height),
                        width = width,
                        height = height,
                        container = container,
                        videoCodec = if (container == "WEBM") "VP8 / VP9" else "H.264 / AVC1",
                        audioCodec = if (container == "WEBM") "Vorbis / Opus" else "AAC-LC",
                        estimatedSizeBytes = sizeBytes,
                        protocol = StreamProtocol.DIRECT_MP4,
                        videoStreamUrl = downloadUrl,
                        supportsRangeResume = true
                    )
                )
            }

            if (formats.isEmpty()) {
                DiagnosticLogger.record(DiagnosticCode.MEDIA_FORMAT_UNAVAILABLE, originalUrl, "No MP4/WebM/OGV video files found on Archive.org item.")
                return AdapterAnalysisOutcome.Error(
                    DiagnosticCode.MEDIA_FORMAT_UNAVAILABLE,
                    "This Internet Archive page does not contain a publicly downloadable MP4, WebM, or OGV video file."
                )
            }

            val sortedFormats = formats.sortedByDescending { it.height * 10_000L + it.estimatedSizeBytes }
            val statusClass = if (bestDuration != null) VerificationStatus.VERIFIED_COMPLETE else VerificationStatus.COMPLETED_UNVERIFIED

            AdapterAnalysisOutcome.Success(
                MediaAnalysisResult(
                    originalUrl = originalUrl,
                    resolvedUrl = sortedFormats.first().videoStreamUrl,
                    title = title,
                    sourceWebsite = "Internet Archive (archive.org)",
                    adapterName = displayName,
                    thumbnailUrl = thumbUrl,
                    expectedDurationSeconds = bestDuration,
                    availableFormats = sortedFormats,
                    urlCategory = UrlCategory.WEBSITE_PAGE,
                    supportsResume = true,
                    statusClassification = statusClass,
                    statusMessage = "Extracted ${sortedFormats.size} downloadable video format(s) from Internet Archive."
                )
            )
        } catch (e: Exception) {
            DiagnosticLogger.record(DiagnosticCode.SOURCE_UNAVAILABLE, originalUrl, "Archive.org JSON parse error: ${e.message}")
            AdapterAnalysisOutcome.Error(
                DiagnosticCode.SOURCE_UNAVAILABLE,
                "Unable to parse Internet Archive item metadata."
            )
        }
    }

    private fun extractIdentifier(url: String): String? {
        val path = runCatching { URI(url).path }.getOrNull() ?: return null
        val segments = path.split("/").filter { it.isNotBlank() }
        return if (segments.size >= 2 && (segments[0].equals("details", true) || segments[0].equals("embed", true))) {
            segments[1]
        } else {
            null
        }
    }

    private fun parseArchiveLengthSeconds(raw: String?): Long? {
        if (raw.isNullOrBlank()) return null
        raw.toDoubleOrNull()?.let { return it.roundToLong().takeIf { sec -> sec > 0L } }
        val parts = raw.split(":").mapNotNull { it.toDoubleOrNull() }
        return when (parts.size) {
            2 -> (parts[0] * 60 + parts[1]).roundToLong().takeIf { it > 0L }
            3 -> (parts[0] * 3600 + parts[1] * 60 + parts[2]).roundToLong().takeIf { it > 0L }
            else -> null
        }
    }

    private fun inferHeightFromFilename(lower: String): Int = when {
        lower.contains("2160") || lower.contains("4k") -> 2160
        lower.contains("1440") || lower.contains("2k") -> 1440
        lower.contains("1080") -> 1080
        lower.contains("720") -> 720
        else -> 480
    }
}

/**
 * Wikimedia Commons (`commons.wikimedia.org/wiki/File:...`) Extractor.
 * Uses the official MediaWiki `videoinfo` API to extract public-domain/CC video streams.
 */
class WikimediaCommonsAdapter(
    private val okHttpClient: OkHttpClient,
    private val allowCleartextForTests: Boolean = false
) : VideoSourceAdapter {
    override val adapterId: String = "wikimedia_commons"
    override val displayName: String = "Wikimedia Commons MediaWiki Extractor"

    override fun canHandle(url: String): Boolean {
        val host = runCatching { URI(url.trim()).host?.lowercase(Locale.ROOT) }.getOrNull() ?: return false
        val path = runCatching { URI(url.trim()).path ?: "" }.getOrNull() ?: ""
        return host == "commons.wikimedia.org" && path.contains("/wiki/File:", ignoreCase = true)
    }

    override fun analyze(
        url: String,
        sharePassword: String?,
        authorizedAccountToken: String?
    ): AdapterAnalysisOutcome {
        val cleanUrl = url.trim()
        val fileTitle = cleanUrl.substringAfter("/wiki/", "").substringBefore("?").substringBefore("#")
        if (fileTitle.isBlank()) {
            return AdapterAnalysisOutcome.Error(
                DiagnosticCode.SOURCE_UNAVAILABLE,
                "Wikimedia Commons URL is missing a File: title."
            )
        }

        val apiUrl = "https://commons.wikimedia.org/w/api.php?action=query&titles=${
            URLEncoder.encode(fileTitle, "UTF-8")
        }&prop=videoinfo&viprop=url|size|mime|duration|dimensions|thumburl&format=json"

        val resp = SafeExtractorHttp.fetchText(
            okHttpClient = okHttpClient,
            url = apiUrl,
            allowCleartextForTests = allowCleartextForTests,
            acceptHeader = "application/json"
        ).getOrElse { err ->
            val code = if (err is java.net.UnknownHostException) DiagnosticCode.DNS_FAILURE else DiagnosticCode.NETWORK_TIMEOUT
            DiagnosticLogger.record(code, cleanUrl, "Wikimedia API failed: ${err.message}")
            return AdapterAnalysisOutcome.Error(code, "Unable to query Wikimedia Commons API.")
        }

        if (!resp.bodyText.isNullOrBlank()) {
            return parseWikimediaApiJson(cleanUrl, resp.bodyText)
        }
        return AdapterAnalysisOutcome.Error(
            DiagnosticCode.SOURCE_UNAVAILABLE,
            "Wikimedia Commons API returned HTTP ${resp.statusCode}."
        )
    }

    fun parseWikimediaApiJson(originalUrl: String, jsonText: String): AdapterAnalysisOutcome {
        return try {
            val root = JSONObject(jsonText)
            val pages = root.optJSONObject("query")?.optJSONObject("pages")
                ?: return AdapterAnalysisOutcome.Error(DiagnosticCode.SOURCE_UNAVAILABLE, "No page metadata returned by Wikimedia.")

            val keys = pages.keys()
            if (!keys.hasNext()) {
                return AdapterAnalysisOutcome.Error(DiagnosticCode.SOURCE_UNAVAILABLE, "Wikimedia file not found.")
            }
            val pageObj = pages.getJSONObject(keys.next())
            val title = pageObj.optString("title", "Wikimedia Video").removePrefix("File:")
            val videoInfoArr = pageObj.optJSONArray("videoinfo")
            if (videoInfoArr == null || videoInfoArr.length() == 0) {
                return AdapterAnalysisOutcome.Error(
                    DiagnosticCode.MEDIA_FORMAT_UNAVAILABLE,
                    "This Wikimedia Commons page does not contain a downloadable video file."
                )
            }

            val info = videoInfoArr.getJSONObject(0)
            val streamUrl = info.optString("url")
            val mime = info.optString("mime", "video/webm")
            if (streamUrl.isBlank() || !mime.startsWith("video/", ignoreCase = true)) {
                return AdapterAnalysisOutcome.Error(
                    DiagnosticCode.MEDIA_FORMAT_UNAVAILABLE,
                    "Wikimedia file is not a video stream ($mime)."
                )
            }

            val width = info.optInt("width", 1280).coerceAtLeast(320)
            val height = info.optInt("height", 720).coerceAtLeast(240)
            val sizeBytes = info.optLong("size", 0L)
            val durationSec = info.optDouble("duration", -1.0).takeIf { it > 0.0 }?.roundToLong()
            val thumbUrl = info.optString("thumburl", "")
            val container = mime.substringAfter("/").uppercase(Locale.ROOT)

            val format = VideoFormatOption(
                formatId = "wm_${height}p_${container.lowercase(Locale.ROOT)}",
                quality = VideoQuality.fromHeight(height),
                width = width,
                height = height,
                container = container,
                videoCodec = if (container == "WEBM") "VP9 / VP8" else "H.264 / Theora",
                audioCodec = if (container == "WEBM") "Opus / Vorbis" else "AAC",
                estimatedSizeBytes = sizeBytes,
                protocol = StreamProtocol.DIRECT_MP4,
                videoStreamUrl = streamUrl,
                supportsRangeResume = true
            )

            AdapterAnalysisOutcome.Success(
                MediaAnalysisResult(
                    originalUrl = originalUrl,
                    resolvedUrl = streamUrl,
                    title = title,
                    sourceWebsite = "Wikimedia Commons",
                    adapterName = displayName,
                    thumbnailUrl = thumbUrl,
                    expectedDurationSeconds = durationSec,
                    availableFormats = listOf(format),
                    urlCategory = UrlCategory.WEBSITE_PAGE,
                    supportsResume = true,
                    statusClassification = if (durationSec != null) VerificationStatus.VERIFIED_COMPLETE else VerificationStatus.COMPLETED_UNVERIFIED,
                    statusMessage = "Extracted verified public-domain video from Wikimedia Commons ($container ${height}p)."
                )
            )
        } catch (e: Exception) {
            DiagnosticLogger.record(DiagnosticCode.SOURCE_UNAVAILABLE, originalUrl, "Wikimedia JSON parse error: ${e.message}")
            AdapterAnalysisOutcome.Error(DiagnosticCode.SOURCE_UNAVAILABLE, "Failed to parse Wikimedia Commons metadata.")
        }
    }
}

/**
 * Public Video Platforms Adapter supporting authorized public metadata extraction for:
 * - Vimeo (public oEmbed & player config; explicitly flags private/domain-locked videos as ACCESS_REQUIRED)
 * - Dailymotion (public player metadata; detects geo-blocks & DRM)
 * - Reddit (public post `.json` endpoint extracting `reddit_video` MP4 + companion audio / HLS / DASH)
 * - Explicit honest refusal for DRM-encrypted subscription portals (Netflix, Disney+, Prime, Hulu, Max, etc.)
 *   and signature-ciphered platforms (YouTube) so users always get clear, actionable explanations.
 */
class PublicVideoPlatformAdapter(
    private val okHttpClient: OkHttpClient,
    private val allowCleartextForTests: Boolean = false
) : VideoSourceAdapter {
    override val adapterId: String = "public_video_platforms"
    override val displayName: String = "Public Platform Metadata Extractor"

    private val drmSubscriptionHosts = setOf(
        "netflix.com", "www.netflix.com",
        "disneyplus.com", "www.disneyplus.com",
        "primevideo.com", "www.primevideo.com",
        "hulu.com", "www.hulu.com",
        "max.com", "www.max.com", "play.max.com",
        "tv.apple.com", "peacocktv.com", "www.peacocktv.com",
        "paramountplus.com", "www.paramountplus.com",
        "hotstar.com", "www.hotstar.com",
        "crunchyroll.com", "www.crunchyroll.com"
    )

    private val youtubeHosts = setOf(
        "youtube.com", "www.youtube.com", "m.youtube.com", "youtu.be", "music.youtube.com"
    )

    override fun canHandle(url: String): Boolean {
        val host = runCatching { URI(url.trim()).host?.lowercase(Locale.ROOT) }.getOrNull() ?: return false
        return host in drmSubscriptionHosts ||
            host in youtubeHosts ||
            host == "vimeo.com" || host == "www.vimeo.com" || host == "player.vimeo.com" ||
            host == "dailymotion.com" || host == "www.dailymotion.com" || host == "dai.ly" ||
            host == "reddit.com" || host == "www.reddit.com" || host == "old.reddit.com" || host == "m.reddit.com"
    }

    override fun analyze(
        url: String,
        sharePassword: String?,
        authorizedAccountToken: String?
    ): AdapterAnalysisOutcome {
        val cleanUrl = url.trim()
        val host = runCatching { URI(cleanUrl).host?.lowercase(Locale.ROOT) }.getOrNull() ?: ""

        // 1. Known DRM / Subscription-Only Services
        if (host in drmSubscriptionHosts) {
            val msg = "DRM_PROTECTED: $host uses encrypted Widevine/PlayReady/FairPlay DRM and paid subscription controls. Downloading is blocked by policy."
            DiagnosticLogger.record(DiagnosticCode.DRM_PROTECTION, cleanUrl, msg)
            return AdapterAnalysisOutcome.Success(
                MediaAnalysisResult(
                    originalUrl = cleanUrl,
                    resolvedUrl = cleanUrl,
                    title = "DRM-Protected Subscription Media ($host)",
                    sourceWebsite = host,
                    adapterName = displayName,
                    thumbnailUrl = "",
                    expectedDurationSeconds = null,
                    availableFormats = emptyList(),
                    urlCategory = UrlCategory.WEBSITE_PAGE,
                    isDrmProtected = true,
                    requiresEntitlement = true,
                    statusClassification = VerificationStatus.DRM_PROTECTED,
                    statusMessage = msg,
                    diagnosticCode = DiagnosticCode.DRM_PROTECTION,
                    recoveryHint = "Use the official $host Android app for offline viewing."
                )
            )
        }

        // 2. YouTube — honest policy & cipher limitation notice
        if (host in youtubeHosts) {
            val msg = "YouTube streams use rolling signature ciphers and platform Terms of Service restrictions that this standalone Android client does not bypass."
            DiagnosticLogger.record(DiagnosticCode.UNSUPPORTED_SOURCE, cleanUrl, msg)
            return AdapterAnalysisOutcome.Success(
                MediaAnalysisResult(
                    originalUrl = cleanUrl,
                    resolvedUrl = cleanUrl,
                    title = "YouTube Video (Platform Restricted)",
                    sourceWebsite = "YouTube",
                    adapterName = displayName,
                    thumbnailUrl = "",
                    expectedDurationSeconds = null,
                    availableFormats = emptyList(),
                    urlCategory = UrlCategory.WEBSITE_PAGE,
                    requiresEntitlement = true,
                    statusClassification = VerificationStatus.ACCESS_REQUIRED,
                    statusMessage = msg,
                    diagnosticCode = DiagnosticCode.UNSUPPORTED_SOURCE,
                    recoveryHint = "Use authorized open-media pages (Internet Archive, Wikimedia Commons, HTML5 video pages), HLS/DASH streams, or TeraBox/DiskWala shares."
                )
            )
        }

        // 3. Vimeo Public Pages
        if (host == "vimeo.com" || host == "www.vimeo.com" || host == "player.vimeo.com") {
            return analyzeVimeoPage(cleanUrl, authorizedAccountToken)
        }

        // 4. Dailymotion Public Pages
        if (host == "dailymotion.com" || host == "www.dailymotion.com" || host == "dai.ly") {
            return analyzeDailymotionPage(cleanUrl, authorizedAccountToken)
        }

        // 5. Reddit Public Posts
        return analyzeRedditPost(cleanUrl, authorizedAccountToken)
    }

    private fun analyzeVimeoPage(cleanUrl: String, authorizedAccountToken: String?): AdapterAnalysisOutcome {
        val videoId = Regex("(?:vimeo\\.com/(?:video/)?|player\\.vimeo\\.com/video/)(\\d+)")
            .find(cleanUrl)?.groupValues?.getOrNull(1)
            ?: return AdapterAnalysisOutcome.Error(
                DiagnosticCode.SOURCE_UNAVAILABLE,
                "Could not find a numeric Vimeo video ID in this URL."
            )

        val configUrl = "https://player.vimeo.com/video/$videoId/config"
        val authCtx = AuthorizedRequestContext(
            refererUrl = "https://vimeo.com/$videoId",
            authorizedCredential = authorizedAccountToken,
            credentialTargetHost = "vimeo.com"
        )
        val resp = SafeExtractorHttp.fetchText(
            okHttpClient = okHttpClient,
            url = configUrl,
            allowCleartextForTests = allowCleartextForTests,
            acceptHeader = "application/json",
            authContext = authCtx
        ).getOrElse { err ->
            val code = if (err is java.net.UnknownHostException) DiagnosticCode.DNS_FAILURE else DiagnosticCode.NETWORK_TIMEOUT
            return AdapterAnalysisOutcome.Error(code, "Failed connecting to Vimeo public player metadata.")
        }

        if (resp.statusCode == 401 || resp.statusCode == 403) {
            val diag = Http403Classifier.classify(
                statusCode = resp.statusCode,
                requestUrl = configUrl,
                requestMethod = resp.requestMethod,
                wwwAuthenticateHeader = resp.wwwAuthenticate,
                serverHeader = resp.serverHeader,
                cfMitigatedHeader = resp.cfMitigated,
                cfRayHeader = resp.cfRay,
                errorBodySnippet = resp.errorBodySnippet,
                hadRefererHeader = resp.hadRefererHeader,
                hadAuthorizationHeader = resp.hadAuthHeader
            )
            DiagnosticLogger.record(diag.diagnosticCode, cleanUrl, diag.message)
            return AdapterAnalysisOutcome.Success(
                MediaAnalysisResult(
                    originalUrl = cleanUrl,
                    resolvedUrl = cleanUrl,
                    title = "${diag.title} (Vimeo #$videoId)",
                    sourceWebsite = "Vimeo",
                    adapterName = "Vimeo Public Extractor",
                    thumbnailUrl = "",
                    expectedDurationSeconds = null,
                    availableFormats = emptyList(),
                    urlCategory = UrlCategory.WEBSITE_PAGE,
                    requiresEntitlement = true,
                    isLinkExpired = diag.isLinkExpired,
                    requiresPassword = diag.requiresPassword,
                    statusClassification = diag.verificationStatus,
                    statusMessage = diag.message,
                    diagnosticCode = diag.diagnosticCode,
                    recoveryHint = diag.recoveryHint
                )
            )
        }

        if (resp.bodyText.isNullOrBlank()) {
            return AdapterAnalysisOutcome.Error(
                DiagnosticCode.SOURCE_UNAVAILABLE,
                "Vimeo returned HTTP ${resp.statusCode} for video #$videoId."
            )
        }

        return parseVimeoConfigJson(cleanUrl, resp.bodyText)
    }

    fun parseVimeoConfigJson(originalUrl: String, jsonText: String): AdapterAnalysisOutcome {
        return try {
            val root = JSONObject(jsonText)
            val videoObj = root.optJSONObject("video")
            val title = videoObj?.optString("title")?.takeIf { it.isNotBlank() } ?: "Vimeo Video"
            val durationSec = videoObj?.optLong("duration", 0L)?.takeIf { it > 0L }
            val thumbsObj = videoObj?.optJSONObject("thumbs")
            val thumbUrl = thumbsObj?.optString("1280")?.takeIf { it.isNotBlank() }
                ?: thumbsObj?.optString("base")?.takeIf { it.isNotBlank() }
                ?: ""

            val filesObj = root.optJSONObject("request")?.optJSONObject("files")
            val progressiveArr = filesObj?.optJSONArray("progressive") ?: JSONArray()
            val formats = mutableListOf<VideoFormatOption>()

            for (i in 0 until progressiveArr.length()) {
                val p = progressiveArr.optJSONObject(i) ?: continue
                val streamUrl = p.optString("url")
                if (streamUrl.isBlank()) continue
                val height = p.optInt("height", 720)
                val width = p.optInt("width", (height * 16) / 9)
                val fps = p.optInt("fps", 30)
                formats.add(
                    VideoFormatOption(
                        formatId = "vimeo_${height}p_${fps}fps_$i",
                        quality = VideoQuality.fromHeight(height),
                        width = width,
                        height = height,
                        container = "MP4",
                        videoCodec = "H.264 / AVC1",
                        audioCodec = "AAC-LC",
                        estimatedSizeBytes = 0L,
                        protocol = StreamProtocol.DIRECT_MP4,
                        videoStreamUrl = streamUrl,
                        supportsRangeResume = true
                    )
                )
            }

            // Also check HLS CDNs if no progressive MP4s were listed
            if (formats.isEmpty()) {
                val hlsCdns = filesObj?.optJSONObject("hls")?.optJSONObject("cdns")
                val cdnKeys = hlsCdns?.keys()
                if (cdnKeys != null && cdnKeys.hasNext()) {
                    val hlsUrl = hlsCdns.optJSONObject(cdnKeys.next())?.optString("url")
                    if (!hlsUrl.isNullOrBlank()) {
                        formats.add(
                            VideoFormatOption(
                                formatId = "vimeo_hls_master",
                                quality = VideoQuality.P1080,
                                width = 1920,
                                height = 1080,
                                container = "MP4 (HLS Mux)",
                                videoCodec = "H.264 / AVC1",
                                audioCodec = "AAC-LC",
                                estimatedSizeBytes = 0L,
                                protocol = StreamProtocol.HLS_STREAM,
                                videoStreamUrl = hlsUrl,
                                supportsRangeResume = false
                            )
                        )
                    }
                }
            }

            if (formats.isEmpty()) {
                return AdapterAnalysisOutcome.Success(
                    MediaAnalysisResult(
                        originalUrl = originalUrl,
                        resolvedUrl = originalUrl,
                        title = title,
                        sourceWebsite = "Vimeo",
                        adapterName = "Vimeo Public Extractor",
                        thumbnailUrl = thumbUrl,
                        expectedDurationSeconds = durationSec,
                        availableFormats = emptyList(),
                        urlCategory = UrlCategory.WEBSITE_PAGE,
                        requiresEntitlement = true,
                        statusClassification = VerificationStatus.ACCESS_REQUIRED,
                        statusMessage = "ACCESS_REQUIRED: Vimeo did not expose downloadable progressive or unencrypted HLS streams for this video.",
                        diagnosticCode = DiagnosticCode.MEDIA_FORMAT_UNAVAILABLE,
                        recoveryHint = "The creator has disabled direct progressive downloads for this video."
                    )
                )
            }

            val sorted = formats.sortedByDescending { it.height }
            AdapterAnalysisOutcome.Success(
                MediaAnalysisResult(
                    originalUrl = originalUrl,
                    resolvedUrl = sorted.first().videoStreamUrl,
                    title = title,
                    sourceWebsite = "Vimeo",
                    adapterName = "Vimeo Public Extractor",
                    thumbnailUrl = thumbUrl,
                    expectedDurationSeconds = durationSec,
                    availableFormats = sorted,
                    urlCategory = UrlCategory.WEBSITE_PAGE,
                    supportsResume = sorted.first().supportsRangeResume,
                    statusClassification = if (durationSec != null) VerificationStatus.VERIFIED_COMPLETE else VerificationStatus.COMPLETED_UNVERIFIED,
                    statusMessage = "Extracted ${sorted.size} public format(s) from Vimeo."
                )
            )
        } catch (e: Exception) {
            AdapterAnalysisOutcome.Error(DiagnosticCode.SOURCE_UNAVAILABLE, "Failed parsing Vimeo player metadata.")
        }
    }

    private fun analyzeDailymotionPage(cleanUrl: String, authorizedAccountToken: String?): AdapterAnalysisOutcome {
        val videoId = Regex("(?:dailymotion\\.com/video/|dai\\.ly/)([a-zA-Z0-9]+)")
            .find(cleanUrl)?.groupValues?.getOrNull(1)
            ?: return AdapterAnalysisOutcome.Error(
                DiagnosticCode.SOURCE_UNAVAILABLE,
                "Could not identify a Dailymotion video ID in this URL."
            )

        val metaUrl = "https://www.dailymotion.com/player/metadata/video/$videoId"
        val authCtx = AuthorizedRequestContext(
            refererUrl = "https://www.dailymotion.com/video/$videoId",
            authorizedCredential = authorizedAccountToken,
            credentialTargetHost = "dailymotion.com"
        )
        val resp = SafeExtractorHttp.fetchText(
            okHttpClient = okHttpClient,
            url = metaUrl,
            allowCleartextForTests = allowCleartextForTests,
            acceptHeader = "application/json",
            authContext = authCtx
        ).getOrElse { err ->
            val code = if (err is java.net.UnknownHostException) DiagnosticCode.DNS_FAILURE else DiagnosticCode.NETWORK_TIMEOUT
            return AdapterAnalysisOutcome.Error(code, "Unable to reach Dailymotion metadata API.")
        }

        if (resp.statusCode == 401 || resp.statusCode == 403) {
            val diag = Http403Classifier.classify(
                statusCode = resp.statusCode,
                requestUrl = metaUrl,
                requestMethod = resp.requestMethod,
                wwwAuthenticateHeader = resp.wwwAuthenticate,
                serverHeader = resp.serverHeader,
                cfMitigatedHeader = resp.cfMitigated,
                cfRayHeader = resp.cfRay,
                errorBodySnippet = resp.errorBodySnippet,
                hadRefererHeader = resp.hadRefererHeader,
                hadAuthorizationHeader = resp.hadAuthHeader
            )
            DiagnosticLogger.record(diag.diagnosticCode, cleanUrl, diag.message)
            return AdapterAnalysisOutcome.Error(diag.diagnosticCode, diag.message, diag.recoveryHint)
        }

        if (resp.bodyText.isNullOrBlank()) {
            return AdapterAnalysisOutcome.Error(DiagnosticCode.SOURCE_UNAVAILABLE, "Dailymotion returned HTTP ${resp.statusCode}.")
        }

        return parseDailymotionMetadataJson(cleanUrl, resp.bodyText)
    }

    fun parseDailymotionMetadataJson(originalUrl: String, jsonText: String): AdapterAnalysisOutcome {
        return try {
            val root = JSONObject(jsonText)
            val errObj = root.optJSONObject("error")
            if (errObj != null) {
                val errType = errObj.optString("type", "")
                val errMsg = errObj.optString("message", "Video restricted on Dailymotion.")
                val code = if (errType.contains("geo", true)) DiagnosticCode.GEO_RESTRICTION else DiagnosticCode.HTTP_AUTH_FAILURE
                DiagnosticLogger.record(code, originalUrl, errMsg)
                return AdapterAnalysisOutcome.Success(
                    MediaAnalysisResult(
                        originalUrl = originalUrl,
                        resolvedUrl = originalUrl,
                        title = "Restricted Dailymotion Video",
                        sourceWebsite = "Dailymotion",
                        adapterName = "Dailymotion Public Extractor",
                        thumbnailUrl = "",
                        expectedDurationSeconds = null,
                        availableFormats = emptyList(),
                        urlCategory = UrlCategory.WEBSITE_PAGE,
                        requiresEntitlement = true,
                        statusClassification = VerificationStatus.ACCESS_REQUIRED,
                        statusMessage = errMsg,
                        diagnosticCode = code,
                        recoveryHint = code.recoveryAction
                    )
                )
            }

            val title = root.optString("title", "Dailymotion Video")
            val durationSec = root.optLong("duration", 0L).takeIf { it > 0L }
            val thumbUrl = root.optJSONObject("posters")?.optString("720") ?: ""
            val qualitiesObj = root.optJSONObject("qualities") ?: JSONObject()
            val formats = mutableListOf<VideoFormatOption>()

            val qKeys = qualitiesObj.keys()
            while (qKeys.hasNext()) {
                val qKey = qKeys.next()
                val entries = qualitiesObj.optJSONArray(qKey) ?: continue
                for (i in 0 until entries.length()) {
                    val item = entries.optJSONObject(i) ?: continue
                    val type = item.optString("type", "")
                    val streamUrl = item.optString("url", "")
                    if (streamUrl.isBlank()) continue
                    val isHls = type.contains("mpegURL", ignoreCase = true) || streamUrl.contains(".m3u8")
                    val height = qKey.toIntOrNull() ?: 720
                    formats.add(
                        VideoFormatOption(
                            formatId = "dm_${qKey}_${if (isHls) "hls" else "mp4"}_$i",
                            quality = VideoQuality.fromHeight(height),
                            width = (height * 16) / 9,
                            height = height,
                            container = if (isHls) "MP4 (HLS Mux)" else "MP4",
                            videoCodec = "H.264 / AVC1",
                            audioCodec = "AAC-LC",
                            estimatedSizeBytes = 0L,
                            protocol = if (isHls) StreamProtocol.HLS_STREAM else StreamProtocol.DIRECT_MP4,
                            videoStreamUrl = streamUrl,
                            supportsRangeResume = !isHls
                        )
                    )
                }
            }

            if (formats.isEmpty()) {
                return AdapterAnalysisOutcome.Error(
                    DiagnosticCode.MEDIA_FORMAT_UNAVAILABLE,
                    "No publicly downloadable streams exposed in Dailymotion metadata."
                )
            }

            val sorted = formats.sortedByDescending { it.height }
            AdapterAnalysisOutcome.Success(
                MediaAnalysisResult(
                    originalUrl = originalUrl,
                    resolvedUrl = sorted.first().videoStreamUrl,
                    title = title,
                    sourceWebsite = "Dailymotion",
                    adapterName = "Dailymotion Public Extractor",
                    thumbnailUrl = thumbUrl,
                    expectedDurationSeconds = durationSec,
                    availableFormats = sorted,
                    urlCategory = UrlCategory.WEBSITE_PAGE,
                    supportsResume = sorted.first().supportsRangeResume,
                    statusClassification = if (durationSec != null) VerificationStatus.VERIFIED_COMPLETE else VerificationStatus.COMPLETED_UNVERIFIED,
                    statusMessage = "Extracted ${sorted.size} format(s) from Dailymotion."
                )
            )
        } catch (e: Exception) {
            AdapterAnalysisOutcome.Error(DiagnosticCode.SOURCE_UNAVAILABLE, "Failed parsing Dailymotion metadata.")
        }
    }

    private fun analyzeRedditPost(cleanUrl: String, authorizedAccountToken: String?): AdapterAnalysisOutcome {
        val basePost = cleanUrl.substringBefore("?").trimEnd('/')
        val jsonUrl = if (basePost.endsWith(".json")) "$basePost?raw_json=1" else "$basePost.json?raw_json=1"
        val authCtx = AuthorizedRequestContext(
            refererUrl = cleanUrl,
            authorizedCredential = authorizedAccountToken,
            credentialTargetHost = "reddit.com"
        )

        val resp = SafeExtractorHttp.fetchText(
            okHttpClient = okHttpClient,
            url = jsonUrl,
            allowCleartextForTests = allowCleartextForTests,
            acceptHeader = "application/json",
            authContext = authCtx
        ).getOrElse { err ->
            val code = if (err is java.net.UnknownHostException) DiagnosticCode.DNS_FAILURE else DiagnosticCode.NETWORK_TIMEOUT
            return AdapterAnalysisOutcome.Error(code, "Unable to fetch Reddit post metadata.")
        }

        if (resp.statusCode == 401 || resp.statusCode == 403) {
            val diag = Http403Classifier.classify(
                statusCode = resp.statusCode,
                requestUrl = jsonUrl,
                requestMethod = resp.requestMethod,
                wwwAuthenticateHeader = resp.wwwAuthenticate,
                serverHeader = resp.serverHeader,
                cfMitigatedHeader = resp.cfMitigated,
                cfRayHeader = resp.cfRay,
                errorBodySnippet = resp.errorBodySnippet,
                hadRefererHeader = resp.hadRefererHeader,
                hadAuthorizationHeader = resp.hadAuthHeader
            )
            DiagnosticLogger.record(diag.diagnosticCode, cleanUrl, diag.message)
            return AdapterAnalysisOutcome.Error(diag.diagnosticCode, diag.message, diag.recoveryHint)
        }
        if (resp.bodyText.isNullOrBlank()) {
            return AdapterAnalysisOutcome.Error(DiagnosticCode.SOURCE_UNAVAILABLE, "Reddit post returned empty metadata.")
        }
        return parseRedditPostJson(cleanUrl, resp.bodyText)
    }

    fun parseRedditPostJson(originalUrl: String, jsonText: String): AdapterAnalysisOutcome {
        return try {
            val listing = JSONArray(jsonText)
            val postData = listing.getJSONObject(0)
                .getJSONObject("data")
                .getJSONArray("children")
                .getJSONObject(0)
                .getJSONObject("data")

            val title = postData.optString("title", "Reddit Video")
            val thumb = postData.optString("thumbnail", "").takeIf { it.startsWith("http") } ?: ""
            val redditVideo = postData.optJSONObject("secure_media")?.optJSONObject("reddit_video")
                ?: postData.optJSONObject("media")?.optJSONObject("reddit_video")
                ?: return AdapterAnalysisOutcome.Error(
                    DiagnosticCode.MEDIA_FORMAT_UNAVAILABLE,
                    "This Reddit post does not contain a hosted Reddit video."
                )

            val fallbackUrl = redditVideo.optString("fallback_url", "")
            val hlsUrl = redditVideo.optString("hls_url", "")
            val dashUrl = redditVideo.optString("dash_url", "")
            val height = redditVideo.optInt("height", 720)
            val width = redditVideo.optInt("width", (height * 16) / 9)
            val durationSec = redditVideo.optLong("duration", 0L).takeIf { it > 0L }

            val formats = mutableListOf<VideoFormatOption>()
            if (fallbackUrl.isNotBlank()) {
                val baseDir = fallbackUrl.substringBeforeLast("/")
                val audioCompanion = "$baseDir/DASH_AUDIO_128.mp4"
                formats.add(
                    VideoFormatOption(
                        formatId = "reddit_mp4_${height}p",
                        quality = VideoQuality.fromHeight(height),
                        width = width,
                        height = height,
                        container = "MP4",
                        videoCodec = "H.264 / AVC1",
                        audioCodec = "AAC-LC",
                        estimatedSizeBytes = 0L,
                        protocol = StreamProtocol.DIRECT_MP4,
                        videoStreamUrl = fallbackUrl,
                        audioStreamUrl = audioCompanion,
                        supportsRangeResume = true
                    )
                )
            }
            if (hlsUrl.isNotBlank()) {
                formats.add(
                    VideoFormatOption(
                        formatId = "reddit_hls_${height}p",
                        quality = VideoQuality.fromHeight(height),
                        width = width,
                        height = height,
                        container = "MP4 (HLS Mux)",
                        videoCodec = "H.264 / AVC1",
                        audioCodec = "AAC-LC",
                        estimatedSizeBytes = 0L,
                        protocol = StreamProtocol.HLS_STREAM,
                        videoStreamUrl = hlsUrl,
                        supportsRangeResume = false
                    )
                )
            }
            if (dashUrl.isNotBlank()) {
                formats.add(
                    VideoFormatOption(
                        formatId = "reddit_dash_${height}p",
                        quality = VideoQuality.fromHeight(height),
                        width = width,
                        height = height,
                        container = "MP4 (DASH Mux)",
                        videoCodec = "H.264 / AVC1",
                        audioCodec = "AAC-LC",
                        estimatedSizeBytes = 0L,
                        protocol = StreamProtocol.DASH_STREAM,
                        videoStreamUrl = dashUrl,
                        supportsRangeResume = false
                    )
                )
            }

            if (formats.isEmpty()) {
                return AdapterAnalysisOutcome.Error(DiagnosticCode.MEDIA_FORMAT_UNAVAILABLE, "No downloadable video URL found in Reddit post.")
            }

            AdapterAnalysisOutcome.Success(
                MediaAnalysisResult(
                    originalUrl = originalUrl,
                    resolvedUrl = formats.first().videoStreamUrl,
                    title = title,
                    sourceWebsite = "Reddit",
                    adapterName = "Reddit Public Post Extractor",
                    thumbnailUrl = thumb,
                    expectedDurationSeconds = durationSec,
                    availableFormats = formats,
                    urlCategory = UrlCategory.WEBSITE_PAGE,
                    supportsResume = formats.first().supportsRangeResume,
                    statusClassification = if (durationSec != null) VerificationStatus.VERIFIED_COMPLETE else VerificationStatus.COMPLETED_UNVERIFIED,
                    statusMessage = "Extracted ${formats.size} stream option(s) from Reddit post."
                )
            )
        } catch (e: Exception) {
            AdapterAnalysisOutcome.Error(DiagnosticCode.SOURCE_UNAVAILABLE, "Failed parsing Reddit post JSON.")
        }
    }

}

/**
 * Generic HTML5 / OpenGraph / JSON-LD Webpage Video Extractor.
 * Differentiates a regular webpage URL from a direct media URL, safely fetches the HTML,
 * detects DRM/login/paywall/preview-only indicators, and extracts publicly accessible
 * MP4, WebM, HLS (.m3u8), and DASH (.mpd) video streams.
 */
class GenericHtml5WebpageExtractor(
    private val okHttpClient: OkHttpClient,
    private val allowCleartextForTests: Boolean = false
) : VideoSourceAdapter {
    override val adapterId: String = "generic_html5_page"
    override val displayName: String = "HTML5 / OpenGraph / JSON-LD Webpage Extractor"

    override fun canHandle(url: String): Boolean {
        val scheme = runCatching { URI(url.trim()).scheme?.lowercase(Locale.ROOT) }.getOrNull()
        return scheme == "https" || (allowCleartextForTests && scheme == "http")
    }

    override fun analyze(
        url: String,
        sharePassword: String?,
        authorizedAccountToken: String?
    ): AdapterAnalysisOutcome {
        val cleanUrl = url.trim()
        val host = runCatching { URI(cleanUrl).host ?: "Webpage" }.getOrDefault("Webpage")
        val pageAuthCtx = AuthorizedRequestContext(
            authorizedCredential = authorizedAccountToken,
            credentialTargetHost = host,
            sharePassword = sharePassword
        )

        var resp = SafeExtractorHttp.fetchText(
            okHttpClient = okHttpClient,
            url = cleanUrl,
            allowCleartextForTests = allowCleartextForTests,
            authContext = pageAuthCtx
        ).getOrElse { err ->
            val code = when (err) {
                is java.net.UnknownHostException -> DiagnosticCode.DNS_FAILURE
                is SecurityException -> DiagnosticCode.UNSUPPORTED_SOURCE
                else -> DiagnosticCode.NETWORK_TIMEOUT
            }
            DiagnosticLogger.record(code, cleanUrl, "Webpage fetch failed: ${err.message}")
            return AdapterAnalysisOutcome.Error(code, "${code.userMessage} (${err.message ?: host})")
        }

        // If 403 without Referer, retry once with same-origin Referer in case host checks Referer header
        if (resp.statusCode == 403 && !resp.hadRefererHeader) {
            val originRef = SafeExtractorHttp.originFromUrl(cleanUrl)?.plus("/")
            if (originRef != null) {
                SafeExtractorHttp.fetchText(
                    okHttpClient = okHttpClient,
                    url = cleanUrl,
                    allowCleartextForTests = allowCleartextForTests,
                    authContext = pageAuthCtx.copy(refererUrl = originRef)
                ).getOrNull()?.let { retried ->
                    if (retried.statusCode in 200..299 || retried.statusCode != 403) {
                        resp = retried
                    }
                }
            }
        }

        if (resp.statusCode == 401 || resp.statusCode == 403) {
            val diag = Http403Classifier.classify(
                statusCode = resp.statusCode,
                requestUrl = resp.finalUrl,
                requestMethod = resp.requestMethod,
                wwwAuthenticateHeader = resp.wwwAuthenticate,
                serverHeader = resp.serverHeader,
                cfMitigatedHeader = resp.cfMitigated,
                cfRayHeader = resp.cfRay,
                errorBodySnippet = resp.errorBodySnippet,
                hadRefererHeader = resp.hadRefererHeader,
                hadAuthorizationHeader = resp.hadAuthHeader
            )
            DiagnosticLogger.record(diag.diagnosticCode, cleanUrl, diag.message)
            return AdapterAnalysisOutcome.Success(
                MediaAnalysisResult(
                    originalUrl = cleanUrl,
                    resolvedUrl = resp.finalUrl,
                    title = "${diag.title} ($host)",
                    sourceWebsite = host,
                    adapterName = displayName,
                    thumbnailUrl = "",
                    expectedDurationSeconds = null,
                    availableFormats = emptyList(),
                    urlCategory = UrlCategory.WEBSITE_PAGE,
                    requiresEntitlement = true,
                    isLinkExpired = diag.isLinkExpired,
                    requiresPassword = diag.requiresPassword,
                    statusClassification = diag.verificationStatus,
                    statusMessage = diag.message,
                    diagnosticCode = diag.diagnosticCode,
                    recoveryHint = diag.recoveryHint
                )
            )
        }

        if (resp.statusCode == 451) {
            DiagnosticLogger.record(DiagnosticCode.GEO_RESTRICTION, cleanUrl, "HTTP 451 region block.")
            return AdapterAnalysisOutcome.Error(DiagnosticCode.GEO_RESTRICTION, DiagnosticCode.GEO_RESTRICTION.userMessage)
        }

        if (resp.statusCode == 404 || resp.statusCode == 410) {
            DiagnosticLogger.record(DiagnosticCode.SOURCE_UNAVAILABLE, cleanUrl, "HTTP ${resp.statusCode} not found.")
            return AdapterAnalysisOutcome.Error(DiagnosticCode.SOURCE_UNAVAILABLE, "Page returned HTTP ${resp.statusCode} (Not Found).")
        }

        val html = resp.bodyText
        if (html.isNullOrBlank()) {
            return AdapterAnalysisOutcome.Error(DiagnosticCode.SOURCE_UNAVAILABLE, "Empty response from $host.")
        }

        return extractFromHtmlDocument(
            originalUrl = cleanUrl,
            finalPageUrl = resp.finalUrl,
            host = host,
            html = html,
            authContext = pageAuthCtx.copy(refererUrl = resp.finalUrl)
        )
    }

    fun extractFromHtmlDocument(
        originalUrl: String,
        finalPageUrl: String,
        host: String,
        html: String,
        authContext: AuthorizedRequestContext? = null
    ): AdapterAnalysisOutcome {
        val title = extractMetaContent(html, "og:title")
            ?: extractMetaContent(html, "twitter:title")
            ?: Regex("<title[^>]*>([\\s\\S]*?)</title>", RegexOption.IGNORE_CASE)
                .find(html)?.groupValues?.getOrNull(1)?.replace(Regex("\\s+"), " ")?.trim()
            ?: "Webpage Video ($host)"

        val thumbnail = extractMetaContent(html, "og:image")
            ?: extractMetaContent(html, "twitter:image")
            ?: Regex("<video[^>]+poster=\"([^\"]+)\"", RegexOption.IGNORE_CASE)
                .find(html)?.groupValues?.getOrNull(1)
            ?: ""
        val resolvedThumb = AdaptiveManifestParser.resolveAndValidateUrl(finalPageUrl, thumbnail, allowCleartextForTests) ?: ""

        // 1. Detect DRM signaling on the page (Widevine / PlayReady / FairPlay / EME license URLs)
        val hasDrmMarkers = Regex(
            "(?:com\\.widevine\\.alpha|com\\.microsoft\\.playready|com\\.apple\\.fps|widevine_license|licenseServerUrl|drm_protected)",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(html)
        if (hasDrmMarkers) {
            val msg = "DRM_PROTECTED: This webpage configures encrypted EME/DRM playback (Widevine/PlayReady/FairPlay). Downloading is strictly blocked."
            DiagnosticLogger.record(DiagnosticCode.DRM_PROTECTION, originalUrl, msg)
            return AdapterAnalysisOutcome.Success(
                MediaAnalysisResult(
                    originalUrl = originalUrl,
                    resolvedUrl = finalPageUrl,
                    title = title,
                    sourceWebsite = host,
                    adapterName = displayName,
                    thumbnailUrl = resolvedThumb,
                    expectedDurationSeconds = null,
                    availableFormats = emptyList(),
                    urlCategory = UrlCategory.WEBSITE_PAGE,
                    isDrmProtected = true,
                    statusClassification = VerificationStatus.DRM_PROTECTED,
                    statusMessage = msg,
                    diagnosticCode = DiagnosticCode.DRM_PROTECTION,
                    recoveryHint = DiagnosticCode.DRM_PROTECTION.recoveryAction
                )
            )
        }

        // 2. Detect explicit Preview-Only / Paywall-Gated teaser pages
        val hasPaywallPreviewMarker = Regex(
            "(?:data-preview-only=\"true\"|preview[_-]only|subscribe\\s+to\\s+watch\\s+full|upgrade\\s+to\\s+watch\\s+full|members[-\\s]+only\\s+full\\s+video)",
            RegexOption.IGNORE_CASE
        ).containsMatchIn(html)

        // 3. Extract JSON-LD VideoObject metadata if present
        val jsonLdInfo = extractJsonLdVideoObject(html, finalPageUrl)

        var expectedDurationSec = jsonLdInfo.durationSeconds
            ?: extractMetaContent(html, "video:duration")?.toLongOrNull()
            ?: Regex("data-duration=\"(\\d+)\"", RegexOption.IGNORE_CASE)
                .find(html)?.groupValues?.getOrNull(1)?.toLongOrNull()

        val fullDurationHint = Regex("data-full-duration=\"(\\d+)\"", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.getOrNull(1)?.toLongOrNull()

        if (hasPaywallPreviewMarker) {
            val msg = "PREVIEW_ONLY: This webpage only exposes a promotional preview clip behind a subscription or login wall. Silent preview substitution is blocked."
            DiagnosticLogger.record(DiagnosticCode.PREVIEW_ONLY, originalUrl, msg)
            return AdapterAnalysisOutcome.Success(
                MediaAnalysisResult(
                    originalUrl = originalUrl,
                    resolvedUrl = finalPageUrl,
                    title = jsonLdInfo.title ?: title,
                    sourceWebsite = host,
                    adapterName = displayName,
                    thumbnailUrl = jsonLdInfo.thumbnailUrl ?: resolvedThumb,
                    expectedDurationSeconds = expectedDurationSec ?: 30L,
                    fullVideoDurationSeconds = fullDurationHint ?: 1200L,
                    availableFormats = emptyList(),
                    urlCategory = UrlCategory.WEBSITE_PAGE,
                    isPreviewClip = true,
                    requiresEntitlement = true,
                    statusClassification = VerificationStatus.PREVIEW_ONLY,
                    statusMessage = msg,
                    diagnosticCode = DiagnosticCode.PREVIEW_ONLY,
                    recoveryHint = "Sign in with an authorized account if the site supports legitimate offline downloads."
                )
            )
        }

        // 4. Discover candidate media URLs from OpenGraph, JSON-LD, <video>/<source>, and embedded manifests
        data class DiscoveredCandidate(val url: String, val heightHint: Int, val labelHint: String?)
        val candidates = mutableListOf<DiscoveredCandidate>()

        fun addCandidate(rawUrl: String?, heightHint: Int = 0, labelHint: String? = null) {
            if (rawUrl.isNullOrBlank()) return
            val validated = AdaptiveManifestParser.resolveAndValidateUrl(finalPageUrl, rawUrl, allowCleartextForTests) ?: return
            if (candidates.none { it.url == validated }) {
                candidates.add(DiscoveredCandidate(validated, heightHint, labelHint))
            }
        }

        addCandidate(jsonLdInfo.contentUrl)
        addCandidate(extractMetaContent(html, "og:video:secure_url"))
        addCandidate(extractMetaContent(html, "og:video:url"))
        addCandidate(extractMetaContent(html, "og:video"))
        addCandidate(extractMetaContent(html, "twitter:player:stream"))

        // Parse <video src="..."> and <source src="..." ...>
        val videoTagRegex = Regex("<(?:video|source)([^>]+)>", RegexOption.IGNORE_CASE)
        for (tagMatch in videoTagRegex.findAll(html)) {
            val attrs = tagMatch.groupValues[1]
            val src = Regex("(?:src|data-src)=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
                .find(attrs)?.groupValues?.getOrNull(1) ?: continue
            val sizeAttr = Regex("(?:size|data-res|height)=[\"'](\\d{3,4})p?[\"']", RegexOption.IGNORE_CASE)
                .find(attrs)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
            val labelAttr = Regex("label=[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
                .find(attrs)?.groupValues?.getOrNull(1)
            addCandidate(src, sizeAttr, labelAttr)
        }

        // Discover direct media or HLS/DASH URLs embedded in HTML/JSON blocks
        val embeddedUrlRegex = Regex(
            "(https?://[^\\s\"'<>\\\\]+\\.(?:m3u8|mpd|mp4|webm|mkv)(?:\\?[^\\s\"'<>\\\\]*)?)",
            RegexOption.IGNORE_CASE
        )
        for (urlMatch in embeddedUrlRegex.findAll(html)) {
            addCandidate(urlMatch.groupValues[1])
        }

        if (candidates.isEmpty()) {
            val isLoginWall = Regex("(?:sign\\s+in\\s+to\\s+view|log\\s+in\\s+to\\s+watch|subscription\\s+required)", RegexOption.IGNORE_CASE)
                .containsMatchIn(html)
            if (isLoginWall) {
                DiagnosticLogger.record(DiagnosticCode.HTTP_AUTH_FAILURE, originalUrl, "Page requires login to view media.")
                return AdapterAnalysisOutcome.Success(
                    MediaAnalysisResult(
                        originalUrl = originalUrl,
                        resolvedUrl = finalPageUrl,
                        title = title,
                        sourceWebsite = host,
                        adapterName = displayName,
                        thumbnailUrl = resolvedThumb,
                        expectedDurationSeconds = null,
                        availableFormats = emptyList(),
                        urlCategory = UrlCategory.WEBSITE_PAGE,
                        requiresEntitlement = true,
                        statusClassification = VerificationStatus.ACCESS_REQUIRED,
                        statusMessage = "ACCESS_REQUIRED: This webpage requires authentication or an active subscription to expose media streams.",
                        diagnosticCode = DiagnosticCode.HTTP_AUTH_FAILURE,
                        recoveryHint = "Only publicly accessible or legitimately authorized media pages can be downloaded."
                    )
                )
            }

            val msg = "No publicly downloadable MP4, WebM, HLS (.m3u8), or DASH (.mpd) video stream was found on $host."
            DiagnosticLogger.record(DiagnosticCode.UNSUPPORTED_SOURCE, originalUrl, msg)
            return AdapterAnalysisOutcome.Error(DiagnosticCode.UNSUPPORTED_SOURCE, msg)
        }

        // 5. Convert discovered candidates into real VideoFormatOption entries (and expand HLS/DASH manifests!)
        val formats = mutableListOf<VideoFormatOption>()
        var drmBlockedFromManifest = false
        var lastAccessDiagnosis: Http403Diagnosis? = null
        val streamAuthCtx = (authContext ?: AuthorizedRequestContext()).copy(refererUrl = finalPageUrl)

        for ((idx, cand) in candidates.take(12).withIndex()) {
            val lowerPath = cand.url.substringBefore("?").lowercase(Locale.ROOT)
            when {
                lowerPath.endsWith(".m3u8") -> {
                    val mResp = SafeExtractorHttp.fetchText(
                        okHttpClient = okHttpClient,
                        url = cand.url,
                        allowCleartextForTests = allowCleartextForTests,
                        acceptHeader = "application/vnd.apple.mpegurl,text/plain,*/*",
                        authContext = streamAuthCtx
                    ).getOrNull()
                    if (mResp != null && (mResp.statusCode == 401 || mResp.statusCode == 403)) {
                        lastAccessDiagnosis = Http403Classifier.classify(
                            statusCode = mResp.statusCode,
                            requestUrl = cand.url,
                            requestMethod = mResp.requestMethod,
                            wwwAuthenticateHeader = mResp.wwwAuthenticate,
                            serverHeader = mResp.serverHeader,
                            cfMitigatedHeader = mResp.cfMitigated,
                            cfRayHeader = mResp.cfRay,
                            errorBodySnippet = mResp.errorBodySnippet,
                            hadRefererHeader = mResp.hadRefererHeader,
                            hadAuthorizationHeader = mResp.hadAuthHeader
                        )
                        continue
                    }
                    if (mResp?.bodyText != null) {
                        val parsed = AdaptiveManifestParser.parseHlsManifest(cand.url, mResp.bodyText, allowCleartextForTests)
                        if (parsed.isDrmEncrypted) {
                            drmBlockedFromManifest = true
                            continue
                        }
                        if (parsed.durationSeconds != null && expectedDurationSec == null) {
                            expectedDurationSec = parsed.durationSeconds
                        } else if (expectedDurationSec == null && parsed.variants.isNotEmpty()) {
                            val probeVariant = parsed.variants.firstOrNull { it.height <= 1080 } ?: parsed.variants.first()
                            val vResp = SafeExtractorHttp.fetchText(
                                okHttpClient = okHttpClient,
                                url = probeVariant.videoStreamUrl,
                                allowCleartextForTests = allowCleartextForTests,
                                acceptHeader = "application/vnd.apple.mpegurl,text/plain,*/*",
                                authContext = streamAuthCtx
                            ).getOrNull()
                            val vParsed = vResp?.bodyText?.let {
                                AdaptiveManifestParser.parseHlsManifest(vResp.finalUrl, it, allowCleartextForTests)
                            }
                            if (vParsed?.isDrmEncrypted == true) {
                                drmBlockedFromManifest = true
                                continue
                            }
                            if (vParsed?.durationSeconds != null) {
                                expectedDurationSec = vParsed.durationSeconds
                            }
                        }
                        formats.addAll(parsed.variants.map { it.copy(refererUrl = finalPageUrl) })
                    } else {
                        formats.add(
                            VideoFormatOption(
                                formatId = "page_hls_$idx",
                                quality = VideoQuality.fromHeight(cand.heightHint.takeIf { it > 0 } ?: 1080),
                                width = 1920,
                                height = cand.heightHint.takeIf { it > 0 } ?: 1080,
                                container = "MP4 (HLS Mux)",
                                videoCodec = "H.264 / AVC1",
                                audioCodec = "AAC-LC",
                                estimatedSizeBytes = 0L,
                                protocol = StreamProtocol.HLS_STREAM,
                                videoStreamUrl = cand.url,
                                supportsRangeResume = false,
                                refererUrl = finalPageUrl
                            )
                        )
                    }
                }
                lowerPath.endsWith(".mpd") -> {
                    val mResp = SafeExtractorHttp.fetchText(
                        okHttpClient = okHttpClient,
                        url = cand.url,
                        allowCleartextForTests = allowCleartextForTests,
                        acceptHeader = "application/dash+xml,text/xml,*/*",
                        authContext = streamAuthCtx
                    ).getOrNull()
                    if (mResp != null && (mResp.statusCode == 401 || mResp.statusCode == 403)) {
                        lastAccessDiagnosis = Http403Classifier.classify(
                            statusCode = mResp.statusCode,
                            requestUrl = cand.url,
                            requestMethod = mResp.requestMethod,
                            wwwAuthenticateHeader = mResp.wwwAuthenticate,
                            serverHeader = mResp.serverHeader,
                            cfMitigatedHeader = mResp.cfMitigated,
                            cfRayHeader = mResp.cfRay,
                            errorBodySnippet = mResp.errorBodySnippet,
                            hadRefererHeader = mResp.hadRefererHeader,
                            hadAuthorizationHeader = mResp.hadAuthHeader
                        )
                        continue
                    }
                    if (mResp?.bodyText != null) {
                        val parsed = AdaptiveManifestParser.parseDashManifest(cand.url, mResp.bodyText, allowCleartextForTests)
                        if (parsed.isDrmEncrypted) {
                            drmBlockedFromManifest = true
                            continue
                        }
                        if (parsed.durationSeconds != null && expectedDurationSec == null) {
                            expectedDurationSec = parsed.durationSeconds
                        }
                        formats.addAll(parsed.variants.map { it.copy(refererUrl = finalPageUrl) })
                    } else {
                        formats.add(
                            VideoFormatOption(
                                formatId = "page_dash_$idx",
                                quality = VideoQuality.fromHeight(cand.heightHint.takeIf { it > 0 } ?: 1080),
                                width = 1920,
                                height = cand.heightHint.takeIf { it > 0 } ?: 1080,
                                container = "MP4 (DASH Mux)",
                                videoCodec = "H.264 / AVC1",
                                audioCodec = "AAC-LC",
                                estimatedSizeBytes = 0L,
                                protocol = StreamProtocol.DASH_STREAM,
                                videoStreamUrl = cand.url,
                                supportsRangeResume = false,
                                refererUrl = finalPageUrl
                            )
                        )
                    }
                }
                else -> {
                    val height = cand.heightHint.takeIf { it > 0 }
                        ?: inferHeightFromUrl(cand.url)
                        ?: extractMetaContent(html, "og:video:height")?.toIntOrNull()
                        ?: 720
                    val width = extractMetaContent(html, "og:video:width")?.toIntOrNull()
                        ?: ((height * 16) / 9)
                    val container = when {
                        lowerPath.endsWith(".webm") -> "WEBM"
                        lowerPath.endsWith(".mkv") -> "MKV"
                        else -> "MP4"
                    }
                    val probe = SafeExtractorHttp.probeContentType(
                        okHttpClient = okHttpClient,
                        url = cand.url,
                        allowCleartextForTests = allowCleartextForTests,
                        authContext = streamAuthCtx
                    )
                    if (probe != null && (probe.statusCode == 401 || probe.statusCode == 403)) {
                        lastAccessDiagnosis = Http403Classifier.classify(
                            statusCode = probe.statusCode,
                            requestUrl = cand.url,
                            requestMethod = probe.requestMethod,
                            wwwAuthenticateHeader = probe.wwwAuthenticate,
                            serverHeader = probe.serverHeader,
                            cfMitigatedHeader = probe.cfMitigated,
                            cfRayHeader = probe.cfRay,
                            errorBodySnippet = probe.errorBodySnippet,
                            hadRefererHeader = probe.hadRefererHeader,
                            hadAuthorizationHeader = probe.hadAuthHeader
                        )
                        continue
                    }
                    formats.add(
                        VideoFormatOption(
                            formatId = "page_${container.lowercase(Locale.ROOT)}_${height}p_$idx",
                            quality = VideoQuality.fromHeight(height),
                            width = width,
                            height = height,
                            container = container,
                            videoCodec = if (container == "WEBM") "VP9" else "H.264 / AVC1",
                            audioCodec = if (container == "WEBM") "Opus" else "AAC-LC",
                            estimatedSizeBytes = probe?.contentLength?.takeIf { it > 0L } ?: 0L,
                            protocol = StreamProtocol.DIRECT_MP4,
                            videoStreamUrl = cand.url,
                            supportsRangeResume = probe?.acceptRanges ?: true,
                            refererUrl = finalPageUrl
                        )
                    )
                }
            }
        }

        if (formats.isEmpty() && drmBlockedFromManifest) {
            val msg = "DRM_PROTECTED: Embedded HLS/DASH stream on $host is encrypted with DRM keys."
            DiagnosticLogger.record(DiagnosticCode.DRM_PROTECTION, originalUrl, msg)
            return AdapterAnalysisOutcome.Success(
                MediaAnalysisResult(
                    originalUrl = originalUrl,
                    resolvedUrl = finalPageUrl,
                    title = jsonLdInfo.title ?: title,
                    sourceWebsite = host,
                    adapterName = displayName,
                    thumbnailUrl = jsonLdInfo.thumbnailUrl ?: resolvedThumb,
                    expectedDurationSeconds = null,
                    availableFormats = emptyList(),
                    urlCategory = UrlCategory.WEBSITE_PAGE,
                    isDrmProtected = true,
                    statusClassification = VerificationStatus.DRM_PROTECTED,
                    statusMessage = msg,
                    diagnosticCode = DiagnosticCode.DRM_PROTECTION,
                    recoveryHint = DiagnosticCode.DRM_PROTECTION.recoveryAction
                )
            )
        }

        if (formats.isEmpty() && lastAccessDiagnosis != null) {
            val diag = lastAccessDiagnosis
            DiagnosticLogger.record(diag.diagnosticCode, originalUrl, diag.message)
            return AdapterAnalysisOutcome.Success(
                MediaAnalysisResult(
                    originalUrl = originalUrl,
                    resolvedUrl = finalPageUrl,
                    title = jsonLdInfo.title ?: title,
                    sourceWebsite = host,
                    adapterName = displayName,
                    thumbnailUrl = jsonLdInfo.thumbnailUrl ?: resolvedThumb,
                    expectedDurationSeconds = null,
                    availableFormats = emptyList(),
                    urlCategory = UrlCategory.WEBSITE_PAGE,
                    requiresEntitlement = true,
                    isLinkExpired = diag.isLinkExpired,
                    requiresPassword = diag.requiresPassword,
                    statusClassification = diag.verificationStatus,
                    statusMessage = diag.message,
                    diagnosticCode = diag.diagnosticCode,
                    recoveryHint = diag.recoveryHint
                )
            )
        }

        val sorted = formats
            .distinctBy { "${it.videoStreamUrl}_${it.height}" }
            .sortedByDescending { it.height * 10_000L + (it.bitrateBps / 1000L) }

        val finalTitle = jsonLdInfo.title ?: title
        val finalThumb = jsonLdInfo.thumbnailUrl ?: resolvedThumb
        val statusClass = if (expectedDurationSec != null) {
            VerificationStatus.VERIFIED_COMPLETE
        } else {
            VerificationStatus.COMPLETED_UNVERIFIED
        }

        return AdapterAnalysisOutcome.Success(
            MediaAnalysisResult(
                originalUrl = originalUrl,
                resolvedUrl = sorted.first().videoStreamUrl,
                title = finalTitle,
                sourceWebsite = host,
                adapterName = displayName,
                thumbnailUrl = finalThumb,
                expectedDurationSeconds = expectedDurationSec,
                availableFormats = sorted,
                urlCategory = UrlCategory.WEBSITE_PAGE,
                supportsResume = sorted.first().supportsRangeResume,
                statusClassification = statusClass,
                statusMessage = if (expectedDurationSec != null) {
                    "Discovered ${sorted.size} accessible stream format(s) on webpage ($host)."
                } else {
                    "Discovered ${sorted.size} stream format(s) on webpage ($host). Source duration unknown — final status will be COMPLETED_UNVERIFIED."
                },
                refererUrl = finalPageUrl
            )
        )
    }

    private data class JsonLdVideoInfo(
        val title: String? = null,
        val contentUrl: String? = null,
        val thumbnailUrl: String? = null,
        val durationSeconds: Long? = null
    )

    private fun extractJsonLdVideoObject(html: String, baseUrl: String): JsonLdVideoInfo {
        val scriptRegex = Regex(
            "<script[^>]+type=[\"']application/ld\\+json[\"'][^>]*>([\\s\\S]*?)</script>",
            RegexOption.IGNORE_CASE
        )
        for (match in scriptRegex.findAll(html)) {
            val rawJson = match.groupValues[1].trim()
            runCatching {
                val obj = JSONObject(rawJson)
                if (obj.optString("@type").contains("VideoObject", ignoreCase = true)) {
                    val thumb = obj.optString("thumbnailUrl").takeIf { it.isNotBlank() }
                        ?.let { AdaptiveManifestParser.resolveAndValidateUrl(baseUrl, it, allowCleartextForTests) }
                    return JsonLdVideoInfo(
                        title = obj.optString("name").takeIf { it.isNotBlank() },
                        contentUrl = obj.optString("contentUrl").takeIf { it.isNotBlank() },
                        thumbnailUrl = thumb,
                        durationSeconds = AdaptiveManifestParser.parseIso8601DurationSeconds(obj.optString("duration"))
                    )
                }
            }
        }
        return JsonLdVideoInfo()
    }

    private fun extractMetaContent(html: String, propertyOrName: String): String? {
        val escaped = Regex.escape(propertyOrName)
        val p1 = Regex(
            "<meta[^>]+(?:property|name)=[\"']$escaped[\"'][^>]+content=[\"']([^\"']+)[\"']",
            RegexOption.IGNORE_CASE
        ).find(html)?.groupValues?.getOrNull(1)
        if (!p1.isNullOrBlank()) return p1.trim()
        return Regex(
            "<meta[^>]+content=[\"']([^\"']+)[\"'][^>]+(?:property|name)=[\"']$escaped[\"']",
            RegexOption.IGNORE_CASE
        ).find(html)?.groupValues?.getOrNull(1)?.trim()
    }

    private fun inferHeightFromUrl(url: String): Int? {
        val lower = url.lowercase(Locale.ROOT)
        return when {
            lower.contains("4320") || lower.contains("8k") -> 4320
            lower.contains("2160") || lower.contains("4k") -> 2160
            lower.contains("1440") || lower.contains("2k") -> 1440
            lower.contains("1080") -> 1080
            lower.contains("720") -> 720
            lower.contains("480") -> 480
            else -> null
        }
    }
}
