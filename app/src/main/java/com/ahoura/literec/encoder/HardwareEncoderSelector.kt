package com.ahoura.literec.encoder

import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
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
        val selectedMode = when {
            encoder.supportedBitrateModes.contains(desiredMode) -> desiredMode
            encoder.supportedBitrateModes.contains(MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR) ->
                MediaCodecInfo.EncoderCapabilities.BITRATE_MODE_VBR
            else -> encoder.supportedBitrateModes.firstOrNull()
        }
        if (selectedMode != null && !safeFallback) {
            format.setInteger(MediaFormat.KEY_BITRATE_MODE, selectedMode)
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
                    // Ultra-optimized H.264: High Profile + max complexity + VBR + long GOP.
                    format.setInteger(MediaFormat.KEY_OPERATING_RATE, fps)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        format.setInteger(MediaFormat.KEY_PREPEND_HEADER_TO_SYNC_FRAMES, 1)
                    }
                    format.setInteger(MediaFormat.KEY_COMPLEXITY, 2)
                }
                VideoCodec.HEVC -> {
                    if (encoder.supportsHighProfile) {
                        format.setInteger(
                            MediaFormat.KEY_PROFILE,
                            MediaCodecInfo.CodecProfileLevel.HEVCProfileMain
                        )
                    }
                    format.setInteger(MediaFormat.KEY_OPERATING_RATE, fps)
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
                // Live recording: realtime priority + 500ms static-frame floor so static UI
                // consumes near-zero MFC cycles and far fewer bits.
                format.setInteger(MediaFormat.KEY_PRIORITY, 0)
                format.setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 500_000L)
            }
        }

        return format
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
