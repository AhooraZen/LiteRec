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
import com.ahoura.literec.config.AudioSource
import com.ahoura.literec.config.RootMode
import com.ahoura.literec.config.SettingsRepository
import com.ahoura.literec.encoder.ScreenRecorderEngine
import com.ahoura.literec.overlay.FloatingPillController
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
    val lastError: String? = null
)

class RecorderService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var countdownJob: Job? = null
    private var engine: ScreenRecorderEngine? = null
    private var pillController: FloatingPillController? = null
    private lateinit var settings: SettingsRepository
    private var screenOffReceiverRegistered = false
    private var touchesEnabledByUs = false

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
        settings = SettingsRepository(this)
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
                if (cur.status == RecorderStatus.RECORDING || cur.status == RecorderStatus.PAUSED) {
                    _state.value = cur.copy(
                        elapsedMs = elapsed,
                        bytesWritten = bytes,
                        encoderName = encName
                    )
                    pillController?.updateState(elapsed, cur.status == RecorderStatus.PAUSED)
                    updateNotification(cur.status, elapsed)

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
            _state.value = RecorderState(status = RecorderStatus.RECORDING)
            updateNotification(RecorderStatus.RECORDING, 0L)
            if (cfg.floatingPillEnabled) {
                pillController?.show(cfg.floatingPillOpacity, cfg.floatingPillScale)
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
    }

    private fun resumeRecording() {
        val cur = _state.value
        if (cur.status != RecorderStatus.PAUSED) return
        engine?.resume()
        _state.value = cur.copy(status = RecorderStatus.RECORDING)
        pillController?.updateState(cur.elapsedMs, paused = false)
        updateNotification(RecorderStatus.RECORDING, cur.elapsedMs)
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
        serviceScope.launch(Dispatchers.IO) {
            val saved = activeEngine?.stop()
            if (touchesEnabledByUs) {
                RootHelper.setShowTouches(false)
                touchesEnabledByUs = false
            }
            _state.value = RecorderState(
                status = RecorderStatus.IDLE,
                lastSavedUri = saved
            )
            stopForegroundAndSelf()
        }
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
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)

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
        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"

        private const val CHANNEL_ID = "literec_recording"
        private const val NOTIFICATION_ID = 1001

        private val _state = MutableStateFlow(RecorderState())
        val state: StateFlow<RecorderState> = _state.asStateFlow()
    }
}
