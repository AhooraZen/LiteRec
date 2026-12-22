package com.ahoura.literec.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Compress
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.Layers
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.Stop
import androidx.compose.material.icons.rounded.VideoLibrary
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ahoura.literec.R
import com.ahoura.literec.config.AudioSource
import com.ahoura.literec.config.Preset
import com.ahoura.literec.config.RecordConfig
import com.ahoura.literec.config.ResolutionMode
import com.ahoura.literec.config.VideoCodec
import com.ahoura.literec.core.NativeCore
import android.net.Uri
import androidx.compose.material3.LinearProgressIndicator
import com.ahoura.literec.service.PostProcessState
import com.ahoura.literec.service.PostProcessStatus
import com.ahoura.literec.service.RecorderState
import com.ahoura.literec.service.RecorderStatus
import com.ahoura.literec.ui.components.LtrText
import com.ahoura.literec.ui.components.formatFps
import com.ahoura.literec.ui.components.formatMbPerMin
import com.ahoura.literec.ui.components.formatResolution
import com.ahoura.literec.ui.theme.RecordCoral
import com.ahoura.literec.util.LocaleHelper
import com.ahoura.literec.util.RecordingItem
import com.ahoura.literec.util.RecordingsRepository

@OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalMaterial3ExpressiveApi::class,
    ExperimentalLayoutApi::class
)
@Composable
fun RecordScreen(
    config: RecordConfig,
    recorderState: RecorderState,
    postProcessState: PostProcessState,
    recordings: List<RecordingItem>,
    onStartRecord: () -> Unit,
    onPauseRecord: () -> Unit,
    onResumeRecord: () -> Unit,
    onStopRecord: () -> Unit,
    onStartPostProcess: (Uri) -> Unit,
    onCancelPostProcess: () -> Unit,
    onDismissPostProcess: () -> Unit,
    onSelectCodec: (VideoCodec) -> Unit,
    onSelectPreset: (Preset) -> Unit,
    onCycleAudio: () -> Unit,
    onCycleResolution: () -> Unit,
    onCycleFps: () -> Unit,
    onTogglePill: () -> Unit,
    onPlayRecording: (RecordingItem) -> Unit,
    onShareRecording: (RecordingItem) -> Unit,
    onDeleteRecording: (RecordingItem) -> Unit,
    onSendToCompressor: (RecordingItem) -> Unit,
    contentPadding: PaddingValues
) {
    var pendingDelete by remember { mutableStateOf<RecordingItem?>(null) }

    val audioBps = if (config.audioSource == AudioSource.NONE) 0 else config.audioBitrateBps
    val estBytesPerMin = remember(config.videoBitrateBps, audioBps) {
        NativeCore.estimateSizeBytesPerMin(config.videoBitrateBps, audioBps)
    }

    val isActive = recorderState.status == RecorderStatus.RECORDING ||
        recorderState.status == RecorderStatus.PAUSED ||
        recorderState.status == RecorderStatus.COUNTDOWN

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
        // Hero recording card
        item {
            HeroRecordCard(
                recorderState = recorderState,
                estimateMbPerMin = formatMbPerMin(estBytesPerMin),
                pillEnabled = config.floatingPillEnabled,
                onStart = onStartRecord,
                onPause = onPauseRecord,
                onResume = onResumeRecord,
                onStop = onStopRecord
            )
        }

        // Post-processing status / 1-tap ASK prompt
        if (postProcessState.status == PostProcessStatus.RUNNING ||
            postProcessState.status == PostProcessStatus.COMPLETED ||
            postProcessState.status == PostProcessStatus.FAILED ||
            recorderState.pendingPostProcessUri != null
        ) {
            item {
                PostProcessBannerCard(
                    postProcessState = postProcessState,
                    pendingUri = recorderState.pendingPostProcessUri,
                    onShrinkNow = { uri -> onStartPostProcess(uri) },
                    onCancel = onCancelPostProcess,
                    onDismiss = onDismissPostProcess,
                    onPlayOutput = { uri ->
                        val match = recordings.firstOrNull { it.uri == uri }
                        if (match != null) onPlayRecording(match)
                    }
                )
            }
        }

        // Codec toggle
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
                        text = stringResource(R.string.codec_label),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                        VideoCodec.entries.forEachIndexed { idx, codec ->
                            SegmentedButton(
                                selected = config.codec == codec,
                                onClick = { onSelectCodec(codec) },
                                enabled = !isActive,
                                shape = SegmentedButtonDefaults.itemShape(
                                    index = idx,
                                    count = VideoCodec.entries.size
                                ),
                                label = { LtrText(LocaleHelper.bidiLtr(codec.displayLabel)) }
                            )
                        }
                    }

                    Text(
                        text = stringResource(R.string.preset_label),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Preset.entries.forEach { preset ->
                            FilterChip(
                                selected = config.preset == preset,
                                onClick = { onSelectPreset(preset) },
                                enabled = !isActive,
                                label = { Text(presetLabel(preset)) }
                            )
                        }
                    }

                    // Quick setting chips
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        AssistChip(
                            onClick = onCycleAudio,
                            enabled = !isActive,
                            leadingIcon = {
                                Icon(
                                    Icons.Rounded.Mic,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            label = { Text(audioSourceLabel(config.audioSource)) }
                        )
                        AssistChip(
                            onClick = onCycleResolution,
                            enabled = !isActive,
                            leadingIcon = {
                                Icon(
                                    Icons.Rounded.Videocam,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            label = { Text(resolutionLabel(config.resolutionMode)) }
                        )
                        AssistChip(
                            onClick = onCycleFps,
                            enabled = !isActive,
                            leadingIcon = {
                                Icon(
                                    Icons.Rounded.Speed,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            label = { LtrText(formatFps(config.fps)) }
                        )
                        FilterChip(
                            selected = config.floatingPillEnabled,
                            onClick = onTogglePill,
                            leadingIcon = {
                                Icon(
                                    Icons.Rounded.Layers,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp)
                                )
                            },
                            label = { Text(stringResource(R.string.quick_pill)) }
                        )
                    }
                }
            }
        }

        // Recent recordings header
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = stringResource(R.string.recent_recordings),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
                if (recordings.isNotEmpty()) {
                    LtrText(
                        text = LocaleHelper.bidiLtr(recordings.size.toString()),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        if (recordings.isEmpty()) {
            item {
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.large,
                    color = MaterialTheme.colorScheme.surfaceContainerLow
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 32.dp, horizontal = 20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.VideoLibrary,
                            contentDescription = null,
                            modifier = Modifier.size(32.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                        )
                        Text(
                            text = stringResource(R.string.no_recordings_title),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = stringResource(R.string.no_recordings_subtitle),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        } else {
            items(recordings, key = { it.uri.toString() }) { item ->
                RecordingRowCard(
                    item = item,
                    onPlay = { onPlayRecording(item) },
                    onShare = { onShareRecording(item) },
                    onCompress = { onSendToCompressor(item) },
                    onDelete = { pendingDelete = item }
                )
            }
        }
    }

    pendingDelete?.let { item ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text(stringResource(R.string.delete_confirm_title)) },
            text = { Text(stringResource(R.string.delete_confirm_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        onDeleteRecording(item)
                        pendingDelete = null
                    }
                ) {
                    Text(
                        text = stringResource(R.string.action_delete),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }
}

@Composable
private fun HeroRecordCard(
    recorderState: RecorderState,
    estimateMbPerMin: String,
    pillEnabled: Boolean,
    onStart: () -> Unit,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onStop: () -> Unit
) {
    val isRecording = recorderState.status == RecorderStatus.RECORDING
    val isPaused = recorderState.status == RecorderStatus.PAUSED
    val isCountdown = recorderState.status == RecorderStatus.COUNTDOWN
    val isStopping = recorderState.status == RecorderStatus.STOPPING
    val isActive = isRecording || isPaused

    val infiniteTransition = rememberInfiniteTransition(label = "pulse")
    val pulseAlpha by infiniteTransition.animateFloat(
        initialValue = 1f,
        targetValue = 0.35f,
        animationSpec = infiniteRepeatable(
            animation = tween(750),
            repeatMode = RepeatMode.Reverse
        ),
        label = "pulseAlpha"
    )

    val cardColor by animateColorAsState(
        targetValue = if (isActive) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)
        } else {
            MaterialTheme.colorScheme.surfaceContainerHigh
        },
        label = "heroCardColor"
    )

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        color = cardColor
    ) {
        Column(
            modifier = Modifier.padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // Top status row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .alpha(if (isRecording) pulseAlpha else 1f)
                            .clip(CircleShape)
                            .background(
                                when {
                                    isRecording -> RecordCoral
                                    isPaused -> MaterialTheme.colorScheme.secondary
                                    isCountdown -> MaterialTheme.colorScheme.primary
                                    else -> MaterialTheme.colorScheme.outline
                                }
                            )
                    )
                    Text(
                        text = when (recorderState.status) {
                            RecorderStatus.IDLE -> stringResource(R.string.status_ready)
                            RecorderStatus.COUNTDOWN -> stringResource(
                                R.string.status_countdown,
                                LocaleHelper.bidiLtr("${recorderState.countdownSec}s")
                            )
                            RecorderStatus.RECORDING -> stringResource(R.string.status_recording)
                            RecorderStatus.PAUSED -> stringResource(R.string.status_paused)
                            RecorderStatus.STOPPING -> stringResource(R.string.status_saving)
                        },
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }

                // Estimate / Pill badge
                Surface(
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest
                ) {
                    LtrText(
                        text = if (isActive && recorderState.bytesWritten > 0L) {
                            LocaleHelper.bidiLtr(RecordingsRepository.formatSize(recorderState.bytesWritten))
                        } else {
                            stringResource(R.string.estimate_mb_per_min, estimateMbPerMin)
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }

            // Timer + encoder badge while active
            AnimatedVisibility(visible = isActive || isCountdown) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    LtrText(
                        text = if (isCountdown) {
                            LocaleHelper.bidiLtr(recorderState.countdownSec.toString())
                        } else {
                            LocaleHelper.bidiLtr(RecordingsRepository.formatDuration(recorderState.elapsedMs))
                        },
                        style = MaterialTheme.typography.displaySmall.copy(
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold
                        ),
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    if (recorderState.encoderName.isNotBlank()) {
                        LtrText(
                            text = LocaleHelper.bidiLtr(recorderState.encoderName),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            // Hero CTA row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (isActive) {
                    FilledTonalIconButton(
                        onClick = if (isPaused) onResume else onPause,
                        modifier = Modifier.size(60.dp),
                        shape = RoundedCornerShape(20.dp)
                    ) {
                        Icon(
                            imageVector = if (isPaused) Icons.Rounded.PlayArrow else Icons.Rounded.Pause,
                            contentDescription = stringResource(
                                if (isPaused) R.string.action_resume else R.string.action_pause
                            ),
                            modifier = Modifier.size(28.dp)
                        )
                    }
                }

                Button(
                    onClick = {
                        when {
                            isActive || isCountdown -> onStop()
                            !isStopping -> onStart()
                        }
                    },
                    enabled = !isStopping,
                    modifier = Modifier
                        .weight(1f)
                        .height(60.dp),
                    shape = RoundedCornerShape(if (isActive || isCountdown) 20.dp else 30.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isActive || isCountdown) {
                            MaterialTheme.colorScheme.error
                        } else {
                            RecordCoral
                        },
                        contentColor = androidx.compose.ui.graphics.Color.White
                    )
                ) {
                    AnimatedContent(targetState = isActive || isCountdown, label = "recordBtn") { stop ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = if (stop) Icons.Rounded.Stop else Icons.Rounded.FiberManualRecord,
                                contentDescription = null,
                                modifier = Modifier.size(24.dp)
                            )
                            Text(
                                text = stringResource(
                                    if (stop) R.string.action_stop else R.string.action_record
                                ),
                                style = MaterialTheme.typography.titleMedium
                            )
                        }
                    }
                }
            }

            if (!isActive && recorderState.lastError != null) {
                Text(
                    text = stringResource(R.string.status_error, recorderState.lastError),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            } else if (!isActive) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    Text(
                        text = stringResource(if (pillEnabled) R.string.pill_on else R.string.pill_off),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun RecordingRowCard(
    item: RecordingItem,
    onPlay: () -> Unit,
    onShare: () -> Unit,
    onCompress: () -> Unit,
    onDelete: () -> Unit
) {
    Surface(
        onClick = onPlay,
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainer
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    modifier = Modifier.size(44.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Rounded.PlayArrow,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                    }
                }
                Spacer(Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    LtrText(
                        text = LocaleHelper.bidiLtr(item.displayName),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(2.dp))
                    val meta = buildString {
                        append(LocaleHelper.bidiLtr(RecordingsRepository.formatDuration(item.durationMs)))
                        append(" · ")
                        append(LocaleHelper.bidiLtr(RecordingsRepository.formatSize(item.sizeBytes)))
                        if (item.width > 0 && item.height > 0) {
                            append(" · ")
                            append(formatResolution(item.width, item.height))
                        }
                    }
                    LtrText(
                        text = meta,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onCompress) {
                    Icon(
                        Icons.Rounded.Compress,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(stringResource(R.string.action_send_to_compress))
                }
                IconButton(onClick = onShare) {
                    Icon(
                        Icons.Rounded.Share,
                        contentDescription = stringResource(R.string.action_share),
                        modifier = Modifier.size(20.dp)
                    )
                }
                IconButton(onClick = onDelete) {
                    Icon(
                        Icons.Rounded.Delete,
                        contentDescription = stringResource(R.string.action_delete),
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun PostProcessBannerCard(
    postProcessState: PostProcessState,
    pendingUri: Uri?,
    onShrinkNow: (Uri) -> Unit,
    onCancel: () -> Unit,
    onDismiss: () -> Unit,
    onPlayOutput: (Uri) -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = when (postProcessState.status) {
            PostProcessStatus.FAILED -> MaterialTheme.colorScheme.errorContainer
            PostProcessStatus.COMPLETED -> MaterialTheme.colorScheme.tertiaryContainer
            else -> MaterialTheme.colorScheme.secondaryContainer
        }
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            when {
                postProcessState.status == PostProcessStatus.RUNNING -> {
                    val pct = (postProcessState.progress * 100f).toInt().coerceIn(0, 100)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = stringResource(R.string.pp_running_title),
                            style = MaterialTheme.typography.titleSmall
                        )
                        LtrText(
                            text = LocaleHelper.bidiLtr("$pct%"),
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                    LinearProgressIndicator(
                        progress = { postProcessState.progress.coerceIn(0f, 1f) },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = onCancel) {
                            Text(stringResource(R.string.action_cancel))
                        }
                    }
                }
                postProcessState.status == PostProcessStatus.COMPLETED -> {
                    val orig = RecordingsRepository.formatBytes(postProcessState.originalBytes)
                    val out = RecordingsRepository.formatBytes(postProcessState.outputBytes)
                    val savedPct = if (postProcessState.originalBytes > 0L && postProcessState.outputBytes > 0L) {
                        (((postProcessState.originalBytes - postProcessState.outputBytes) * 100L) /
                            postProcessState.originalBytes).coerceIn(0L, 99L)
                    } else 0L
                    Text(
                        text = stringResource(R.string.pp_done_title),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onTertiaryContainer
                    )
                    LtrText(
                        text = LocaleHelper.bidiLtr("$orig → $out (-$savedPct%)"),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onTertiaryContainer
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(onClick = onDismiss) {
                            Text(stringResource(R.string.pp_dismiss))
                        }
                        postProcessState.outputUri?.let { outUri ->
                            Button(onClick = { onPlayOutput(outUri) }) {
                                Text(stringResource(R.string.action_play))
                            }
                        }
                    }
                }
                postProcessState.status == PostProcessStatus.FAILED -> {
                    Text(
                        text = stringResource(R.string.pp_failed_title),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onErrorContainer
                    )
                    postProcessState.error?.let {
                        Text(
                            text = it,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onErrorContainer
                        )
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton(onClick = onDismiss) {
                            Text(stringResource(R.string.pp_dismiss))
                        }
                    }
                }
                pendingUri != null -> {
                    Text(
                        text = stringResource(R.string.pp_prompt_title),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                    Text(
                        text = stringResource(R.string.pp_prompt_desc),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(onClick = onDismiss) {
                            Text(stringResource(R.string.pp_dismiss))
                        }
                        Spacer(Modifier.width(8.dp))
                        Button(onClick = { onShrinkNow(pendingUri) }) {
                            Text(stringResource(R.string.pp_shrink_now))
                        }
                    }
                }
            }
        }
    }
}
