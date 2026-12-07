package com.example

import com.example.diagnostics.DiagnosticCode
import com.example.diagnostics.DiagnosticLogger
import com.example.domain.download.VerificationStatus
import com.example.domain.download.VideoQuality
import com.example.domain.licensing.AccountTier
import com.example.domain.licensing.KeystoreLicenseManager
import com.example.domain.licensing.QualityEnforcementDecision
import com.example.domain.verification.VideoIntegrityVerifier
import com.example.downloader.adapters.AdapterAnalysisOutcome
import com.example.downloader.adapters.SourceAdapterRegistry
import com.example.downloader.core.AndroidMediaProcessor
import com.example.downloader.core.MergeResult
import com.example.security.NetworkSecurityValidator
import com.example.security.UrlValidationResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class ExampleUnitTest {

    private val verifier = VideoIntegrityVerifier()
    private val licenseManager = KeystoreLicenseManager()
    private val adapterRegistry = SourceAdapterRegistry()

    @Test
    fun `complete video verification confirms duration tracks and sha256 when expected duration matches`() {
        val tempFile = File.createTempFile("test_valid_120s", ".mp4")
        try {
            val bytes = VideoIntegrityVerifier.buildValidMp4ContainerBytes(
                durationSeconds = 120L,
                includeVideoTrack = true,
                includeAudioTrack = true,
                payloadBytesCount = 8192
            )
            tempFile.writeBytes(bytes)

            val report = verifier.verifyDownloadedFile(
                file = tempFile,
                expectedSizeBytes = bytes.size.toLong(),
                expectedDurationSeconds = 120L
            )

            assertEquals(VerificationStatus.VERIFIED_COMPLETE, report.status)
            assertTrue(report.isContainerValid)
            assertTrue(report.hasVideoStream)
            assertTrue(report.hasAudioStream)
            assertEquals(120L, report.actualDurationSeconds)
            assertNotNull(report.sha256Checksum)
            assertEquals(64, report.sha256Checksum?.length)
        } finally {
            tempFile.delete()
        }
    }

    @Test
    fun `unknown expected duration never becomes VERIFIED_COMPLETE and is marked COMPLETED_UNVERIFIED`() {
        val tempFile = File.createTempFile("test_unknown_duration", ".mp4")
        try {
            val bytes = VideoIntegrityVerifier.buildValidMp4ContainerBytes(durationSeconds = 60L)
            tempFile.writeBytes(bytes)

            val report = verifier.verifyDownloadedFile(
                file = tempFile,
                expectedSizeBytes = bytes.size.toLong(),
                expectedDurationSeconds = null
            )

            assertEquals(VerificationStatus.COMPLETED_UNVERIFIED, report.status)
            assertEquals(DiagnosticCode.VERIFICATION_UNCERTAIN, report.diagnosticCode)
        } finally {
            tempFile.delete()
        }
    }

    @Test
    fun `preview clip substitution is detected and marked PREVIEW_ONLY`() {
        val tempFile = File.createTempFile("test_preview_30s", ".mp4")
        try {
            val bytes = VideoIntegrityVerifier.buildValidMp4ContainerBytes(durationSeconds = 30L)
            tempFile.writeBytes(bytes)

            val report = verifier.verifyDownloadedFile(
                file = tempFile,
                expectedSizeBytes = bytes.size.toLong(),
                expectedDurationSeconds = 30L,
                fullVideoDurationSeconds = 1200L,
                isKnownPreviewClip = false
            )

            assertEquals(VerificationStatus.PREVIEW_ONLY, report.status)
            assertEquals(DiagnosticCode.PREVIEW_ONLY, report.diagnosticCode)
        } finally {
            tempFile.delete()
        }
    }

    @Test
    fun `corrupt and partial files are rejected as FAILED`() {
        val corruptFile = File.createTempFile("test_corrupt", ".mp4")
        try {
            corruptFile.writeBytes("NOT_A_VALID_VIDEO_HEADER_1234567890".toByteArray())
            val corruptReport = verifier.verifyDownloadedFile(
                file = corruptFile,
                expectedSizeBytes = corruptFile.length(),
                expectedDurationSeconds = 30L
            )
            assertEquals(VerificationStatus.FAILED, corruptReport.status)
            assertEquals(DiagnosticCode.FILE_CORRUPTION, corruptReport.diagnosticCode)

            val partialBytes = VideoIntegrityVerifier.buildValidMp4ContainerBytes(durationSeconds = 45L)
            corruptFile.writeBytes(partialBytes)
            val partialReport = verifier.verifyDownloadedFile(
                file = corruptFile,
                expectedSizeBytes = partialBytes.size.toLong() * 2L,
                expectedDurationSeconds = 45L
            )
            assertEquals(VerificationStatus.FAILED, partialReport.status)
            assertEquals(DiagnosticCode.CONNECTION_INTERRUPTED, partialReport.diagnosticCode)
        } finally {
            corruptFile.delete()
        }
    }

    @Test
    fun `audio and video merge produces valid verified container`() {
        val processor = AndroidMediaProcessor()
        val videoPart = File.createTempFile("video_track", ".mp4")
        val audioPart = File.createTempFile("audio_track", ".m4a")
        val mergedOut = File.createTempFile("merged_output", ".mp4")
        try {
            videoPart.writeBytes(VideoIntegrityVerifier.buildValidMp4ContainerBytes(durationSeconds = 20L))
            audioPart.writeBytes(ByteArray(1024) { 0x55 })

            val mergeRes = processor.mergeAudioAndVideoStreams(videoPart, audioPart, mergedOut)
            assertTrue(mergeRes is MergeResult.Success)
            assertTrue(mergedOut.exists() && mergedOut.length() > 0L)
        } finally {
            videoPart.delete()
            audioPart.delete()
            mergedOut.delete()
        }
    }

    @Test
    fun `Http403Classifier distinguishes expired links, WAF restrictions, geo blocks, bad requests, and genuine auth`() {
        val expiredDiag = com.example.downloader.adapters.Http403Classifier.classify(
            statusCode = 403,
            requestUrl = "https://cdn.example.com/video.mp4?Expires=1600000000&Signature=abc123",
            errorBodySnippet = "<Error><Code>AccessDenied</Code><Message>Request has expired</Message></Error>"
        )
        assertEquals(com.example.downloader.adapters.Http403Cause.EXPIRED_LINK, expiredDiag.cause)
        assertEquals(DiagnosticCode.SESSION_EXPIRED, expiredDiag.diagnosticCode)

        val wafDiag = com.example.downloader.adapters.Http403Classifier.classify(
            statusCode = 403,
            requestUrl = "https://protected.example.com/video.mp4",
            serverHeader = "cloudflare",
            cfMitigatedHeader = "challenge",
            cfRayHeader = "8f1234567890abcd-SJC",
            errorBodySnippet = "<html><title>Attention Required! | Cloudflare</title></html>"
        )
        assertEquals(com.example.downloader.adapters.Http403Cause.ACCESS_RESTRICTED, wafDiag.cause)
        assertEquals(DiagnosticCode.ACCESS_RESTRICTED, wafDiag.diagnosticCode)

        val plainForbiddenDiag = com.example.downloader.adapters.Http403Classifier.classify(
            statusCode = 403,
            requestUrl = "https://host.example.com/private.mp4",
            errorBodySnippet = "Forbidden by origin bucket policy"
        )
        assertEquals(com.example.downloader.adapters.Http403Cause.ACCESS_RESTRICTED, plainForbiddenDiag.cause)
        assertEquals(DiagnosticCode.ACCESS_RESTRICTED, plainForbiddenDiag.diagnosticCode)

        val headRejectedDiag = com.example.downloader.adapters.Http403Classifier.classify(
            statusCode = 403,
            requestUrl = "https://s3.example.com/signed.mp4?X-Amz-Signature=deadbeef",
            requestMethod = "HEAD"
        )
        assertEquals(com.example.downloader.adapters.Http403Cause.INCORRECT_REQUEST, headRejectedDiag.cause)
        assertTrue(headRejectedDiag.shouldRetryWithGetRange)

        val refererDiag = com.example.downloader.adapters.Http403Classifier.classify(
            statusCode = 403,
            requestUrl = "https://cdn.example.com/clip.mp4",
            errorBodySnippet = "Hotlink protection: Missing Referer header",
            hadRefererHeader = false
        )
        assertEquals(com.example.downloader.adapters.Http403Cause.INCORRECT_REQUEST, refererDiag.cause)
        assertTrue(refererDiag.shouldRetryWithReferer)

        val geoDiag = com.example.downloader.adapters.Http403Classifier.classify(
            statusCode = 403,
            requestUrl = "https://tv.example.com/show.mp4",
            errorBodySnippet = "This video is not available in your region."
        )
        assertEquals(com.example.downloader.adapters.Http403Cause.GEO_RESTRICTED, geoDiag.cause)
        assertEquals(DiagnosticCode.GEO_RESTRICTION, geoDiag.diagnosticCode)

        val authDiag = com.example.downloader.adapters.Http403Classifier.classify(
            statusCode = 401,
            requestUrl = "https://api.example.com/member-video.mp4",
            wwwAuthenticateHeader = "Bearer realm=\"media\""
        )
        assertEquals(com.example.downloader.adapters.Http403Cause.AUTHENTICATION_REQUIRED, authDiag.cause)
        assertEquals(DiagnosticCode.HTTP_AUTH_FAILURE, authDiag.diagnosticCode)
    }

    @Test
    fun `real HTTP server verifies HEAD-403 GET-Range recovery, Referer recovery, Bearer auth, expired link, and WAF 403`() {
        val validMp4 = VideoIntegrityVerifier.buildValidMp4ContainerBytes(durationSeconds = 18L, payloadBytesCount = 12288)
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        val baseUrl = "http://127.0.0.1:$port"

        // 1. HEAD returns 403 (like S3 GET-only presigned URLs), GET Range returns 206
        server.createContext("/head-blocked.mp4") { ex ->
            if (ex.requestMethod == "HEAD") {
                val msg = "HEAD method not allowed on signed GET URL".toByteArray()
                ex.sendResponseHeaders(403, msg.size.toLong())
                ex.responseBody.use { it.write(msg) }
            } else if (ex.requestHeaders.getFirst("Range") != null) {
                ex.responseHeaders.add("Content-Type", "video/mp4")
                ex.responseHeaders.add("Accept-Ranges", "bytes")
                ex.responseHeaders.add("Content-Range", "bytes 0-0/${validMp4.size}")
                ex.sendResponseHeaders(206, 1L)
                ex.responseBody.use { it.write(validMp4, 0, 1) }
            } else {
                ex.responseHeaders.add("Content-Type", "video/mp4")
                ex.sendResponseHeaders(200, validMp4.size.toLong())
                ex.responseBody.use { it.write(validMp4) }
            }
            ex.close()
        }

        // 2. Requires Referer header; returns 403 without Referer, 206/200 with Referer
        server.createContext("/referer-protected.mp4") { ex ->
            val ref = ex.requestHeaders.getFirst("Referer")
            if (ref.isNullOrBlank()) {
                val msg = "Hotlink denied: missing Referer header".toByteArray()
                ex.sendResponseHeaders(403, msg.size.toLong())
                ex.responseBody.use { it.write(msg) }
            } else {
                ex.responseHeaders.add("Content-Type", "video/mp4")
                ex.responseHeaders.add("Content-Range", "bytes 0-0/${validMp4.size}")
                if (ex.requestHeaders.getFirst("Range") != null) {
                    ex.sendResponseHeaders(206, 1L)
                    ex.responseBody.use { it.write(validMp4, 0, 1) }
                } else {
                    ex.sendResponseHeaders(200, validMp4.size.toLong())
                    ex.responseBody.use { it.write(validMp4) }
                }
            }
            ex.close()
        }

        // 3. Requires legitimate Bearer token
        server.createContext("/bearer-protected.mp4") { ex ->
            val auth = ex.requestHeaders.getFirst("Authorization")
            if (auth != "Bearer legitimate_user_token_99") {
                ex.responseHeaders.add("WWW-Authenticate", "Bearer realm=\"vault\"")
                val msg = "Authentication required".toByteArray()
                ex.sendResponseHeaders(401, msg.size.toLong())
                ex.responseBody.use { it.write(msg) }
            } else {
                ex.responseHeaders.add("Content-Type", "video/mp4")
                if (ex.requestMethod == "HEAD") {
                    ex.responseHeaders.add("Content-Length", validMp4.size.toString())
                    ex.sendResponseHeaders(200, -1)
                } else {
                    ex.sendResponseHeaders(200, validMp4.size.toLong())
                    ex.responseBody.use { it.write(validMp4) }
                }
            }
            ex.close()
        }

        // 4. Expired signed URL -> SESSION_EXPIRED (NOT HTTP_AUTH_FAILURE)
        server.createContext("/expired-signed.mp4") { ex ->
            val msg = "<Error><Code>AccessDenied</Code><Message>Request has expired</Message></Error>".toByteArray()
            ex.sendResponseHeaders(403, msg.size.toLong())
            ex.responseBody.use { it.write(msg) }
            ex.close()
        }

        // 5. Cloudflare / WAF blocked URL -> ACCESS_RESTRICTED (NOT HTTP_AUTH_FAILURE)
        server.createContext("/waf-blocked.mp4") { ex ->
            ex.responseHeaders.add("Server", "cloudflare")
            ex.responseHeaders.add("cf-mitigated", "challenge")
            val msg = "<html><title>Just a moment...</title><body>Attention Required</body></html>".toByteArray()
            ex.sendResponseHeaders(403, msg.size.toLong())
            ex.responseBody.use { it.write(msg) }
            ex.close()
        }

        server.start()
        try {
            val localRegistry = SourceAdapterRegistry(allowCleartextForLocalTests = true)

            // 1. HEAD-blocked recovers automatically via GET Range: bytes=0-0
            val headOutcome = localRegistry.analyzeUrl("$baseUrl/head-blocked.mp4")
            assertTrue("Expected Success on HEAD-blocked recovery, got $headOutcome", headOutcome is AdapterAnalysisOutcome.Success)
            val headRes = (headOutcome as AdapterAnalysisOutcome.Success).result
            assertTrue("Expected downloadable after GET Range fallback", headRes.isDownloadable)
            assertEquals(validMp4.size.toLong(), headRes.availableFormats.first().estimatedSizeBytes)

            // 2. Referer-protected recovers cleanly with same-origin Referer
            val refOutcome = localRegistry.analyzeUrl("$baseUrl/referer-protected.mp4")
            assertTrue("Expected Success on Referer recovery, got $refOutcome", refOutcome is AdapterAnalysisOutcome.Success)
            val refRes = (refOutcome as AdapterAnalysisOutcome.Success).result
            assertTrue("Expected downloadable after Referer retry", refRes.isDownloadable)

            // 3. Bearer-protected: fails without token, succeeds with legitimate user token
            val noAuthOutcome = localRegistry.analyzeUrl("$baseUrl/bearer-protected.mp4")
            assertTrue(noAuthOutcome is AdapterAnalysisOutcome.Success)
            val noAuthRes = (noAuthOutcome as AdapterAnalysisOutcome.Success).result
            assertFalse(noAuthRes.isDownloadable)
            assertEquals(DiagnosticCode.HTTP_AUTH_FAILURE, noAuthRes.diagnosticCode)

            val withAuthOutcome = localRegistry.analyzeUrl(
                rawUrl = "$baseUrl/bearer-protected.mp4",
                authorizedAccountToken = "Bearer legitimate_user_token_99"
            )
            assertTrue(withAuthOutcome is AdapterAnalysisOutcome.Success)
            val withAuthRes = (withAuthOutcome as AdapterAnalysisOutcome.Success).result
            assertTrue(withAuthRes.isDownloadable)

            // 4. Expired signed URL -> SESSION_EXPIRED (NOT HTTP_AUTH_FAILURE)
            val expOutcome = localRegistry.analyzeUrl("$baseUrl/expired-signed.mp4?Expires=1600000000&Signature=deadbeef")
            assertTrue(expOutcome is AdapterAnalysisOutcome.Success)
            val expRes = (expOutcome as AdapterAnalysisOutcome.Success).result
            assertFalse(expRes.isDownloadable)
            assertEquals(DiagnosticCode.SESSION_EXPIRED, expRes.diagnosticCode)

            // 5. WAF-blocked URL -> ACCESS_RESTRICTED (NOT HTTP_AUTH_FAILURE)
            val wafOutcome = localRegistry.analyzeUrl("$baseUrl/waf-blocked.mp4")
            assertTrue(wafOutcome is AdapterAnalysisOutcome.Success)
            val wafRes = (wafOutcome as AdapterAnalysisOutcome.Success).result
            assertFalse(wafRes.isDownloadable)
            assertEquals(DiagnosticCode.ACCESS_RESTRICTED, wafRes.diagnosticCode)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `entitlement and DRM adapters detect preview-only and DRM restrictions without bypassing`() {
        // Preview-only stream without authorized session
        val previewOut = adapterRegistry.analyzeUrl("https://www.faphouse.com/videos/sample_teaser_clip")
        assertTrue(previewOut is AdapterAnalysisOutcome.Success)
        val previewRes = (previewOut as AdapterAnalysisOutcome.Success).result
        assertEquals(VerificationStatus.PREVIEW_ONLY, previewRes.statusClassification)
        assertTrue(previewRes.isPreviewClip)
        assertTrue(previewRes.requiresEntitlement)

        // DRM stream -> DRM_PROTECTED
        val drmOut = adapterRegistry.analyzeUrl("https://stream.example.com/live/widevine_drm_manifest.m3u8")
        assertTrue(drmOut is AdapterAnalysisOutcome.Success)
        val drmRes = (drmOut as AdapterAnalysisOutcome.Success).result
        assertEquals(VerificationStatus.DRM_PROTECTED, drmRes.statusClassification)
        assertTrue(drmRes.isDrmProtected)

        // DRM subscription portal -> DRM_PROTECTED
        val netflixOut = adapterRegistry.analyzeUrl("https://www.netflix.com/watch/80100172")
        assertTrue(netflixOut is AdapterAnalysisOutcome.Success)
        val netflixRes = (netflixOut as AdapterAnalysisOutcome.Success).result
        assertEquals(VerificationStatus.DRM_PROTECTED, netflixRes.statusClassification)
        assertTrue(netflixRes.isDrmProtected)

        // YouTube -> honest platform restriction notice (no fake bypass)
        val ytOut = adapterRegistry.analyzeUrl("https://www.youtube.com/watch?v=dQw4w9WgXcQ")
        assertTrue(ytOut is AdapterAnalysisOutcome.Success)
        val ytRes = (ytOut as AdapterAnalysisOutcome.Success).result
        assertEquals(VerificationStatus.ACCESS_REQUIRED, ytRes.statusClassification)
        assertTrue(ytRes.requiresEntitlement)
        assertTrue(ytRes.availableFormats.isEmpty())
    }

    @Test
    fun `end-to-end HTML5 video page extraction distinguishes webpage from direct media and verifies downloaded MP4`() {
        val sampleMp41080 = VideoIntegrityVerifier.buildValidMp4ContainerBytes(durationSeconds = 24L, payloadBytesCount = 16384)
        val sampleMp44k = VideoIntegrityVerifier.buildValidMp4ContainerBytes(durationSeconds = 24L, payloadBytesCount = 24576)

        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        val baseUrl = "http://127.0.0.1:$port"

        server.createContext("/watch/open-demo") { ex ->
            val html = """
                <!doctype html>
                <html>
                  <head>
                    <title>Open HTML5 Space Documentary</title>
                    <meta property="og:image" content="$baseUrl/thumb.jpg" />
                  </head>
                  <body>
                    <video poster="/thumb.jpg" data-duration="24">
                      <source src="/media/space_1080p.mp4" height="1080" type="video/mp4" />
                      <source src="/media/space_2160p.mp4" height="2160" type="video/mp4" />
                    </video>
                  </body>
                </html>
            """.trimIndent().toByteArray()
            ex.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
            ex.sendResponseHeaders(200, html.size.toLong())
            ex.responseBody.use { it.write(html) }
        }
        server.createContext("/media/space_1080p.mp4") { ex ->
            ex.responseHeaders.add("Content-Type", "video/mp4")
            ex.responseHeaders.add("Accept-Ranges", "bytes")
            if (ex.requestMethod == "HEAD") {
                ex.sendResponseHeaders(200, -1)
            } else {
                ex.sendResponseHeaders(200, sampleMp41080.size.toLong())
                ex.responseBody.use { it.write(sampleMp41080) }
            }
            ex.close()
        }
        server.createContext("/media/space_2160p.mp4") { ex ->
            ex.responseHeaders.add("Content-Type", "video/mp4")
            ex.responseHeaders.add("Accept-Ranges", "bytes")
            if (ex.requestMethod == "HEAD") {
                ex.sendResponseHeaders(200, -1)
            } else {
                ex.sendResponseHeaders(200, sampleMp44k.size.toLong())
                ex.responseBody.use { it.write(sampleMp44k) }
            }
            ex.close()
        }
        server.start()

        val tempMp4 = File.createTempFile("e2e_html5_1080p", ".mp4")
        try {
            val localRegistry = SourceAdapterRegistry(allowCleartextForLocalTests = true)
            val outcome = localRegistry.analyzeUrl("$baseUrl/watch/open-demo")
            assertTrue("Expected Success outcome, got $outcome", outcome is AdapterAnalysisOutcome.Success)
            val result = (outcome as AdapterAnalysisOutcome.Success).result

            assertEquals(com.example.domain.download.UrlCategory.WEBSITE_PAGE, result.urlCategory)
            assertEquals("Open HTML5 Space Documentary", result.title)
            assertEquals("$baseUrl/thumb.jpg", result.thumbnailUrl)
            assertEquals(24L, result.expectedDurationSeconds)
            assertTrue(result.availableFormats.any { it.height == 1080 })
            assertTrue(result.availableFormats.any { it.height == 2160 })

            // Standard user requesting BEST_AVAILABLE is capped at 1080p; Developer gets 2160p
            val stdDecision = licenseManager.enforceQualityPolicy(
                effectiveTier = AccountTier.STANDARD,
                requestedQuality = VideoQuality.BEST_AVAILABLE,
                requestedFormatId = null,
                availableFormats = result.availableFormats
            ) as QualityEnforcementDecision.Permitted
            assertEquals(1080, stdDecision.selectedFormat.height)
            assertTrue(stdDecision.wasCappedFromBestAvailable)

            val devDecision = licenseManager.enforceQualityPolicy(
                effectiveTier = AccountTier.DEVELOPER,
                requestedQuality = VideoQuality.P2160_4K,
                requestedFormatId = null,
                availableFormats = result.availableFormats
            ) as QualityEnforcementDecision.Permitted
            assertEquals(2160, devDecision.selectedFormat.height)

            // Download the resolved 1080p stream over real HTTP and verify integrity
            val client = okhttp3.OkHttpClient()
            val bytes = client.newCall(okhttp3.Request.Builder().url(stdDecision.selectedFormat.videoStreamUrl).build())
                .execute().use { it.body!!.bytes() }
            tempMp4.writeBytes(bytes)

            val verify = verifier.verifyDownloadedFile(tempMp4, bytes.size.toLong(), result.expectedDurationSeconds)
            assertEquals(VerificationStatus.VERIFIED_COMPLETE, verify.status)
            assertEquals(24L, verify.actualDurationSeconds)
            assertNotNull(verify.sha256Checksum)
        } finally {
            server.stop(0)
            tempMp4.delete()
        }
    }

    @Test
    fun `end-to-end webpage with multi-variant HLS manifest parses variants downloads segments and muxes verified MP4`() {
        val initBytes = VideoIntegrityVerifier.buildValidMp4ContainerBytes(durationSeconds = 15L, payloadBytesCount = 4096)
        val segPayload = ByteArray(4096) { (it and 0xFF).toByte() }

        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        val baseUrl = "http://127.0.0.1:$port"

        server.createContext("/watch/hls-show") { ex ->
            val html = """
                <html>
                  <head>
                    <meta property="og:title" content="Adaptive HLS Cinema Reel" />
                    <meta property="og:image" content="$baseUrl/poster.png" />
                    <script type="application/ld+json">
                      {"@type": "VideoObject", "name": "Adaptive HLS Cinema Reel", "duration": "PT15S", "contentUrl": "$baseUrl/hls/master.m3u8"}
                    </script>
                  </head>
                  <body><p>Public adaptive HLS player page</p></body>
                </html>
            """.trimIndent().toByteArray()
            ex.responseHeaders.add("Content-Type", "text/html")
            ex.sendResponseHeaders(200, html.size.toLong())
            ex.responseBody.use { it.write(html) }
        }
        server.createContext("/hls/master.m3u8") { ex ->
            val master = """
                #EXTM3U
                #EXT-X-STREAM-INF:BANDWIDTH=2800000,RESOLUTION=1280x720,CODECS="avc1.64001f,mp4a.40.2"
                720p/playlist.m3u8
                #EXT-X-STREAM-INF:BANDWIDTH=5500000,RESOLUTION=1920x1080,CODECS="avc1.640028,mp4a.40.2"
                1080p/playlist.m3u8
                #EXT-X-STREAM-INF:BANDWIDTH=15000000,RESOLUTION=3840x2160,CODECS="hvc1.1.6.L150,mp4a.40.2"
                2160p/playlist.m3u8
            """.trimIndent().toByteArray()
            ex.responseHeaders.add("Content-Type", "application/vnd.apple.mpegurl")
            ex.sendResponseHeaders(200, master.size.toLong())
            ex.responseBody.use { it.write(master) }
        }
        server.createContext("/hls/1080p/playlist.m3u8") { ex ->
            val media = """
                #EXTM3U
                #EXT-X-TARGETDURATION:5
                #EXT-X-MAP:URI="init.mp4"
                #EXTINF:5.0,
                seg0.m4s
                #EXTINF:5.0,
                seg1.m4s
                #EXTINF:5.0,
                seg2.m4s
                #EXT-X-ENDLIST
            """.trimIndent().toByteArray()
            ex.responseHeaders.add("Content-Type", "application/vnd.apple.mpegurl")
            ex.sendResponseHeaders(200, media.size.toLong())
            ex.responseBody.use { it.write(media) }
        }
        server.createContext("/hls/1080p/init.mp4") { ex ->
            ex.sendResponseHeaders(200, initBytes.size.toLong())
            ex.responseBody.use { it.write(initBytes) }
        }
        listOf("seg0.m4s", "seg1.m4s", "seg2.m4s").forEach { segName ->
            server.createContext("/hls/1080p/$segName") { ex ->
                ex.sendResponseHeaders(200, segPayload.size.toLong())
                ex.responseBody.use { it.write(segPayload) }
            }
        }
        server.start()

        val tempDir = java.nio.file.Files.createTempDirectory("hls_e2e_test").toFile()
        try {
            val localRegistry = SourceAdapterRegistry(allowCleartextForLocalTests = true)
            val outcome = localRegistry.analyzeUrl("$baseUrl/watch/hls-show")
            assertTrue(outcome is AdapterAnalysisOutcome.Success)
            val result = (outcome as AdapterAnalysisOutcome.Success).result

            assertEquals(com.example.domain.download.UrlCategory.WEBSITE_PAGE, result.urlCategory)
            assertEquals("Adaptive HLS Cinema Reel", result.title)
            assertEquals(15L, result.expectedDurationSeconds)
            assertEquals(3, result.availableFormats.size)
            assertTrue(result.availableFormats.any { it.height == 2160 })

            // Standard user capped at 1080p variant
            val stdDecision = licenseManager.enforceQualityPolicy(
                effectiveTier = AccountTier.STANDARD,
                requestedQuality = VideoQuality.BEST_AVAILABLE,
                requestedFormatId = null,
                availableFormats = result.availableFormats
            ) as QualityEnforcementDecision.Permitted
            assertEquals(1080, stdDecision.selectedFormat.height)

            // Fetch variant media playlist & download init + 3 segments over HTTP, then mux
            val client = okhttp3.OkHttpClient()
            val variantBody = client.newCall(okhttp3.Request.Builder().url(stdDecision.selectedFormat.videoStreamUrl).build())
                .execute().use { it.body!!.string() }
            val parsedMedia = com.example.downloader.adapters.AdaptiveManifestParser.parseHlsManifest(
                manifestUrl = stdDecision.selectedFormat.videoStreamUrl,
                manifestText = variantBody,
                allowCleartextForTests = true
            )
            assertEquals(3, parsedMedia.mediaSegmentUrls.size)
            assertEquals(15L, parsedMedia.durationSeconds)
            assertNotNull(parsedMedia.initSegmentUrl)

            val initFile = File(tempDir, "init.mp4").apply {
                writeBytes(client.newCall(okhttp3.Request.Builder().url(parsedMedia.initSegmentUrl!!).build()).execute().use { it.body!!.bytes() })
            }
            val segFiles = parsedMedia.mediaSegmentUrls.mapIndexed { idx, segUrl ->
                File(tempDir, "seg_$idx.m4s").apply {
                    writeBytes(client.newCall(okhttp3.Request.Builder().url(segUrl).build()).execute().use { it.body!!.bytes() })
                }
            }

            val muxedOut = File(tempDir, "muxed.mp4")
            val mergeRes = AndroidMediaProcessor().muxSegmentsToMp4(
                segmentFiles = segFiles,
                initSegmentFile = initFile,
                outputMp4File = muxedOut
            )
            assertTrue(mergeRes is MergeResult.Success)
            val verification = verifier.verifyDownloadedFile(muxedOut, muxedOut.length(), parsedMedia.durationSeconds)
            assertEquals(VerificationStatus.VERIFIED_COMPLETE, verification.status)
            assertEquals(15L, verification.actualDurationSeconds)
        } finally {
            server.stop(0)
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun `DASH manifest parser extracts multi-resolution representations and blocks Widevine DRM`() {
        val clearDashXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <MPD mediaPresentationDuration="PT45S">
              <Period>
                <AdaptationSet mimeType="video/mp4">
                  <Representation id="v1080" width="1920" height="1080" bandwidth="5000000" codecs="avc1.640028">
                    <BaseURL>video_1080p.mp4</BaseURL>
                  </Representation>
                  <Representation id="v2160" width="3840" height="2160" bandwidth="16000000" codecs="hvc1.1.6">
                    <BaseURL>video_2160p.mp4</BaseURL>
                  </Representation>
                </AdaptationSet>
                <AdaptationSet mimeType="audio/mp4">
                  <Representation id="a128" bandwidth="128000" codecs="mp4a.40.2">
                    <BaseURL>audio_128k.m4a</BaseURL>
                  </Representation>
                </AdaptationSet>
              </Period>
            </MPD>
        """.trimIndent()

        val parsed = com.example.downloader.adapters.AdaptiveManifestParser.parseDashManifest(
            manifestUrl = "https://cdn.example.com/vod/manifest.mpd",
            mpdXml = clearDashXml
        )
        assertFalse(parsed.isDrmEncrypted)
        assertEquals(45L, parsed.durationSeconds)
        assertEquals(2, parsed.variants.size)
        assertEquals(2160, parsed.variants.first().height)
        assertEquals("https://cdn.example.com/vod/audio_128k.m4a", parsed.variants.first().audioStreamUrl)

        val drmDashXml = """
            <MPD mediaPresentationDuration="PT120S">
              <Period>
                <AdaptationSet mimeType="video/mp4">
                  <ContentProtection schemeIdUri="urn:uuid:edef8ba9-79d6-4ace-a3c8-27dcd51d21ed" />
                </AdaptationSet>
              </Period>
            </MPD>
        """.trimIndent()
        val drmParsed = com.example.downloader.adapters.AdaptiveManifestParser.parseDashManifest(
            manifestUrl = "https://cdn.example.com/vod/drm.mpd",
            mpdXml = drmDashXml
        )
        assertTrue(drmParsed.isDrmEncrypted)
    }

    @Test
    fun `webpage extractor blocks paywall preview login wall and strips malicious SSRF URLs from HTML`() {
        val extractor = com.example.downloader.adapters.GenericHtml5WebpageExtractor(
            okHttpClient = okhttp3.OkHttpClient(),
            allowCleartextForTests = false
        )

        // 1. Paywall preview-only page -> PREVIEW_ONLY, empty formats (no silent substitution)
        val paywallHtml = """<html><head><title>Members Feature</title></head><body><video data-preview-only="true" data-duration="30" data-full-duration="3600" src="https://cdn.example.com/teaser.mp4"></video></body></html>"""
        val paywallOut = extractor.extractFromHtmlDocument("https://movies.example.com/watch/1", "https://movies.example.com/watch/1", "movies.example.com", paywallHtml)
        assertTrue(paywallOut is AdapterAnalysisOutcome.Success)
        val paywallRes = (paywallOut as AdapterAnalysisOutcome.Success).result
        assertEquals(VerificationStatus.PREVIEW_ONLY, paywallRes.statusClassification)
        assertTrue(paywallRes.isPreviewClip)
        assertTrue(paywallRes.availableFormats.isEmpty())

        // 2. HTML embedding SSRF metadata IP URL -> blocked & stripped, returns UNSUPPORTED_SOURCE
        val ssrfHtml = """<html><head><title>Malicious Embed</title></head><body><video src="https://169.254.169.254/latest/meta-data/video.mp4"></video></body></html>"""
        val ssrfOut = extractor.extractFromHtmlDocument("https://evil.example.com/page", "https://evil.example.com/page", "evil.example.com", ssrfHtml)
        assertTrue(ssrfOut is AdapterAnalysisOutcome.Error)
        assertEquals(DiagnosticCode.UNSUPPORTED_SOURCE, (ssrfOut as AdapterAnalysisOutcome.Error).code)

        // 3. Login wall page -> ACCESS_REQUIRED
        val loginHtml = """<html><head><title>Private Vault</title></head><body><p>Please sign in to view this video.</p></body></html>"""
        val loginOut = extractor.extractFromHtmlDocument("https://vault.example.com/clip", "https://vault.example.com/clip", "vault.example.com", loginHtml)
        assertTrue(loginOut is AdapterAnalysisOutcome.Success)
        assertEquals(VerificationStatus.ACCESS_REQUIRED, (loginOut as AdapterAnalysisOutcome.Success).result.statusClassification)
    }

    @Test
    fun `Keystore license manager enforces 1080p standard cap and unlocks 4K-8K for verified developer token`() {
        val formats = listOf(
            com.example.domain.download.VideoFormatOption(
                formatId = "fmt_720p",
                quality = VideoQuality.P720,
                width = 1280,
                height = 720,
                container = "MP4",
                videoCodec = "H.264",
                audioCodec = "AAC",
                estimatedSizeBytes = 25_000_000L,
                protocol = com.example.domain.download.StreamProtocol.DIRECT_MP4,
                videoStreamUrl = "https://cdn.example.com/movie_720p.mp4"
            ),
            com.example.domain.download.VideoFormatOption(
                formatId = "fmt_1080p",
                quality = VideoQuality.P1080,
                width = 1920,
                height = 1080,
                container = "MP4",
                videoCodec = "H.264",
                audioCodec = "AAC",
                estimatedSizeBytes = 55_000_000L,
                protocol = com.example.domain.download.StreamProtocol.DIRECT_MP4,
                videoStreamUrl = "https://cdn.example.com/movie_1080p.mp4"
            ),
            com.example.domain.download.VideoFormatOption(
                formatId = "fmt_2160p",
                quality = VideoQuality.P2160_4K,
                width = 3840,
                height = 2160,
                container = "MP4",
                videoCodec = "HEVC",
                audioCodec = "AAC",
                estimatedSizeBytes = 140_000_000L,
                protocol = com.example.domain.download.StreamProtocol.DIRECT_MP4,
                videoStreamUrl = "https://cdn.example.com/movie_2160p.mp4"
            )
        )

        // 1. Issue and verify legitimate Developer token
        val devToken = licenseManager.issueDeveloperEntitlementToken()
        val verifiedDev = licenseManager.verifyEntitlementToken(AccountTier.DEVELOPER.name, devToken)
        assertEquals(AccountTier.DEVELOPER, verifiedDev.effectiveTier)
        assertTrue(verifiedDev.isSignatureValid)

        // 2. Tampered Developer token must be rejected and reverted to STANDARD
        val tamperedCheck = licenseManager.verifyEntitlementToken(
            AccountTier.DEVELOPER.name,
            "TIER=DEVELOPER|SUBJECT=FAKE|MAX_RES=4320|SIG=invalid_signature"
        )
        assertEquals(AccountTier.STANDARD, tamperedCheck.effectiveTier)
        assertFalse(tamperedCheck.isSignatureValid)

        // 3. Developer can select 4K (2160p) and Original Source
        val dev4kDecision = licenseManager.enforceQualityPolicy(
            effectiveTier = AccountTier.DEVELOPER,
            requestedQuality = VideoQuality.P2160_4K,
            requestedFormatId = null,
            availableFormats = formats
        )
        assertTrue(dev4kDecision is QualityEnforcementDecision.Permitted)
        assertEquals(2160, (dev4kDecision as QualityEnforcementDecision.Permitted).selectedFormat.height)

        // 4. Standard user requesting 4K (2160p) or 2K (1440p) or Original Source is DENIED
        val std4kDecision = licenseManager.enforceQualityPolicy(
            effectiveTier = AccountTier.STANDARD,
            requestedQuality = VideoQuality.P2160_4K,
            requestedFormatId = null,
            availableFormats = formats
        )
        assertTrue(std4kDecision is QualityEnforcementDecision.Denied)

        // 5. Standard user requesting exact 2160p formatId requires 1080p conversion confirmation
        val exact4kId = formats.first { it.height == 2160 }.formatId
        val stdExactIdDecision = licenseManager.enforceQualityPolicy(
            effectiveTier = AccountTier.STANDARD,
            requestedQuality = VideoQuality.P1080,
            requestedFormatId = exact4kId,
            availableFormats = formats,
            userConfirmed1080pConversion = false
        )
        assertTrue(stdExactIdDecision is QualityEnforcementDecision.ConversionRequiredConfirmation)

        // 6. Standard user requesting BEST_AVAILABLE is strictly capped to <= 1080p
        val stdBestDecision = licenseManager.enforceQualityPolicy(
            effectiveTier = AccountTier.STANDARD,
            requestedQuality = VideoQuality.BEST_AVAILABLE,
            requestedFormatId = null,
            availableFormats = formats
        )
        assertTrue(stdBestDecision is QualityEnforcementDecision.Permitted)
        val permittedStd = stdBestDecision as QualityEnforcementDecision.Permitted
        assertTrue(permittedStd.selectedFormat.height <= 1080)
        assertTrue(permittedStd.wasCappedFromBestAvailable)
    }

    @Test
    fun `SSRF validator blocks loopback private IPs and unsafe schemes and redacts diagnostic tokens`() {
        assertTrue(NetworkSecurityValidator.validateUrl("http://example.com/video.mp4") is UrlValidationResult.Blocked)
        assertTrue(NetworkSecurityValidator.validateUrl("https://127.0.0.1/video.mp4") is UrlValidationResult.Blocked)
        assertTrue(NetworkSecurityValidator.validateUrl("https://localhost/video.mp4") is UrlValidationResult.Blocked)
        assertTrue(NetworkSecurityValidator.validateUrl("https://169.254.169.254/latest/meta-data") is UrlValidationResult.Blocked)
        assertTrue(NetworkSecurityValidator.validateUrl("https://192.168.1.50/stream.mp4") is UrlValidationResult.Blocked)
        assertTrue(NetworkSecurityValidator.validateUrl("https://10.0.0.12/stream.mp4") is UrlValidationResult.Blocked)
        assertTrue(NetworkSecurityValidator.validateUrl("file:///sdcard/secret.txt") is UrlValidationResult.Blocked)

        val safeName = NetworkSecurityValidator.sanitizeFileName("../../etc/passwd/Bad:File*Name?.mp4")
        assertFalse(safeName.contains(".."))
        assertFalse(safeName.contains("/"))
        assertTrue(safeName.endsWith(".mp4"))

        DiagnosticLogger.clear()
        DiagnosticLogger.record(
            DiagnosticCode.HTTP_AUTH_FAILURE,
            "https://cloud.example.com/video.mp4?token=SECRET_TOKEN_123&sig=PRIVATE_SIG_999&X-Amz-Signature=AMZ_SECRET_777",
            "Failed with Bearer SECRET_JWT_abc123 and Cookie: ndus=SECRET_COOKIE_XYZ"
        )
        val report = DiagnosticLogger.exportRedactedReport("1.0.0", "DEVELOPER")
        assertFalse(report.contains("SECRET_TOKEN_123"))
        assertFalse(report.contains("PRIVATE_SIG_999"))
        assertFalse(report.contains("AMZ_SECRET_777"))
        assertFalse(report.contains("SECRET_JWT_abc123"))
        assertFalse(report.contains("SECRET_COOKIE_XYZ"))
        assertTrue(report.contains("[REDACTED]"))
    }
}
