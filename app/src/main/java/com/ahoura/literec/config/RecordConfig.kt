package com.ahoura.literec.config

enum class VideoCodec(val mimeType: String, val codecId: Int, val displayLabel: String) {
    HEVC("video/hevc", 0, "H.265"),
    AVC("video/avc", 1, "H.264")
}

enum class BitrateMode {
    VBR,
    CBR,
    CQ
}

enum class ResolutionMode {
    OVERRIDE,
    PHYSICAL,
    P1080,
    P720,
    P540,
    P480
}

enum class AudioSource {
    NONE,
    INTERNAL,
    MIC,
    BOTH
}

enum class Preset(val qualityLevel: Int) {
    ULTRA_SAVER(0),
    BALANCED(1),
    CRISP_60(2),
    HIGH_QUALITY(3),
    CUSTOM(1)
}

enum class RootMode {
    UNKNOWN,
    ROOT,
    STANDARD
}

enum class AppLanguage(val tag: String) {
    SYSTEM(""),
    EN("en"),
    FA("fa")
}

enum class CompressorAudioMode {
    KEEP,
    REENCODE,
    STRIP
}

enum class PostProcessMode {
    OFF,
    ASK,
    AUTO
}

data class RecordConfig(
    val preset: Preset = Preset.BALANCED,
    val codec: VideoCodec = VideoCodec.HEVC,
    val resolutionMode: ResolutionMode = ResolutionMode.OVERRIDE,
    val fps: Int = 30,
    val bitrateMode: BitrateMode = BitrateMode.CBR,
    val videoBitrateBps: Int = 2_500_000,
    val iFrameIntervalSec: Int = 10,
    val audioSource: AudioSource = AudioSource.NONE,
    val audioBitrateBps: Int = 64_000,
    val audioSampleRate: Int = 48_000,
    val audioStereo: Boolean = false,
    val internalGain: Float = 1.0f,
    val micGain: Float = 1.0f,
    val countdownSec: Int = 0,
    val showTouches: Boolean = false,
    val stopOnScreenOff: Boolean = true,
    val floatingPillEnabled: Boolean = true,
    val floatingPillOpacity: Float = 0.9f,
    val floatingPillScale: Float = 1.0f,
    val rootMode: RootMode = RootMode.UNKNOWN,
    val autoSkipConsent: Boolean = true,
    val gpuBoostDuringRecord: Boolean = false,
    val language: AppLanguage = AppLanguage.SYSTEM,
    val filenamePrefix: String = "LiteRec",
    val maxDurationMin: Int = 0,
    val maxSizeMb: Int = 0,
    val compressorDefaultCodec: VideoCodec = VideoCodec.HEVC,
    val compressorDefaultAudioMode: CompressorAudioMode = CompressorAudioMode.KEEP,
    val postProcessMode: PostProcessMode = PostProcessMode.OFF,
    val postProcessCodec: VideoCodec = VideoCodec.HEVC,
    val postProcessTargetPercent: Int = 40,
    val postProcessScale: Float = 1.0f,
    val postProcessFps: Int = 0,
    val postProcessAudioMode: CompressorAudioMode = CompressorAudioMode.KEEP,
    val postProcessDeleteOriginal: Boolean = false,
    val recordNativeThenScale: Boolean = false
)
