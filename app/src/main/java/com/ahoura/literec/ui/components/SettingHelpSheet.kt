package com.ahoura.literec.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowForward
import androidx.compose.material.icons.outlined.HelpOutline
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.ahoura.literec.R
import com.ahoura.literec.util.LocaleHelper

enum class SettingHelpKey {
    CODEC,
    BITRATE_MODE,
    VIDEO_BITRATE,
    GOP,
    FPS,
    RESOLUTION,
    AUDIO_SOURCE,
    AUDIO_BITRATE,
    SAMPLE_RATE,
    STEREO,
    GAIN,
    POST_PROCESS,
    POST_PROCESS_TARGET,
    POST_PROCESS_DELETE,
    FLOATING_PILL,
    PILL_APPEARANCE,
    COUNTDOWN,
    SCREEN_OFF,
    SHOW_TOUCHES,
    ROOT_MODE,
    AUTO_SKIP_CONSENT,
    LANGUAGE
}

@Composable
fun HelpIconButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    IconButton(
        onClick = onClick,
        modifier = modifier.size(28.dp)
    ) {
        Icon(
            imageVector = Icons.Outlined.HelpOutline,
            contentDescription = stringResource(R.string.help_cd),
            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.78f),
            modifier = Modifier.size(18.dp)
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingHelpBottomSheet(
    key: SettingHelpKey,
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val content = helpContentFor(key)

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
                text = stringResource(content.titleRes),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )

            Text(
                text = stringResource(content.summaryRes),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            // Visual diagram tailored to this setting
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = MaterialTheme.shapes.large,
                color = MaterialTheme.colorScheme.surfaceContainerHigh
            ) {
                Box(modifier = Modifier.padding(14.dp)) {
                    HelpVisualDiagram(key)
                }
            }

            // Step-by-step quick guide
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = stringResource(R.string.help_steps_title),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.primary
                )
                content.stepResIds.forEachIndexed { idx, resId ->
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

private data class HelpContent(
    val titleRes: Int,
    val summaryRes: Int,
    val stepResIds: List<Int>
)

private fun helpContentFor(key: SettingHelpKey): HelpContent = when (key) {
    SettingHelpKey.CODEC -> HelpContent(
        R.string.help_codec_title,
        R.string.help_codec_summary,
        listOf(R.string.help_codec_s1, R.string.help_codec_s2, R.string.help_codec_s3)
    )
    SettingHelpKey.BITRATE_MODE -> HelpContent(
        R.string.help_bmode_title,
        R.string.help_bmode_summary,
        listOf(R.string.help_bmode_s1, R.string.help_bmode_s2)
    )
    SettingHelpKey.VIDEO_BITRATE -> HelpContent(
        R.string.help_bitrate_title,
        R.string.help_bitrate_summary,
        listOf(R.string.help_bitrate_s1, R.string.help_bitrate_s2)
    )
    SettingHelpKey.GOP -> HelpContent(
        R.string.help_gop_title,
        R.string.help_gop_summary,
        listOf(R.string.help_gop_s1, R.string.help_gop_s2, R.string.help_gop_s3)
    )
    SettingHelpKey.FPS -> HelpContent(
        R.string.help_fps_title,
        R.string.help_fps_summary,
        listOf(R.string.help_fps_s1, R.string.help_fps_s2)
    )
    SettingHelpKey.RESOLUTION -> HelpContent(
        R.string.help_res_title,
        R.string.help_res_summary,
        listOf(R.string.help_res_s1, R.string.help_res_s2)
    )
    SettingHelpKey.AUDIO_SOURCE -> HelpContent(
        R.string.help_audio_title,
        R.string.help_audio_summary,
        listOf(R.string.help_audio_s1, R.string.help_audio_s2)
    )
    SettingHelpKey.AUDIO_BITRATE -> HelpContent(
        R.string.help_abps_title,
        R.string.help_abps_summary,
        listOf(R.string.help_abps_s1, R.string.help_abps_s2)
    )
    SettingHelpKey.SAMPLE_RATE -> HelpContent(
        R.string.help_sr_title,
        R.string.help_sr_summary,
        listOf(R.string.help_sr_s1, R.string.help_sr_s2)
    )
    SettingHelpKey.STEREO -> HelpContent(
        R.string.help_stereo_title,
        R.string.help_stereo_summary,
        listOf(R.string.help_stereo_s1, R.string.help_stereo_s2)
    )
    SettingHelpKey.GAIN -> HelpContent(
        R.string.help_gain_title,
        R.string.help_gain_summary,
        listOf(R.string.help_gain_s1, R.string.help_gain_s2)
    )
    SettingHelpKey.POST_PROCESS -> HelpContent(
        R.string.help_pp_title,
        R.string.help_pp_summary,
        listOf(R.string.help_pp_s1, R.string.help_pp_s2, R.string.help_pp_s3)
    )
    SettingHelpKey.POST_PROCESS_TARGET -> HelpContent(
        R.string.help_pp_target_title,
        R.string.help_pp_target_summary,
        listOf(R.string.help_pp_target_s1, R.string.help_pp_target_s2)
    )
    SettingHelpKey.POST_PROCESS_DELETE -> HelpContent(
        R.string.help_pp_del_title,
        R.string.help_pp_del_summary,
        listOf(R.string.help_pp_del_s1, R.string.help_pp_del_s2)
    )
    SettingHelpKey.FLOATING_PILL -> HelpContent(
        R.string.help_pill_title,
        R.string.help_pill_summary,
        listOf(R.string.help_pill_s1, R.string.help_pill_s2)
    )
    SettingHelpKey.PILL_APPEARANCE -> HelpContent(
        R.string.help_pill_style_title,
        R.string.help_pill_style_summary,
        listOf(R.string.help_pill_style_s1, R.string.help_pill_style_s2)
    )
    SettingHelpKey.COUNTDOWN -> HelpContent(
        R.string.help_countdown_title,
        R.string.help_countdown_summary,
        listOf(R.string.help_countdown_s1, R.string.help_countdown_s2)
    )
    SettingHelpKey.SCREEN_OFF -> HelpContent(
        R.string.help_screenoff_title,
        R.string.help_screenoff_summary,
        listOf(R.string.help_screenoff_s1, R.string.help_screenoff_s2)
    )
    SettingHelpKey.SHOW_TOUCHES -> HelpContent(
        R.string.help_touches_title,
        R.string.help_touches_summary,
        listOf(R.string.help_touches_s1, R.string.help_touches_s2)
    )
    SettingHelpKey.ROOT_MODE -> HelpContent(
        R.string.help_root_title,
        R.string.help_root_summary,
        listOf(R.string.help_root_s1, R.string.help_root_s2)
    )
    SettingHelpKey.AUTO_SKIP_CONSENT -> HelpContent(
        R.string.help_autoskip_title,
        R.string.help_autoskip_summary,
        listOf(R.string.help_autoskip_s1, R.string.help_autoskip_s2)
    )
    SettingHelpKey.LANGUAGE -> HelpContent(
        R.string.help_lang_title,
        R.string.help_lang_summary,
        listOf(R.string.help_lang_s1, R.string.help_lang_s2)
    )
}

@Composable
private fun HelpVisualDiagram(key: SettingHelpKey) {
    val primary = MaterialTheme.colorScheme.primary
    val tertiary = MaterialTheme.colorScheme.tertiary
    val muted = MaterialTheme.colorScheme.outlineVariant

    when (key) {
        SettingHelpKey.CODEC -> {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                BarComparisonRow("H.264", 1.0f, muted, "~100%")
                BarComparisonRow("H.265", 0.52f, primary, "~52%")
            }
        }
        SettingHelpKey.GOP -> {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                GopTimelineRow("1s", listOf(true, false, true, false, true, false), muted)
                GopTimelineRow("10s", listOf(true, false, false, false, false, false), tertiary)
            }
        }
        SettingHelpKey.BITRATE_MODE -> {
            Canvas(modifier = Modifier.fillMaxWidth().height(54.dp)) {
                val h = size.height
                val w = size.width
                // CBR flat line
                drawLine(muted, Offset(0f, h * 0.45f), Offset(w, h * 0.45f), strokeWidth = 5f, cap = StrokeCap.Round)
                // VBR adaptive wave
                val path = Path().apply {
                    moveTo(0f, h * 0.8f)
                    cubicTo(w * 0.2f, h * 0.82f, w * 0.28f, h * 0.12f, w * 0.45f, h * 0.2f)
                    cubicTo(w * 0.62f, h * 0.3f, w * 0.72f, h * 0.82f, w, h * 0.75f)
                }
                drawPath(path, primary, style = Stroke(width = 6f, cap = StrokeCap.Round))
            }
            Spacer(Modifier.height(4.dp))
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                LtrText(LocaleHelper.bidiLtr("VBR (Smart)"), style = MaterialTheme.typography.labelSmall, color = primary)
                LtrText(LocaleHelper.bidiLtr("CBR (Flat)"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        SettingHelpKey.POST_PROCESS, SettingHelpKey.POST_PROCESS_TARGET, SettingHelpKey.POST_PROCESS_DELETE -> {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                FlowBadge(LocaleHelper.bidiLtr("REC"), MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer)
                Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowBadge(LocaleHelper.bidiLtr("HW SHRINK"), MaterialTheme.colorScheme.primaryContainer, MaterialTheme.colorScheme.onPrimaryContainer)
                Icon(Icons.AutoMirrored.Rounded.ArrowForward, contentDescription = null, modifier = Modifier.size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowBadge(LocaleHelper.bidiLtr("-60% MP4"), MaterialTheme.colorScheme.tertiaryContainer, MaterialTheme.colorScheme.onTertiaryContainer)
            }
        }
        SettingHelpKey.FPS -> {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                BarComparisonRow("24 fps", 0.4f, muted, "Lite")
                BarComparisonRow("30 fps", 0.55f, primary, "Best")
                BarComparisonRow("60 fps", 1.0f, tertiary, "Smooth")
            }
        }
        SettingHelpKey.RESOLUTION -> {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.Bottom
            ) {
                ResBox("1080p", 50, muted)
                ResBox("792p", 40, primary)
                ResBox("720p", 34, tertiary)
                ResBox("540p", 26, muted)
            }
        }
        else -> {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Canvas(modifier = Modifier.width(64.dp).height(24.dp)) {
                    drawRoundRect(
                        color = primary.copy(alpha = 0.25f),
                        topLeft = Offset.Zero,
                        size = Size(size.width, size.height),
                        cornerRadius = CornerRadius(24f, 24f)
                    )
                    drawCircle(primary, radius = 9f, center = Offset(18f, size.height / 2f))
                    drawLine(primary, Offset(34f, size.height / 2f), Offset(52f, size.height / 2f), strokeWidth = 5f, cap = StrokeCap.Round)
                }
                Text(
                    text = stringResource(R.string.help_visual_tip_tag),
                    style = MaterialTheme.typography.labelMedium,
                    color = primary
                )
            }
        }
    }
}

@Composable
private fun BarComparisonRow(label: String, fraction: Float, color: Color, tag: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        LtrText(LocaleHelper.bidiLtr(label), style = MaterialTheme.typography.labelMedium, modifier = Modifier.width(52.dp))
        Box(
            modifier = Modifier
                .weight(1f)
                .height(10.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.surfaceContainerHighest)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction)
                    .height(10.dp)
                    .clip(CircleShape)
                    .background(color)
            )
        }
        LtrText(LocaleHelper.bidiLtr(tag), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(44.dp))
    }
}

@Composable
private fun GopTimelineRow(label: String, frames: List<Boolean>, color: Color) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        LtrText(LocaleHelper.bidiLtr(label), style = MaterialTheme.typography.labelMedium, modifier = Modifier.width(34.dp))
        Row(modifier = Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            frames.forEach { isKey ->
                Box(
                    modifier = Modifier
                        .height(if (isKey) 18.dp else 8.dp)
                        .weight(if (isKey) 1.6f else 1f)
                        .clip(MaterialTheme.shapes.extraSmall)
                        .background(if (isKey) color else color.copy(alpha = 0.35f))
                )
            }
        }
    }
}

@Composable
private fun FlowBadge(text: String, bg: Color, fg: Color) {
    Surface(shape = MaterialTheme.shapes.small, color = bg) {
        LtrText(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = fg,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp)
        )
    }
}

@Composable
private fun ResBox(label: String, heightDp: Int, color: Color) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(
            modifier = Modifier
                .width((heightDp * 0.56f).dp)
                .height(heightDp.dp)
                .clip(MaterialTheme.shapes.small)
                .background(color.copy(alpha = 0.25f))
        )
        LtrText(LocaleHelper.bidiLtr(label), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
