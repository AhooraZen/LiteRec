package com.ahoura.literec.service

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.ahoura.literec.R
import com.ahoura.literec.compressor.CompressorOptions
import com.ahoura.literec.compressor.VideoCompressorEngine
import com.ahoura.literec.config.AudioSource
import com.ahoura.literec.config.CompressorAudioMode
import com.ahoura.literec.config.PostProcessMode
import com.ahoura.literec.config.RecordConfig
import com.ahoura.literec.config.RootMode
import com.ahoura.literec.config.SettingsRepository
import com.ahoura.literec.encoder.ScreenRecorderEngine
import com.ahoura.literec.overlay.FloatingPillController
import com.ahoura.literec.util.DisplayInfoHelper
import com.ahoura.literec.util.RecordingsRepository
import com.ahoura.literec.util.RootHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

enum class RecorderStatus {
    IDLE,
    COUNTDOWN,
    RECORDING,
    PAUSED,
    STOPPING
}

data class RecorderState(
    val status: RecorderStatus = RecorderStatus.IDLE,
    val elapsedMs: Long = 0L,
    val bytesWritten: Long = 0L,
    val countdownSec: Int = 0,
    val encoderName: String = "",
    val lastSavedUri: Uri? = null,
    val pendingPostProcessUri: Uri? = null,
    val lastError: String? = null
)

enum class PostProcessStatus {
    IDLE,
    RUNNING,
    COMPLETED,
    FAILED
}

data class PostProcessState(
    val status: PostProcessStatus = PostProcessStatus.IDLE,
    val progress: Float = 0f,
    val sourceUri: Uri? = null,
    val outputUri: Uri? = null,
    val originalBytes: Long = 0L,
    val outputBytes: Long = 0L,
    val error: String? = null
)

class RecorderService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var countdownJob: Job? = null
    private var postProcessJob: Job? = null
    private var postProcessEngine: VideoCompressorEngine? = null
    private var lastPillSec = -1L
    private var engine: ScreenRecorderEngine? = null
    private var pillController: FloatingPillController? = null
    private lateinit var settings: SettingsRepository
    private var screenOffReceiverRegistered = false
    private var touchesEnabledByUs = false
    private var gpuBoostEnabledByUs = false
    private var savedCpuMaxFreqs: Pair<Int, Int>? = null

    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_OFF) {
                if (settings.config.value.stopOnScreenOff &&
                    (_state.value.status == RecorderStatus.RECORDING ||
                        _state.value.status == RecorderStatus.PAUSED)
                ) {
                    stopRecording()
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        settings = SettingsRepository.getInstance(this)
        ensureNotificationChannel()
        pillController = FloatingPillController(this, object : FloatingPillController.Listener {
            override fun onPauseResumeClicked() {
                if (_state.value.status == RecorderStatus.PAUSED) resumeRecording()
                else pauseRecording()
            }

            override fun onStopClicked() {
                stopRecording()
            }
        })
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> {
                val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                @Suppress("DEPRECATION")
                val data: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
                } else {
                    intent.getParcelableExtra(EXTRA_RESULT_DATA)
                }
                if (resultCode == Activity.RESULT_OK && data != null) {
                    handleStartRequest(resultCode, data)
                } else {
                    _state.value = _state.value.copy(lastError = "Screen capture permission denied")
                    stopSelf()
                }
            }
            ACTION_PAUSE -> pauseRecording()
            ACTION_RESUME -> resumeRecording()
            ACTION_STOP -> stopRecording()
            ACTION_POST_PROCESS_URI -> {
                val uriStr = intent.getStringExtra(EXTRA_SOURCE_URI)
                val uri = uriStr?.let { runCatching { Uri.parse(it) }.getOrNull() }
                if (uri != null) {
                    _state.value = _state.value.copy(pendingPostProcessUri = null)
                    startPostProcess(uri, settings.config.value, fromForeground = false)
                }
            }
            ACTION_DISMISS_POST_PROCESS -> {
                _state.value = _state.value.copy(pendingPostProcessUri = null)
                if (_state.value.status == RecorderStatus.IDLE && _postProcessState.value.status != PostProcessStatus.RUNNING) {
                    _postProcessState.value = PostProcessState()
                    stopForegroundAndSelf()
                }
            }
            ACTION_CANCEL_POST_PROCESS -> {
                postProcessEngine?.cancel()
                postProcessJob?.cancel()
                postProcessJob = null
                _postProcessState.value = PostProcessState()
                if (_state.value.status == RecorderStatus.IDLE) stopForegroundAndSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun handleStartRequest(resultCode: Int, data: Intent) {
        if (_state.value.status != RecorderStatus.IDLE) return
        val cfg = settings.config.value

        val fgsType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            if (cfg.audioSource == AudioSource.MIC || cfg.audioSource == AudioSource.BOTH) {
                type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            }
            type
        } else 0

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, buildNotification(RecorderStatus.COUNTDOWN, 0L), fgsType)
        } else {
            startForeground(NOTIFICATION_ID, buildNotification(RecorderStatus.COUNTDOWN, 0L))
        }

        countdownJob?.cancel()
        countdownJob = serviceScope.launch {
            var remain = cfg.countdownSec
            while (remain > 0) {
                _state.value = RecorderState(status = RecorderStatus.COUNTDOWN, countdownSec = remain)
                updateNotification(RecorderStatus.COUNTDOWN, 0L, remain)
                delay(1000L)
                remain--
            }
            startEngine(resultCode, data)
        }
    }

    private fun startEngine(resultCode: Int, data: Intent) {
        val cfg = settings.config.value
        val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        val projection = mpm.getMediaProjection(resultCode, data)
        if (projection == null) {
            _state.value = RecorderState(status = RecorderStatus.IDLE, lastError = "Failed to acquire MediaProjection")
            stopForegroundAndSelf()
            return
        }

        if (cfg.showTouches && cfg.rootMode == RootMode.ROOT) {
            serviceScope.launch {
                if (RootHelper.setShowTouches(true)) touchesEnabledByUs = true
            }
        }

        if (!screenOffReceiverRegistered) {
            registerReceiver(screenOffReceiver, IntentFilter(Intent.ACTION_SCREEN_OFF))
            screenOffReceiverRegistered = true
        }

        val rec = ScreenRecorderEngine(
            context = this,
            mediaProjection = projection,
            config = cfg,
            onStatsUpdate = { bytes, elapsed, encName ->
                val cur = _state.value
                if (cur.status == RecorderStatus.RECORDING) {
                    val sec = elapsed / 1000L
                    if (sec != lastPillSec) {
                        lastPillSec = sec
                        _state.value = cur.copy(
                            elapsedMs = elapsed,
                            encoderName = encName
                        )
                        pillController?.updateState(elapsed, paused = false)
                    }

                    // Enforce optional limits
                    val maxDurMs = cfg.maxDurationMin * 60_000L
                    val maxBytes = cfg.maxSizeMb * 1024L * 1024L
                    if ((maxDurMs > 0L && elapsed >= maxDurMs) || (maxBytes > 0L && bytes >= maxBytes)) {
                        stopRecording()
                    }
                }
            },
            onError = { err ->
                _state.value = _state.value.copy(lastError = err)
            },
            onProjectionStopped = {
                stopRecording()
            }
        )
        engine = rec

        val result = rec.start()
        result.onSuccess {
            lastPillSec = -1L
            _state.value = RecorderState(status = RecorderStatus.RECORDING)
            updateNotification(RecorderStatus.RECORDING, 0L)
            if (cfg.floatingPillEnabled) {
                pillController?.show(cfg.floatingPillOpacity, cfg.floatingPillScale)
            }
            if (cfg.gpuBoostDuringRecord && cfg.rootMode == RootMode.ROOT) {
                serviceScope.launch {
                    if (RootHelper.setGpuMinClock(true)) gpuBoostEnabledByUs = true
                    if (savedCpuMaxFreqs == null) savedCpuMaxFreqs = RootHelper.boostCpuMaxFreqs()
                }
            }
        }.onFailure { err ->
            engine = null
            _state.value = RecorderState(status = RecorderStatus.IDLE, lastError = err.message)
            stopForegroundAndSelf()
        }
    }

    private fun pauseRecording() {
        val cur = _state.value
        if (cur.status != RecorderStatus.RECORDING) return
        engine?.pause()
        _state.value = cur.copy(status = RecorderStatus.PAUSED)
        pillController?.updateState(cur.elapsedMs, paused = true)
        updateNotification(RecorderStatus.PAUSED, cur.elapsedMs)
        if (gpuBoostEnabledByUs || savedCpuMaxFreqs != null) {
            val gpuWasOn = gpuBoostEnabledByUs
            val cpuOrig = savedCpuMaxFreqs
            gpuBoostEnabledByUs = false
            savedCpuMaxFreqs = null
            serviceScope.launch {
                if (gpuWasOn) RootHelper.setGpuMinClock(false)
                if (cpuOrig != null) RootHelper.restoreCpuMaxFreqs(cpuOrig)
            }
        }
    }

    private fun resumeRecording() {
        val cur = _state.value
        if (cur.status != RecorderStatus.PAUSED) return
        engine?.resume()
        _state.value = cur.copy(status = RecorderStatus.RECORDING)
        pillController?.updateState(cur.elapsedMs, paused = false)
        updateNotification(RecorderStatus.RECORDING, cur.elapsedMs)
        val cfg = settings.config.value
        if (cfg.gpuBoostDuringRecord && cfg.rootMode == RootMode.ROOT) {
            serviceScope.launch {
                if (RootHelper.setGpuMinClock(true)) gpuBoostEnabledByUs = true
            }
        }
    }

    private fun stopRecording() {
        countdownJob?.cancel()
        countdownJob = null

        val cur = _state.value
        if (cur.status == RecorderStatus.STOPPING || cur.status == RecorderStatus.IDLE) return
        _state.value = cur.copy(status = RecorderStatus.STOPPING)

        pillController?.hide()

        val activeEngine = engine
        engine = null
        val cfg = settings.config.value
        serviceScope.launch(Dispatchers.IO) {
            val saved = activeEngine?.stop()
            if (touchesEnabledByUs) {
                RootHelper.setShowTouches(false)
                touchesEnabledByUs = false
            }
            if (gpuBoostEnabledByUs) {
                RootHelper.setGpuMinClock(false)
                gpuBoostEnabledByUs = false
            }
            savedCpuMaxFreqs?.let { orig ->
                RootHelper.restoreCpuMaxFreqs(orig)
                savedCpuMaxFreqs = null
            }
            val targetShort = DisplayInfoHelper.targetShortSide(cfg.resolutionMode)
            val shouldScaleAfterStop = saved != null && cfg.recordNativeThenScale && targetShort != null
            val askUri = if (saved != null && !shouldScaleAfterStop && cfg.postProcessMode == PostProcessMode.ASK) saved else null
            _state.value = RecorderState(
                status = RecorderStatus.IDLE,
                lastSavedUri = saved,
                pendingPostProcessUri = askUri
            )
            when {
                saved != null && cfg.recordNativeThenScale && targetShort != null -> {
                    startPostProcess(saved, cfg, fromForeground = true, scaleToShortSide = targetShort)
                }
                saved != null && cfg.postProcessMode == PostProcessMode.AUTO -> {
                    startPostProcess(saved, cfg, fromForeground = true)
                }
                else -> stopForegroundAndSelf()
            }
        }
    }

    private fun startPostProcess(
        sourceUri: Uri,
        cfg: RecordConfig,
        fromForeground: Boolean,
        scaleToShortSide: Int? = null
    ) {
        postProcessJob?.cancel()
        if (!fromForeground) {
            val notif = buildPostProcessNotification(0f)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIFICATION_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            } else {
                startForeground(NOTIFICATION_ID, notif)
            }
        } else {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIFICATION_ID, buildPostProcessNotification(0f))
        }

        val compEngine = VideoCompressorEngine()
        postProcessEngine = compEngine
        postProcessJob = serviceScope.launch(Dispatchers.IO) {
            val info = compEngine.probe(this@RecorderService, sourceUri)
            val origBytes = info?.sizeBytes ?: 0L
            val targetScale = if (scaleToShortSide != null && info != null) {
                val shortSide = minOf(info.width, info.height).coerceAtLeast(1)
                (scaleToShortSide.toFloat() / shortSide.toFloat()).coerceIn(0.25f, 1.0f)
            } else null

            if (scaleToShortSide != null && targetScale != null && targetScale >= 0.99f &&
                cfg.postProcessMode == PostProcessMode.OFF
            ) {
                postProcessEngine = null
                if (_state.value.status == RecorderStatus.IDLE) {
                    stopForegroundAndSelf()
                }
                return@launch
            }

            _postProcessState.value = PostProcessState(
                status = PostProcessStatus.RUNNING,
                progress = 0f,
                sourceUri = sourceUri,
                originalBytes = origBytes
            )

            val options = if (scaleToShortSide != null && targetScale != null && targetScale < 0.99f) {
                if (cfg.postProcessMode == PostProcessMode.OFF) {
                    CompressorOptions(
                        codec = cfg.codec,
                        resolutionScale = targetScale,
                        targetFps = 0,
                        targetSizeMb = null,
                        iFrameIntervalSec = 10,
                        audioMode = CompressorAudioMode.KEEP
                    )
                } else {
                    val targetMb = if (origBytes > 0L) {
                        ((origBytes * cfg.postProcessTargetPercent) / 100f) / 1_000_000f
                    } else null
                    CompressorOptions(
                        codec = cfg.postProcessCodec,
                        resolutionScale = minOf(cfg.postProcessScale, targetScale),
                        targetFps = cfg.postProcessFps,
                        targetSizeMb = targetMb?.coerceAtLeast(0.4f),
                        iFrameIntervalSec = 10,
                        audioMode = cfg.postProcessAudioMode
                    )
                }
            } else {
                val targetMb = if (origBytes > 0L) {
                    ((origBytes * cfg.postProcessTargetPercent) / 100f) / 1_000_000f
                } else null
                CompressorOptions(
                    codec = cfg.postProcessCodec,
                    resolutionScale = cfg.postProcessScale,
                    targetFps = cfg.postProcessFps,
                    targetSizeMb = targetMb?.coerceAtLeast(0.4f),
                    iFrameIntervalSec = 10,
                    audioMode = cfg.postProcessAudioMode
                )
            }

            var lastPctNotify = -1

            val res = compEngine.compress(this@RecorderService, sourceUri, options) { progress ->
                _postProcessState.value = _postProcessState.value.copy(progress = progress)
                val pct = (progress * 100f).toInt()
                if (pct >= lastPctNotify + 4 || pct == 100) {
                    lastPctNotify = pct
                    val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                    nm.notify(NOTIFICATION_ID, buildPostProcessNotification(progress))
                }
            }

            postProcessEngine = null
            res.onSuccess { outUri ->
                val outBytes = compEngine.probe(this@RecorderService, outUri)?.sizeBytes ?: 0L
                val shrunkAndValid = outBytes > 0L && (origBytes == 0L || outBytes < origBytes)
                if (cfg.postProcessDeleteOriginal && shrunkAndValid) {
                    runCatching { contentResolver.delete(sourceUri, null, null) }
                }
                _postProcessState.value = PostProcessState(
                    status = PostProcessStatus.COMPLETED,
                    progress = 1f,
                    sourceUri = sourceUri,
                    outputUri = outUri,
                    originalBytes = origBytes,
                    outputBytes = outBytes
                )
            }.onFailure { err ->
                _postProcessState.value = PostProcessState(
                    status = PostProcessStatus.FAILED,
                    sourceUri = sourceUri,
                    originalBytes = origBytes,
                    error = err.message
                )
            }
            if (_state.value.status == RecorderStatus.IDLE) {
                stopForegroundAndSelf()
            }
        }
    }

    private fun buildPostProcessNotification(progress: Float): Notification {
        val pct = (progress * 100f).toInt().coerceIn(0, 100)
        val cancelIntent = PendingIntent.getService(
            this,
            4,
            Intent(this, RecorderService::class.java).apply { action = ACTION_CANCEL_POST_PROCESS },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_rec)
            .setContentTitle(getString(R.string.pp_notif_title))
            .setContentText("$pct%")
            .setProgress(100, pct, pct == 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .addAction(0, getString(R.string.action_cancel), cancelIntent)
            .build()
    }

    private fun stopForegroundAndSelf() {
        if (screenOffReceiverRegistered) {
            runCatching { unregisterReceiver(screenOffReceiver) }
            screenOffReceiverRegistered = false
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun ensureNotificationChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val ch = NotificationChannel(
            CHANNEL_ID,
            "Screen Recording",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            setShowBadge(false)
            enableLights(false)
            enableVibration(false)
        }
        nm.createNotificationChannel(ch)
    }

    private fun updateNotification(status: RecorderStatus, elapsedMs: Long, countdown: Int = 0) {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildNotification(status, elapsedMs, countdown))
    }

    private fun buildNotification(
        status: RecorderStatus,
        elapsedMs: Long,
        countdown: Int = 0
    ): Notification {
        val title = when (status) {
            RecorderStatus.COUNTDOWN -> "Starting in ${countdown}s"
            RecorderStatus.PAUSED -> "Paused"
            else -> "Recording"
        }
        val text = if (status == RecorderStatus.COUNTDOWN) {
            "LiteRec"
        } else {
            RecordingsRepository.formatDuration(elapsedMs)
        }

        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, RecorderService::class.java).apply { action = ACTION_STOP },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_rec)
            .setContentTitle(title)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)

        if (status == RecorderStatus.RECORDING) {
            // Native SystemUI chronometer avoids spamming NotificationManager.notify() every second.
            builder.setUsesChronometer(true)
                .setWhen(System.currentTimeMillis() - elapsedMs)
                .setShowWhen(true)
        } else {
            builder.setUsesChronometer(false)
                .setContentText(text)
        }

        if (status == RecorderStatus.RECORDING) {
            val pauseIntent = PendingIntent.getService(
                this,
                2,
                Intent(this, RecorderService::class.java).apply { action = ACTION_PAUSE },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(0, "Pause", pauseIntent)
        } else if (status == RecorderStatus.PAUSED) {
            val resumeIntent = PendingIntent.getService(
                this,
                3,
                Intent(this, RecorderService::class.java).apply { action = ACTION_RESUME },
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(0, "Resume", resumeIntent)
        }
        builder.addAction(0, "Stop", stopIntent)

        return builder.build()
    }

    override fun onDestroy() {
        pillController?.hide()
        if (gpuBoostEnabledByUs || savedCpuMaxFreqs != null) {
            val gpuWasOn = gpuBoostEnabledByUs
            val cpuOrig = savedCpuMaxFreqs
            gpuBoostEnabledByUs = false
            savedCpuMaxFreqs = null
            kotlinx.coroutines.runBlocking {
                if (gpuWasOn) RootHelper.setGpuMinClock(false)
                if (cpuOrig != null) RootHelper.restoreCpuMaxFreqs(cpuOrig)
            }
        }
        if (screenOffReceiverRegistered) {
            runCatching { unregisterReceiver(screenOffReceiver) }
            screenOffReceiverRegistered = false
        }
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.ahoura.literec.action.START"
        const val ACTION_PAUSE = "com.ahoura.literec.action.PAUSE"
        const val ACTION_RESUME = "com.ahoura.literec.action.RESUME"
        const val ACTION_STOP = "com.ahoura.literec.action.STOP"
        const val ACTION_POST_PROCESS_URI = "com.ahoura.literec.action.POST_PROCESS_URI"
        const val ACTION_CANCEL_POST_PROCESS = "com.ahoura.literec.action.CANCEL_POST_PROCESS"
        const val ACTION_DISMISS_POST_PROCESS = "com.ahoura.literec.action.DISMISS_POST_PROCESS"
        const val EXTRA_SOURCE_URI = "extra_source_uri"
        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"

        private const val CHANNEL_ID = "literec_recording"
        private const val NOTIFICATION_ID = 1001

        private val _state = MutableStateFlow(RecorderState())
        val state: StateFlow<RecorderState> = _state.asStateFlow()

        private val _postProcessState = MutableStateFlow(PostProcessState())
        val postProcessState: StateFlow<PostProcessState> = _postProcessState.asStateFlow()
    }
}
