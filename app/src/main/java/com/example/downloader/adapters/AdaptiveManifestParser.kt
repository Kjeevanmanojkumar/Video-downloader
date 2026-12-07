package com.example.downloader.adapters

import com.example.domain.download.StreamProtocol
import com.example.domain.download.VideoFormatOption
import com.example.domain.download.VideoQuality
import com.example.security.NetworkSecurityValidator
import com.example.security.UrlValidationResult
import java.net.URI
import java.util.Locale
import kotlin.math.roundToLong

data class ParsedAdaptiveManifest(
    val protocol: StreamProtocol,
    val isDrmEncrypted: Boolean,
    val drmSystemHint: String? = null,
    val durationSeconds: Long?,
    val variants: List<VideoFormatOption>,
    val mediaSegmentUrls: List<String> = emptyList(),
    val initSegmentUrl: String? = null
)

/**
 * Pure-Kotlin, Android-compatible parser for HLS (.m3u8) master & media playlists
 * and DASH (.mpd) XML manifests.
 *
 * - Extracts real multi-resolution variants (#EXT-X-STREAM-INF and <Representation>).
 * - Detects DRM signaling (SAMPLE-AES, Widevine UUID, PlayReady, FairPlay, cenc:pssh, <ContentProtection>).
 * - Extracts real media segment lists for sequential segment downloading & MP4 muxing.
 * - Resolves relative URLs against the manifest base URI and validates every URL through NetworkSecurityValidator.
 */
object AdaptiveManifestParser {

    private val drmKeywords = listOf(
        "SAMPLE-AES",
        "urn:uuid:edef8ba9-79d6-4ace-a3c8-27dcd51d21ed", // Widevine
        "urn:uuid:9a04f079-9840-4286-ab92-e65be0885f95", // PlayReady
        "com.apple.streamingkeydelivery",                // FairPlay
        "cenc:pssh",
        "mspr:pro",
        "urn:mpeg:dash:mp4protection:2011"
    )

    fun parseHlsManifest(
        manifestUrl: String,
        manifestText: String,
        allowCleartextForTests: Boolean = false
    ): ParsedAdaptiveManifest {
        val detectedDrm = detectDrmInText(manifestText)
        if (detectedDrm != null) {
            return ParsedAdaptiveManifest(
                protocol = StreamProtocol.HLS_STREAM,
                isDrmEncrypted = true,
                drmSystemHint = detectedDrm,
                durationSeconds = null,
                variants = emptyList()
            )
        }

        val lines = manifestText.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val isMasterPlaylist = lines.any { it.startsWith("#EXT-X-STREAM-INF:") }

        if (isMasterPlaylist) {
            val variants = mutableListOf<VideoFormatOption>()
            val audioUriByGroup = parseHlsAudioGroups(manifestUrl, lines, allowCleartextForTests)
            var idx = 0
            while (idx < lines.size) {
                val line = lines[idx]
                if (line.startsWith("#EXT-X-STREAM-INF:")) {
                    val attrs = line.removePrefix("#EXT-X-STREAM-INF:")
                    val bandwidth = Regex("BANDWIDTH=(\\d+)").find(attrs)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L
                    val resMatch = Regex("RESOLUTION=(\\d+)x(\\d+)").find(attrs)
                    val width = resMatch?.groupValues?.getOrNull(1)?.toIntOrNull() ?: estimateWidthFromBandwidth(bandwidth)
                    val height = resMatch?.groupValues?.getOrNull(2)?.toIntOrNull() ?: estimateHeightFromBandwidth(bandwidth)
                    val codecs = Regex("CODECS=\"([^\"]+)\"").find(attrs)?.groupValues?.getOrNull(1) ?: "avc1, mp4a"
                    val audioGroup = Regex("AUDIO=\"([^\"]+)\"").find(attrs)?.groupValues?.getOrNull(1)

                    // Find next non-comment URI line
                    var nextIdx = idx + 1
                    while (nextIdx < lines.size && lines[nextIdx].startsWith("#")) {
                        nextIdx++
                    }
                    if (nextIdx < lines.size) {
                        val resolvedVariantUrl = resolveAndValidateUrl(manifestUrl, lines[nextIdx], allowCleartextForTests)
                        if (resolvedVariantUrl != null) {
                            val quality = VideoQuality.fromHeight(height)
                            val videoCodec = parseFriendlyVideoCodec(codecs)
                            val audioCodec = parseFriendlyAudioCodec(codecs)
                            val audioStream = audioGroup?.let { audioUriByGroup[it] }
                            variants.add(
                                VideoFormatOption(
                                    formatId = "hls_${height}p_${bandwidth / 1000}k",
                                    quality = quality,
                                    width = width,
                                    height = height,
                                    container = "MP4 (HLS Mux)",
                                    videoCodec = videoCodec,
                                    audioCodec = audioCodec,
                                    estimatedSizeBytes = if (bandwidth > 0L) (bandwidth / 8L) * 60L else 0L,
                                    protocol = StreamProtocol.HLS_STREAM,
                                    videoStreamUrl = resolvedVariantUrl,
                                    audioStreamUrl = audioStream,
                                    supportsRangeResume = false,
                                    bitrateBps = bandwidth
                                )
                            )
                        }
                    }
                    idx = nextIdx + 1
                } else {
                    idx++
                }
            }

            val deduped = variants
                .sortedByDescending { it.height * 10_000L + (it.bitrateBps / 1000L) }
                .distinctBy { "${it.height}_${it.formatId}" }

            return ParsedAdaptiveManifest(
                protocol = StreamProtocol.HLS_STREAM,
                isDrmEncrypted = false,
                durationSeconds = null, // Master playlists don't carry #EXTINF; media playlist provides duration
                variants = deduped
            )
        }

        // Media playlist: extract #EXTINF duration sum and segment URLs
        val durationSec = parseHlsMediaDurationSeconds(manifestText)
        val initMapUri = lines
            .firstOrNull { it.startsWith("#EXT-X-MAP:") }
            ?.let { Regex("URI=\"([^\"]+)\"").find(it)?.groupValues?.getOrNull(1) }
            ?.let { resolveAndValidateUrl(manifestUrl, it, allowCleartextForTests) }

        val segments = lines
            .filter { !it.startsWith("#") }
            .mapNotNull { resolveAndValidateUrl(manifestUrl, it, allowCleartextForTests) }

        val defaultOption = VideoFormatOption(
            formatId = "hls_media_default",
            quality = VideoQuality.P1080,
            width = 1920,
            height = 1080,
            container = "MP4 (HLS Mux)",
            videoCodec = "H.264 / AVC1",
            audioCodec = "AAC-LC",
            estimatedSizeBytes = segments.size.toLong() * 350_000L,
            protocol = StreamProtocol.HLS_STREAM,
            videoStreamUrl = manifestUrl,
            supportsRangeResume = false,
            segmentUrls = segments,
            initSegmentUrl = initMapUri
        )

        return ParsedAdaptiveManifest(
            protocol = StreamProtocol.HLS_STREAM,
            isDrmEncrypted = false,
            durationSeconds = durationSec,
            variants = if (segments.isNotEmpty()) listOf(defaultOption) else emptyList(),
            mediaSegmentUrls = segments,
            initSegmentUrl = initMapUri
        )
    }

    fun parseDashManifest(
        manifestUrl: String,
        mpdXml: String,
        allowCleartextForTests: Boolean = false
    ): ParsedAdaptiveManifest {
        val detectedDrm = detectDrmInText(mpdXml)
        if (detectedDrm != null) {
            return ParsedAdaptiveManifest(
                protocol = StreamProtocol.DASH_STREAM,
                isDrmEncrypted = true,
                drmSystemHint = detectedDrm,
                durationSeconds = null,
                variants = emptyList()
            )
        }

        val durationSec = Regex("mediaPresentationDuration=\"([^\"]+)\"")
            .find(mpdXml)
            ?.groupValues
            ?.getOrNull(1)
            ?.let { parseIso8601DurationSeconds(it) }

        val globalBaseUrl = Regex("<BaseURL>([^<]+)</BaseURL>")
            .find(mpdXml)
            ?.groupValues
            ?.getOrNull(1)
            ?.trim()
            ?.let { resolveAndValidateUrl(manifestUrl, it, allowCleartextForTests) }
            ?: manifestUrl

        // Split by AdaptationSet blocks to separate video and audio tracks cleanly
        val adaptationRegex = Regex("<AdaptationSet([^>]*)>([\\s\\S]*?)</AdaptationSet>", RegexOption.IGNORE_CASE)
        val repRegex = Regex("<Representation([^>]*)(?:/>|>([\\s\\S]*?)</Representation>)", RegexOption.IGNORE_CASE)

        var bestAudioUrl: String? = null
        val variants = mutableListOf<VideoFormatOption>()

        val adaptationMatches = adaptationRegex.findAll(mpdXml).toList()

        // First pass: find companion audio BaseURL if present
        for (adMatch in adaptationMatches) {
            val adAttrs = adMatch.groupValues[1]
            val adBody = adMatch.groupValues[2]
            val isAudio = adAttrs.contains("audio", ignoreCase = true) || adBody.contains("audio/", ignoreCase = true)
            if (isAudio) {
                val audioBase = Regex("<BaseURL>([^<]+)</BaseURL>").find(adBody)?.groupValues?.getOrNull(1)?.trim()
                if (audioBase != null) {
                    val resolved = resolveAndValidateUrl(globalBaseUrl, audioBase, allowCleartextForTests)
                    if (resolved != null) {
                        bestAudioUrl = resolved
                        break
                    }
                }
            }
        }

        // Second pass: collect video Representations
        for (adMatch in adaptationMatches) {
            val adAttrs = adMatch.groupValues[1]
            val adBody = adMatch.groupValues[2]
            val isAudioOnly = adAttrs.contains("contentType=\"audio\"", ignoreCase = true) ||
                adAttrs.contains("mimeType=\"audio/", ignoreCase = true)
            if (isAudioOnly) continue

            val adBaseUrl = Regex("<BaseURL>([^<]+)</BaseURL>")
                .find(adBody)
                ?.groupValues
                ?.getOrNull(1)
                ?.trim()
                ?.let { resolveAndValidateUrl(globalBaseUrl, it, allowCleartextForTests) }
                ?: globalBaseUrl

            for (repMatch in repRegex.findAll(adBody)) {
                val repAttrs = repMatch.groupValues[1]
                val repBody = repMatch.groupValues.getOrNull(2) ?: ""
                if (repAttrs.contains("mimeType=\"audio/", ignoreCase = true)) continue

                val repId = Regex("id=\"([^\"]+)\"").find(repAttrs)?.groupValues?.getOrNull(1) ?: "rep"
                val width = Regex("width=\"(\\d+)\"").find(repAttrs)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 1280
                val height = Regex("height=\"(\\d+)\"").find(repAttrs)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 720
                val bandwidth = Regex("bandwidth=\"(\\d+)\"").find(repAttrs)?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 1_500_000L
                val codecs = Regex("codecs=\"([^\"]+)\"").find(repAttrs)?.groupValues?.getOrNull(1) ?: "avc1"

                val repBase = Regex("<BaseURL>([^<]+)</BaseURL>")
                    .find(repBody)
                    ?.groupValues
                    ?.getOrNull(1)
                    ?.trim()
                    ?.let { resolveAndValidateUrl(adBaseUrl, it, allowCleartextForTests) }

                val segUrls = Regex("<SegmentURL[^>]+media=\"([^\"]+)\"")
                    .findAll(repBody)
                    .mapNotNull { resolveAndValidateUrl(repBase ?: adBaseUrl, it.groupValues[1].trim(), allowCleartextForTests) }
                    .toList()

                val initSeg = Regex("<Initialization[^>]+sourceURL=\"([^\"]+)\"")
                    .find(repBody)
                    ?.groupValues
                    ?.getOrNull(1)
                    ?.let { resolveAndValidateUrl(repBase ?: adBaseUrl, it.trim(), allowCleartextForTests) }

                val streamTarget = repBase ?: manifestUrl
                val estimatedBytes = if (durationSec != null && durationSec > 0L && bandwidth > 0L) {
                    (bandwidth / 8L) * durationSec
                } else {
                    (bandwidth / 8L) * 30L
                }

                variants.add(
                    VideoFormatOption(
                        formatId = "dash_${repId}_${height}p",
                        quality = VideoQuality.fromHeight(height),
                        width = width,
                        height = height,
                        container = "MP4 (DASH Mux)",
                        videoCodec = parseFriendlyVideoCodec(codecs),
                        audioCodec = if (bestAudioUrl != null) "AAC-LC (Muxed)" else "AAC-LC",
                        estimatedSizeBytes = estimatedBytes.coerceAtLeast(64_000L),
                        protocol = if (repBase != null && segUrls.isEmpty() && bestAudioUrl != null) {
                            StreamProtocol.SEPARATE_AV
                        } else {
                            StreamProtocol.DASH_STREAM
                        },
                        videoStreamUrl = streamTarget,
                        audioStreamUrl = bestAudioUrl,
                        supportsRangeResume = repBase != null && segUrls.isEmpty(),
                        bitrateBps = bandwidth,
                        segmentUrls = segUrls,
                        initSegmentUrl = initSeg
                    )
                )
            }
        }

        val deduped = variants
            .sortedByDescending { it.height * 10_000L + (it.bitrateBps / 1000L) }
            .distinctBy { "${it.height}_${it.formatId}" }

        return ParsedAdaptiveManifest(
            protocol = StreamProtocol.DASH_STREAM,
            isDrmEncrypted = false,
            durationSeconds = durationSec,
            variants = deduped
        )
    }

    fun parseHlsMediaDurationSeconds(manifest: String): Long? {
        val extinfRegex = Regex("#EXTINF:([0-9.]+)")
        val matches = extinfRegex.findAll(manifest)
            .mapNotNull { it.groupValues[1].toDoubleOrNull() }
            .toList()
        if (matches.isEmpty()) return null
        return matches.sum().roundToLong().coerceAtLeast(1L)
    }

    fun parseIso8601DurationSeconds(raw: String?): Long? {
        if (raw.isNullOrBlank()) return null
        val match = Regex("P(?:(\\d+)D)?T?(?:(\\d+)H)?(?:(\\d+)M)?(?:([0-9.]+)S)?", RegexOption.IGNORE_CASE)
            .find(raw.trim()) ?: return null
        val days = match.groupValues[1].toLongOrNull() ?: 0L
        val hours = match.groupValues[2].toLongOrNull() ?: 0L
        val mins = match.groupValues[3].toLongOrNull() ?: 0L
        val secs = match.groupValues[4].toDoubleOrNull()?.roundToLong() ?: 0L
        val total = days * 86400L + hours * 3600L + mins * 60L + secs
        return total.takeIf { it > 0L }
    }

    fun resolveAndValidateUrl(
        baseUrl: String,
        candidate: String,
        allowCleartextForTests: Boolean = false
    ): String? {
        val cleaned = candidate.trim().replace("&amp;", "&")
        if (cleaned.isEmpty()) return null
        val resolved = try {
            URI(baseUrl).resolve(cleaned).toString()
        } catch (_: Exception) {
            return null
        }
        return when (val sec = NetworkSecurityValidator.validateUrl(resolved, allowCleartextForTests)) {
            is UrlValidationResult.Valid -> sec.normalizedUrl
            is UrlValidationResult.Blocked -> null
        }
    }

    private fun parseHlsAudioGroups(
        manifestUrl: String,
        lines: List<String>,
        allowCleartextForTests: Boolean
    ): Map<String, String> {
        val map = mutableMapOf<String, String>()
        for (line in lines) {
            if (line.startsWith("#EXT-X-MEDIA:") && line.contains("TYPE=AUDIO")) {
                val groupId = Regex("GROUP-ID=\"([^\"]+)\"").find(line)?.groupValues?.getOrNull(1)
                val uri = Regex("URI=\"([^\"]+)\"").find(line)?.groupValues?.getOrNull(1)
                if (groupId != null && uri != null) {
                    resolveAndValidateUrl(manifestUrl, uri, allowCleartextForTests)?.let {
                        map[groupId] = it
                    }
                }
            }
        }
        return map
    }

    private fun detectDrmInText(text: String): String? {
        for (kw in drmKeywords) {
            if (text.contains(kw, ignoreCase = true)) {
                return kw
            }
        }
        if (text.contains("<ContentProtection", ignoreCase = true) &&
            !text.contains("clearkey", ignoreCase = true)
        ) {
            return "DASH ContentProtection"
        }
        return null
    }

    private fun estimateWidthFromBandwidth(bps: Long): Int = when {
        bps >= 12_000_000L -> 3840
        bps >= 6_000_000L -> 2560
        bps >= 3_000_000L -> 1920
        bps >= 1_200_000L -> 1280
        else -> 854
    }

    private fun estimateHeightFromBandwidth(bps: Long): Int = when {
        bps >= 12_000_000L -> 2160
        bps >= 6_000_000L -> 1440
        bps >= 3_000_000L -> 1080
        bps >= 1_200_000L -> 720
        else -> 480
    }

    private fun parseFriendlyVideoCodec(codecs: String): String {
        val lower = codecs.lowercase(Locale.ROOT)
        return when {
            lower.contains("av01") -> "AV1"
            lower.contains("hvc1") || lower.contains("hev1") || lower.contains("hevc") -> "H.265 / HEVC"
            lower.contains("vp09") || lower.contains("vp9") -> "VP9"
            else -> "H.264 / AVC1"
        }
    }

    private fun parseFriendlyAudioCodec(codecs: String): String {
        val lower = codecs.lowercase(Locale.ROOT)
        return when {
            lower.contains("opus") -> "Opus"
            lower.contains("ec-3") || lower.contains("ac-3") -> "Dolby Digital"
            else -> "AAC-LC"
        }
    }
}
