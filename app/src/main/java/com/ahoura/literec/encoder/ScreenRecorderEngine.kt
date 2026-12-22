package com.ahoura.literec.encoder

import android.content.ContentValues
import android.content.Context
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.projection.MediaProjection
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.ParcelFileDescriptor
import android.os.Process
import android.provider.MediaStore
import android.view.Surface
import kotlin.concurrent.thread
import com.ahoura.literec.config.AudioSource
import com.ahoura.literec.config.RecordConfig
import com.ahoura.literec.util.DisplayInfoHelper
import com.ahoura.literec.util.RecordingsRepository
import java.nio.ByteBuffer
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

class MuxerCoordinator(
    private val muxer: MediaMuxer,
    private val expectedTracks: Int
) {
    private val lock = Any()
    private var addedTracks = 0
    @Volatile
    var isStarted: Boolean = false
        private set

    private val _bytesWritten = AtomicLong(0L)
    val bytesWritten: Long get() = _bytesWritten.get()

    private val pendingSamples = mutableListOf<PendingSample>()
    private var lastVideoPtsUs = -1L
    private var lastAudioPtsUs = -1L
    private var videoTrack = -1
    private var audioTrack = -1

    private class PendingSample(
        val isVideo: Boolean,
        val data: ByteBuffer,
        val info: MediaCodec.BufferInfo
    )

    fun addTrack(format: MediaFormat, isVideo: Boolean): Int {
        synchronized(lock) {
            val idx = muxer.addTrack(format)
            if (isVideo) videoTrack = idx else audioTrack = idx
            addedTracks++
            if (addedTracks >= expectedTracks && !isStarted) {
                muxer.start()
                isStarted = true
                flushPendingLocked()
            }
            return idx
        }
    }

    fun writeSampleData(trackIndex: Int, buffer: ByteBuffer, info: MediaCodec.BufferInfo) {
        synchronized(lock) {
            val isVideo = trackIndex == videoTrack
            if (!isStarted) {
                val copy = ByteBuffer.allocateDirect(info.size)
                val dup = buffer.duplicate()
                dup.position(info.offset)
                dup.limit(info.offset + info.size)
                copy.put(dup)
                copy.flip()
                val infoCopy = MediaCodec.BufferInfo().apply {
                    set(0, info.size, info.presentationTimeUs, info.flags)
                }
                pendingSamples += PendingSample(isVideo, copy, infoCopy)
                return
            }

            // Guarantee strictly monotonic PTS per track so MediaMuxer never aborts on resume.
            var pts = info.presentationTimeUs
            if (isVideo) {
                if (pts <= lastVideoPtsUs) pts = lastVideoPtsUs + 1_000L
                lastVideoPtsUs = pts
            } else {
                if (pts <= lastAudioPtsUs) pts = lastAudioPtsUs + 1_000L
                lastAudioPtsUs = pts
            }
            info.presentationTimeUs = pts

            runCatching {
                muxer.writeSampleData(trackIndex, buffer, info)
                _bytesWritten.addAndGet(info.size.toLong())
            }
        }
    }

    private fun flushPendingLocked() {
        for (sample in pendingSamples) {
            val idx = if (sample.isVideo) videoTrack else audioTrack
            if (idx >= 0) {
                runCatching {
                    muxer.writeSampleData(idx, sample.data, sample.info)
                    _bytesWritten.addAndGet(sample.info.size.toLong())
                }
            }
        }
        pendingSamples.clear()
    }

    fun stopAndRelease(): Boolean {
        synchronized(lock) {
            pendingSamples.clear()
            var ok = false
            if (isStarted) {
                ok = runCatching {
                    muxer.stop()
                    true
                }.getOrDefault(false)
                isStarted = false
            }
            runCatching { muxer.release() }
            return ok
        }
    }
}

class ScreenRecorderEngine(
    private val context: Context,
    private val mediaProjection: MediaProjection,
    private val config: RecordConfig,
    private val onStatsUpdate: (bytesWritten: Long, elapsedMs: Long, encoderName: String) -> Unit,
    private val onError: (String) -> Unit,
    private val onProjectionStopped: () -> Unit
) {
    private var handlerThread: HandlerThread? = null
    private var handler: Handler? = null
    private var drainThread: Thread? = null
    private var videoEncoder: MediaCodec? = null
    private var inputSurface: Surface? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var muxerCoordinator: MuxerCoordinator? = null
    private var audioEngine: AudioCaptureEngine? = null
    private var outputUri: Uri? = null
    private var outputPfd: ParcelFileDescriptor? = null

    private var videoTrackIndex = -1
    private var silentAudioTrackIndex = -1
    private var silentAudioFrameCount = 0L
    private val silentAudioBuf: ByteBuffer = ByteBuffer.allocateDirect(SILENT_AAC_FRAME.size).apply {
        put(SILENT_AAC_FRAME)
        flip()
    }
    private val silentAudioInfo = MediaCodec.BufferInfo()
    private var activeEncoderName = ""

    private val running = AtomicBoolean(false)
    private val paused = AtomicBoolean(false)
    private val pausedStartNs = AtomicLong(0L)
    private val pausedTotalUs = AtomicLong(0L)
    private var startNs = 0L
    private var firstPtsUs = -1L

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            onProjectionStopped()
        }
    }

    private val virtualDisplayCallback = object : VirtualDisplay.Callback() {
        override fun onPaused() {}
        override fun onResumed() {}
        override fun onStopped() {}
    }

    fun start(): Result<Uri> = runCatching {
        val effectiveMode = if (config.recordNativeThenScale &&
            DisplayInfoHelper.targetShortSide(config.resolutionMode) != null
        ) {
            com.ahoura.literec.config.ResolutionMode.OVERRIDE
        } else {
            config.resolutionMode
        }
        val dims = DisplayInfoHelper.resolveResolution(context, effectiveMode)
        val encoderInfo = HardwareEncoderSelector.findBestEncoder(config.codec)
            ?: error("No compatible encoder found for ${config.codec.displayLabel}")
        activeEncoderName = encoderInfo.name

        val (uri, pfd) = createOutputMediaStoreEntry(config.filenamePrefix)
        outputUri = uri
        outputPfd = pfd

        val ht = HandlerThread("LiteRec-Video").apply { start() }
        handlerThread = ht
        val h = Handler(ht.looper)
        handler = h

        val codec = createAndConfigureCodec(encoderInfo, dims.width, dims.height)
        videoEncoder = codec
        inputSurface = codec.createInputSurface()
        codec.start()
        HardwareEncoderSelector.applyTargetBitrate(codec, config.videoBitrateBps, config.bitrateMode)

        val muxer = MediaMuxer(pfd.fileDescriptor, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        val expectAudio = config.audioSource != AudioSource.NONE
        // Always include an audio track (real or zero-overhead 4-byte silent AAC-LC) so
        // Telegram and social apps keep silent recordings as videos instead of converting to GIF.
        val coordinator = MuxerCoordinator(muxer, expectedTracks = 2)
        muxerCoordinator = coordinator

        if (!expectAudio) {
            val silentFmt = MediaFormat.createAudioFormat(
                MediaFormat.MIMETYPE_AUDIO_AAC, 48_000, 1
            ).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setByteBuffer("csd-0", ByteBuffer.wrap(SILENT_AAC_CSD))
            }
            silentAudioTrackIndex = coordinator.addTrack(silentFmt, isVideo = false)
            silentAudioFrameCount = 0L
            fillSilentAudioUpTo(0L)
        }

        // Android 15 requires registering a callback before createVirtualDisplay.
        mediaProjection.registerCallback(projectionCallback, h)
        virtualDisplay = mediaProjection.createVirtualDisplay(
            "LiteRecDisplay",
            dims.width,
            dims.height,
            dims.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            inputSurface,
            virtualDisplayCallback,
            h
        )

        if (expectAudio) {
            audioEngine = AudioCaptureEngine(
                audioSource = config.audioSource,
                sampleRate = config.audioSampleRate,
                bitrateBps = config.audioBitrateBps,
                stereo = config.audioStereo,
                internalGain = config.internalGain,
                micGain = config.micGain,
                mediaProjection = mediaProjection,
                muxer = coordinator,
                isPaused = { paused.get() },
                pausedOffsetUs = { currentPausedTotalUs() },
                onError = { msg -> onError(msg) }
            ).also { started ->
                if (!started.start()) {
                    // Continue video-only if audio source fails unexpectedly.
                    audioEngine = null
                }
            }
        }

        startNs = System.nanoTime()
        running.set(true)
        paused.set(false)
        pausedStartNs.set(0L)
        pausedTotalUs.set(0L)
        firstPtsUs = -1L

        drainThread = thread(name = "LiteRec-Drain", isDaemon = true) {
            Process.setThreadPriority(Process.THREAD_PRIORITY_DEFAULT)
            drainVideoLoop()
        }
        h.postDelayed(statsRunnable, 1000L)
        uri
    }.onFailure {
        cleanup(deleteEmpty = true)
    }

    private fun createAndConfigureCodec(
        encoderInfo: EncoderInfo,
        width: Int,
        height: Int
    ): MediaCodec {
        val codec = MediaCodec.createByCodecName(encoderInfo.name)
        val tunedFormat = HardwareEncoderSelector.configureVideoFormat(
            encoder = encoderInfo,
            codec = config.codec,
            width = width,
            height = height,
            fps = config.fps,
            bitrateBps = config.videoBitrateBps,
            bitrateMode = config.bitrateMode,
            iFrameIntervalSec = config.iFrameIntervalSec,
            safeFallback = false
        )
        return try {
            codec.configure(tunedFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec
        } catch (_: Throwable) {
            val safeFormat = HardwareEncoderSelector.configureVideoFormat(
                encoder = encoderInfo,
                codec = config.codec,
                width = width,
                height = height,
                fps = config.fps,
                bitrateBps = config.videoBitrateBps,
                bitrateMode = config.bitrateMode,
                iFrameIntervalSec = config.iFrameIntervalSec,
                safeFallback = true
            )
            codec.reset()
            codec.configure(safeFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec
        }
    }

    fun pause() {
        if (!running.get() || paused.get()) return
        paused.set(true)
        pausedStartNs.set(System.nanoTime())
        // Detach virtual display surface so GPU and HW encoder go completely idle while paused.
        runCatching { virtualDisplay?.setSurface(null) }
    }

    fun resume() {
        if (!running.get() || !paused.get()) return
        val ps = pausedStartNs.getAndSet(0L)
        if (ps > 0L) {
            pausedTotalUs.addAndGet((System.nanoTime() - ps) / 1000L)
        }
        paused.set(false)
        inputSurface?.let { s ->
            runCatching { virtualDisplay?.setSurface(s) }
        }
    }

    fun stop(): Uri? {
        if (!running.getAndSet(false)) return outputUri
        handler?.removeCallbacks(statsRunnable)

        // Stop audio first so it sends EOS cleanly.
        if (silentAudioTrackIndex >= 0) {
            val finalUs = ((System.nanoTime() - startNs) / 1000L - currentPausedTotalUs()).coerceAtLeast(1_000L)
            fillSilentAudioUpTo(finalUs)
        }
        audioEngine?.stop()
        audioEngine = null

        runCatching { drainThread?.join(1500) }
        drainThread = null

        // Re-attach input surface before signalling EOS in case user stopped while paused.
        inputSurface?.let { s -> runCatching { virtualDisplay?.setSurface(s) } }

        val codec = videoEncoder
        if (codec != null) {
            runCatching { codec.signalEndOfInputStream() }
            drainVideoEos(codec)
        }

        val saved = cleanup(deleteEmpty = false)
        return saved
    }

    private fun drainVideoLoop() {
        val codec = videoEncoder ?: return
        val coordinator = muxerCoordinator ?: return
        val info = MediaCodec.BufferInfo()

        while (running.get()) {
            val outIdx = runCatching { codec.dequeueOutputBuffer(info, 10_000) }
                .getOrDefault(MediaCodec.INFO_TRY_AGAIN_LATER)
            when {
                outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> Unit
                outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    if (videoTrackIndex < 0) {
                        videoTrackIndex = coordinator.addTrack(codec.outputFormat, isVideo = true)
                    }
                }
                outIdx >= 0 -> {
                    val buf = codec.getOutputBuffer(outIdx)
                    if (buf != null && info.size > 0 &&
                        (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 &&
                        !paused.get() && videoTrackIndex >= 0
                    ) {
                        if (firstPtsUs < 0L) firstPtsUs = info.presentationTimeUs
                        info.presentationTimeUs =
                            (info.presentationTimeUs - firstPtsUs - currentPausedTotalUs())
                                .coerceAtLeast(0L)
                        buf.position(info.offset)
                        buf.limit(info.offset + info.size)
                        coordinator.writeSampleData(videoTrackIndex, buf, info)
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) return
                }
            }
        }
    }

    private fun drainVideoEos(codec: MediaCodec) {
        val coordinator = muxerCoordinator ?: return
        val info = MediaCodec.BufferInfo()
        val deadline = System.currentTimeMillis() + 2500L
        while (System.currentTimeMillis() < deadline) {
            val outIdx = runCatching { codec.dequeueOutputBuffer(info, 10_000) }
                .getOrDefault(MediaCodec.INFO_TRY_AGAIN_LATER)
            when {
                outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    if (videoTrackIndex < 0) {
                        videoTrackIndex = coordinator.addTrack(codec.outputFormat, isVideo = true)
                    }
                }
                outIdx >= 0 -> {
                    val buf = codec.getOutputBuffer(outIdx)
                    if (buf != null && info.size > 0 &&
                        (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 &&
                        videoTrackIndex >= 0
                    ) {
                        if (firstPtsUs < 0L) firstPtsUs = info.presentationTimeUs
                        info.presentationTimeUs =
                            (info.presentationTimeUs - firstPtsUs - currentPausedTotalUs())
                                .coerceAtLeast(0L)
                        buf.position(info.offset)
                        buf.limit(info.offset + info.size)
                        coordinator.writeSampleData(videoTrackIndex, buf, info)
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) return
                }
            }
        }
    }

    private fun currentPausedTotalUs(): Long {
        val base = pausedTotalUs.get()
        val activeStart = pausedStartNs.get()
        return if (paused.get() && activeStart > 0L) {
            base + (System.nanoTime() - activeStart) / 1000L
        } else base
    }

    private val statsRunnable = object : Runnable {
        override fun run() {
            if (!running.get()) return
            if (!paused.get()) {
                val elapsedMs = ((System.nanoTime() - startNs) / 1_000_000L) -
                    (currentPausedTotalUs() / 1000L)
                val safeMs = elapsedMs.coerceAtLeast(0L)
                if (silentAudioTrackIndex >= 0) {
                    fillSilentAudioUpTo(safeMs * 1000L)
                }
                val bytes = muxerCoordinator?.bytesWritten ?: 0L
                onStatsUpdate(bytes, safeMs, activeEncoderName)
            }
            handler?.postDelayed(this, 1000L)
        }
    }

    private fun createOutputMediaStoreEntry(prefix: String): Pair<Uri, ParcelFileDescriptor> {
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val safePrefix = prefix.trim().replace(Regex("""[^\w\-]"""), "_").ifBlank { "LiteRec" }
        val fileName = "${safePrefix}_$timestamp.mp4"

        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, fileName)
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
        val uri = context.contentResolver.insert(collection, values)
            ?: error("Unable to create MediaStore video entry")
        val pfd = context.contentResolver.openFileDescriptor(uri, "rw")
            ?: error("Unable to open output file descriptor")
        return uri to pfd
    }

    private fun cleanup(deleteEmpty: Boolean): Uri? {
        runCatching { virtualDisplay?.release() }
        virtualDisplay = null

        runCatching { mediaProjection.unregisterCallback(projectionCallback) }
        runCatching { mediaProjection.stop() }

        runCatching { videoEncoder?.stop() }
        runCatching { videoEncoder?.release() }
        videoEncoder = null

        runCatching { inputSurface?.release() }
        inputSurface = null

        val muxerOk = muxerCoordinator?.stopAndRelease() ?: false
        val bytes = muxerCoordinator?.bytesWritten ?: 0L
        muxerCoordinator = null

        runCatching { outputPfd?.close() }
        outputPfd = null

        handlerThread?.quitSafely()
        handlerThread = null
        handler = null

        val uri = outputUri
        outputUri = null
        if (uri != null) {
            if (deleteEmpty || !muxerOk || bytes <= 0L) {
                runCatching { context.contentResolver.delete(uri, null, null) }
                return null
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val cv = ContentValues().apply {
                    put(MediaStore.Video.Media.IS_PENDING, 0)
                }
                runCatching { context.contentResolver.update(uri, cv, null, null) }
            }
        }
        return uri
    }

    private fun fillSilentAudioUpTo(targetUs: Long) {
        val trackIdx = silentAudioTrackIndex
        val coordinator = muxerCoordinator ?: return
        if (trackIdx < 0) return
        // Every raw AAC-LC 48 kHz frame decodes to exactly 1024 samples (21,333.33 us).
        // Emit contiguous frames with exact sample-grid PTS so A/V sync clocks match real duration.
        while (true) {
            val ptsUs = (silentAudioFrameCount * 1_024_000_000L) / 48_000L
            if (ptsUs > targetUs) break
            silentAudioBuf.clear()
            silentAudioInfo.set(0, SILENT_AAC_FRAME.size, ptsUs, 0)
            coordinator.writeSampleData(trackIdx, silentAudioBuf, silentAudioInfo)
            silentAudioFrameCount++
        }
    }

    companion object {
        // Verified 48 kHz mono AAC-LC AudioSpecificConfig and 4-byte pure-silence raw frame.
        private val SILENT_AAC_CSD = byteArrayOf(0x11, 0x88.toByte())
        private val SILENT_AAC_FRAME = byteArrayOf(0x01, 0x18, 0x20, 0x07)
    }
}
