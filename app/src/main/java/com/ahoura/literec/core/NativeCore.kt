package com.ahoura.literec.core

import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.withSign

object NativeCore {
    private const val CONTAINER_OVERHEAD = 1.02
    private const val MIN_ESTIMATED_BITRATE_BPS = 400_000
    private const val MAX_ESTIMATED_BITRATE_BPS = 25_000_000
    private const val MIN_COMPRESSOR_BITRATE_BPS = 150_000
    private const val MAX_COMPRESSOR_BITRATE_BPS = 30_000_000
    private const val HEVC_EFFICIENCY_FACTOR = 0.62
    private const val SOFT_CLIP_KNEE = 0.75f
    private const val SOFT_CLIP_HEADROOM = 1.0f - SOFT_CLIP_KNEE

    private val nativeLoaded: Boolean = try {
        System.loadLibrary("literec_core")
        true
    } catch (_: Throwable) {
        false
    }

    fun isNativeLoaded(): Boolean = nativeLoaded

    fun mixPcm16(
        internalBuf: ShortArray,
        micBuf: ShortArray,
        internalGain: Float,
        micGain: Float,
        outBuf: ShortArray,
        length: Int,
    ) {
        if (nativeLoaded) {
            mixPcm16Native(internalBuf, micBuf, internalGain, micGain, outBuf, length)
            return
        }
        val count = length.coerceAtLeast(0)
            .coerceAtMost(internalBuf.size)
            .coerceAtMost(micBuf.size)
            .coerceAtMost(outBuf.size)
        val iGain = if (internalGain.isFinite()) internalGain else 0f
        val mGain = if (micGain.isFinite()) micGain else 0f

        for (i in 0 until count) {
            val mixed = (internalBuf[i] * iGain + micBuf[i] * mGain) / 32_768f
            val clipped = softClip(mixed)
            outBuf[i] = (clipped * 32_767f).roundToInt().coerceIn(-32_768, 32_767).toShort()
        }
    }

    fun estimateBitrateBps(
        width: Int,
        height: Int,
        fps: Int,
        codecId: Int,
        qualityLevel: Int,
    ): Int {
        if (nativeLoaded) {
            return estimateBitrateBpsNative(width, height, fps, codecId, qualityLevel)
        }
        val w = width.coerceAtLeast(1).toDouble()
        val h = height.coerceAtLeast(1).toDouble()
        val safeFps = fps.coerceIn(1, 240).toDouble()

        val baseBpp = when (qualityLevel.coerceIn(0, 3)) {
            0 -> 0.022
            1 -> 0.038
            2 -> 0.062
            else -> 0.095
        }
        val codecFactor = if (codecId == 0) HEVC_EFFICIENCY_FACTOR else 1.0
        val fpsScale = (safeFps / 30.0).pow(0.75)
        val rawBps = w * h * 30.0 * baseBpp * codecFactor * fpsScale
        if (!rawBps.isFinite()) {
            return MIN_ESTIMATED_BITRATE_BPS
        }
        return rawBps.roundToInt().coerceIn(MIN_ESTIMATED_BITRATE_BPS, MAX_ESTIMATED_BITRATE_BPS)
    }

    fun solveCompressorBitrate(
        durationMs: Long,
        targetBytes: Long,
        audioBps: Int,
        width: Int,
        height: Int,
        fps: Int,
        codecId: Int,
    ): Int {
        if (nativeLoaded) {
            return solveCompressorBitrateNative(
                durationMs,
                targetBytes,
                audioBps,
                width,
                height,
                fps,
                codecId,
            )
        }
        if (durationMs <= 0L || targetBytes <= 0L) {
            return MIN_COMPRESSOR_BITRATE_BPS
        }
        val durationSec = durationMs.toDouble() / 1_000.0
        val usableBits = (targetBytes.toDouble() / CONTAINER_OVERHEAD) * 8.0
        val totalBps = usableBits / durationSec
        val videoBps = totalBps - audioBps.coerceAtLeast(0).toDouble()
        if (!videoBps.isFinite()) {
            return MIN_COMPRESSOR_BITRATE_BPS
        }
        return videoBps.roundToInt().coerceIn(MIN_COMPRESSOR_BITRATE_BPS, MAX_COMPRESSOR_BITRATE_BPS)
    }

    fun estimateSizeBytesPerMin(videoBps: Int, audioBps: Int): Long {
        if (nativeLoaded) {
            return estimateSizeBytesPerMinNative(videoBps, audioBps)
        }
        val totalBps = videoBps.coerceAtLeast(0).toDouble() + audioBps.coerceAtLeast(0).toDouble()
        val payloadBytes = totalBps * 60.0 / 8.0
        return (payloadBytes * CONTAINER_OVERHEAD).roundToLong()
    }

    fun alignDimension(value: Int, blockSize: Int): Int {
        if (nativeLoaded) {
            return alignDimensionNative(value, blockSize)
        }
        if (blockSize <= 0) {
            return value.coerceAtLeast(1)
        }
        if (value <= blockSize) {
            return blockSize
        }
        val block = blockSize.toLong()
        val rounded = ((value.toLong() + block / 2L) / block) * block
        return rounded.coerceIn(block, Int.MAX_VALUE.toLong()).toInt()
    }

    fun planSafeTranscode(
        srcWidth: Int,
        srcHeight: Int,
        scalePercent: Int,
        fps: Int,
        codecId: Int,
        targetBps: Int,
        minShortSide: Int = 384,
        outParams: IntArray,
    ) {
        if (outParams.size < 3) return
        if (nativeLoaded) {
            planSafeTranscodeNative(
                srcWidth,
                srcHeight,
                scalePercent,
                fps,
                codecId,
                targetBps,
                minShortSide,
                outParams,
            )
            return
        }
        val baseW = srcWidth.coerceAtLeast(1).toDouble()
        val baseH = srcHeight.coerceAtLeast(1).toDouble()
        val scale = scalePercent.coerceIn(25, 100).toDouble() / 100.0
        var outW = alignDimension((baseW * scale).roundToInt(), 16)
        var outH = alignDimension((baseH * scale).roundToInt(), 16)
        val safeFps = fps.coerceAtLeast(1).toDouble()
        val minBpp = if (codecId == 0) 0.024 else 0.042
        fun minSafeBps(w: Int, h: Int): Int =
            (w.toDouble() * h.toDouble() * safeFps * minBpp).roundToInt()
        val minSide = minShortSide.coerceAtLeast(16)

        for (step in doubleArrayOf(0.85, 0.72, 0.60)) {
            if (targetBps >= minSafeBps(outW, outH)) break
            val candW = alignDimension((baseW * scale * step).roundToInt(), 16)
            val candH = alignDimension((baseH * scale * step).roundToInt(), 16)
            if (minOf(candW, candH) < minSide) break
            outW = candW
            outH = candH
        }

        outParams[0] = outW
        outParams[1] = outH
        outParams[2] = targetBps
            .coerceAtLeast(minSafeBps(outW, outH))
            .coerceIn(MIN_COMPRESSOR_BITRATE_BPS, MAX_COMPRESSOR_BITRATE_BPS)
    }

    private fun softClip(sample: Float): Float {
        if (!sample.isFinite()) return 0f
        val magnitude = abs(sample)
        if (magnitude <= SOFT_CLIP_KNEE) return sample
        val excess = magnitude - SOFT_CLIP_KNEE
        val limited = SOFT_CLIP_KNEE + SOFT_CLIP_HEADROOM * (excess / (excess + SOFT_CLIP_HEADROOM))
        return limited.withSign(sample)
    }

    private external fun mixPcm16Native(
        internalBuf: ShortArray,
        micBuf: ShortArray,
        internalGain: Float,
        micGain: Float,
        outBuf: ShortArray,
        length: Int,
    )

    private external fun estimateBitrateBpsNative(
        width: Int,
        height: Int,
        fps: Int,
        codecId: Int,
        qualityLevel: Int,
    ): Int

    private external fun solveCompressorBitrateNative(
        durationMs: Long,
        targetBytes: Long,
        audioBps: Int,
        width: Int,
        height: Int,
        fps: Int,
        codecId: Int,
    ): Int

    private external fun estimateSizeBytesPerMinNative(
        videoBps: Int,
        audioBps: Int,
    ): Long

    private external fun alignDimensionNative(
        value: Int,
        blockSize: Int,
    ): Int

    private external fun planSafeTranscodeNative(
        srcWidth: Int,
        srcHeight: Int,
        scalePercent: Int,
        fps: Int,
        codecId: Int,
        targetBps: Int,
        minShortSide: Int,
        outParams: IntArray,
    )
}
