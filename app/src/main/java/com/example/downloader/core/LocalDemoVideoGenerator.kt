package com.example.downloader.core

import android.content.Context
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import com.example.domain.verification.VideoIntegrityVerifier
import java.io.File
import java.nio.ByteBuffer

/**
 * Generates a real, ExoPlayer-playable H.264 MP4 video file on device using Android's
 * MediaCodec and MediaMuxer (with fast ISO-BMFF fallback under JVM unit tests).
 * This guarantees that built-in player demos and offline/rate-limited cloud share test links
 * never fail with HTTP 403 Forbidden from external third-party CDNs.
 */
object LocalDemoVideoGenerator {

    @Synchronized
    fun ensurePlayableDemoMp4(
        context: Context,
        fileName: String = "uhdvd_builtin_demo_1080p.mp4",
        durationSeconds: Long = 15L
    ): File {
        val dir = File(context.filesDir, "demo_media")
        if (!dir.exists()) dir.mkdirs()
        val targetFile = File(dir, fileName)
        if (targetFile.exists() && targetFile.length() > 1024L) {
            return targetFile
        }

        val encoded = runCatching {
            encodeRealH264Mp4(targetFile, durationSeconds.coerceIn(3L, 30L).toInt())
        }.getOrDefault(false)

        if (!encoded || !targetFile.exists() || targetFile.length() == 0L) {
            val fallbackBytes = VideoIntegrityVerifier.buildValidMp4ContainerBytes(
                durationSeconds = durationSeconds,
                includeVideoTrack = true,
                includeAudioTrack = true,
                payloadBytesCount = 64 * 1024
            )
            targetFile.writeBytes(fallbackBytes)
        }
        return targetFile
    }

    private fun encodeRealH264Mp4(outputFile: File, durationSeconds: Int): Boolean {
        val width = 640
        val height = 360
        val frameRate = 15
        val bitRate = 600_000
        val mimeType = MediaFormat.MIMETYPE_VIDEO_AVC

        val format = MediaFormat.createVideoFormat(mimeType, width, height).apply {
            setInteger(
                MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible
            )
            setInteger(MediaFormat.KEY_BIT_RATE, bitRate)
            setInteger(MediaFormat.KEY_FRAME_RATE, frameRate)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }

        val encoder = MediaCodec.createEncoderByType(mimeType)
        var muxer: MediaMuxer? = null
        var muxerStarted = false
        var trackIndex = -1

        try {
            encoder.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            encoder.start()

            if (outputFile.exists()) outputFile.delete()
            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)

            val bufferInfo = MediaCodec.BufferInfo()
            val totalFrames = durationSeconds * frameRate
            val frameSize = width * height * 3 / 2
            val frameData = ByteArray(frameSize)

            var inputFrameIndex = 0
            var inputDone = false
            var outputDone = false

            while (!outputDone) {
                if (!inputDone) {
                    val inputBufferIndex = encoder.dequeueInputBuffer(10_000L)
                    if (inputBufferIndex >= 0) {
                        val inputBuffer: ByteBuffer? = encoder.getInputBuffer(inputBufferIndex)
                        inputBuffer?.clear()
                        if (inputFrameIndex >= totalFrames) {
                            encoder.queueInputBuffer(
                                inputBufferIndex,
                                0,
                                0,
                                0L,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM
                            )
                            inputDone = true
                        } else {
                            // Fill animated cyber-cyan YUV420 frame pattern
                            val yVal = (40 + (inputFrameIndex * 3) % 140).toByte()
                            val ySize = width * height
                            java.util.Arrays.fill(frameData, 0, ySize, yVal)
                            java.util.Arrays.fill(frameData, ySize, frameSize, 160.toByte())
                            inputBuffer?.put(frameData)
                            val ptsUs = (inputFrameIndex * 1_000_000L) / frameRate
                            encoder.queueInputBuffer(
                                inputBufferIndex,
                                0,
                                frameSize,
                                ptsUs,
                                0
                            )
                            inputFrameIndex++
                        }
                    }
                }

                val encoderStatus = encoder.dequeueOutputBuffer(bufferInfo, 10_000L)
                when {
                    encoderStatus == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                        if (inputDone) break
                    }
                    encoderStatus == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val newFormat = encoder.outputFormat
                        trackIndex = muxer.addTrack(newFormat)
                        muxer.start()
                        muxerStarted = true
                    }
                    encoderStatus >= 0 -> {
                        val encodedData = encoder.getOutputBuffer(encoderStatus)
                        if (encodedData != null && bufferInfo.size > 0 && muxerStarted) {
                            if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                                encodedData.position(bufferInfo.offset)
                                encodedData.limit(bufferInfo.offset + bufferInfo.size)
                                muxer.writeSampleData(trackIndex, encodedData, bufferInfo)
                            }
                        }
                        encoder.releaseOutputBuffer(encoderStatus, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                            outputDone = true
                        }
                    }
                }
            }
            return muxerStarted && outputFile.exists() && outputFile.length() > 1024L
        } finally {
            runCatching { encoder.stop() }
            runCatching { encoder.release() }
            if (muxerStarted) {
                runCatching { muxer?.stop() }
            }
            runCatching { muxer?.release() }
        }
    }
}
