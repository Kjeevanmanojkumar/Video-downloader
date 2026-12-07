package com.example.domain.download

import com.example.diagnostics.DiagnosticCode

enum class UrlCategory(val badgeLabel: String) {
    WEBSITE_PAGE("WEBSITE PAGE"),
    DIRECT_MEDIA("DIRECT MEDIA"),
    ADAPTIVE_MANIFEST("HLS / DASH"),
    CLOUD_SHARE("CLOUD SHARE")
}

enum class VideoQuality(
    val label: String,
    val shortBadge: String,
    val maxHeight: Int,
    val isPremiumOnly: Boolean
) {
    P480("480p Standard", "480p", 480, false),
    P720("720p HD", "720p", 720, false),
    P1080("1080p Full HD", "1080p", 1080, false),
    P1440("1440p 2K QHD", "2K", 1440, true),
    P2160_4K("2160p 4K Ultra HD", "4K", 2160, true),
    P4320_8K("4320p 8K Master", "8K", 4320, true),
    BEST_AVAILABLE("Best Available", "BEST", 4320, true),
    ORIGINAL_SOURCE("Original Source Format", "ORIG", 4320, true);

    companion object {
        fun fromNameOrDefault(name: String?): VideoQuality {
            return entries.firstOrNull { it.name == name } ?: P1080
        }

        fun fromHeight(height: Int): VideoQuality {
            return when {
                height >= 4000 -> P4320_8K
                height >= 2000 -> P2160_4K
                height >= 1400 -> P1440
                height >= 1000 -> P1080
                height >= 700 -> P720
                else -> P480
            }
        }
    }
}

enum class VerificationStatus(
    val displayTitle: String,
    val description: String,
    val isTrustedComplete: Boolean
) {
    VERIFIED_COMPLETE(
        displayTitle = "VERIFIED_COMPLETE",
        description = "Duration, audio/video streams, container headers, and SHA-256 checksum verified against source.",
        isTrustedComplete = true
    ),
    COMPLETED_UNVERIFIED(
        displayTitle = "COMPLETED_UNVERIFIED",
        description = "Download finished and container is playable, but source did not expose trusted duration metadata.",
        isTrustedComplete = false
    ),
    PREVIEW_ONLY(
        displayTitle = "PREVIEW_ONLY",
        description = "Source only provided a shortened promotional preview clip instead of the full video.",
        isTrustedComplete = false
    ),
    ACCESS_REQUIRED(
        displayTitle = "ACCESS_REQUIRED",
        description = "Full-length stream requires authorized user session, payment, or share password.",
        isTrustedComplete = false
    ),
    DRM_PROTECTED(
        displayTitle = "DRM_PROTECTED",
        description = "Encrypted DRM media detected; downloading is blocked by compliance policy.",
        isTrustedComplete = false
    ),
    FAILED(
        displayTitle = "FAILED",
        description = "Transfer or integrity verification failed.",
        isTrustedComplete = false
    )
}

enum class DownloadStatus {
    QUEUED,
    ANALYZING,
    DOWNLOADING,
    MERGING,
    VERIFYING,
    PAUSED,
    COMPLETED,
    FAILED,
    CANCELLED
}

enum class QueuePriority(val level: Int, val displayLabel: String) {
    HIGH(3, "High"),
    NORMAL(2, "Normal"),
    LOW(1, "Low");

    companion object {
        fun fromLevel(level: Int): QueuePriority = entries.firstOrNull { it.level == level } ?: NORMAL
    }
}

enum class StreamProtocol(val badge: String) {
    DIRECT_MP4("MP4 Direct"),
    HLS_STREAM("HLS .m3u8"),
    DASH_STREAM("DASH .mpd"),
    SEPARATE_AV("Split A/V Mux"),
    CLOUD_SHARE("Cloud Share")
}

data class VideoFormatOption(
    val formatId: String,
    val quality: VideoQuality,
    val width: Int,
    val height: Int,
    val container: String,
    val videoCodec: String,
    val audioCodec: String,
    val estimatedSizeBytes: Long,
    val protocol: StreamProtocol,
    val videoStreamUrl: String,
    val audioStreamUrl: String? = null,
    val supportsRangeResume: Boolean = true,
    val bitrateBps: Long = 0L,
    val segmentUrls: List<String> = emptyList(),
    val initSegmentUrl: String? = null,
    val refererUrl: String? = null
)

data class CloudSharedFile(
    val fileId: String,
    val fileName: String,
    val fileSizeBytes: Long,
    val durationSeconds: Long,
    val maxSourceHeight: Int,
    val directDownloadUrl: String,
    val thumbnailUrl: String
)

data class MediaAnalysisResult(
    val originalUrl: String,
    val resolvedUrl: String,
    val title: String,
    val sourceWebsite: String,
    val adapterName: String,
    val thumbnailUrl: String,
    val expectedDurationSeconds: Long?, // null if unknown (must NOT become VERIFIED_COMPLETE)
    val availableFormats: List<VideoFormatOption>,
    val urlCategory: UrlCategory = UrlCategory.DIRECT_MEDIA,
    val isPreviewClip: Boolean = false,
    val fullVideoDurationSeconds: Long? = null,
    val requiresEntitlement: Boolean = false,
    val isDrmProtected: Boolean = false,
    val isLinkExpired: Boolean = false,
    val requiresPassword: Boolean = false,
    val cloudFiles: List<CloudSharedFile> = emptyList(),
    val supportsResume: Boolean = true,
    val statusClassification: VerificationStatus = VerificationStatus.VERIFIED_COMPLETE,
    val statusMessage: String = "Full-length accessible video ready for download.",
    val diagnosticCode: DiagnosticCode? = null,
    val recoveryHint: String? = null,
    val refererUrl: String? = null
) {
    val isDownloadable: Boolean
        get() = !isDrmProtected &&
            !isPreviewClip &&
            !requiresEntitlement &&
            !isLinkExpired &&
            !requiresPassword &&
            availableFormats.isNotEmpty() &&
            statusClassification != VerificationStatus.FAILED &&
            statusClassification != VerificationStatus.ACCESS_REQUIRED &&
            statusClassification != VerificationStatus.DRM_PROTECTED &&
            statusClassification != VerificationStatus.PREVIEW_ONLY
}
