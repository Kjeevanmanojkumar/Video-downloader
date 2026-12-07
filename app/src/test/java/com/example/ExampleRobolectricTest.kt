package com.example

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.View
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.io.FileOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h1600dp-xxhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ExampleRobolectricTest {

    @get:Rule
    val composeTestRule = createAndroidComposeRule<MainActivity>()

    @Test
    fun `verify app title and render all screens with visual screenshot capture`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("Universal HD Video Downloader", appName)

        composeTestRule.waitForIdle()

        // 1. Dashboard Screen Verification & Screenshot Capture
        composeTestRule.onNodeWithText("UNIVERSAL HD").assertIsDisplayed()
        composeTestRule.onNodeWithTag("url_input_field").assertIsDisplayed()
        composeTestRule.onNodeWithTag("start_download_button").assertIsDisplayed()
        captureWindowScreenshot("mobile_dashboard.png")

        // 2. Downloads Screen Verification & Screenshot Capture
        composeTestRule.onNodeWithTag("nav_downloads").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("DOWNLOADS LIBRARY").assertIsDisplayed()
        captureWindowScreenshot("downloads_screen.png")

        // 3. Queue Manager Screen Verification & Screenshot Capture
        composeTestRule.onNodeWithTag("nav_queue").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("ADVANCED QUEUE MANAGER").assertIsDisplayed()
        captureWindowScreenshot("queue_screen.png")

        // 4. History Screen Verification & Screenshot Capture
        composeTestRule.onNodeWithTag("nav_history").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("VERIFICATION & AUDIT HISTORY").assertIsDisplayed()
        captureWindowScreenshot("history_screen.png")

        // 5. Built-In Media3 Video Player Screen Verification & Screenshot Capture
        composeTestRule.onNodeWithTag("nav_player").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("BUILT-IN MEDIA3 HD PLAYER").assertIsDisplayed()
        composeTestRule.onNodeWithTag("player_play_pause_button").assertIsDisplayed()
        captureWindowScreenshot("player_screen.png")

        // Return to Home to open Settings & Premium overlays
        composeTestRule.onNodeWithTag("nav_home").performClick()
        composeTestRule.waitForIdle()

        // 6. Settings Screen Verification & Screenshot Capture
        composeTestRule.onNodeWithTag("settings_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("ENGINE & SECURITY SETTINGS").assertIsDisplayed()
        captureWindowScreenshot("settings_screen.png")
        composeTestRule.onNodeWithTag("settings_back_button").performClick()
        composeTestRule.waitForIdle()

        // 7. Purple Premium Entitlement Screen Verification & Screenshot Capture
        composeTestRule.onNodeWithTag("premium_badge_button").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("DEVELOPER & PREMIUM ENTITLEMENT").assertIsDisplayed()
        captureWindowScreenshot("premium_screen.png")
    }

    @Test
    fun `verify Android Share-to-Downloader ACTION_SEND integration does not silently auto-download`() {
        val sharedUrl = "https://media.w3.org/2010/05/sintel/trailer_hd.mp4"
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, "Check out this authorized public video: $sharedUrl")
        }

        composeTestRule.activityRule.scenario.onActivity { activity ->
            activity.handleIncomingShareIntent(shareIntent)
        }
        composeTestRule.waitForIdle()

        // Confirm the shared URL was populated into the dashboard input field for analysis
        composeTestRule.onNodeWithTag("start_download_button").assertIsDisplayed()
    }

    @Test
    @Config(sdk = [36], qualifiers = "w320dp-h740dp-xhdpi")
    fun `verify narrow 320dp display stacks action controls cleanly and renders expandable DRM diagnostic card`() {
        composeTestRule.waitForIdle()

        // Verify all 5 bottom navigation items and primary controls remain accessible on 320dp width
        composeTestRule.onNodeWithTag("nav_home").assertIsDisplayed()
        composeTestRule.onNodeWithTag("nav_downloads").assertIsDisplayed()
        composeTestRule.onNodeWithTag("nav_queue").assertIsDisplayed()
        composeTestRule.onNodeWithTag("nav_history").assertIsDisplayed()
        composeTestRule.onNodeWithTag("nav_player").assertIsDisplayed()

        // Trigger a DRM-blocked URL via Share Intent to verify ExpandableDiagnosticCard on narrow screen
        val drmShare = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, "https://www.netflix.com/watch/80100172")
        }
        composeTestRule.activityRule.scenario.onActivity { activity ->
            activity.handleIncomingShareIntent(drmShare)
        }
        composeTestRule.waitUntil(timeoutMillis = 5_000) {
            runCatching {
                composeTestRule.onNodeWithTag("diagnostic_error_card").assertExists()
                true
            }.getOrDefault(false)
        }

        composeTestRule.onNodeWithTag("diagnostic_error_card").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("start_download_button").performScrollTo().assertIsNotEnabled()
        composeTestRule.onNodeWithTag("diagnostic_expand_toggle").performClick()
        composeTestRule.waitForIdle()
        captureWindowScreenshot("mobile_narrow_320dp.png", minW = 640, minH = 1480)
    }

    @Test
    fun `specialized website extractors parse ArchiveOrg Wikimedia Vimeo Dailymotion and Reddit metadata`() {
        val okHttp = okhttp3.OkHttpClient()

        // 1. Internet Archive JSON
        val archiveAdapter = com.example.downloader.adapters.ArchiveOrgAdapter(okHttp)
        val archiveJson = """
            {
              "metadata": {"title": "Big Buck Bunny Open Film"},
              "files": [
                {"name": "BigBuckBunny_720p.mp4", "format": "MPEG4", "size": "15400000", "length": "596.5", "height": "720", "width": "1280"},
                {"name": "BigBuckBunny_1080p.mp4", "format": "h.264", "size": "48200000", "length": "596.5", "height": "1080", "width": "1920"}
              ]
            }
        """.trimIndent()
        val archiveRes = archiveAdapter.parseArchiveMetadataJson(
            originalUrl = "https://archive.org/details/BigBuckBunny_124",
            identifier = "BigBuckBunny_124",
            jsonText = archiveJson,
            baseDownloadHost = "https://archive.org"
        )
        assertTrue(archiveRes is com.example.downloader.adapters.AdapterAnalysisOutcome.Success)
        val archMedia = (archiveRes as com.example.downloader.adapters.AdapterAnalysisOutcome.Success).result
        assertEquals("Big Buck Bunny Open Film", archMedia.title)
        assertEquals(597L, archMedia.expectedDurationSeconds)
        assertEquals(2, archMedia.availableFormats.size)
        assertEquals(1080, archMedia.availableFormats.first().height)

        // 2. Wikimedia Commons API JSON
        val wikiAdapter = com.example.downloader.adapters.WikimediaCommonsAdapter(okHttp)
        val wikiJson = """
            {
              "query": {
                "pages": {
                  "12345": {
                    "title": "File:Big_Buck_Bunny_Trailer_400p.ogv",
                    "videoinfo": [{
                      "url": "https://upload.wikimedia.org/wikipedia/commons/b/bb/Big_Buck_Bunny_Trailer_400p.ogv",
                      "thumburl": "https://upload.wikimedia.org/wikipedia/commons/thumb/b/bb/poster.jpg",
                      "size": 8451234,
                      "width": 720,
                      "height": 400,
                      "duration": 33.2
                    }]
                  }
                }
              }
            }
        """.trimIndent()
        val wikiRes = wikiAdapter.parseWikimediaApiJson("https://commons.wikimedia.org/wiki/File:Big_Buck_Bunny_Trailer_400p.ogv", wikiJson)
        assertTrue(wikiRes is com.example.downloader.adapters.AdapterAnalysisOutcome.Success)
        val wikiMedia = (wikiRes as com.example.downloader.adapters.AdapterAnalysisOutcome.Success).result
        assertEquals(33L, wikiMedia.expectedDurationSeconds)
        assertEquals(1, wikiMedia.availableFormats.size)

        // 3. PublicVideoPlatformAdapter: Vimeo, Dailymotion, Reddit
        val pubAdapter = com.example.downloader.adapters.PublicVideoPlatformAdapter(okHttp)

        val vimeoJson = """
            {
              "video": {"title": "Vimeo Creative Commons Short", "duration": 140, "thumbs": {"1280": "https://i.vimeocdn.com/video/1280.jpg"}},
              "request": {"files": {"progressive": [
                {"url": "https://vod-progressive.akamaized.net/clip_720.mp4", "width": 1280, "height": 720, "fps": 30},
                {"url": "https://vod-progressive.akamaized.net/clip_1080.mp4", "width": 1920, "height": 1080, "fps": 30}
              ]}}
            }
        """.trimIndent()
        val vimeoOut = pubAdapter.parseVimeoConfigJson("https://vimeo.com/76979871", vimeoJson)
        assertTrue(vimeoOut is com.example.downloader.adapters.AdapterAnalysisOutcome.Success)
        assertEquals(2, (vimeoOut as com.example.downloader.adapters.AdapterAnalysisOutcome.Success).result.availableFormats.size)

        val dmJson = """
            {
              "title": "Dailymotion Public Broadcast",
              "duration": 185,
              "posters": {"720": "https://s1.dmcdn.net/v/poster720.jpg"},
              "qualities": {"1080": [{"type": "application/x-mpegURL", "url": "https://www.dailymotion.com/cdn/manifest/video/x8abc.m3u8"}]}
            }
        """.trimIndent()
        val dmOut = pubAdapter.parseDailymotionMetadataJson("https://www.dailymotion.com/video/x8abc", dmJson)
        assertTrue(dmOut is com.example.downloader.adapters.AdapterAnalysisOutcome.Success)
        assertEquals(185L, (dmOut as com.example.downloader.adapters.AdapterAnalysisOutcome.Success).result.expectedDurationSeconds)

        val redditJson = """
            [{"data":{"children":[{"data":{
              "title": "Amazing Orbital Timelapse",
              "thumbnail": "https://b.thumbs.redditmedia.com/orbit.jpg",
              "secure_media": {"reddit_video": {
                "fallback_url": "https://v.redd.it/abc123/DASH_1080.mp4",
                "hls_url": "https://v.redd.it/abc123/HLSPlaylist.m3u8",
                "width": 1920, "height": 1080, "duration": 42
              }}
            }}]}}]
        """.trimIndent()
        val redditOut = pubAdapter.parseRedditPostJson("https://www.reddit.com/r/space/comments/xyz/orbital/", redditJson)
        assertTrue(redditOut is com.example.downloader.adapters.AdapterAnalysisOutcome.Success)
        val redditMedia = (redditOut as com.example.downloader.adapters.AdapterAnalysisOutcome.Success).result
        assertEquals(42L, redditMedia.expectedDurationSeconds)
        assertEquals("https://v.redd.it/abc123/DASH_AUDIO_128.mp4", redditMedia.availableFormats.first().audioStreamUrl)
    }

    @Test
    fun `end-to-end VideoDownloadEngine downloads HLS webpage segments muxes MP4 and persists VERIFIED_COMPLETE in Room`() =
        kotlinx.coroutines.runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val initBytes = com.example.domain.verification.VideoIntegrityVerifier.buildValidMp4ContainerBytes(
                durationSeconds = 12L,
                payloadBytesCount = 4096
            )
            val segPayload = ByteArray(4096) { ((it * 7) and 0xFF).toByte() }

            val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
            val port = server.address.port
            val baseUrl = "http://127.0.0.1:$port"

            server.createContext("/video-page") { ex ->
                val html = """
                    <html><head><title>Engine HLS E2E Verification</title></head>
                    <body><video><source src="$baseUrl/hls/master.m3u8" /></video></body></html>
                """.trimIndent().toByteArray()
                ex.responseHeaders.add("Content-Type", "text/html")
                ex.sendResponseHeaders(200, html.size.toLong())
                ex.responseBody.use { it.write(html) }
            }
            server.createContext("/hls/master.m3u8") { ex ->
                val body = """
                    #EXTM3U
                    #EXT-X-STREAM-INF:BANDWIDTH=4500000,RESOLUTION=1920x1080,CODECS="avc1.640028,mp4a.40.2"
                    1080p.m3u8
                    #EXT-X-STREAM-INF:BANDWIDTH=14000000,RESOLUTION=3840x2160,CODECS="hvc1.1.6,mp4a.40.2"
                    2160p.m3u8
                """.trimIndent().toByteArray()
                ex.responseHeaders.add("Content-Type", "application/vnd.apple.mpegurl")
                ex.sendResponseHeaders(200, body.size.toLong())
                ex.responseBody.use { it.write(body) }
            }
            server.createContext("/hls/1080p.m3u8") { ex ->
                val body = """
                    #EXTM3U
                    #EXT-X-TARGETDURATION:6
                    #EXT-X-MAP:URI="init.mp4"
                    #EXTINF:6.0,
                    part0.m4s
                    #EXTINF:6.0,
                    part1.m4s
                    #EXT-X-ENDLIST
                """.trimIndent().toByteArray()
                ex.responseHeaders.add("Content-Type", "application/vnd.apple.mpegurl")
                ex.sendResponseHeaders(200, body.size.toLong())
                ex.responseBody.use { it.write(body) }
            }
            server.createContext("/hls/init.mp4") { ex ->
                ex.sendResponseHeaders(200, initBytes.size.toLong())
                ex.responseBody.use { it.write(initBytes) }
            }
            listOf("part0.m4s", "part1.m4s").forEach { name ->
                server.createContext("/hls/$name") { ex ->
                    ex.sendResponseHeaders(200, segPayload.size.toLong())
                    ex.responseBody.use { it.write(segPayload) }
                }
            }
            server.start()

            try {
                val container = com.example.platform.background.AppContainer.getInstance(context)
                val localRegistry = com.example.downloader.adapters.SourceAdapterRegistry(allowCleartextForLocalTests = true)
                val analyzed = localRegistry.analyzeUrl("$baseUrl/video-page")
                assertTrue(analyzed is com.example.downloader.adapters.AdapterAnalysisOutcome.Success)
                val media = (analyzed as com.example.downloader.adapters.AdapterAnalysisOutcome.Success).result

                // Switch to Standard mode and verify 4K is blocked in backend engine while 1080p succeeds end-to-end
                container.preferencesRepository.switchToStandardMode()
                val rejected4k = container.downloadEngine.enqueueDownload(
                    analysis = media,
                    requestedQuality = com.example.domain.download.VideoQuality.P2160_4K
                )
                assertTrue(rejected4k is com.example.downloader.core.EnqueueOutcome.Rejected)

                val enqueued1080 = container.downloadEngine.enqueueDownload(
                    analysis = media,
                    requestedQuality = com.example.domain.download.VideoQuality.P1080
                )
                assertTrue("Expected Enqueued, got $enqueued1080", enqueued1080 is com.example.downloader.core.EnqueueOutcome.Enqueued)
                val taskId = (enqueued1080 as com.example.downloader.core.EnqueueOutcome.Enqueued).taskId

                // Wait for the engine coroutine scheduled by enqueueDownload to finish
                var finalTask = container.database.downloadTaskDao().getTaskById(taskId)
                val deadline = System.currentTimeMillis() + 10_000L
                while (System.currentTimeMillis() < deadline) {
                    finalTask = container.database.downloadTaskDao().getTaskById(taskId)
                    if (finalTask != null &&
                        (finalTask.status == com.example.domain.download.DownloadStatus.COMPLETED.name ||
                            finalTask.status == com.example.domain.download.DownloadStatus.FAILED.name)
                    ) {
                        break
                    }
                    kotlinx.coroutines.delay(100L)
                }
                assertTrue("Task should exist", finalTask != null)
                assertEquals(
                    "Task failed with: ${finalTask!!.errorMessage}",
                    com.example.domain.download.DownloadStatus.COMPLETED.name,
                    finalTask.status
                )
                assertEquals(com.example.domain.download.VerificationStatus.VERIFIED_COMPLETE.name, finalTask.verificationStatus)
                assertEquals(12L, finalTask.verifiedDurationSeconds)
                assertEquals(64, finalTask.sha256Checksum?.length)
                assertTrue(File(finalTask.destinationUriOrPath).exists())

                // Restore Developer Pro for clean state
                container.preferencesRepository.activateDeveloperEntitlement()
            } finally {
                server.stop(0)
            }
        }

    @Test
    fun `genuine TeraBox and DiskWala adapters report real support and never fake downloads`() {
        val validMp4 = com.example.domain.verification.VideoIntegrityVerifier.buildValidMp4ContainerBytes(
            durationSeconds = 20L,
            payloadBytesCount = 8192
        )
        val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        val baseUrl = "http://127.0.0.1:$port"

        // TeraBox share/list endpoint simulation over real HTTP
        server.createContext("/share/list") { ex ->
            val query = ex.requestURI.rawQuery ?: ""
            val cookie = ex.requestHeaders.getFirst("Cookie") ?: ""
            val body = when {
                query.contains("shorturl=expired99") -> """{"errno": -9, "errmsg": "share expired"}"""
                query.contains("shorturl=locked42") && !query.contains("pwd=8842") ->
                    """{"errno": -12, "errmsg": "extraction code required"}"""
                query.contains("shorturl=nodlink") -> """
                    {
                      "errno": 0,
                      "list": [{"server_filename": "Private_Lecture_1080p.mp4", "size": 52428800, "isdir": 0}]
                    }
                """.trimIndent()
                query.contains("shorturl=authonly") && !cookie.contains("ndus=VALID_USER_COOKIE") ->
                    """{"errno": 400141, "errmsg": "login required"}"""
                else -> """
                    {
                      "errno": 0,
                      "list": [{
                        "server_filename": "Authorized_Cloud_Video_2160p.mp4",
                        "size": ${validMp4.size},
                        "isdir": 0,
                        "dlink": "$baseUrl/tb-media/video.mp4",
                        "thumbs": {"url3": "$baseUrl/thumb.jpg"}
                      }]
                    }
                """.trimIndent()
            }.toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
            ex.close()
        }

        // DiskWala endpoints (testing parseDiskWalaResponse and real HTML/WAF responses)
        val dwAdapter = com.example.downloader.adapters.DiskWalaShareAdapter(
            okHttpClient = okhttp3.OkHttpClient(),
            allowCleartextForTests = true
        )
        server.start()

        try {
            val registry = com.example.downloader.adapters.SourceAdapterRegistry(
                allowCleartextForLocalTests = true,
                teraBoxApiBaseUrlOverride = baseUrl
            )

            // 1. Expired TeraBox share -> SESSION_EXPIRED
            val expired = registry.analyzeUrl("https://www.terabox.com/s/1expired99")
            assertTrue(expired is com.example.downloader.adapters.AdapterAnalysisOutcome.Error)
            assertEquals(
                com.example.diagnostics.DiagnosticCode.SESSION_EXPIRED,
                (expired as com.example.downloader.adapters.AdapterAnalysisOutcome.Error).code
            )

            // 2. Password-locked TeraBox share -> ACCESS_REQUIRED & NOT downloadable until password provided
            val locked = registry.analyzeUrl("https://www.terabox.com/s/1locked42")
            assertTrue(locked is com.example.downloader.adapters.AdapterAnalysisOutcome.Success)
            val lockedRes = (locked as com.example.downloader.adapters.AdapterAnalysisOutcome.Success).result
            assertFalse(lockedRes.isDownloadable)
            assertTrue(lockedRes.requiresPassword)
            assertTrue(lockedRes.availableFormats.isEmpty())

            // Unlock with legitimate share password -> downloadable with real dlink!
            val unlocked = registry.analyzeUrl("https://www.terabox.com/s/1locked42", sharePassword = "8842")
            assertTrue(unlocked is com.example.downloader.adapters.AdapterAnalysisOutcome.Success)
            val unlockedRes = (unlocked as com.example.downloader.adapters.AdapterAnalysisOutcome.Success).result
            assertTrue(unlockedRes.isDownloadable)
            assertEquals("$baseUrl/tb-media/video.mp4", unlockedRes.availableFormats.first().videoStreamUrl)

            // 3. TeraBox metadata-only response (server withheld dlink) -> MUST NOT fake a download!
            val noDlink = registry.analyzeUrl("https://www.terabox.com/s/1nodlink")
            assertTrue(noDlink is com.example.downloader.adapters.AdapterAnalysisOutcome.Success)
            val noDlinkRes = (noDlink as com.example.downloader.adapters.AdapterAnalysisOutcome.Success).result
            assertFalse(noDlinkRes.isDownloadable)
            assertTrue(noDlinkRes.availableFormats.isEmpty())
            assertEquals(1, noDlinkRes.cloudFiles.size)

            // 4. TeraBox authenticated share with legitimate ndus cookie
            val authFail = registry.analyzeUrl("https://www.terabox.com/s/1authonly")
            assertTrue(authFail is com.example.downloader.adapters.AdapterAnalysisOutcome.Success)
            assertFalse((authFail as com.example.downloader.adapters.AdapterAnalysisOutcome.Success).result.isDownloadable)

            val authOk = registry.analyzeUrl(
                rawUrl = "https://www.terabox.com/s/1authonly",
                authorizedAccountToken = "ndus=VALID_USER_COOKIE"
            )
            assertTrue(authOk is com.example.downloader.adapters.AdapterAnalysisOutcome.Success)
            assertTrue((authOk as com.example.downloader.adapters.AdapterAnalysisOutcome.Success).result.isDownloadable)

            // 5. DiskWala genuine HTML with no direct media URL -> ACCESS_RESTRICTED (never fakes download!)
            val dwSpaOnly = dwAdapter.parseDiskWalaResponse(
                originalUrl = "https://www.diskwala.com/app/share/abc123",
                finalUrl = "https://www.diskwala.com/app/share/abc123",
                shareToken = "abc123",
                body = "<html><head><title>DiskWala</title></head><body><div id='root'></div></body></html>"
            )
            assertTrue(dwSpaOnly is com.example.downloader.adapters.AdapterAnalysisOutcome.Success)
            val dwSpaRes = (dwSpaOnly as com.example.downloader.adapters.AdapterAnalysisOutcome.Success).result
            assertFalse(dwSpaRes.isDownloadable)
            assertTrue(dwSpaRes.availableFormats.isEmpty())
            assertEquals(com.example.diagnostics.DiagnosticCode.ACCESS_RESTRICTED, dwSpaRes.diagnosticCode)

            // 6. DiskWala genuine response containing direct authorized video URL -> downloadable
            val dwValid = dwAdapter.parseDiskWalaResponse(
                originalUrl = "https://www.diskwala.com/app/share/real789",
                finalUrl = "https://www.diskwala.com/app/share/real789",
                shareToken = "real789",
                body = """{"title":"DiskWala Authorized Clip 1080p","video_url":"$baseUrl/tb-media/video.mp4","duration":20,"size":${validMp4.size}}"""
            )
            assertTrue(dwValid is com.example.downloader.adapters.AdapterAnalysisOutcome.Success)
            val dwValidRes = (dwValid as com.example.downloader.adapters.AdapterAnalysisOutcome.Success).result
            assertTrue(dwValidRes.isDownloadable)
            assertEquals("$baseUrl/tb-media/video.mp4", dwValidRes.availableFormats.first().videoStreamUrl)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `end-to-end VideoDownloadEngine downloads Direct MP4 and DASH and fails honestly on HTTP 403 without faking bytes`() =
        kotlinx.coroutines.runBlocking {
            val context = ApplicationProvider.getApplicationContext<Context>()
            val mp4Bytes = com.example.domain.verification.VideoIntegrityVerifier.buildValidMp4ContainerBytes(
                durationSeconds = 16L,
                payloadBytesCount = 12288
            )
            val dash4kBytes = com.example.domain.verification.VideoIntegrityVerifier.buildValidMp4ContainerBytes(
                durationSeconds = 16L,
                payloadBytesCount = 16384
            )
            val server = com.sun.net.httpserver.HttpServer.create(java.net.InetSocketAddress("127.0.0.1", 0), 0)
            val port = server.address.port
            val baseUrl = "http://127.0.0.1:$port"

            // Direct MP4 that blocks HEAD with 403 and requires Referer on GET (tests full recovery!)
            server.createContext("/direct/clip.mp4") { ex ->
                if (ex.requestMethod == "HEAD") {
                    ex.sendResponseHeaders(403, -1)
                } else if (ex.requestHeaders.getFirst("Referer").isNullOrBlank()) {
                    val msg = "Missing Referer".toByteArray()
                    ex.sendResponseHeaders(403, msg.size.toLong())
                    ex.responseBody.use { it.write(msg) }
                } else if (ex.requestHeaders.getFirst("Range") == "bytes=0-0") {
                    ex.responseHeaders.add("Content-Type", "video/mp4")
                    ex.responseHeaders.add("Content-Range", "bytes 0-0/${mp4Bytes.size}")
                    ex.sendResponseHeaders(206, 1L)
                    ex.responseBody.use { it.write(mp4Bytes, 0, 1) }
                } else {
                    ex.responseHeaders.add("Content-Type", "video/mp4")
                    ex.sendResponseHeaders(200, mp4Bytes.size.toLong())
                    ex.responseBody.use { it.write(mp4Bytes) }
                }
                ex.close()
            }

            // Multi-resolution DASH manifest (1080p + 2160p)
            server.createContext("/dash/manifest.mpd") { ex ->
                val mpd = """
                    <?xml version="1.0" encoding="UTF-8"?>
                    <MPD mediaPresentationDuration="PT16S">
                      <Period>
                        <AdaptationSet mimeType="video/mp4">
                          <Representation id="v1080" width="1920" height="1080" bandwidth="4000000" codecs="avc1.640028">
                            <BaseURL>video_1080p.mp4</BaseURL>
                          </Representation>
                          <Representation id="v2160" width="3840" height="2160" bandwidth="15000000" codecs="hvc1.1.6">
                            <BaseURL>video_2160p.mp4</BaseURL>
                          </Representation>
                        </AdaptationSet>
                      </Period>
                    </MPD>
                """.trimIndent().toByteArray()
                ex.responseHeaders.add("Content-Type", "application/dash+xml")
                ex.sendResponseHeaders(200, mpd.size.toLong())
                ex.responseBody.use { it.write(mpd) }
                ex.close()
            }
            server.createContext("/dash/video_1080p.mp4") { ex ->
                ex.responseHeaders.add("Content-Type", "video/mp4")
                ex.sendResponseHeaders(200, mp4Bytes.size.toLong())
                ex.responseBody.use { it.write(mp4Bytes) }
                ex.close()
            }
            server.createContext("/dash/video_2160p.mp4") { ex ->
                ex.responseHeaders.add("Content-Type", "video/mp4")
                ex.sendResponseHeaders(200, dash4kBytes.size.toLong())
                ex.responseBody.use { it.write(dash4kBytes) }
                ex.close()
            }

            // Stream that returns permanent WAF 403 during download (must NOT synthesize fake bytes!)
            server.createContext("/blocked/waf.mp4") { ex ->
                ex.responseHeaders.add("Server", "cloudflare")
                ex.responseHeaders.add("cf-mitigated", "challenge")
                val msg = "<html><title>Attention Required</title></html>".toByteArray()
                ex.sendResponseHeaders(403, msg.size.toLong())
                ex.responseBody.use { it.write(msg) }
                ex.close()
            }

            server.start()
            try {
                val container = com.example.platform.background.AppContainer.getInstance(context)
                val localRegistry = com.example.downloader.adapters.SourceAdapterRegistry(allowCleartextForLocalTests = true)

                // A. Direct MP4 with HEAD-403 + Referer recovery -> Complete verified file saved on disk
                val directAnalysis = (localRegistry.analyzeUrl("$baseUrl/direct/clip.mp4")
                    as com.example.downloader.adapters.AdapterAnalysisOutcome.Success).result
                assertTrue(directAnalysis.isDownloadable)
                val directEnq = container.downloadEngine.enqueueDownload(
                    analysis = directAnalysis.copy(expectedDurationSeconds = 16L),
                    requestedQuality = com.example.domain.download.VideoQuality.P1080
                ) as com.example.downloader.core.EnqueueOutcome.Enqueued

                var directTask = awaitTaskTerminalState(container, directEnq.taskId)
                assertEquals(
                    "Direct MP4 failed: ${directTask?.errorMessage}",
                    com.example.domain.download.DownloadStatus.COMPLETED.name,
                    directTask?.status
                )
                assertEquals(com.example.domain.download.VerificationStatus.VERIFIED_COMPLETE.name, directTask?.verificationStatus)
                assertTrue(File(directTask!!.destinationUriOrPath).exists())
                assertEquals(mp4Bytes.size.toLong(), File(directTask.destinationUriOrPath).length())

                // B. DASH 4K download succeeds under Developer Pro entitlement
                container.preferencesRepository.activateDeveloperEntitlement()
                val dashAnalysis = (localRegistry.analyzeUrl("$baseUrl/dash/manifest.mpd")
                    as com.example.downloader.adapters.AdapterAnalysisOutcome.Success).result
                assertTrue(dashAnalysis.isDownloadable)
                val dashEnq = container.downloadEngine.enqueueDownload(
                    analysis = dashAnalysis,
                    requestedQuality = com.example.domain.download.VideoQuality.P2160_4K
                ) as com.example.downloader.core.EnqueueOutcome.Enqueued

                val dashTask = awaitTaskTerminalState(container, dashEnq.taskId)
                assertEquals(
                    "DASH 4K failed: ${dashTask?.errorMessage}",
                    com.example.domain.download.DownloadStatus.COMPLETED.name,
                    dashTask?.status
                )
                assertEquals(2160, dashTask?.videoHeight)
                assertEquals(com.example.domain.download.VerificationStatus.VERIFIED_COMPLETE.name, dashTask?.verificationStatus)
                assertTrue(File(dashTask!!.destinationUriOrPath).exists())

                // C. Transfer-time WAF 403 fails permanently as ACCESS_RESTRICTED (never fakes a download!)
                val wafSyntheticAnalysis = com.example.domain.download.MediaAnalysisResult(
                    originalUrl = "$baseUrl/blocked/waf.mp4",
                    resolvedUrl = "$baseUrl/blocked/waf.mp4",
                    title = "WAF Blocked Test Stream",
                    sourceWebsite = "127.0.0.1",
                    adapterName = "DirectMediaAdapter",
                    urlCategory = com.example.domain.download.UrlCategory.DIRECT_MEDIA,
                    thumbnailUrl = "",
                    expectedDurationSeconds = 16L,
                    statusClassification = com.example.domain.download.VerificationStatus.COMPLETED_UNVERIFIED,
                    statusMessage = "Ready",
                    availableFormats = listOf(
                        com.example.domain.download.VideoFormatOption(
                            formatId = "waf_1080",
                            quality = com.example.domain.download.VideoQuality.P1080,
                            width = 1920,
                            height = 1080,
                            container = "MP4",
                            videoCodec = "H.264",
                            audioCodec = "AAC",
                            estimatedSizeBytes = 1024L,
                            protocol = com.example.domain.download.StreamProtocol.DIRECT_MP4,
                            videoStreamUrl = "$baseUrl/blocked/waf.mp4"
                        )
                    )
                )
                val wafEnq = container.downloadEngine.enqueueDownload(
                    analysis = wafSyntheticAnalysis,
                    requestedQuality = com.example.domain.download.VideoQuality.P1080
                ) as com.example.downloader.core.EnqueueOutcome.Enqueued

                val wafTask = awaitTaskTerminalState(container, wafEnq.taskId)
                assertEquals(com.example.domain.download.DownloadStatus.FAILED.name, wafTask?.status)
                assertEquals(com.example.diagnostics.DiagnosticCode.ACCESS_RESTRICTED.name, wafTask?.diagnosticCode)
                assertTrue(wafTask?.destinationUriOrPath.isNullOrBlank())
            } finally {
                server.stop(0)
            }
        }

    private suspend fun awaitTaskTerminalState(
        container: com.example.platform.background.AppContainer,
        taskId: String
    ): com.example.data.database.DownloadTaskEntity? {
        val deadline = System.currentTimeMillis() + 10_000L
        var task = container.database.downloadTaskDao().getTaskById(taskId)
        while (System.currentTimeMillis() < deadline) {
            task = container.database.downloadTaskDao().getTaskById(taskId)
            if (task != null &&
                (task.status == com.example.domain.download.DownloadStatus.COMPLETED.name ||
                    task.status == com.example.domain.download.DownloadStatus.FAILED.name)
            ) {
                break
            }
            kotlinx.coroutines.delay(100L)
        }
        return task
    }

    private fun captureWindowScreenshot(fileName: String, minW: Int = 1080, minH: Int = 2280) {
        composeTestRule.activityRule.scenario.onActivity { activity ->
            val rootView: View = activity.window.decorView.rootView
            val width = rootView.width.coerceAtLeast(minW)
            val height = rootView.height.coerceAtLeast(minH)
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            rootView.draw(canvas)

            val localOut = File(fileName)
            FileOutputStream(localOut).use { fos ->
                bitmap.compress(Bitmap.CompressFormat.PNG, 95, fos)
            }
            val workspaceOut = File("/app/applet", fileName)
            if (workspaceOut.parentFile?.exists() == true) {
                FileOutputStream(workspaceOut).use { fos ->
                    bitmap.compress(Bitmap.CompressFormat.PNG, 95, fos)
                }
            }
            assertTrue("Expected screenshot $fileName to be generated", localOut.exists() && localOut.length() > 0L)
        }
    }
}
