package com.ahoura.literec.encoder

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.os.Bundle
import com.ahoura.literec.config.BitrateMode
import com.ahoura.literec.config.VideoCodec

data class EncoderInfo(
    val name: String,
    val mimeType: String,
    val isHardware: Boolean,
    val maxWidth: Int,
    val maxHeight: Int,
    val supportedBitrateModes: Set<Int>,
    val supportsHighProfile: Boolean
)

object HardwareEncoderSelector {

    private val preferredExynos = mapOf(
        VideoCodec.HEVC to "OMX.Exynos.HEVC.Encoder",
        VideoCodec.AVC to "OMX.Exynos.AVC.Encoder"
    )

    private val hwPrefixes = listOf(
        "omx.exynos.", "c2.exynos.",
        "omx.qcom.", "c2.qti.",
        "omx.mtk.", "c2.mtk.",
        "omx.hisi.", "c2.hisi.",
        "omx.rk.", "c2.rk.",
        "omx.samsung.", "c2.samsung."
    )

    private val swPrefixes = listOf(
        "c2.android.",
        "omx.google.",
        "omx.ffmpeg.",
        "c2.ffmpeg.",
        "omx.sec.avc.sw.",
        "omx.sec.hevc.sw."
    )

    fun findBestEncoder(codec: VideoCodec): EncoderInfo? {
        val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
        val candidates = list.codecInfos.mapNotNull { info ->
            if (!info.isEncoder) return@mapNotNull null
            val mime = info.supportedTypes.firstOrNull { it.equals(codec.mimeType, ignoreCase = true) }
                ?: return@mapNotNull null
            val caps = runCatching { info.getCapabilitiesForType(mime) }.getOrNull()
                ?: return@mapNotNull null
            val videoCaps = caps.videoCapabilities ?: return@mapNotNull null
            val encoderCaps = caps.encoderCapabilities

            val isHw = isHardwareCodec(info)
            val modes = buildSet {
                if (encoderCaps == null) {
                    add(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
                    add(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR)
                } else {
                    if (encoderCaps.isBitrateModeSupported(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)) {
                        add(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR)
                    }
                    if (encoderCaps.isBitrateModeSupported(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR)) {
                        add(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR)
                    }
                    if (encoderCaps.isBitrateModeSupported(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CQ)) {
                        add(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CQ)
                    }
                }
            }

            val supportsHigh = when (codec) {
                VideoCodec.AVC -> caps.profileLevels.any {
                    it.profile == MediaCodecInfo.CodecProfileLevel.AVCProfileHigh
                }
                VideoCodec.HEVC -> caps.profileLevels.any {
                    it.profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain
                }
            }

            EncoderInfo(
                name = info.name,
                mimeType = mime,
                isHardware = isHw,
                maxWidth = videoCaps.supportedWidths.upper,
                maxHeight = videoCaps.supportedHeights.upper,
                supportedBitrateModes = modes,
                supportsHighProfile = supportsHigh
            )
        }

        if (candidates.isEmpty()) return null

        val preferredName = preferredExynos[codec]
        return candidates.sortedWith(
            compareByDescending<EncoderInfo> { it.name.equals(preferredName, ignoreCase = true) }
                .thenByDescending { it.isHardware }
                .thenByDescending { it.supportsHighProfile }
                .thenByDescending { it.maxWidth.toLong() * it.maxHeight.toLong() }
        ).first()
    }

    fun configureVideoFormat(
        encoder: EncoderInfo,
        codec: VideoCodec,
        width: Int,
        height: Int,
        fps: Int,
        bitrateBps: Int,
        bitrateMode: BitrateMode,
        iFrameIntervalSec: Int,
        safeFallback: Boolean = false,
        isOfflinePostProcess: Boolean = false
    ): MediaFormat {
        val format = MediaFormat.createVideoFormat(codec.mimeType, width, height)
        format.setInteger(
            MediaFormat.KEY_COLOR_FORMAT,
            MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface
        )
        format.setInteger(MediaFormat.KEY_BIT_RATE, bitrateBps)
        format.setInteger(MediaFormat.KEY_FRAME_RATE, fps)
        format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, iFrameIntervalSec.coerceIn(1, 30))

        val desiredMode = when (bitrateMode) {
            BitrateMode.VBR -> MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR
            BitrateMode.CBR -> MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CBR
            BitrateMode.CQ -> MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_CQ
        }
        // Pass desiredMode directly without filtering through encoder.supportedBitrateModes:
        // legacy vendor media_codecs.xml files (e.g. Exynos 7885) omit <Feature name="bitrate-modes">,
        // making Android report VBR-only and letting VQApply inflate low bitrates even when the
        // hardware OMX encoder supports CBR.
        if (!safeFallback) {
            format.setInteger(MediaFormat.KEY_BITRATE_MODE, desiredMode)
            if (bitrateMode == BitrateMode.CQ) {
                // Exynos OMX.HEVC maps KEY_QUALITY much more aggressively than AVC, crushing text
                // into 64x64 CTU blocks at low values (~41 -> 188 kbps). Use separate curves per codec
                // and cap GOP at 4s in HEVC CQ so low-QP drift does not compound across 10 seconds.
                val bpp = bitrateBps.toDouble() / (width.toLong() * height.toLong() * fps.coerceAtLeast(1)).coerceAtLeast(1L)
                val quality = when (codec) {
                    VideoCodec.HEVC -> {
                        format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, iFrameIntervalSec.coerceIn(1, 4))
                        (66.0 + (bpp / 0.10) * 26.0).toInt().coerceIn(66, 92)
                    }
                    VideoCodec.AVC -> (35.0 + (bpp / 0.12) * 50.0).toInt().coerceIn(35, 88)
                }
                format.setInteger(MediaFormat.KEY_QUALITY, quality)
            }
        }

        if (!safeFallback) {
            when (codec) {
                VideoCodec.AVC -> {
                    if (encoder.supportsHighProfile) {
                        format.setInteger(
                            MediaFormat.KEY_PROFILE,
                            MediaCodecInfo.CodecProfileLevel.AVCProfileHigh
                        )
                        format.setInteger(
                            MediaFormat.KEY_LEVEL,
                            pickAvcLevel(width, height, fps)
                        )
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        format.setInteger(MediaFormat.KEY_PREPEND_HEADER_TO_SYNC_FRAMES, 1)
                    }
                }
                VideoCodec.HEVC -> {
                    if (encoder.supportsHighProfile) {
                        format.setInteger(
                            MediaFormat.KEY_PROFILE,
                            MediaCodecInfo.CodecProfileLevel.HEVCProfileMain
                        )
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        format.setInteger(MediaFormat.KEY_PREPEND_HEADER_TO_SYNC_FRAMES, 1)
                    }
                }
            }
            if (isOfflinePostProcess) {
                // Offline compression prioritizes bits-per-quality over realtime latency.
                format.setInteger(MediaFormat.KEY_PRIORITY, 1)
                format.setInteger(MediaFormat.KEY_COMPLEXITY, 2)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    format.setInteger(MediaFormat.KEY_MAX_B_FRAMES, 1)
                }
            } else {
                // Live recording: avoid pinning realtime priority / operating-rate clocks on
                // Exynos MFC (reduces UI lag), and hold static frames for 500ms.
                format.setInteger(MediaFormat.KEY_PRIORITY, 1)
                format.setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 500_000L)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    format.setFloat(MediaFormat.KEY_MAX_FPS_TO_ENCODER, fps.toFloat())
                }
            }
        }

        return format
    }

    fun applyTargetBitrate(codec: MediaCodec, bitrateBps: Int, bitrateMode: BitrateMode) {
        if (bitrateMode == BitrateMode.CQ) return
        runCatching {
            val params = Bundle().apply {
                putInt(MediaCodec.PARAMETER_KEY_VIDEO_BITRATE, bitrateBps)
            }
            codec.setParameters(params)
        }
    }

    private fun pickAvcLevel(width: Int, height: Int, fps: Int): Int {
        val pixelsPerSec = width.toLong() * height.toLong() * fps.toLong()
        return when {
            pixelsPerSec <= 1280L * 720L * 30L -> MediaCodecInfo.CodecProfileLevel.AVCLevel31
            pixelsPerSec <= 1920L * 1080L * 30L -> MediaCodecInfo.CodecProfileLevel.AVCLevel4
            pixelsPerSec <= 1920L * 1080L * 60L -> MediaCodecInfo.CodecProfileLevel.AVCLevel42
            else -> MediaCodecInfo.CodecProfileLevel.AVCLevel51
        }
    }

    private fun isHardwareCodec(info: MediaCodecInfo): Boolean {
        val lower = info.name.lowercase()
        if (swPrefixes.any { lower.startsWith(it) }) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            if (info.isSoftwareOnly) return false
            if (info.isHardwareAccelerated) return true
        }
        return hwPrefixes.any { lower.startsWith(it) } ||
            (!lower.contains("google") && !lower.contains("sw") && !lower.contains("c2.android"))
    }
}
