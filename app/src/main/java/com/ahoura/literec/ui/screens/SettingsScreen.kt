package com.ahoura.literec.ui.screens

import android.content.pm.PackageManager
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.rounded.AdminPanelSettings
import androidx.compose.material.icons.rounded.AudioFile
import androidx.compose.material.icons.rounded.AutoFixHigh
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ahoura.literec.R
import com.ahoura.literec.config.AppLanguage
import com.ahoura.literec.config.AudioSource
import com.ahoura.literec.config.BitrateMode
import com.ahoura.literec.config.CompressorAudioMode
import com.ahoura.literec.config.PostProcessMode
import com.ahoura.literec.config.Preset
import com.ahoura.literec.config.RecordConfig
import com.ahoura.literec.config.ResolutionMode
import com.ahoura.literec.config.RootMode
import com.ahoura.literec.config.VideoCodec
import com.ahoura.literec.core.NativeCore
import com.ahoura.literec.ui.components.HelpIconButton
import com.ahoura.literec.ui.components.LtrText
import com.ahoura.literec.ui.components.SettingHelpBottomSheet
import com.ahoura.literec.ui.components.SettingHelpKey
import com.ahoura.literec.ui.components.formatFps
import com.ahoura.literec.ui.components.formatKbps
import com.ahoura.literec.ui.components.formatMbps
import com.ahoura.literec.ui.components.formatPercent
import com.ahoura.literec.ui.components.formatSeconds
import com.ahoura.literec.util.LocaleHelper
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    config: RecordConfig,
    hasOverlayPermission: Boolean,
    onUpdateConfig: ((RecordConfig) -> RecordConfig) -> Unit,
    onRequestOverlayPermission: () -> Unit,
    onLanguageSelected: (AppLanguage) -> Unit,
    contentPadding: PaddingValues
) {
    val context = LocalContext.current
    var activeHelpKey by remember { mutableStateOf<SettingHelpKey?>(null) }
    var showNativeScaleHelp by remember { mutableStateOf(false) }
    val versionName = remember(context) {
        runCatching {
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.packageManager.getPackageInfo(
                    context.packageName,
                    PackageManager.PackageInfoFlags.of(0)
                )
            } else {
                @Suppress("DEPRECATION")
                context.packageManager.getPackageInfo(context.packageName, 0)
            }
            info.versionName
        }.getOrNull() ?: "1.0.0"
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = contentPadding.calculateTopPadding() + 8.dp,
            bottom = contentPadding.calculateBottomPadding() + 24.dp
        ),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Video encoding
        item {
            SettingsSectionCard(
                title = stringResource(R.string.settings_video),
                icon = Icons.Rounded.Videocam
            ) {
                SectionSubLabel(stringResource(R.string.codec_label)) { activeHelpKey = SettingHelpKey.CODEC }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    VideoCodec.entries.forEach { codec ->
                        FilterChip(
                            selected = config.codec == codec,
                            onClick = { onUpdateConfig { it.copy(codec = codec, preset = Preset.CUSTOM) } },
                            label = { LtrText(LocaleHelper.bidiLtr(codec.displayLabel)) }
                        )
                    }
                }

                SectionDivider()
                SectionSubLabel(stringResource(R.string.settings_bitrate_mode)) { activeHelpKey = SettingHelpKey.BITRATE_MODE }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    BitrateMode.entries.forEach { mode ->
                        FilterChip(
                            selected = config.bitrateMode == mode,
                            onClick = { onUpdateConfig { it.copy(bitrateMode = mode, preset = Preset.CUSTOM) } },
                            label = { LtrText(LocaleHelper.bidiLtr(mode.name)) }
                        )
                    }
                }

                SectionDivider()
                SliderSettingRow(
                    label = stringResource(R.string.settings_video_bitrate),
                    valueLabel = formatMbps(config.videoBitrateBps),
                    value = config.videoBitrateBps / 1_000_000f,
                    valueRange = 0.5f..25f,
                    onValueChange = { mbps ->
                        val snapped = ((mbps * 2f).roundToInt() * 500_000).coerceIn(500_000, 25_000_000)
                        onUpdateConfig { it.copy(videoBitrateBps = snapped, preset = Preset.CUSTOM) }
                    },
                    onHelpClick = { activeHelpKey = SettingHelpKey.VIDEO_BITRATE }
                )

                SectionDivider()
                SliderSettingRow(
                    label = stringResource(R.string.settings_gop),
                    valueLabel = formatSeconds(config.iFrameIntervalSec),
                    value = config.iFrameIntervalSec.toFloat(),
                    valueRange = 1f..15f,
                    steps = 13,
                    onValueChange = { sec ->
                        onUpdateConfig { it.copy(iFrameIntervalSec = sec.roundToInt().coerceIn(1, 15)) }
                    },
                    onHelpClick = { activeHelpKey = SettingHelpKey.GOP }
                )

                SectionDivider()
                SectionSubLabel(stringResource(R.string.settings_fps)) { activeHelpKey = SettingHelpKey.FPS }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(24, 30, 60).forEach { fps ->
                        FilterChip(
                            selected = config.fps == fps,
                            onClick = { onUpdateConfig { it.copy(fps = fps, preset = Preset.CUSTOM) } },
                            label = { LtrText(formatFps(fps)) }
                        )
                    }
                }

                SectionDivider()
                SectionSubLabel(stringResource(R.string.settings_resolution)) { activeHelpKey = SettingHelpKey.RESOLUTION }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    ResolutionMode.entries.forEach { mode ->
                        FilterChip(
                            selected = config.resolutionMode == mode,
                            onClick = { onUpdateConfig { it.copy(resolutionMode = mode, preset = Preset.CUSTOM) } },
                            label = { Text(resolutionLabel(mode)) }
                        )
                    }
                }

                SectionDivider()
                SwitchSettingRow(
                    label = stringResource(R.string.settings_record_native_then_scale),
                    subtitle = stringResource(R.string.settings_record_native_then_scale_note),
                    checked = config.recordNativeThenScale,
                    onCheckedChange = { checked ->
                        onUpdateConfig { it.copy(recordNativeThenScale = checked) }
                    },
                    onHelpClick = { showNativeScaleHelp = true }
                )
            }
        }

        // Post-processing (auto-shrink after recording)
        item {
            SettingsSectionCard(
                title = stringResource(R.string.pp_title),
                icon = Icons.Rounded.AutoFixHigh
            ) {
                SectionSubLabel(stringResource(R.string.pp_mode_label)) { activeHelpKey = SettingHelpKey.POST_PROCESS }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    PostProcessMode.entries.forEach { mode ->
                        FilterChip(
                            selected = config.postProcessMode == mode,
                            onClick = { onUpdateConfig { it.copy(postProcessMode = mode) } },
                            label = {
                                Text(
                                    stringResource(
                                        when (mode) {
                                            PostProcessMode.OFF -> R.string.pp_mode_off
                                            PostProcessMode.ASK -> R.string.pp_mode_ask
                                            PostProcessMode.AUTO -> R.string.pp_mode_auto
                                        }
                                    )
                                )
                            }
                        )
                    }
                }

                if (config.postProcessMode != PostProcessMode.OFF) {
                    SectionDivider()
                    SectionSubLabel(stringResource(R.string.codec_label)) { activeHelpKey = SettingHelpKey.CODEC }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        VideoCodec.entries.forEach { codec ->
                            FilterChip(
                                selected = config.postProcessCodec == codec,
                                onClick = { onUpdateConfig { it.copy(postProcessCodec = codec) } },
                                label = { LtrText(LocaleHelper.bidiLtr(codec.displayLabel)) }
                            )
                        }
                    }

                    SectionDivider()
                    SliderSettingRow(
                        label = stringResource(R.string.pp_target_percent),
                        valueLabel = LocaleHelper.bidiLtr("${config.postProcessTargetPercent}%"),
                        value = config.postProcessTargetPercent.toFloat(),
                        valueRange = 20f..80f,
                        steps = 11,
                        onValueChange = { pct ->
                            val snapped = ((pct / 5f).roundToInt() * 5).coerceIn(20, 80)
                            onUpdateConfig { it.copy(postProcessTargetPercent = snapped) }
                        },
                        onHelpClick = { activeHelpKey = SettingHelpKey.POST_PROCESS_TARGET }
                    )

                    SectionDivider()
                    SectionSubLabel(stringResource(R.string.settings_audio_source)) { activeHelpKey = SettingHelpKey.AUDIO_SOURCE }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CompressorAudioMode.entries.forEach { mode ->
                            FilterChip(
                                selected = config.postProcessAudioMode == mode,
                                onClick = { onUpdateConfig { it.copy(postProcessAudioMode = mode) } },
                                label = {
                                    Text(
                                        stringResource(
                                            when (mode) {
                                                CompressorAudioMode.KEEP -> R.string.compress_audio_keep
                                                CompressorAudioMode.REENCODE -> R.string.compress_audio_reencode
                                                CompressorAudioMode.STRIP -> R.string.compress_audio_strip
                                            }
                                        )
                                    )
                                }
                            )
                        }
                    }

                    SectionDivider()
                    SwitchSettingRow(
                        label = stringResource(R.string.pp_delete_original),
                        subtitle = stringResource(R.string.pp_delete_original_note),
                        checked = config.postProcessDeleteOriginal,
                        onCheckedChange = { checked -> onUpdateConfig { it.copy(postProcessDeleteOriginal = checked) } },
                        onHelpClick = { activeHelpKey = SettingHelpKey.POST_PROCESS_DELETE }
                    )
                }
            }
        }

        // Audio & mixing
        item {
            SettingsSectionCard(
                title = stringResource(R.string.settings_audio),
                icon = Icons.Rounded.AudioFile
            ) {
                SectionSubLabel(stringResource(R.string.settings_audio_source)) { activeHelpKey = SettingHelpKey.AUDIO_SOURCE }
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    AudioSource.entries.forEach { source ->
                        FilterChip(
                            selected = config.audioSource == source,
                            onClick = { onUpdateConfig { it.copy(audioSource = source) } },
                            label = { Text(audioSourceLabel(source)) }
                        )
                    }
                }

                if (config.audioSource != AudioSource.NONE) {
                    SectionDivider()
                    SectionSubLabel(stringResource(R.string.settings_audio_bitrate)) { activeHelpKey = SettingHelpKey.AUDIO_BITRATE }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(64_000, 96_000, 128_000, 192_000).forEach { bps ->
                            FilterChip(
                                selected = config.audioBitrateBps == bps,
                                onClick = { onUpdateConfig { it.copy(audioBitrateBps = bps) } },
                                label = { LtrText(formatKbps(bps)) }
                            )
                        }
                    }

                    SectionDivider()
                    SectionSubLabel(stringResource(R.string.settings_sample_rate)) { activeHelpKey = SettingHelpKey.SAMPLE_RATE }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(44_100, 48_000).forEach { sr ->
                            FilterChip(
                                selected = config.audioSampleRate == sr,
                                onClick = { onUpdateConfig { it.copy(audioSampleRate = sr) } },
                                label = { LtrText(LocaleHelper.bidiLtr("${sr / 1000.0} kHz".replace(".0", ""))) }
                            )
                        }
                    }

                    SectionDivider()
                    SwitchSettingRow(
                        label = stringResource(R.string.settings_stereo),
                        checked = config.audioStereo,
                        onCheckedChange = { checked -> onUpdateConfig { it.copy(audioStereo = checked) } },
                        onHelpClick = { activeHelpKey = SettingHelpKey.STEREO }
                    )

                    if (config.audioSource == AudioSource.INTERNAL || config.audioSource == AudioSource.BOTH) {
                        SectionDivider()
                        SliderSettingRow(
                            label = stringResource(R.string.settings_internal_gain),
                            valueLabel = formatPercent(config.internalGain),
                            value = config.internalGain,
                            valueRange = 0f..2f,
                            onValueChange = { gain ->
                                val snapped = (gain * 20f).roundToInt() / 20f
                                onUpdateConfig { it.copy(internalGain = snapped) }
                            },
                            onHelpClick = { activeHelpKey = SettingHelpKey.GAIN }
                        )
                    }

                    if (config.audioSource == AudioSource.MIC || config.audioSource == AudioSource.BOTH) {
                        SectionDivider()
                        SliderSettingRow(
                            label = stringResource(R.string.settings_mic_gain),
                            valueLabel = formatPercent(config.micGain),
                            value = config.micGain,
                            valueRange = 0f..2f,
                            onValueChange = { gain ->
                                val snapped = (gain * 20f).roundToInt() / 20f
                                onUpdateConfig { it.copy(micGain = snapped) }
                            },
                            onHelpClick = { activeHelpKey = SettingHelpKey.GAIN }
                        )
                    }
                }
            }
        }

        // Floating pill & controls
        item {
            SettingsSectionCard(
                title = stringResource(R.string.settings_controls),
                icon = Icons.Rounded.Layers
            ) {
                SwitchSettingRow(
                    label = stringResource(R.string.settings_pill_enabled),
                    checked = config.floatingPillEnabled,
                    onCheckedChange = { enabled ->
                        onUpdateConfig { it.copy(floatingPillEnabled = enabled) }
                    },
                    onHelpClick = { activeHelpKey = SettingHelpKey.FLOATING_PILL }
                )

                if (config.floatingPillEnabled) {
                    SectionDivider()
                    SliderSettingRow(
                        label = stringResource(R.string.settings_pill_opacity),
                        valueLabel = formatPercent(config.floatingPillOpacity),
                        value = config.floatingPillOpacity,
                        valueRange = 0.35f..1.0f,
                        onValueChange = { v ->
                            onUpdateConfig { it.copy(floatingPillOpacity = (v * 20f).roundToInt() / 20f) }
                        },
                        onHelpClick = { activeHelpKey = SettingHelpKey.PILL_APPEARANCE }
                    )

                    SectionDivider()
                    SliderSettingRow(
                        label = stringResource(R.string.settings_pill_scale),
                        valueLabel = formatPercent(config.floatingPillScale),
                        value = config.floatingPillScale,
                        valueRange = 0.75f..1.35f,
                        onValueChange = { v ->
                            onUpdateConfig { it.copy(floatingPillScale = (v * 20f).roundToInt() / 20f) }
                        },
                        onHelpClick = { activeHelpKey = SettingHelpKey.PILL_APPEARANCE }
                    )
                }

                SectionDivider()
                SectionSubLabel(stringResource(R.string.settings_countdown)) { activeHelpKey = SettingHelpKey.COUNTDOWN }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(0, 3, 5, 10).forEach { sec ->
                        FilterChip(
                            selected = config.countdownSec == sec,
                            onClick = { onUpdateConfig { it.copy(countdownSec = sec) } },
                            label = {
                                if (sec == 0) {
                                    Text(stringResource(R.string.settings_countdown_off))
                                } else {
                                    LtrText(formatSeconds(sec))
                                }
                            }
                        )
                    }
                }

                SectionDivider()
                SwitchSettingRow(
                    label = stringResource(R.string.settings_stop_screen_off),
                    checked = config.stopOnScreenOff,
                    onCheckedChange = { checked -> onUpdateConfig { it.copy(stopOnScreenOff = checked) } },
                    onHelpClick = { activeHelpKey = SettingHelpKey.SCREEN_OFF }
                )

                SectionDivider()
                SwitchSettingRow(
                    label = stringResource(R.string.settings_show_touches),
                    subtitle = if (config.rootMode != RootMode.ROOT) {
                        stringResource(R.string.settings_show_touches_root_note)
                    } else null,
                    checked = config.showTouches,
                    enabled = config.rootMode == RootMode.ROOT,
                    onCheckedChange = { checked -> onUpdateConfig { it.copy(showTouches = checked) } },
                    onHelpClick = { activeHelpKey = SettingHelpKey.SHOW_TOUCHES }
                )
            }
        }

        // Root & permissions
        item {
            SettingsSectionCard(
                title = stringResource(R.string.settings_root_permissions),
                icon = Icons.Rounded.AdminPanelSettings
            ) {
                SectionSubLabel(stringResource(R.string.settings_capture_mode)) { activeHelpKey = SettingHelpKey.ROOT_MODE }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = config.rootMode == RootMode.ROOT,
                        onClick = { onUpdateConfig { it.copy(rootMode = RootMode.ROOT) } },
                        label = { Text(stringResource(R.string.mode_root_title)) }
                    )
                    FilterChip(
                        selected = config.rootMode == RootMode.STANDARD,
                        onClick = {
                            onUpdateConfig {
                                it.copy(
                                    rootMode = RootMode.STANDARD,
                                    showTouches = false,
                                    gpuBoostDuringRecord = false
                                )
                            }
                        },
                        label = { Text(stringResource(R.string.mode_standard_title)) }
                    )
                }

                if (config.rootMode == RootMode.ROOT) {
                    SectionDivider()
                    SwitchSettingRow(
                        label = stringResource(R.string.settings_auto_skip_consent),
                        checked = config.autoSkipConsent,
                        onCheckedChange = { checked -> onUpdateConfig { it.copy(autoSkipConsent = checked) } },
                        onHelpClick = { activeHelpKey = SettingHelpKey.AUTO_SKIP_CONSENT }
                    )
                    SectionDivider()
                    SwitchSettingRow(
                        label = stringResource(R.string.settings_gpu_boost),
                        subtitle = stringResource(R.string.settings_gpu_boost_note),
                        checked = config.gpuBoostDuringRecord,
                        onCheckedChange = { checked -> onUpdateConfig { it.copy(gpuBoostDuringRecord = checked) } }
                    )
                }

                SectionDivider()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.settings_overlay_permission),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = stringResource(
                                if (hasOverlayPermission) R.string.settings_granted else R.string.settings_not_granted
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (hasOverlayPermission) {
                                MaterialTheme.colorScheme.tertiary
                            } else {
                                MaterialTheme.colorScheme.error
                            }
                        )
                    }
                    if (hasOverlayPermission) {
                        Icon(
                            imageVector = Icons.Rounded.CheckCircle,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.tertiary,
                            modifier = Modifier.size(22.dp)
                        )
                    } else {
                        OutlinedButton(onClick = onRequestOverlayPermission) {
                            Text(stringResource(R.string.action_grant))
                        }
                    }
                }
            }
        }

        // Language
        item {
            SettingsSectionCard(
                title = stringResource(R.string.settings_language),
                icon = Icons.Rounded.Language
            ) {
                SectionSubLabel(stringResource(R.string.settings_language)) { activeHelpKey = SettingHelpKey.LANGUAGE }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = config.language == AppLanguage.SYSTEM,
                        onClick = { onLanguageSelected(AppLanguage.SYSTEM) },
                        label = { Text(stringResource(R.string.lang_system)) }
                    )
                    FilterChip(
                        selected = config.language == AppLanguage.EN,
                        onClick = { onLanguageSelected(AppLanguage.EN) },
                        label = { LtrText(stringResource(R.string.lang_en)) }
                    )
                    FilterChip(
                        selected = config.language == AppLanguage.FA,
                        onClick = { onLanguageSelected(AppLanguage.FA) },
                        label = { Text(stringResource(R.string.lang_fa)) }
                    )
                }
            }
        }

        // About & Rust Native status
        item {
            SettingsSectionCard(
                title = stringResource(R.string.settings_about),
                icon = Icons.Rounded.Info
            ) {
                Text(
                    text = stringResource(R.string.about_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                SectionDivider()
                InfoRow(
                    label = stringResource(R.string.about_version),
                    value = LocaleHelper.bidiLtr(versionName),
                    ltrValue = true
                )
                Spacer(Modifier.height(6.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Code,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = stringResource(R.string.about_rust_core),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Surface(
                        shape = MaterialTheme.shapes.small,
                        color = if (NativeCore.isNativeLoaded()) {
                            MaterialTheme.colorScheme.tertiaryContainer
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHighest
                        }
                    ) {
                        Text(
                            text = stringResource(
                                if (NativeCore.isNativeLoaded()) {
                                    R.string.about_native_loaded
                                } else {
                                    R.string.about_native_fallback
                                }
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = if (NativeCore.isNativeLoaded()) {
                                MaterialTheme.colorScheme.onTertiaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                InfoRow(
                    label = stringResource(R.string.about_license),
                    value = LocaleHelper.bidiLtr(stringResource(R.string.about_license_value)),
                    ltrValue = true
                )
            }
        }
    }

    activeHelpKey?.let { key ->
        SettingHelpBottomSheet(
            key = key,
            onDismiss = { activeHelpKey = null }
        )
    }

    if (showNativeScaleHelp) {
        NativeThenScaleHelpSheet(onDismiss = { showNativeScaleHelp = false })
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NativeThenScaleHelpSheet(onDismiss: () -> Unit) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val steps = listOf(
        R.string.help_native_scale_s1,
        R.string.help_native_scale_s2,
        R.string.help_native_scale_s3
    )

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = stringResource(R.string.help_native_scale_title),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = stringResource(R.string.help_native_scale_summary),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainerHigh
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.errorContainer) {
                        LtrText(
                            text = LocaleHelper.bidiLtr("REC NATIVE"),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                        )
                    }
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.primaryContainer) {
                        LtrText(
                            text = LocaleHelper.bidiLtr("HW SCALE"),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                        )
                    }
                    Icon(
                        imageVector = Icons.AutoMirrored.Rounded.ArrowForward,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Surface(shape = MaterialTheme.shapes.small, color = MaterialTheme.colorScheme.tertiaryContainer) {
                        LtrText(
                            text = LocaleHelper.bidiLtr("TARGET MP4"),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onTertiaryContainer,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
                        )
                    }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.help_steps_title),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )
                steps.forEachIndexed { idx, resId ->
                    Row(
                        verticalAlignment = Alignment.Top,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .padding(top = 2.dp)
                                .size(22.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primaryContainer),
                            contentAlignment = Alignment.Center
                        ) {
                            LtrText(
                                text = LocaleHelper.bidiLtr("${idx + 1}"),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                        }
                        Text(
                            text = stringResource(resId),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsSectionCard(
    title: String,
    icon: ImageVector,
    content: @Composable ColumnScope.() -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(20.dp)
                )
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            Spacer(Modifier.height(2.dp))
            content()
        }
    }
}

@Composable
private fun SectionSubLabel(
    text: String,
    onHelpClick: (() -> Unit)? = null
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        if (onHelpClick != null) {
            HelpIconButton(onClick = onHelpClick)
        }
    }
}

@Composable
private fun SectionDivider() {
    HorizontalDivider(
        modifier = Modifier.padding(vertical = 4.dp),
        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
    )
}

@Composable
private fun SwitchSettingRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    subtitle: String? = null,
    enabled: Boolean = true,
    onHelpClick: (() -> Unit)? = null
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (enabled) {
                        MaterialTheme.colorScheme.onSurface
                    } else {
                        MaterialTheme.colorScheme.onSurface.copy(alpha = 0.5f)
                    }
                )
                if (onHelpClick != null) {
                    HelpIconButton(onClick = onHelpClick)
                }
            }
            if (subtitle != null) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled
        )
    }
}

@Composable
private fun SliderSettingRow(
    label: String,
    valueLabel: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    steps: Int = 0,
    onHelpClick: (() -> Unit)? = null
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (onHelpClick != null) {
                    HelpIconButton(onClick = onHelpClick)
                }
            }
            LtrText(
                text = valueLabel,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary
            )
        }
        Slider(
            value = value.coerceIn(valueRange.start, valueRange.endInclusive),
            onValueChange = onValueChange,
            valueRange = valueRange,
            steps = steps
        )
    }
}

@Composable
private fun InfoRow(label: String, value: String, ltrValue: Boolean = false) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
        if (ltrValue) {
            LtrText(
                text = value,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            Text(
                text = value,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
fun resolutionLabel(mode: ResolutionMode): String = when (mode) {
    ResolutionMode.OVERRIDE -> stringResource(R.string.res_override)
    ResolutionMode.PHYSICAL -> stringResource(R.string.res_physical)
    ResolutionMode.P1080 -> LocaleHelper.bidiLtr(stringResource(R.string.res_1080p))
    ResolutionMode.P720 -> LocaleHelper.bidiLtr(stringResource(R.string.res_720p))
    ResolutionMode.P540 -> LocaleHelper.bidiLtr(stringResource(R.string.res_540p))
    ResolutionMode.P480 -> LocaleHelper.bidiLtr(stringResource(R.string.res_480p))
}

@Composable
fun audioSourceLabel(source: AudioSource): String = when (source) {
    AudioSource.NONE -> stringResource(R.string.audio_none)
    AudioSource.INTERNAL -> stringResource(R.string.audio_internal)
    AudioSource.MIC -> stringResource(R.string.audio_mic)
    AudioSource.BOTH -> stringResource(R.string.audio_both)
}

@Composable
fun presetLabel(preset: Preset): String = when (preset) {
    Preset.ULTRA_SAVER -> stringResource(R.string.preset_ultra_saver)
    Preset.BALANCED -> stringResource(R.string.preset_balanced)
    Preset.CRISP_60 -> stringResource(R.string.preset_crisp_60)
    Preset.HIGH_QUALITY -> stringResource(R.string.preset_high)
    Preset.CUSTOM -> stringResource(R.string.preset_custom)
}
