package com.ahoura.literec.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Compress
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.VideoFile
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.ahoura.literec.R
import com.ahoura.literec.compressor.CompressorOptions
import com.ahoura.literec.compressor.VideoCompressorEngine
import com.ahoura.literec.compressor.VideoInfo
import com.ahoura.literec.config.CompressorAudioMode
import com.ahoura.literec.config.RecordConfig
import com.ahoura.literec.config.VideoCodec
import com.ahoura.literec.core.NativeCore
import com.ahoura.literec.ui.components.LtrText
import com.ahoura.literec.ui.components.formatFps
import com.ahoura.literec.ui.components.formatMb
import com.ahoura.literec.ui.components.formatMbps
import com.ahoura.literec.ui.components.formatPercent
import com.ahoura.literec.ui.components.formatResolution
import com.ahoura.literec.util.LocaleHelper
import com.ahoura.literec.util.RecordingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.min
import kotlin.math.roundToInt

private enum class CompressTargetMode { PRESET, TARGET_MB, BITRATE }

private enum class ScaleOption(val labelRes: Int) {
    S100(R.string.compress_scale_100),
    S75(R.string.compress_scale_75),
    P720(R.string.compress_scale_720p),
    P540(R.string.compress_scale_540p),
    P480(R.string.compress_scale_480p)
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CompressScreen(
    config: RecordConfig,
    preselectedUri: Uri?,
    onPreselectedConsumed: () -> Unit,
    onCompressionSaved: (Uri) -> Unit,
    onPlayUri: (Uri) -> Unit,
    contentPadding: PaddingValues
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val compressor = remember { VideoCompressorEngine() }

    var selectedUri by remember { mutableStateOf<Uri?>(null) }
    var videoInfo by remember { mutableStateOf<VideoInfo?>(null) }
    var probeFailed by remember { mutableStateOf(false) }

    var targetMode by remember { mutableStateOf(CompressTargetMode.PRESET) }
    var codec by remember(config.compressorDefaultCodec) { mutableStateOf(config.compressorDefaultCodec) }
    var scaleOption by remember { mutableStateOf(ScaleOption.S100) }
    var targetFps by remember { mutableIntStateOf(0) } // 0 = source
    var audioMode by remember(config.compressorDefaultAudioMode) { mutableStateOf(config.compressorDefaultAudioMode) }
    var targetMb by remember { mutableFloatStateOf(15f) }
    var customBitrateMbps by remember { mutableFloatStateOf(2.0f) }

    var isCompressing by remember { mutableStateOf(false) }
    var progress by remember { mutableFloatStateOf(0f) }
    var savedUri by remember { mutableStateOf<Uri?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }

    fun loadUri(uri: Uri) {
        selectedUri = uri
        savedUri = null
        errorMessage = null
        probeFailed = false
        scope.launch {
            val probed = withContext(Dispatchers.IO) { compressor.probe(context, uri) }
            videoInfo = probed
            if (probed == null) {
                probeFailed = true
            } else {
                val srcMb = (probed.sizeBytes / (1024f * 1024f)).coerceAtLeast(1f)
                targetMb = (srcMb * 0.5f).coerceIn(1f, srcMb)
            }
        }
    }

    LaunchedEffect(preselectedUri) {
        if (preselectedUri != null) {
            loadUri(preselectedUri)
            onPreselectedConsumed()
        }
    }

    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) loadUri(uri)
    }

    val info = videoInfo
    val scaleFactor = remember(info, scaleOption) {
        if (info == null) return@remember 1f
        val shortSide = min(info.width, info.height).coerceAtLeast(1)
        when (scaleOption) {
            ScaleOption.S100 -> 1f
            ScaleOption.S75 -> 0.75f
            ScaleOption.P720 -> (720f / shortSide).coerceAtMost(1f)
            ScaleOption.P540 -> (540f / shortSide).coerceAtMost(1f)
            ScaleOption.P480 -> (480f / shortSide).coerceAtMost(1f)
        }
    }

    val outW = if (info != null) NativeCore.alignDimension((info.width * scaleFactor).roundToInt(), 16) else 0
    val outH = if (info != null) NativeCore.alignDimension((info.height * scaleFactor).roundToInt(), 16) else 0
    val outFps = if (info != null) (if (targetFps > 0) targetFps else info.fps).coerceIn(15, 60) else 30
    val effectiveAudioBps = if (info?.audioMime != null && audioMode != CompressorAudioMode.STRIP) {
        if (audioMode == CompressorAudioMode.KEEP) info.audioBitrateBps else 96_000
    } else 0

    val estVideoBps = remember(info, targetMode, codec, outW, outH, outFps, targetMb, customBitrateMbps, effectiveAudioBps) {
        if (info == null) return@remember 0
        when (targetMode) {
            CompressTargetMode.PRESET -> NativeCore.estimateBitrateBps(
                width = outW,
                height = outH,
                fps = outFps,
                codecId = codec.codecId,
                qualityLevel = 1
            )
            CompressTargetMode.TARGET_MB -> NativeCore.solveCompressorBitrate(
                durationMs = info.durationMs,
                targetBytes = (targetMb * 1024f * 1024f).toLong(),
                audioBps = effectiveAudioBps,
                width = outW,
                height = outH,
                fps = outFps,
                codecId = codec.codecId
            )
            CompressTargetMode.BITRATE -> (customBitrateMbps * 1_000_000f).roundToInt()
        }
    }

    val estOutputBytes = remember(info, estVideoBps, effectiveAudioBps) {
        if (info == null || info.durationMs <= 0L) return@remember 0L
        val durationSec = info.durationMs / 1000.0
        val totalBps = estVideoBps.toDouble() + effectiveAudioBps.toDouble()
        (totalBps * durationSec / 8.0 * 1.02).toLong()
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
        if (info == null) {
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.extraLarge,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.VideoFile,
                            contentDescription = null,
                            modifier = Modifier.size(44.dp),
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = stringResource(R.string.compress_empty_title),
                            style = MaterialTheme.typography.headlineSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = stringResource(
                                if (probeFailed) R.string.compress_probe_failed else R.string.compress_empty_subtitle
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (probeFailed) {
                                MaterialTheme.colorScheme.error
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        )
                        Spacer(Modifier.height(4.dp))
                        Button(
                            onClick = {
                                picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
                            },
                            modifier = Modifier.height(50.dp),
                            shape = RoundedCornerShape(25.dp)
                        ) {
                            Text(stringResource(R.string.compress_pick_video))
                        }
                    }
                }
            }
        } else {
            // Source card
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainerHigh
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.VideoFile,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(28.dp)
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            LtrText(
                                text = LocaleHelper.bidiLtr(info.displayName),
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            val meta = buildString {
                                append(LocaleHelper.bidiLtr(RecordingsRepository.formatSize(info.sizeBytes)))
                                append(" · ")
                                append(LocaleHelper.bidiLtr(RecordingsRepository.formatDuration(info.durationMs)))
                                append(" · ")
                                append(formatResolution(info.width, info.height))
                                append(" · ")
                                append(
                                    LocaleHelper.bidiLtr(
                                        if (info.videoMime.contains("hevc", ignoreCase = true)) "H.265" else "H.264"
                                    )
                                )
                            }
                            LtrText(
                                text = meta,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        TextButton(
                            enabled = !isCompressing,
                            onClick = {
                                picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
                            }
                        ) {
                            Text(stringResource(R.string.compress_change_video))
                        }
                    }
                }
            }

            // Options card
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainer
                ) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.compress_target_mode),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                            val items = listOf(
                                CompressTargetMode.PRESET to R.string.compress_mode_preset,
                                CompressTargetMode.TARGET_MB to R.string.compress_mode_size,
                                CompressTargetMode.BITRATE to R.string.compress_mode_bitrate
                            )
                            items.forEachIndexed { idx, (mode, labelRes) ->
                                SegmentedButton(
                                    selected = targetMode == mode,
                                    onClick = { targetMode = mode },
                                    enabled = !isCompressing,
                                    shape = SegmentedButtonDefaults.itemShape(idx, items.size),
                                    label = { Text(stringResource(labelRes), maxLines = 1) }
                                )
                            }
                        }

                        if (targetMode == CompressTargetMode.TARGET_MB) {
                            val maxMb = (info.sizeBytes / (1024f * 1024f)).coerceAtLeast(2f)
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = stringResource(R.string.compress_target_size),
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                LtrText(
                                    text = formatMb((targetMb * 1024f * 1024f).toLong()),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            Slider(
                                value = targetMb.coerceIn(1f, maxMb),
                                onValueChange = { targetMb = it },
                                valueRange = 1f..maxMb,
                                enabled = !isCompressing
                            )
                        } else if (targetMode == CompressTargetMode.BITRATE) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = stringResource(R.string.compress_target_bitrate),
                                    style = MaterialTheme.typography.bodyMedium
                                )
                                LtrText(
                                    text = formatMbps((customBitrateMbps * 1_000_000f).roundToInt()),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                            Slider(
                                value = customBitrateMbps,
                                onValueChange = { customBitrateMbps = (it * 2f).roundToInt() / 2f },
                                valueRange = 0.5f..15f,
                                enabled = !isCompressing
                            )
                        }

                        Text(
                            text = stringResource(R.string.codec_label),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            VideoCodec.entries.forEach { c ->
                                FilterChip(
                                    selected = codec == c,
                                    onClick = { codec = c },
                                    enabled = !isCompressing,
                                    label = { LtrText(LocaleHelper.bidiLtr(c.displayLabel)) }
                                )
                            }
                        }

                        Text(
                            text = stringResource(R.string.compress_scale),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            ScaleOption.entries.forEach { opt ->
                                FilterChip(
                                    selected = scaleOption == opt,
                                    onClick = { scaleOption = opt },
                                    enabled = !isCompressing,
                                    label = { LtrText(LocaleHelper.bidiLtr(stringResource(opt.labelRes))) }
                                )
                            }
                        }

                        Text(
                            text = stringResource(R.string.settings_fps),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(0, 24, 30, 60).forEach { fps ->
                                FilterChip(
                                    selected = targetFps == fps,
                                    onClick = { targetFps = fps },
                                    enabled = !isCompressing,
                                    label = {
                                        if (fps == 0) {
                                            Text(stringResource(R.string.compress_fps_original))
                                        } else {
                                            LtrText(formatFps(fps))
                                        }
                                    }
                                )
                            }
                        }

                        Text(
                            text = stringResource(R.string.compress_audio_mode),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            val modes = listOf(
                                CompressorAudioMode.KEEP to R.string.compress_audio_keep,
                                CompressorAudioMode.REENCODE to R.string.compress_audio_reencode,
                                CompressorAudioMode.STRIP to R.string.compress_audio_strip
                            )
                            modes.forEach { (mode, labelRes) ->
                                FilterChip(
                                    selected = audioMode == mode,
                                    onClick = { audioMode = mode },
                                    enabled = !isCompressing,
                                    label = { Text(stringResource(labelRes)) }
                                )
                            }
                        }
                    }
                }
            }

            // Estimated output card
            item {
                val savingsPct = if (info.sizeBytes > 0L) {
                    ((1.0 - estOutputBytes.toDouble() / info.sizeBytes.toDouble()) * 100.0).roundToInt()
                } else 0

                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(
                                text = stringResource(R.string.compress_estimated_output),
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                            LtrText(
                                text = "${formatResolution(outW, outH)} · ${formatFps(outFps)} · ${formatMbps(estVideoBps)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f)
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            LtrText(
                                text = formatMb(estOutputBytes),
                                style = MaterialTheme.typography.titleMedium,
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                            Text(
                                text = if (savingsPct >= 0) {
                                    stringResource(
                                        R.string.compress_savings,
                                        LocaleHelper.bidiLtr("$savingsPct%")
                                    )
                                } else {
                                    stringResource(R.string.compress_larger)
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = if (savingsPct >= 0) {
                                    MaterialTheme.colorScheme.tertiary
                                } else {
                                    MaterialTheme.colorScheme.error
                                }
                            )
                        }
                    }
                }
            }

            // Action / Progress
            item {
                AnimatedVisibility(visible = isCompressing) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(bottom = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.compress_in_progress, formatPercent(progress)),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        LinearProgressIndicator(
                            progress = { progress.coerceIn(0f, 1f) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(8.dp)
                        )
                    }
                }

                if (isCompressing) {
                    OutlinedButton(
                        onClick = { compressor.cancel() },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp),
                        shape = RoundedCornerShape(27.dp)
                    ) {
                        Icon(Icons.Rounded.Close, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(stringResource(R.string.action_cancel))
                    }
                } else {
                    Button(
                        onClick = {
                            val src = selectedUri ?: return@Button
                            isCompressing = true
                            progress = 0f
                            savedUri = null
                            errorMessage = null
                            val opts = CompressorOptions(
                                codec = codec,
                                resolutionScale = scaleFactor,
                                targetFps = targetFps,
                                targetSizeMb = if (targetMode == CompressTargetMode.TARGET_MB) targetMb else null,
                                customBitrateBps = if (targetMode == CompressTargetMode.BITRATE) {
                                    (customBitrateMbps * 1_000_000f).roundToInt()
                                } else null,
                                iFrameIntervalSec = config.iFrameIntervalSec,
                                audioMode = audioMode,
                                audioBitrateBps = if (audioMode == CompressorAudioMode.REENCODE) 96_000 else config.audioBitrateBps
                            )
                            scope.launch {
                                val res = compressor.compress(context, src, opts) { p ->
                                    progress = p
                                }
                                isCompressing = false
                                res.onSuccess { uri ->
                                    savedUri = uri
                                    onCompressionSaved(uri)
                                }.onFailure { err ->
                                    errorMessage = err.message ?: "Unknown error"
                                }
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(54.dp),
                        shape = RoundedCornerShape(27.dp)
                    ) {
                        Icon(Icons.Rounded.Compress, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.compress_start),
                            style = MaterialTheme.typography.titleMedium
                        )
                    }
                }

                savedUri?.let { uri ->
                    Spacer(Modifier.height(10.dp))
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.large,
                        color = MaterialTheme.colorScheme.tertiaryContainer
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    Icons.Rounded.CheckCircle,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onTertiaryContainer
                                )
                                Text(
                                    text = stringResource(R.string.compress_success),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onTertiaryContainer
                                )
                            }
                            TextButton(onClick = { onPlayUri(uri) }) {
                                Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(stringResource(R.string.action_play))
                            }
                        }
                    }
                }

                errorMessage?.let { err ->
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.compress_failed, err),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    }
}
