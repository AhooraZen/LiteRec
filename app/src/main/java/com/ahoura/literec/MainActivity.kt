package com.ahoura.literec

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.ahoura.literec.config.AppLanguage
import com.ahoura.literec.config.AudioSource
import com.ahoura.literec.config.Preset
import com.ahoura.literec.config.ResolutionMode
import com.ahoura.literec.config.SettingsRepository
import com.ahoura.literec.service.RecorderService
import com.ahoura.literec.service.RecorderStatus
import com.ahoura.literec.ui.LiteRecApp
import com.ahoura.literec.ui.theme.LiteRecTheme
import com.ahoura.literec.util.LocaleHelper
import com.ahoura.literec.util.RecordingItem
import com.ahoura.literec.util.RecordingsRepository
import com.ahoura.literec.util.RootHelper
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private lateinit var settings: SettingsRepository
    private val snackbarHostState = SnackbarHostState()
    private var recordingsState = mutableStateOf<List<RecordingItem>>(emptyList())
    private var overlayPermissionState = mutableStateOf(false)
    private var pendingStartAfterPerms = false

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val needsMic = settings.config.value.audioSource == AudioSource.MIC ||
            settings.config.value.audioSource == AudioSource.BOTH
        val micGranted = !needsMic ||
            results[Manifest.permission.RECORD_AUDIO] == true ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        if (pendingStartAfterPerms) {
            pendingStartAfterPerms = false
            if (micGranted) {
                launchMediaProjectionPrompt()
            } else {
                showSnackbar(getString(R.string.permission_audio_denied))
            }
        }
    }

    private val projectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val data = result.data
        if (result.resultCode == Activity.RESULT_OK && data != null) {
            val intent = Intent(this, RecorderService::class.java).apply {
                action = RecorderService.ACTION_START
                putExtra(RecorderService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(RecorderService.EXTRA_RESULT_DATA, data)
            }
            ContextCompat.startForegroundService(this, intent)
        } else {
            showSnackbar(getString(R.string.error_no_projection))
        }
    }

    private val overlaySettingsLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        overlayPermissionState.value = Settings.canDrawOverlays(this)
    }

    override fun attachBaseContext(newBase: Context) {
        val lang = SettingsRepository(newBase).config.value.language
        super.attachBaseContext(LocaleHelper.wrapContext(newBase, lang))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        settings = SettingsRepository(this)
        overlayPermissionState.value = Settings.canDrawOverlays(this)
        refreshRecordings()

        setContent {
            val config by settings.config.collectAsState()
            val recorderState by RecorderService.state.collectAsState()
            val postProcessState by RecorderService.postProcessState.collectAsState()
            var recordings by remember { recordingsState }
            var hasOverlay by remember { overlayPermissionState }

            LaunchedEffect(recorderState.status, recorderState.lastSavedUri, postProcessState.status) {
                if (recorderState.status == RecorderStatus.IDLE && recorderState.lastSavedUri != null) {
                    refreshRecordings()
                }
                if (postProcessState.status == com.ahoura.literec.service.PostProcessStatus.COMPLETED) {
                    refreshRecordings()
                }
            }

            LiteRecTheme {
                LiteRecApp(
                    config = config,
                    recorderState = recorderState,
                    postProcessState = postProcessState,
                    recordings = recordings,
                    hasOverlayPermission = hasOverlay,
                    snackbarHostState = snackbarHostState,
                    onStartRecord = { requestStartRecording() },
                    onPauseRecord = { sendServiceAction(RecorderService.ACTION_PAUSE) },
                    onResumeRecord = { sendServiceAction(RecorderService.ACTION_RESUME) },
                    onStopRecord = { sendServiceAction(RecorderService.ACTION_STOP) },
                    onSelectCodec = { codec ->
                        settings.update { it.copy(codec = codec) }
                        if (config.preset != Preset.CUSTOM) {
                            settings.applyPreset(config.preset, this)
                        }
                    },
                    onSelectPreset = { preset -> settings.applyPreset(preset, this) },
                    onCycleAudio = {
                        val all = AudioSource.entries
                        val next = all[(config.audioSource.ordinal + 1) % all.size]
                        settings.update { it.copy(audioSource = next) }
                    },
                    onCycleResolution = {
                        val all = ResolutionMode.entries
                        val next = all[(config.resolutionMode.ordinal + 1) % all.size]
                        settings.update { it.copy(resolutionMode = next, preset = Preset.CUSTOM) }
                    },
                    onCycleFps = {
                        val steps = listOf(24, 30, 60)
                        val idx = steps.indexOf(config.fps)
                        val next = steps[(idx + 1) % steps.size]
                        settings.update { it.copy(fps = next, preset = Preset.CUSTOM) }
                    },
                    onTogglePill = {
                        val enable = !config.floatingPillEnabled
                        if (enable && !Settings.canDrawOverlays(this)) {
                            requestOverlayPermission()
                        }
                        settings.update { it.copy(floatingPillEnabled = enable) }
                    },
                    onUpdateConfig = { transform -> settings.update(transform) },
                    onRequestOverlayPermission = { requestOverlayPermission() },
                    onLanguageSelected = { lang ->
                        settings.update { it.copy(language = lang) }
                        LocaleHelper.applyLanguage(lang)
                        recreate()
                    },
                    onPlayRecording = { item -> openVideo(item.uri) },
                    onPlayUri = { uri -> openVideo(uri) },
                    onShareRecording = { item -> shareVideo(item.uri) },
                    onDeleteRecording = { item ->
                        lifecycleScope.launch {
                            RecordingsRepository.deleteRecording(this@MainActivity, item.uri)
                            refreshRecordings()
                        }
                    },
                    onRefreshRecordings = { refreshRecordings() },
                    onStartPostProcess = { uri ->
                        val intent = Intent(this, RecorderService::class.java).apply {
                            action = RecorderService.ACTION_POST_PROCESS_URI
                            putExtra(RecorderService.EXTRA_SOURCE_URI, uri.toString())
                        }
                        ContextCompat.startForegroundService(this, intent)
                    },
                    onCancelPostProcess = { sendServiceAction(RecorderService.ACTION_CANCEL_POST_PROCESS) },
                    onDismissPostProcess = { sendServiceAction(RecorderService.ACTION_DISMISS_POST_PROCESS) }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        overlayPermissionState.value = Settings.canDrawOverlays(this)
        refreshRecordings()
    }

    private fun requestStartRecording() {
        val cfg = settings.config.value
        val needed = mutableListOf<String>()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            needed += Manifest.permission.POST_NOTIFICATIONS
        }

        val needsMic = cfg.audioSource == AudioSource.MIC || cfg.audioSource == AudioSource.BOTH
        if (needsMic &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED
        ) {
            needed += Manifest.permission.RECORD_AUDIO
        }

        if (cfg.floatingPillEnabled && !Settings.canDrawOverlays(this)) {
            if (cfg.rootMode == com.ahoura.literec.config.RootMode.ROOT) {
                lifecycleScope.launch {
                    RootHelper.grantSystemAlertWindow(packageName)
                    overlayPermissionState.value = Settings.canDrawOverlays(this@MainActivity)
                }
            } else {
                showSnackbar(getString(R.string.permission_overlay_needed))
            }
        }

        if (needed.isNotEmpty()) {
            pendingStartAfterPerms = true
            permissionLauncher.launch(needed.toTypedArray())
            return
        }

        if (cfg.rootMode == com.ahoura.literec.config.RootMode.ROOT && cfg.autoSkipConsent) {
            lifecycleScope.launch {
                RootHelper.grantProjectMedia(packageName)
                launchMediaProjectionPrompt()
            }
        } else {
            launchMediaProjectionPrompt()
        }
    }

    private fun launchMediaProjectionPrompt() {
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projectionLauncher.launch(mpm.createScreenCaptureIntent())
    }

    private fun requestOverlayPermission() {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName")
        )
        overlaySettingsLauncher.launch(intent)
    }

    private fun sendServiceAction(action: String) {
        val intent = Intent(this, RecorderService::class.java).apply { this.action = action }
        startService(intent)
    }

    private fun refreshRecordings() {
        lifecycleScope.launch {
            recordingsState.value = RecordingsRepository.listRecordings(this@MainActivity)
        }
    }

    private fun openVideo(uri: Uri) {
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "video/*")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching { startActivity(intent) }.onFailure {
            showSnackbar(getString(R.string.no_app_to_play))
        }
    }

    private fun shareVideo(uri: Uri) {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "video/*"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(intent, getString(R.string.action_share)))
    }

    private fun showSnackbar(message: String) {
        lifecycleScope.launch {
            snackbarHostState.showSnackbar(message)
        }
    }
}
