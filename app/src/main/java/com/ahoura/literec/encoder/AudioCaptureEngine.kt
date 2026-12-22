package com.ahoura.literec.encoder

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.os.Build
import com.ahoura.literec.config.AudioSource
import com.ahoura.literec.core.NativeCore
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.concurrent.thread
import kotlin.math.min

class AudioCaptureEngine(
    private val audioSource: AudioSource,
    private val sampleRate: Int,
    private val bitrateBps: Int,
    private val stereo: Boolean,
    private val internalGain: Float,
    private val micGain: Float,
    private val mediaProjection: MediaProjection?,
    private val muxer: MuxerCoordinator,
    private val isPaused: () -> Boolean,
    private val pausedOffsetUs: () -> Long,
    private val onError: (String) -> Unit
) {
    private val running = AtomicBoolean(false)
    private var workerThread: Thread? = null
    private var encoder: MediaCodec? = null
    private var internalRecord: AudioRecord? = null
    private var micRecord: AudioRecord? = null
    private var audioTrackIndex = -1

    @SuppressLint("MissingPermission")
    fun start(): Boolean {
        if (audioSource == AudioSource.NONE) return true
        if (running.getAndSet(true)) return true

        val channelCount = if (stereo) 2 else 1
        val channelMask = if (stereo) AudioFormat.CHANNEL_IN_STEREO else AudioFormat.CHANNEL_IN_MONO
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            channelMask,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4096)
        val recordBufBytes = (minBuf * 2).coerceAtLeast(8192)

        return try {
            val needInternal = audioSource == AudioSource.INTERNAL || audioSource == AudioSource.BOTH
            val needMic = audioSource == AudioSource.MIC || audioSource == AudioSource.BOTH

            if (needInternal) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && mediaProjection != null) {
                    val playbackCfg = AudioPlaybackCaptureConfiguration.Builder(mediaProjection)
                        .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                        .addMatchingUsage(AudioAttributes.USAGE_GAME)
                        .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                        .build()
                    val format = AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(channelMask)
                        .build()
                    internalRecord = AudioRecord.Builder()
                        .setAudioFormat(format)
                        .setBufferSizeInBytes(recordBufBytes)
                        .setAudioPlaybackCaptureConfig(playbackCfg)
                        .build()
                }
            }

            if (needMic) {
                micRecord = AudioRecord(
                    MediaRecorder.AudioSource.MIC,
                    sampleRate,
                    channelMask,
                    AudioFormat.ENCODING_PCM_16BIT,
                    recordBufBytes
                )
            }

            val hasInternal = internalRecord?.state == AudioRecord.STATE_INITIALIZED
            val hasMic = micRecord?.state == AudioRecord.STATE_INITIALIZED
            if (!hasInternal && !hasMic) {
                cleanup()
                running.set(false)
                onError("Audio capture source unavailable")
                return false
            }

            val aacFormat = MediaFormat.createAudioFormat(
                MediaFormat.MIMETYPE_AUDIO_AAC,
                sampleRate,
                channelCount
            ).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, bitrateBps)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, recordBufBytes)
            }

            encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
                configure(aacFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                start()
            }

            internalRecord?.takeIf { hasInternal }?.startRecording()
            micRecord?.takeIf { hasMic }?.startRecording()

            workerThread = thread(name = "LiteRec-Audio", isDaemon = true) {
                runLoop(
                    hasInternal = hasInternal,
                    hasMic = hasMic,
                    channelCount = channelCount,
                    chunkSamples = 1024 * channelCount
                )
            }
            true
        } catch (t: Throwable) {
            running.set(false)
            cleanup()
            onError(t.message ?: "Failed to start audio capture")
            false
        }
    }

    fun stop() {
        running.set(false)
        try {
            workerThread?.join(1500)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }
        workerThread = null
        cleanup()
    }

    private fun runLoop(
        hasInternal: Boolean,
        hasMic: Boolean,
        channelCount: Int,
        chunkSamples: Int
    ) {
        val internalShort = ShortArray(chunkSamples)
        val micShort = ShortArray(chunkSamples)
        val mixedShort = ShortArray(chunkSamples)
        val pcmByteBuffer = ByteBuffer.allocate(chunkSamples * 2).order(ByteOrder.LITTLE_ENDIAN)
        val pcmShortView = pcmByteBuffer.asShortBuffer()
        val byteBuf = pcmByteBuffer.array()
        val info = MediaCodec.BufferInfo()
        val codec = encoder ?: return

        val startTimeUs = System.nanoTime() / 1000L
        var totalFramesWritten = 0L

        while (running.get()) {
            val readInternal = if (hasInternal) {
                internalRecord?.read(internalShort, 0, chunkSamples) ?: 0
            } else 0
            val readMic = if (hasMic) {
                micRecord?.read(micShort, 0, chunkSamples) ?: 0
            } else 0

            val count = when {
                hasInternal && hasMic -> min(
                    readInternal.coerceAtLeast(0),
                    readMic.coerceAtLeast(0)
                )
                hasInternal -> readInternal.coerceAtLeast(0)
                else -> readMic.coerceAtLeast(0)
            }

            if (count <= 0) {
                Thread.sleep(5)
                continue
            }

            if (isPaused()) {
                continue
            }

            val outSamples: ShortArray = when {
                hasInternal && hasMic -> {
                    NativeCore.mixPcm16(
                        internalBuf = internalShort,
                        micBuf = micShort,
                        internalGain = internalGain,
                        micGain = micGain,
                        outBuf = mixedShort,
                        length = count
                    )
                    mixedShort
                }
                hasInternal -> {
                    if (internalGain != 1.0f) {
                        for (i in 0 until count) {
                            mixedShort[i] = (internalShort[i] * internalGain)
                                .toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                        }
                        mixedShort
                    } else internalShort
                }
                else -> {
                    if (micGain != 1.0f) {
                        for (i in 0 until count) {
                            mixedShort[i] = (micShort[i] * micGain)
                                .toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                        }
                        mixedShort
                    } else micShort
                }
            }

            pcmShortView.clear()
            pcmShortView.put(outSamples, 0, count)

            val inputIdx = codec.dequeueInputBuffer(10_000)
            if (inputIdx >= 0) {
                val inputBuffer = codec.getInputBuffer(inputIdx) ?: continue
                inputBuffer.clear()
                val bytesToPut = min(count * 2, inputBuffer.remaining())
                inputBuffer.put(byteBuf, 0, bytesToPut)

                val samplePtsUs = (totalFramesWritten * 1_000_000L) / sampleRate
                val wallPtsUs = (System.nanoTime() / 1000L) - startTimeUs - pausedOffsetUs()
                val ptsUs = if (samplePtsUs > 0L) samplePtsUs else wallPtsUs.coerceAtLeast(0L)
                totalFramesWritten += (bytesToPut / 2) / channelCount

                codec.queueInputBuffer(inputIdx, 0, bytesToPut, ptsUs, 0)
            }

            drainEncoder(codec, info, eos = false)
        }

        // Send EOS
        val eosIdx = runCatching { codec.dequeueInputBuffer(10_000) }.getOrDefault(-1)
        if (eosIdx >= 0) {
            val eosPtsUs = (totalFramesWritten * 1_000_000L) / sampleRate
            runCatching {
                codec.queueInputBuffer(eosIdx, 0, 0, eosPtsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
            }
        }
        drainEncoder(codec, info, eos = true)
    }

    private fun drainEncoder(codec: MediaCodec, info: MediaCodec.BufferInfo, eos: Boolean) {
        var attempts = 0
        while (attempts < 40) {
            attempts++
            val outIdx = runCatching { codec.dequeueOutputBuffer(info, if (eos) 10_000 else 0) }
                .getOrDefault(MediaCodec.INFO_TRY_AGAIN_LATER)
            when {
                outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> if (!eos) return
                outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    if (audioTrackIndex < 0) {
                        audioTrackIndex = muxer.addTrack(codec.outputFormat, isVideo = false)
                    }
                }
                outIdx >= 0 -> {
                    val buf = codec.getOutputBuffer(outIdx)
                    if (buf != null && info.size > 0 &&
                        (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 &&
                        audioTrackIndex >= 0 && muxer.isStarted
                    ) {
                        buf.position(info.offset)
                        buf.limit(info.offset + info.size)
                        muxer.writeSampleData(audioTrackIndex, buf, info)
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) return
                }
                else -> return
            }
        }
    }

    private fun cleanup() {
        runCatching { internalRecord?.stop() }
        runCatching { internalRecord?.release() }
        internalRecord = null

        runCatching { micRecord?.stop() }
        runCatching { micRecord?.release() }
        micRecord = null

        runCatching { encoder?.stop() }
        runCatching { encoder?.release() }
        encoder = null
        audioTrackIndex = -1
    }
}
