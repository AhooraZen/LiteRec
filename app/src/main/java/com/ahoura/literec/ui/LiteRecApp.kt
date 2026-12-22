package com.ahoura.literec.ui

import android.net.Uri
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Compress
import androidx.compose.material.icons.outlined.FiberManualRecord
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.rounded.Compress
import androidx.compose.material.icons.rounded.FiberManualRecord
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import com.ahoura.literec.R
import com.ahoura.literec.config.AppLanguage
import com.ahoura.literec.config.Preset
import com.ahoura.literec.config.RecordConfig
import com.ahoura.literec.config.RootMode
import com.ahoura.literec.config.VideoCodec
import com.ahoura.literec.service.PostProcessState
import com.ahoura.literec.service.RecorderState
import com.ahoura.literec.ui.onboarding.RootOnboardingDialog
import com.ahoura.literec.ui.screens.CompressScreen
import com.ahoura.literec.ui.screens.RecordScreen
import com.ahoura.literec.ui.screens.SettingsScreen
import com.ahoura.literec.util.RecordingItem

private enum class LiteRecTab(
    val labelRes: Int,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
) {
    RECORD(R.string.nav_record, Icons.Rounded.FiberManualRecord, Icons.Outlined.FiberManualRecord),
    COMPRESS(R.string.nav_compress, Icons.Rounded.Compress, Icons.Outlined.Compress),
    SETTINGS(R.string.nav_settings, Icons.Rounded.Settings, Icons.Outlined.Settings)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LiteRecApp(
    config: RecordConfig,
    recorderState: RecorderState,
    postProcessState: PostProcessState,
    recordings: List<RecordingItem>,
    hasOverlayPermission: Boolean,
    snackbarHostState: SnackbarHostState,
    onStartRecord: () -> Unit,
    onPauseRecord: () -> Unit,
    onResumeRecord: () -> Unit,
    onStopRecord: () -> Unit,
    onSelectCodec: (VideoCodec) -> Unit,
    onSelectPreset: (Preset) -> Unit,
    onCycleAudio: () -> Unit,
    onCycleResolution: () -> Unit,
    onCycleFps: () -> Unit,
    onTogglePill: () -> Unit,
    onUpdateConfig: ((RecordConfig) -> RecordConfig) -> Unit,
    onRequestOverlayPermission: () -> Unit,
    onLanguageSelected: (AppLanguage) -> Unit,
    onPlayRecording: (RecordingItem) -> Unit,
    onPlayUri: (Uri) -> Unit,
    onShareRecording: (RecordingItem) -> Unit,
    onDeleteRecording: (RecordingItem) -> Unit,
    onRefreshRecordings: () -> Unit,
    onStartPostProcess: (Uri) -> Unit,
    onCancelPostProcess: () -> Unit,
    onDismissPostProcess: () -> Unit
) {
    var selectedTab by remember { mutableIntStateOf(0) }
    var compressUri by remember { mutableStateOf<Uri?>(null) }

    val currentTab = LiteRecTab.entries[selectedTab]

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    Text(
                        text = when (currentTab) {
                            LiteRecTab.RECORD -> stringResource(R.string.app_name)
                            LiteRecTab.COMPRESS -> stringResource(R.string.compress_title)
                            LiteRecTab.SETTINGS -> stringResource(R.string.nav_settings)
                        },
                        style = MaterialTheme.typography.titleLarge
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        },
        bottomBar = {
            NavigationBar(
                containerColor = MaterialTheme.colorScheme.surfaceContainerLow
            ) {
                LiteRecTab.entries.forEachIndexed { idx, tab ->
                    val selected = idx == selectedTab
                    NavigationBarItem(
                        selected = selected,
                        onClick = { selectedTab = idx },
                        icon = {
                            Icon(
                                imageVector = if (selected) tab.selectedIcon else tab.unselectedIcon,
                                contentDescription = stringResource(tab.labelRes)
                            )
                        },
                        label = { Text(stringResource(tab.labelRes)) }
                    )
                }
            }
        }
    ) { innerPadding ->
        when (currentTab) {
            LiteRecTab.RECORD -> RecordScreen(
                config = config,
                recorderState = recorderState,
                postProcessState = postProcessState,
                recordings = recordings,
                onStartRecord = onStartRecord,
                onPauseRecord = onPauseRecord,
                onResumeRecord = onResumeRecord,
                onStopRecord = onStopRecord,
                onStartPostProcess = onStartPostProcess,
                onCancelPostProcess = onCancelPostProcess,
                onDismissPostProcess = onDismissPostProcess,
                onSelectCodec = onSelectCodec,
                onSelectPreset = onSelectPreset,
                onCycleAudio = onCycleAudio,
                onCycleResolution = onCycleResolution,
                onCycleFps = onCycleFps,
                onTogglePill = onTogglePill,
                onPlayRecording = onPlayRecording,
                onPlayUri = onPlayUri,
                onShareRecording = onShareRecording,
                onDeleteRecording = onDeleteRecording,
                onSendToCompressor = { item ->
                    compressUri = item.uri
                    selectedTab = LiteRecTab.COMPRESS.ordinal
                },
                contentPadding = innerPadding
            )

            LiteRecTab.COMPRESS -> CompressScreen(
                config = config,
                preselectedUri = compressUri,
                onPreselectedConsumed = { compressUri = null },
                onCompressionSaved = { onRefreshRecordings() },
                onPlayUri = onPlayUri,
                contentPadding = innerPadding
            )

            LiteRecTab.SETTINGS -> SettingsScreen(
                config = config,
                hasOverlayPermission = hasOverlayPermission,
                onUpdateConfig = onUpdateConfig,
                onRequestOverlayPermission = onRequestOverlayPermission,
                onLanguageSelected = onLanguageSelected,
                contentPadding = innerPadding
            )
        }
    }

    if (config.rootMode == RootMode.UNKNOWN) {
        RootOnboardingDialog(
            onModeSelected = { mode ->
                onUpdateConfig {
                    it.copy(
                        rootMode = mode,
                        autoSkipConsent = (mode == RootMode.ROOT)
                    )
                }
            }
        )
    }
}
