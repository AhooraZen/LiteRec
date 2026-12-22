package com.ahoura.literec.compressor

import android.content.ContentValues
import android.content.Context
import android.graphics.SurfaceTexture
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import android.net.Uri
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.opengl.Matrix
import android.os.Build
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.view.Surface
import com.ahoura.literec.config.BitrateMode
import com.ahoura.literec.config.CompressorAudioMode
import com.ahoura.literec.config.VideoCodec
import com.ahoura.literec.core.NativeCore
import com.ahoura.literec.encoder.HardwareEncoderSelector
import com.ahoura.literec.util.RecordingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

data class VideoInfo(
    val uri: Uri,
    val displayName: String,
    val sizeBytes: Long,
    val durationMs: Long,
    val width: Int,
    val height: Int,
    val fps: Int,
    val videoMime: String,
    val audioMime: String?,
    val audioBitrateBps: Int
)

data class CompressorOptions(
    val codec: VideoCodec = VideoCodec.HEVC,
    val resolutionScale: Float = 1.0f,
    val targetFps: Int = 0,
    val targetSizeMb: Float? = null,
    val customBitrateBps: Int? = null,
    val iFrameIntervalSec: Int = 10,
    val audioMode: CompressorAudioMode = CompressorAudioMode.KEEP,
    val audioBitrateBps: Int = 128_000
)

class VideoCompressorEngine {

    private val cancelled = AtomicBoolean(false)

    fun cancel() {
        cancelled.set(true)
    }

    fun probe(context: Context, uri: Uri): VideoInfo? {
        return runCatching {
            val resolver = context.contentResolver
            var displayName = "video.mp4"
            var sizeBytes = 0L
            resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (nameIdx >= 0 && !cursor.isNull(nameIdx)) displayName = cursor.getString(nameIdx)
                        if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) sizeBytes = cursor.getLong(sizeIdx)
                    }
                }
            // Prefer actual FD statSize because MediaStore SIZE can lag right after muxer.stop().
            runCatching {
                resolver.openFileDescriptor(uri, "r")?.use { pfd ->
                    if (pfd.statSize > 0L) sizeBytes = pfd.statSize
                }
            }

            val extractor = MediaExtractor()
            extractor.setDataSource(context, uri, null)
            var videoMime = "video/avc"
            var width = 0
            var height = 0
            var fps = 30
            var durationUs = 0L
            var audioMime: String? = null
            var audioBitrate = 128_000

            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("video/") && width == 0) {
                    videoMime = mime
                    width = fmt.getIntegerOrDefault(MediaFormat.KEY_WIDTH, 0)
                    height = fmt.getIntegerOrDefault(MediaFormat.KEY_HEIGHT, 0)
                    fps = fmt.getIntegerOrDefault(MediaFormat.KEY_FRAME_RATE, 30).coerceIn(1, 120)
                    durationUs = fmt.getLongOrDefault(MediaFormat.KEY_DURATION, 0L)
                } else if (mime.startsWith("audio/") && audioMime == null) {
                    audioMime = mime
                    audioBitrate = fmt.getIntegerOrDefault(MediaFormat.KEY_BIT_RATE, 128_000)
                }
            }
            extractor.release()

            val mmr = MediaMetadataRetriever()
            runCatching {
                mmr.setDataSource(context, uri)
                if (durationUs <= 0L) {
                    val durMs = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                    durationUs = durMs * 1000L
                }
                if (width <= 0 || height <= 0) {
                    width = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 720
                    height = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 1280
                }
                val rot = mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                if (rot == 90 || rot == 270) {
                    val tmp = width
                    width = height
                    height = tmp
                }
            }
            runCatching { mmr.release() }

            VideoInfo(
                uri = uri,
                displayName = displayName,
                sizeBytes = sizeBytes,
                durationMs = (durationUs / 1000L).coerceAtLeast(0L),
                width = width,
                height = height,
                fps = fps,
                videoMime = videoMime,
                audioMime = audioMime,
                audioBitrateBps = audioBitrate
            )
        }.getOrNull()
    }

    suspend fun compress(
        context: Context,
        inputUri: Uri,
        options: CompressorOptions,
        onProgress: (Float) -> Unit
    ): Result<Uri> = withContext(Dispatchers.IO) {
        cancelled.set(false)
        var outputUri: Uri? = null
        runCatching {
            val info = probe(context, inputUri) ?: error("Unable to inspect source video")
            val scale = options.resolutionScale.coerceIn(0.25f, 1.0f)
            var outW = NativeCore.alignDimension((info.width * scale).roundToInt(), 16)
            var outH = NativeCore.alignDimension((info.height * scale).roundToInt(), 16)
            val outFps = (if (options.targetFps > 0) options.targetFps else info.fps).coerceIn(15, 60)

            val hasAudio = info.audioMime != null && options.audioMode != CompressorAudioMode.STRIP
            val audioBps = if (hasAudio) {
                if (options.audioMode == CompressorAudioMode.KEEP) info.audioBitrateBps else options.audioBitrateBps
            } else 0

            var targetVideoBps = when {
                options.customBitrateBps != null && options.customBitrateBps > 0 ->
                    options.customBitrateBps
                options.targetSizeMb != null && options.targetSizeMb > 0f && info.durationMs > 0L -> {
                    val targetBytes = (options.targetSizeMb * 1024f * 1024f).toLong()
                    NativeCore.solveCompressorBitrate(
                        durationMs = info.durationMs,
                        targetBytes = targetBytes,
                        audioBps = audioBps,
                        width = outW,
                        height = outH,
                        fps = outFps,
                        codecId = options.codec.codecId
                    )
                }
                else -> NativeCore.estimateBitrateBps(
                    width = outW,
                    height = outH,
                    fps = outFps,
                    codecId = options.codec.codecId,
                    qualityLevel = 1
                )
            }

            // Smart BPP floor for target-size / auto post-process: if target bitrate would
            // starve motion into blocky macroblocks, downscale first and clamp as a last resort.
            if (options.customBitrateBps == null) {
                val minBpp = if (options.codec == VideoCodec.HEVC) 0.024 else 0.042
                fun minSafeBps(w: Int, h: Int): Int =
                    (w.toDouble() * h.toDouble() * outFps.toDouble() * minBpp).roundToInt()
                val stepScales = listOf(0.85f, 0.72f, 0.60f)
                var step = 0
                while (targetVideoBps < minSafeBps(outW, outH) && step < stepScales.size) {
                    val nextScale = scale * stepScales[step++]
                    val candW = NativeCore.alignDimension((info.width * nextScale).roundToInt(), 16)
                    val candH = NativeCore.alignDimension((info.height * nextScale).roundToInt(), 16)
                    if (kotlin.math.min(candW, candH) < 384) break
                    outW = candW
                    outH = candH
                }
                val floor = minSafeBps(outW, outH)
                if (targetVideoBps < floor) {
                    targetVideoBps = floor
                }
            }

            val encoderInfo = HardwareEncoderSelector.findBestEncoder(options.codec)
                ?: error("No compatible encoder found for ${options.codec.displayLabel}")

            val (uri, pfd) = createOutputEntry(context, info.displayName)
            outputUri = uri

            val extractor = MediaExtractor()
            extractor.setDataSource(context, inputUri, null)

            var videoTrack = -1
            var audioTrack = -1
            var videoFormat: MediaFormat? = null
            var audioFormat: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("video/") && videoTrack < 0) {
                    videoTrack = i
                    videoFormat = fmt
                } else if (mime.startsWith("audio/") && audioTrack < 0 && hasAudio) {
                    audioTrack = i
                    audioFormat = fmt
                }
            }
            if (videoTrack < 0 || videoFormat == null) error("No video track found")

            val muxer = MediaMuxer(pfd.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            var decoder: MediaCodec? = null
            var encoder: MediaCodec? = null
            var eglSurface: EglInputSurface? = null
            var outputTex: GlOutputTexture? = null

            try {
                encoder = createConfiguredEncoder(
                    encoderInfo = encoderInfo,
                    codec = options.codec,
                    width = outW,
                    height = outH,
                    fps = outFps,
                    bitrateBps = targetVideoBps,
                    iFrameIntervalSec = options.iFrameIntervalSec
                )
                val encInputSurface = encoder.createInputSurface()
                eglSurface = EglInputSurface(encInputSurface)
                eglSurface.makeCurrent()
                outputTex = GlOutputTexture()
                encoder.start()
                HardwareEncoderSelector.applyTargetBitrate(encoder, targetVideoBps, BitrateMode.CBR)

                val decMime = videoFormat.getString(MediaFormat.KEY_MIME) ?: "video/avc"
                decoder = MediaCodec.createDecoderByType(decMime)
                decoder.configure(videoFormat, outputTex.surface, null, 0)
                decoder.start()

                extractor.selectTrack(videoTrack)
                val decInfo = MediaCodec.BufferInfo()
                val encInfo = MediaCodec.BufferInfo()
                var muxerVideoTrack = -1
                var muxerAudioTrack = -1
                var muxerStarted = false
                var inputDone = false
                var decoderDone = false
                var encoderDone = false
                val durationUs = (info.durationMs * 1000L).coerceAtLeast(1L)
                val minFrameIntervalUs = if (options.targetFps > 0) {
                    (1_000_000L / outFps)
                } else 0L
                var lastRenderedPtsUs = -minFrameIntervalUs

                while (!encoderDone) {
                    if (cancelled.get()) error("Compression cancelled")

                    if (!inputDone) {
                        val inIdx = decoder.dequeueInputBuffer(10_000)
                        if (inIdx >= 0) {
                            val inBuf = decoder.getInputBuffer(inIdx)!!
                            val sampleSize = extractor.readSampleData(inBuf, 0)
                            if (sampleSize < 0) {
                                decoder.queueInputBuffer(
                                    inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                )
                                inputDone = true
                            } else {
                                decoder.queueInputBuffer(
                                    inIdx, 0, sampleSize, extractor.sampleTime, 0
                                )
                                extractor.advance()
                            }
                        }
                    }

                    // Drain encoder output
                    while (true) {
                        val encOutIdx = encoder.dequeueOutputBuffer(encInfo, 0)
                        when {
                            encOutIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> break
                            encOutIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                                if (muxerVideoTrack < 0) {
                                    muxerVideoTrack = muxer.addTrack(encoder.outputFormat)
                                    if (audioTrack >= 0 && audioFormat != null) {
                                        muxerAudioTrack = muxer.addTrack(audioFormat)
                                    }
                                    muxer.start()
                                    muxerStarted = true
                                }
                            }
                            encOutIdx >= 0 -> {
                                val outBuf = encoder.getOutputBuffer(encOutIdx)
                                if (outBuf != null && encInfo.size > 0 &&
                                    (encInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 &&
                                    muxerStarted
                                ) {
                                    outBuf.position(encInfo.offset)
                                    outBuf.limit(encInfo.offset + encInfo.size)
                                    muxer.writeSampleData(muxerVideoTrack, outBuf, encInfo)
                                    val p = (encInfo.presentationTimeUs.toFloat() / durationUs.toFloat())
                                        .coerceIn(0f, 0.96f)
                                    onProgress(p)
                                }
                                encoder.releaseOutputBuffer(encOutIdx, false)
                                if ((encInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                    encoderDone = true
                                    break
                                }
                            }
                        }
                    }

                    // Drain decoder output -> GL render -> encoder input surface
                    if (!decoderDone) {
                        val decOutIdx = decoder.dequeueOutputBuffer(decInfo, 10_000)
                        if (decOutIdx >= 0) {
                            val isEos = (decInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0
                            val shouldRender = decInfo.size > 0 &&
                                (minFrameIntervalUs == 0L ||
                                    decInfo.presentationTimeUs - lastRenderedPtsUs >= minFrameIntervalUs - 2_000L)
                            decoder.releaseOutputBuffer(decOutIdx, shouldRender)
                            if (shouldRender) {
                                lastRenderedPtsUs = decInfo.presentationTimeUs
                                if (outputTex.awaitNewFrame()) {
                                    outputTex.drawFrame(outW, outH)
                                    eglSurface.setPresentationTime(decInfo.presentationTimeUs * 1000L)
                                    eglSurface.swapBuffers()
                                }
                            }
                            if (isEos) {
                                decoderDone = true
                                encoder.signalEndOfInputStream()
                            }
                        }
                    }
                }

                // Copy audio track directly if enabled (fast, lossless, zero re-encode overhead).
                if (muxerStarted && audioTrack >= 0 && muxerAudioTrack >= 0 && !cancelled.get()) {
                    copyAudioTrack(context, inputUri, audioTrack, muxer, muxerAudioTrack)
                }

                onProgress(1.0f)
                muxer.stop()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val cv = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
                    context.contentResolver.update(uri, cv, null, null)
                }
                val outBytes = runCatching { pfd.statSize }.getOrDefault(0L)
                if (info.sizeBytes > 0L && outBytes >= info.sizeBytes) {
                    runCatching { context.contentResolver.delete(uri, null, null) }
                    outputUri = null
                    error("Output was not smaller than source; original kept")
                }
                uri
            } finally {
                runCatching { decoder?.stop() }
                runCatching { decoder?.release() }
                runCatching { encoder?.stop() }
                runCatching { encoder?.release() }
                runCatching { outputTex?.release() }
                runCatching { eglSurface?.release() }
                runCatching { muxer.release() }
                runCatching { extractor.release() }
                runCatching { pfd.close() }
            }
        }.onFailure {
            outputUri?.let { uri ->
                runCatching { context.contentResolver.delete(uri, null, null) }
            }
        }
    }

    private fun copyAudioTrack(
        context: Context,
        inputUri: Uri,
        audioTrack: Int,
        muxer: MediaMuxer,
        muxerAudioTrack: Int
    ) {
        val audioExtractor = MediaExtractor()
        try {
            audioExtractor.setDataSource(context, inputUri, null)
            audioExtractor.selectTrack(audioTrack)
            val buffer = ByteBuffer.allocateDirect(256 * 1024)
            val info = MediaCodec.BufferInfo()
            while (!cancelled.get()) {
                buffer.clear()
                val size = audioExtractor.readSampleData(buffer, 0)
                if (size < 0) break
                info.offset = 0
                info.size = size
                info.presentationTimeUs = audioExtractor.sampleTime.coerceAtLeast(0L)
                info.flags = audioExtractor.sampleFlags
                runCatching { muxer.writeSampleData(muxerAudioTrack, buffer, info) }
                audioExtractor.advance()
            }
        } finally {
            runCatching { audioExtractor.release() }
        }
    }

    private fun createConfiguredEncoder(
        encoderInfo: com.ahoura.literec.encoder.EncoderInfo,
        codec: VideoCodec,
        width: Int,
        height: Int,
        fps: Int,
        bitrateBps: Int,
        iFrameIntervalSec: Int
    ): MediaCodec {
        val enc = MediaCodec.createByCodecName(encoderInfo.name)
        // Use CBR to bypass Android 12+ VQApply (libmediaformatshaper), which otherwise
        // silently inflates low VBR bitrates and makes compressed files bigger than source.
        val tuned = HardwareEncoderSelector.configureVideoFormat(
            encoder = encoderInfo,
            codec = codec,
            width = width,
            height = height,
            fps = fps,
            bitrateBps = bitrateBps,
            bitrateMode = BitrateMode.CBR,
            iFrameIntervalSec = iFrameIntervalSec,
            safeFallback = false,
            isOfflinePostProcess = true
        )
        return try {
            enc.configure(tuned, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            enc
        } catch (_: Throwable) {
            val safe = HardwareEncoderSelector.configureVideoFormat(
                encoder = encoderInfo,
                codec = codec,
                width = width,
                height = height,
                fps = fps,
                bitrateBps = bitrateBps,
                bitrateMode = BitrateMode.CBR,
                iFrameIntervalSec = iFrameIntervalSec,
                safeFallback = true
            )
            enc.reset()
            enc.configure(safe, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            enc
        }
    }

    private fun createOutputEntry(context: Context, sourceName: String): Pair<Uri, android.os.ParcelFileDescriptor> {
        val base = sourceName.substringBeforeLast('.').replace(Regex("""[^\w\-]"""), "_").take(28)
        val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val name = "Compressed_${base}_$ts.mp4"
        val cv = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                put(MediaStore.Video.Media.RELATIVE_PATH, RecordingsRepository.RELATIVE_DIR)
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
        }
        val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        } else {
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        }
        val uri = context.contentResolver.insert(collection, cv)
            ?: error("Unable to create compressed video entry")
        val pfd = context.contentResolver.openFileDescriptor(uri, "rw")
            ?: error("Unable to open output file descriptor")
        return uri to pfd
    }

    private fun MediaFormat.getIntegerOrDefault(key: String, default: Int): Int =
        if (containsKey(key)) runCatching { getInteger(key) }.getOrDefault(default) else default

    private fun MediaFormat.getLongOrDefault(key: String, default: Long): Long =
        if (containsKey(key)) runCatching { getLong(key) }.getOrDefault(default) else default

    private class EglInputSurface(surface: Surface) {
        private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
        private var context: EGLContext = EGL14.EGL_NO_CONTEXT
        private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE

        init {
            display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            val version = IntArray(2)
            EGL14.eglInitialize(display, version, 0, version, 1)

            val attribList = intArrayOf(
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGLExt.EGL_RECORDABLE_ANDROID, 1,
                EGL14.EGL_NONE
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val numConfigs = IntArray(1)
            EGL14.eglChooseConfig(display, attribList, 0, configs, 0, 1, numConfigs, 0)
            val ctxAttribs = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
            context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
            val surfaceAttribs = intArrayOf(EGL14.EGL_NONE)
            eglSurface = EGL14.eglCreateWindowSurface(display, configs[0], surface, surfaceAttribs, 0)
        }

        fun makeCurrent() {
            EGL14.eglMakeCurrent(display, eglSurface, eglSurface, context)
        }

        fun setPresentationTime(ns: Long) {
            EGLExt.eglPresentationTimeANDROID(display, eglSurface, ns)
        }

        fun swapBuffers() {
            EGL14.eglSwapBuffers(display, eglSurface)
        }

        fun release() {
            if (display != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                EGL14.eglDestroySurface(display, eglSurface)
                EGL14.eglDestroyContext(display, context)
                EGL14.eglReleaseThread()
                EGL14.eglTerminate(display)
            }
            display = EGL14.EGL_NO_DISPLAY
            context = EGL14.EGL_NO_CONTEXT
            eglSurface = EGL14.EGL_NO_SURFACE
        }
    }

    private class GlOutputTexture : SurfaceTexture.OnFrameAvailableListener {
        private val frameLock = Object()
        private var frameAvailable = false
        private val textureId: Int
        private val surfaceTexture: SurfaceTexture
        val surface: Surface
        private val program: Int
        private val stMatrix = FloatArray(16)
        private val mvpMatrix = FloatArray(16)
        private val vertexBuffer: FloatBuffer

        init {
            val coords = floatArrayOf(
                -1f, -1f, 0f, 0f,
                1f, -1f, 1f, 0f,
                -1f, 1f, 0f, 1f,
                1f, 1f, 1f, 1f
            )
            vertexBuffer = ByteBuffer.allocateDirect(coords.size * 4)
                .order(ByteOrder.nativeOrder())
                .asFloatBuffer()
                .apply {
                    put(coords)
                    position(0)
                }
            Matrix.setIdentityM(mvpMatrix, 0)

            val textures = IntArray(1)
            GLES20.glGenTextures(1, textures, 0)
            textureId = textures[0]
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

            program = buildProgram()
            surfaceTexture = SurfaceTexture(textureId)
            surfaceTexture.setOnFrameAvailableListener(this)
            surface = Surface(surfaceTexture)
        }

        override fun onFrameAvailable(st: SurfaceTexture?) {
            synchronized(frameLock) {
                frameAvailable = true
                frameLock.notifyAll()
            }
        }

        fun awaitNewFrame(timeoutMs: Long = 2500L): Boolean {
            synchronized(frameLock) {
                val deadline = System.currentTimeMillis() + timeoutMs
                while (!frameAvailable) {
                    val remain = deadline - System.currentTimeMillis()
                    if (remain <= 0L) return false
                    frameLock.wait(remain)
                }
                frameAvailable = false
            }
            surfaceTexture.updateTexImage()
            return true
        }

        fun drawFrame(width: Int, height: Int) {
            surfaceTexture.getTransformMatrix(stMatrix)
            GLES20.glViewport(0, 0, width, height)
            GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
            GLES20.glUseProgram(program)

            val posLoc = GLES20.glGetAttribLocation(program, "aPosition")
            val texLoc = GLES20.glGetAttribLocation(program, "aTexCoord")
            val mvpLoc = GLES20.glGetUniformLocation(program, "uMvpMatrix")
            val stLoc = GLES20.glGetUniformLocation(program, "uStMatrix")

            vertexBuffer.position(0)
            GLES20.glEnableVertexAttribArray(posLoc)
            GLES20.glVertexAttribPointer(posLoc, 2, GLES20.GL_FLOAT, false, 16, vertexBuffer)

            vertexBuffer.position(2)
            GLES20.glEnableVertexAttribArray(texLoc)
            GLES20.glVertexAttribPointer(texLoc, 2, GLES20.GL_FLOAT, false, 16, vertexBuffer)

            GLES20.glUniformMatrix4fv(mvpLoc, 1, false, mvpMatrix, 0)
            GLES20.glUniformMatrix4fv(stLoc, 1, false, stMatrix, 0)

            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, textureId)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
        }

        fun release() {
            runCatching { surface.release() }
            runCatching { surfaceTexture.release() }
            runCatching { GLES20.glDeleteProgram(program) }
        }

        private fun buildProgram(): Int {
            val vs = compileShader(
                GLES20.GL_VERTEX_SHADER,
                """
                uniform mat4 uMvpMatrix;
                uniform mat4 uStMatrix;
                attribute vec4 aPosition;
                attribute vec4 aTexCoord;
                varying vec2 vTexCoord;
                void main() {
                    gl_Position = uMvpMatrix * aPosition;
                    vTexCoord = (uStMatrix * aTexCoord).xy;
                }
                """.trimIndent()
            )
            val fs = compileShader(
                GLES20.GL_FRAGMENT_SHADER,
                """
                #extension GL_OES_EGL_image_external : require
                precision mediump float;
                varying vec2 vTexCoord;
                uniform samplerExternalOES sTexture;
                void main() {
                    gl_FragColor = texture2D(sTexture, vTexCoord);
                }
                """.trimIndent()
            )
            return GLES20.glCreateProgram().also { prog ->
                GLES20.glAttachShader(prog, vs)
                GLES20.glAttachShader(prog, fs)
                GLES20.glLinkProgram(prog)
            }
        }

        private fun compileShader(type: Int, src: String): Int {
            return GLES20.glCreateShader(type).also { shader ->
                GLES20.glShaderSource(shader, src)
                GLES20.glCompileShader(shader)
            }
        }
    }
}
