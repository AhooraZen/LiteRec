package com.ahoura.literec.config

import android.content.Context
import android.content.SharedPreferences
import com.ahoura.literec.core.NativeCore
import com.ahoura.literec.util.DisplayInfoHelper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class SettingsRepository(context: Context) {

    private val appContext = context.applicationContext
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    init {
        migrateIfNeeded()
    }

    private fun migrateIfNeeded() {
        val version = prefs.getInt(KEY_SCHEMA_VERSION, 1)
        if (version < 2) {
            // Android 12+ VQApply (libmediaformatshaper) silently inflates low VBR bitrates
            // (e.g. 500 kbps -> 1.62 Mbps). Migrate existing VBR configs once to CBR so target
            // bitrates and file sizes are actually obeyed.
            prefs.edit().apply {
                if (prefs.getString(KEY_BITRATE_MODE, null) == BitrateMode.VBR.name) {
                    putString(KEY_BITRATE_MODE, BitrateMode.CBR.name)
                }
                if (prefs.getString(KEY_CUSTOM_BITRATE_MODE, null) == BitrateMode.VBR.name) {
                    putString(KEY_CUSTOM_BITRATE_MODE, BitrateMode.CBR.name)
                }
                putInt(KEY_SCHEMA_VERSION, 2)
                commit()
            }
        }
    }

    private val _config = MutableStateFlow(load())
    val config: StateFlow<RecordConfig> = _config.asStateFlow()

    fun update(transform: (RecordConfig) -> RecordConfig) {
        val updated = transform(_config.value)
        save(updated)
        if (updated.preset == Preset.CUSTOM) {
            saveCustomSnapshot(updated)
        }
        _config.value = updated
    }

    fun applyPreset(preset: Preset, context: Context = appContext) {
        if (preset == Preset.CUSTOM) {
            val restored = loadCustomSnapshot(_config.value)
            save(restored)
            _config.value = restored
            return
        }

        val current = _config.value
        if (current.preset == Preset.CUSTOM) {
            saveCustomSnapshot(current)
        }
        val resMode = when (preset) {
            Preset.ULTRA_SAVER -> ResolutionMode.P540
            Preset.BALANCED -> ResolutionMode.OVERRIDE
            Preset.CRISP_60 -> ResolutionMode.OVERRIDE
            Preset.HIGH_QUALITY -> ResolutionMode.PHYSICAL
            Preset.CUSTOM -> current.resolutionMode
        }
        val fps = when (preset) {
            Preset.ULTRA_SAVER -> 24
            Preset.BALANCED -> 30
            Preset.CRISP_60 -> 60
            Preset.HIGH_QUALITY -> 60
            Preset.CUSTOM -> current.fps
        }
        val iFrameSec = when (preset) {
            Preset.ULTRA_SAVER -> 12
            Preset.BALANCED -> 10
            Preset.CRISP_60 -> 6
            Preset.HIGH_QUALITY -> 5
            Preset.CUSTOM -> current.iFrameIntervalSec
        }

        val dims = DisplayInfoHelper.resolveResolution(context, resMode)
        val alignedW = NativeCore.alignDimension(dims.width, 16)
        val alignedH = NativeCore.alignDimension(dims.height, 16)
        val bitrate = NativeCore.estimateBitrateBps(
            width = alignedW,
            height = alignedH,
            fps = fps,
            codecId = current.codec.codecId,
            qualityLevel = preset.qualityLevel
        )

        update {
            it.copy(
                preset = preset,
                resolutionMode = resMode,
                fps = fps,
                bitrateMode = BitrateMode.CBR,
                videoBitrateBps = bitrate,
                iFrameIntervalSec = iFrameSec
            )
        }
    }

    fun setRecordNativeThenScale(enabled: Boolean) {
        update { it.copy(recordNativeThenScale = enabled) }
    }

    private fun saveCustomSnapshot(c: RecordConfig) {
        prefs.edit()
            .putString(KEY_CUSTOM_RES_MODE, c.resolutionMode.name)
            .putInt(KEY_CUSTOM_FPS, c.fps)
            .putString(KEY_CUSTOM_BITRATE_MODE, c.bitrateMode.name)
            .putInt(KEY_CUSTOM_VIDEO_BITRATE, c.videoBitrateBps)
            .putInt(KEY_CUSTOM_IFRAME_SEC, c.iFrameIntervalSec)
            .apply()
    }

    private fun loadCustomSnapshot(base: RecordConfig): RecordConfig {
        return base.copy(
            preset = Preset.CUSTOM,
            resolutionMode = prefs.getEnum(KEY_CUSTOM_RES_MODE, base.resolutionMode),
            fps = prefs.getInt(KEY_CUSTOM_FPS, base.fps).coerceIn(15, 120),
            bitrateMode = prefs.getEnum(KEY_CUSTOM_BITRATE_MODE, base.bitrateMode),
            videoBitrateBps = prefs.getInt(KEY_CUSTOM_VIDEO_BITRATE, base.videoBitrateBps)
                .coerceIn(250_000, 30_000_000),
            iFrameIntervalSec = prefs.getInt(KEY_CUSTOM_IFRAME_SEC, base.iFrameIntervalSec)
                .coerceIn(1, 30)
        )
    }

    private fun load(): RecordConfig {
        val defaults = RecordConfig()
        return RecordConfig(
            preset = prefs.getEnum(KEY_PRESET, defaults.preset),
            codec = prefs.getEnum(KEY_CODEC, defaults.codec),
            resolutionMode = prefs.getEnum(KEY_RESOLUTION_MODE, defaults.resolutionMode),
            fps = prefs.getInt(KEY_FPS, defaults.fps).coerceIn(15, 120),
            bitrateMode = prefs.getEnum(KEY_BITRATE_MODE, defaults.bitrateMode),
            videoBitrateBps = prefs.getInt(KEY_VIDEO_BITRATE, defaults.videoBitrateBps)
                .coerceIn(250_000, 30_000_000),
            iFrameIntervalSec = prefs.getInt(KEY_IFRAME_SEC, defaults.iFrameIntervalSec)
                .coerceIn(1, 30),
            audioSource = prefs.getEnum(KEY_AUDIO_SOURCE, defaults.audioSource),
            audioBitrateBps = prefs.getInt(KEY_AUDIO_BITRATE, defaults.audioBitrateBps)
                .coerceIn(64_000, 320_000),
            audioSampleRate = prefs.getInt(KEY_AUDIO_SAMPLE_RATE, defaults.audioSampleRate),
            audioStereo = prefs.getBoolean(KEY_AUDIO_STEREO, defaults.audioStereo),
            internalGain = prefs.getFloat(KEY_INTERNAL_GAIN, defaults.internalGain)
                .coerceIn(0f, 2f),
            micGain = prefs.getFloat(KEY_MIC_GAIN, defaults.micGain).coerceIn(0f, 2f),
            countdownSec = prefs.getInt(KEY_COUNTDOWN_SEC, defaults.countdownSec).coerceIn(0, 10),
            showTouches = prefs.getBoolean(KEY_SHOW_TOUCHES, defaults.showTouches),
            stopOnScreenOff = prefs.getBoolean(KEY_STOP_ON_SCREEN_OFF, defaults.stopOnScreenOff),
            floatingPillEnabled = prefs.getBoolean(KEY_PILL_ENABLED, defaults.floatingPillEnabled),
            floatingPillOpacity = prefs.getFloat(KEY_PILL_OPACITY, defaults.floatingPillOpacity)
                .coerceIn(0.35f, 1.0f),
            floatingPillScale = prefs.getFloat(KEY_PILL_SCALE, defaults.floatingPillScale)
                .coerceIn(0.75f, 1.35f),
            rootMode = prefs.getEnum(KEY_ROOT_MODE, defaults.rootMode),
            autoSkipConsent = prefs.getBoolean(KEY_AUTO_SKIP_CONSENT, defaults.autoSkipConsent),
            gpuBoostDuringRecord = prefs.getBoolean(KEY_GPU_BOOST, defaults.gpuBoostDuringRecord),
            language = prefs.getEnum(KEY_LANGUAGE, defaults.language),
            filenamePrefix = prefs.getString(KEY_FILENAME_PREFIX, defaults.filenamePrefix)
                ?.takeIf { it.isNotBlank() } ?: defaults.filenamePrefix,
            maxDurationMin = prefs.getInt(KEY_MAX_DURATION_MIN, defaults.maxDurationMin)
                .coerceAtLeast(0),
            maxSizeMb = prefs.getInt(KEY_MAX_SIZE_MB, defaults.maxSizeMb).coerceAtLeast(0),
            compressorDefaultCodec = prefs.getEnum(
                KEY_COMP_DEFAULT_CODEC,
                defaults.compressorDefaultCodec
            ),
            compressorDefaultAudioMode = prefs.getEnum(
                KEY_COMP_DEFAULT_AUDIO_MODE,
                defaults.compressorDefaultAudioMode
            ),
            postProcessMode = prefs.getEnum(KEY_PP_MODE, defaults.postProcessMode),
            postProcessCodec = prefs.getEnum(KEY_PP_CODEC, defaults.postProcessCodec),
            postProcessTargetPercent = prefs.getInt(KEY_PP_TARGET_PERCENT, defaults.postProcessTargetPercent)
                .coerceIn(15, 85),
            postProcessScale = prefs.getFloat(KEY_PP_SCALE, defaults.postProcessScale)
                .coerceIn(0.4f, 1.0f),
            postProcessFps = prefs.getInt(KEY_PP_FPS, defaults.postProcessFps)
                .coerceIn(0, 60),
            postProcessAudioMode = prefs.getEnum(KEY_PP_AUDIO_MODE, defaults.postProcessAudioMode),
            postProcessDeleteOriginal = prefs.getBoolean(KEY_PP_DELETE_ORIG, defaults.postProcessDeleteOriginal),
            recordNativeThenScale = prefs.getBoolean(KEY_RECORD_NATIVE_THEN_SCALE, defaults.recordNativeThenScale)
        )
    }

    private fun save(c: RecordConfig) {
        prefs.edit().apply {
            putString(KEY_PRESET, c.preset.name)
            putString(KEY_CODEC, c.codec.name)
            putString(KEY_RESOLUTION_MODE, c.resolutionMode.name)
            putInt(KEY_FPS, c.fps)
            putString(KEY_BITRATE_MODE, c.bitrateMode.name)
            putInt(KEY_VIDEO_BITRATE, c.videoBitrateBps)
            putInt(KEY_IFRAME_SEC, c.iFrameIntervalSec)
            putString(KEY_AUDIO_SOURCE, c.audioSource.name)
            putInt(KEY_AUDIO_BITRATE, c.audioBitrateBps)
            putInt(KEY_AUDIO_SAMPLE_RATE, c.audioSampleRate)
            putBoolean(KEY_AUDIO_STEREO, c.audioStereo)
            putFloat(KEY_INTERNAL_GAIN, c.internalGain)
            putFloat(KEY_MIC_GAIN, c.micGain)
            putInt(KEY_COUNTDOWN_SEC, c.countdownSec)
            putBoolean(KEY_SHOW_TOUCHES, c.showTouches)
            putBoolean(KEY_STOP_ON_SCREEN_OFF, c.stopOnScreenOff)
            putBoolean(KEY_PILL_ENABLED, c.floatingPillEnabled)
            putFloat(KEY_PILL_OPACITY, c.floatingPillOpacity)
            putFloat(KEY_PILL_SCALE, c.floatingPillScale)
            putString(KEY_ROOT_MODE, c.rootMode.name)
            putBoolean(KEY_AUTO_SKIP_CONSENT, c.autoSkipConsent)
            putBoolean(KEY_GPU_BOOST, c.gpuBoostDuringRecord)
            putString(KEY_LANGUAGE, c.language.name)
            putString(KEY_FILENAME_PREFIX, c.filenamePrefix)
            putInt(KEY_MAX_DURATION_MIN, c.maxDurationMin)
            putInt(KEY_MAX_SIZE_MB, c.maxSizeMb)
            putString(KEY_COMP_DEFAULT_CODEC, c.compressorDefaultCodec.name)
            putString(KEY_COMP_DEFAULT_AUDIO_MODE, c.compressorDefaultAudioMode.name)
            putString(KEY_PP_MODE, c.postProcessMode.name)
            putString(KEY_PP_CODEC, c.postProcessCodec.name)
            putInt(KEY_PP_TARGET_PERCENT, c.postProcessTargetPercent)
            putFloat(KEY_PP_SCALE, c.postProcessScale)
            putInt(KEY_PP_FPS, c.postProcessFps)
            putString(KEY_PP_AUDIO_MODE, c.postProcessAudioMode.name)
            putBoolean(KEY_PP_DELETE_ORIG, c.postProcessDeleteOriginal)
            putBoolean(KEY_RECORD_NATIVE_THEN_SCALE, c.recordNativeThenScale)
            commit()
        }
    }

    private inline fun <reified T : Enum<T>> SharedPreferences.getEnum(key: String, default: T): T {
        val raw = getString(key, null) ?: return default
        return runCatching { enumValueOf<T>(raw) }.getOrDefault(default)
    }

    companion object {
        private const val PREFS_NAME = "literec_settings"
        private const val KEY_PRESET = "preset"
        private const val KEY_CODEC = "codec"
        private const val KEY_RESOLUTION_MODE = "resolution_mode"
        private const val KEY_FPS = "fps"
        private const val KEY_BITRATE_MODE = "bitrate_mode"
        private const val KEY_VIDEO_BITRATE = "video_bitrate_bps"
        private const val KEY_IFRAME_SEC = "iframe_interval_sec"
        private const val KEY_AUDIO_SOURCE = "audio_source"
        private const val KEY_AUDIO_BITRATE = "audio_bitrate_bps"
        private const val KEY_AUDIO_SAMPLE_RATE = "audio_sample_rate"
        private const val KEY_AUDIO_STEREO = "audio_stereo"
        private const val KEY_INTERNAL_GAIN = "internal_gain"
        private const val KEY_MIC_GAIN = "mic_gain"
        private const val KEY_COUNTDOWN_SEC = "countdown_sec"
        private const val KEY_SHOW_TOUCHES = "show_touches"
        private const val KEY_STOP_ON_SCREEN_OFF = "stop_on_screen_off"
        private const val KEY_PILL_ENABLED = "floating_pill_enabled"
        private const val KEY_PILL_OPACITY = "floating_pill_opacity"
        private const val KEY_PILL_SCALE = "floating_pill_scale"
        private const val KEY_ROOT_MODE = "root_mode"
        private const val KEY_AUTO_SKIP_CONSENT = "auto_skip_consent"
        private const val KEY_GPU_BOOST = "gpu_boost_during_record"
        private const val KEY_LANGUAGE = "language"
        private const val KEY_FILENAME_PREFIX = "filename_prefix"
        private const val KEY_MAX_DURATION_MIN = "max_duration_min"
        private const val KEY_MAX_SIZE_MB = "max_size_mb"
        private const val KEY_COMP_DEFAULT_CODEC = "compressor_default_codec"
        private const val KEY_COMP_DEFAULT_AUDIO_MODE = "compressor_default_audio_mode"
        private const val KEY_PP_MODE = "post_process_mode"
        private const val KEY_PP_CODEC = "post_process_codec"
        private const val KEY_PP_TARGET_PERCENT = "post_process_target_percent"
        private const val KEY_PP_SCALE = "post_process_scale"
        private const val KEY_PP_FPS = "post_process_fps"
        private const val KEY_PP_AUDIO_MODE = "post_process_audio_mode"
        private const val KEY_PP_DELETE_ORIG = "post_process_delete_original"
        private const val KEY_RECORD_NATIVE_THEN_SCALE = "record_native_then_scale"
        private const val KEY_CUSTOM_RES_MODE = "custom_res_mode"
        private const val KEY_CUSTOM_FPS = "custom_fps"
        private const val KEY_CUSTOM_BITRATE_MODE = "custom_bitrate_mode"
        private const val KEY_CUSTOM_VIDEO_BITRATE = "custom_video_bitrate_bps"
        private const val KEY_CUSTOM_IFRAME_SEC = "custom_iframe_sec"
        private const val KEY_SCHEMA_VERSION = "schema_version"

        @Volatile
        private var instance: SettingsRepository? = null

        fun getInstance(context: Context): SettingsRepository {
            return instance ?: synchronized(this) {
                instance ?: SettingsRepository(context.applicationContext).also { instance = it }
            }
        }
    }
}
