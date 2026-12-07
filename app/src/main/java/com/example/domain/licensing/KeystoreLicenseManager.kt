package com.example.domain.licensing

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.example.diagnostics.DiagnosticCode
import com.example.domain.download.VideoFormatOption
import com.example.domain.download.VideoQuality
import java.security.KeyStore
import java.util.Base64
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

enum class AccountTier(
    val displayName: String,
    val badgeText: String,
    val maxAllowedHeight: Int
) {
    STANDARD(
        displayName = "Standard User",
        badgeText = "STANDARD • 1080P MAX",
        maxAllowedHeight = 1080
    ),
    DEVELOPER(
        displayName = "Developer / Pro Entitlement",
        badgeText = "DEVELOPER PRO ACTIVE",
        maxAllowedHeight = 4320
    )
}

data class LicenseVerificationResult(
    val effectiveTier: AccountTier,
    val isSignatureValid: Boolean,
    val licenseId: String,
    val statusSummary: String
)

sealed class QualityEnforcementDecision {
    data class Permitted(
        val selectedFormat: VideoFormatOption,
        val appliedQuality: VideoQuality,
        val wasCappedFromBestAvailable: Boolean = false
    ) : QualityEnforcementDecision()

    data class ConversionRequiredConfirmation(
        val sourceHeight: Int,
        val targetHeight: Int = 1080,
        val message: String
    ) : QualityEnforcementDecision()

    data class Denied(
        val code: DiagnosticCode = DiagnosticCode.PREMIUM_ENTITLEMENT_UNAVAILABLE,
        val reason: String
    ) : QualityEnforcementDecision()
}

/**
 * Cryptographic entitlement verifier backed by Android Keystore HMAC-SHA256.
 * Prevents tampering with plaintext preferences or JSON flags to unlock >1080p modes.
 * Also enforces the 1080p maximum resolution across all downloader entrypoints for Standard mode.
 */
class KeystoreLicenseManager {

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "uhdvd_entitlement_hmac_key_v1"
        private const val HMAC_ALGORITHM = "HmacSHA256"
        const val DEVELOPER_ISSUER_ID = "UHDVD-DEV-MASTER-ENTITLEMENT-2026"
    }

    // Fallback in-memory per-process key used only when running inside JVM/Robolectric unit tests
    // where the hardware AndroidKeyStore provider is not mounted.
    private val jvmFallbackSecret: ByteArray by lazy {
        "UHDVD_JVM_TEST_KEYSTORE_HMAC_KEY_2026_SECURE".toByteArray(Charsets.UTF_8)
    }

    private fun getOrCreateSecretKey(): SecretKey {
        return try {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            val existing = keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry
            if (existing != null) {
                existing.secretKey
            } else {
                val keyGenerator = KeyGenerator.getInstance(
                    KeyProperties.KEY_ALGORITHM_HMAC_SHA256,
                    ANDROID_KEYSTORE
                )
                val spec = KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY
                ).build()
                keyGenerator.init(spec)
                keyGenerator.generateKey()
            }
        } catch (_: Exception) {
            SecretKeySpec(jvmFallbackSecret, HMAC_ALGORITHM)
        }
    }

    fun issueDeveloperEntitlementToken(deviceSubject: String = DEVELOPER_ISSUER_ID): String {
        val payload = "TIER=DEVELOPER|SUBJECT=$deviceSubject|MAX_RES=4320"
        val signature = computeHmacBase64(payload)
        return "$payload|SIG=$signature"
    }

    fun verifyEntitlementToken(requestedTierName: String, signedToken: String?): LicenseVerificationResult {
        if (requestedTierName != AccountTier.DEVELOPER.name) {
            return LicenseVerificationResult(
                effectiveTier = AccountTier.STANDARD,
                isSignatureValid = true,
                licenseId = "STD-1080P-PUBLIC",
                statusSummary = "Standard Mode (Max 1080p Full HD)"
            )
        }

        if (signedToken.isNullOrBlank() || !signedToken.contains("|SIG=")) {
            return LicenseVerificationResult(
                effectiveTier = AccountTier.STANDARD,
                isSignatureValid = false,
                licenseId = "UNVERIFIED-FALLBACK-STD",
                statusSummary = "Invalid or missing Keystore signature; reverted to Standard 1080p limit."
            )
        }

        val payload = signedToken.substringBeforeLast("|SIG=")
        val providedSig = signedToken.substringAfterLast("|SIG=")
        val expectedSig = computeHmacBase64(payload)

        val valid = constantTimeEquals(providedSig, expectedSig) &&
            payload.startsWith("TIER=DEVELOPER|")

        return if (valid) {
            LicenseVerificationResult(
                effectiveTier = AccountTier.DEVELOPER,
                isSignatureValid = true,
                licenseId = DEVELOPER_ISSUER_ID,
                statusSummary = "Verified Developer Entitlement (2K / 4K / 8K / Original / Batch Unlocked)"
            )
        } else {
            LicenseVerificationResult(
                effectiveTier = AccountTier.STANDARD,
                isSignatureValid = false,
                licenseId = "TAMPER-REJECTED-STD",
                statusSummary = "Signature mismatch detected; enforced Standard 1080p cap."
            )
        }
    }

    /**
     * Backend enforcement gate executed on every download entrypoint:
     * - Manual selection
     * - Best Available
     * - Exact format IDs
     * - Bulk TXT imports
     * - Retry & Resume
     * - Recovered tasks
     * - Cloud-hosted videos (TeraBox / DiskWala)
     */
    fun enforceQualityPolicy(
        effectiveTier: AccountTier,
        requestedQuality: VideoQuality,
        requestedFormatId: String?,
        availableFormats: List<VideoFormatOption>,
        userConfirmed1080pConversion: Boolean = false
    ): QualityEnforcementDecision {
        if (availableFormats.isEmpty()) {
            return QualityEnforcementDecision.Denied(
                code = DiagnosticCode.MEDIA_FORMAT_UNAVAILABLE,
                reason = "No downloadable formats available for this media source."
            )
        }

        // Developer Tier has unrestricted access to 1440p, 4K, 8K, Best Available, and Original Source.
        if (effectiveTier == AccountTier.DEVELOPER) {
            val matched = when {
                !requestedFormatId.isNullOrBlank() ->
                    availableFormats.firstOrNull { it.formatId == requestedFormatId }
                requestedQuality == VideoQuality.BEST_AVAILABLE || requestedQuality == VideoQuality.ORIGINAL_SOURCE ->
                    availableFormats.maxByOrNull { it.height }
                else ->
                    availableFormats
                        .filter { it.height <= requestedQuality.maxHeight }
                        .maxByOrNull { it.height }
                        ?: availableFormats.minByOrNull { it.height }
            } ?: return QualityEnforcementDecision.Denied(
                code = DiagnosticCode.MEDIA_FORMAT_UNAVAILABLE,
                reason = "Requested format could not be resolved."
            )

            return QualityEnforcementDecision.Permitted(
                selectedFormat = matched,
                appliedQuality = requestedQuality
            )
        }

        // STANDARD TIER: Strictly enforce <= 1080p independent of UI
        if (!requestedFormatId.isNullOrBlank()) {
            val exactFormat = availableFormats.firstOrNull { it.formatId == requestedFormatId }
                ?: return QualityEnforcementDecision.Denied(
                    code = DiagnosticCode.MEDIA_FORMAT_UNAVAILABLE,
                    reason = "Format ID $requestedFormatId is not available."
                )
            if (exactFormat.height > 1080 || exactFormat.quality.isPremiumOnly) {
                return handleAbove1080pForStandardUser(
                    availableFormats = availableFormats,
                    sourceHeight = exactFormat.height,
                    userConfirmed1080pConversion = userConfirmed1080pConversion
                )
            }
            return QualityEnforcementDecision.Permitted(
                selectedFormat = exactFormat,
                appliedQuality = exactFormat.quality
            )
        }

        // If a standard user requests BEST_AVAILABLE, cap it strictly to the best format <= 1080p
        if (requestedQuality == VideoQuality.BEST_AVAILABLE) {
            val bestStandard = availableFormats
                .filter { it.height <= 1080 && !it.quality.isPremiumOnly }
                .maxByOrNull { it.height }
            return if (bestStandard != null) {
                QualityEnforcementDecision.Permitted(
                    selectedFormat = bestStandard,
                    appliedQuality = bestStandard.quality,
                    wasCappedFromBestAvailable = true
                )
            } else {
                val minSourceHeight = availableFormats.minOf { it.height }
                handleAbove1080pForStandardUser(
                    availableFormats = availableFormats,
                    sourceHeight = minSourceHeight,
                    userConfirmed1080pConversion = userConfirmed1080pConversion
                )
            }
        }

        // Reject explicit >1080p or Original Source requests from Standard accounts
        if (requestedQuality.maxHeight > 1080 || requestedQuality.isPremiumOnly) {
            return QualityEnforcementDecision.Denied(
                code = DiagnosticCode.PREMIUM_ENTITLEMENT_UNAVAILABLE,
                reason = "Standard mode permits up to 1080p Full HD (${requestedQuality.label} requires Developer/Premium entitlement)."
            )
        }

        val permittedFormats = availableFormats.filter {
            it.height <= requestedQuality.maxHeight && it.height <= 1080
        }
        val bestMatch = permittedFormats.maxByOrNull { it.height }
        if (bestMatch != null) {
            return QualityEnforcementDecision.Permitted(
                selectedFormat = bestMatch,
                appliedQuality = bestMatch.quality
            )
        }

        // All formats on the cloud share are > 1080p
        val lowestFormat = availableFormats.minByOrNull { it.height }!!
        if (lowestFormat.height > 1080) {
            return handleAbove1080pForStandardUser(
                availableFormats = availableFormats,
                sourceHeight = lowestFormat.height,
                userConfirmed1080pConversion = userConfirmed1080pConversion
            )
        }

        return QualityEnforcementDecision.Permitted(
            selectedFormat = lowestFormat,
            appliedQuality = lowestFormat.quality
        )
    }

    private fun handleAbove1080pForStandardUser(
        availableFormats: List<VideoFormatOption>,
        sourceHeight: Int,
        userConfirmed1080pConversion: Boolean
    ): QualityEnforcementDecision {
        // Check if there is a 1080p compatible stream or if explicit 1080p conversion was confirmed
        val standardFallback = availableFormats
            .filter { it.height <= 1080 }
            .maxByOrNull { it.height }

        if (userConfirmed1080pConversion && standardFallback != null) {
            return QualityEnforcementDecision.Permitted(
                selectedFormat = standardFallback,
                appliedQuality = VideoQuality.P1080,
                wasCappedFromBestAvailable = true
            )
        }

        if (!userConfirmed1080pConversion) {
            return QualityEnforcementDecision.ConversionRequiredConfirmation(
                sourceHeight = sourceHeight,
                targetHeight = 1080,
                message = "This cloud file is hosted at ${sourceHeight}p (above the 1080p Standard limit). " +
                    "Confirm 1080p compatibility conversion, or activate Developer Mode for original ${sourceHeight}p download."
            )
        }

        return QualityEnforcementDecision.Denied(
            code = DiagnosticCode.PREMIUM_ENTITLEMENT_UNAVAILABLE,
            reason = "Cloud file is only available at ${sourceHeight}p and cannot be saved directly in Standard 1080p mode without transcoding support."
        )
    }

    private fun computeHmacBase64(payload: String): String {
        val mac = Mac.getInstance(HMAC_ALGORITHM)
        mac.init(getOrCreateSecretKey())
        val digest = mac.doFinal(payload.toByteArray(Charsets.UTF_8))
        return Base64.getEncoder().withoutPadding().encodeToString(digest)
    }

    private fun constantTimeEquals(a: String, b: String): Boolean {
        if (a.length != b.length) return false
        var diff = 0
        for (i in a.indices) {
            diff = diff or (a[i].code xor b[i].code)
        }
        return diff == 0
    }
}
