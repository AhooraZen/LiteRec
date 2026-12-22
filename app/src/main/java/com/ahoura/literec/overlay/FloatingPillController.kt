package com.ahoura.literec.overlay

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.DecelerateInterpolator
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import com.ahoura.literec.R
import com.ahoura.literec.util.RecordingsRepository
import kotlin.math.abs
import kotlin.math.roundToInt

class FloatingPillController(
    private val context: Context,
    private val listener: Listener
) {
    interface Listener {
        fun onPauseResumeClicked()
        fun onStopClicked()
    }

    private val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var rootView: LinearLayout? = null
    private var dotView: View? = null
    private var timerView: TextView? = null
    private var pauseButton: ImageButton? = null
    private var pulseAnimator: ObjectAnimator? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var isPaused = false
    private var currentOpacity = 0.9f
    private var currentScale = 1.0f

    fun show(opacity: Float, scale: Float) {
        mainHandler.post {
            if (!Settings.canDrawOverlays(context)) return@post
            currentOpacity = opacity.coerceIn(0.35f, 1.0f)
            currentScale = scale.coerceIn(0.75f, 1.35f)
            if (rootView != null) {
                applyAppearance()
                return@post
            }
            val view = buildPillView()
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT
            ).apply {
                gravity = Gravity.TOP or Gravity.START
                x = dp(16)
                y = dp(120)
            }
            layoutParams = params
            rootView = view
            applyAppearance()
            attachDragBehavior(view, params)
            runCatching { wm.addView(view, params) }
            startPulse()
        }
    }

    fun updateState(elapsedMs: Long, paused: Boolean) {
        mainHandler.post {
            if (rootView == null) return@post
            val nextText = RecordingsRepository.formatDuration(elapsedMs)
            if (timerView?.text?.toString() != nextText) {
                timerView?.text = nextText
            }
            if (isPaused != paused) {
                isPaused = paused
                pauseButton?.setImageResource(
                    if (paused) R.drawable.ic_pill_resume else R.drawable.ic_pill_pause
                )
                // Static alpha swap avoids continuous 60fps SurfaceFlinger client composition.
                dotView?.alpha = if (paused) 0.4f else 1.0f
            }
        }
    }

    fun hide() {
        mainHandler.post {
            pulseAnimator?.cancel()
            pulseAnimator = null
            rootView?.let { v ->
                runCatching { wm.removeView(v) }
            }
            rootView = null
            dotView = null
            timerView = null
            pauseButton = null
            layoutParams = null
        }
    }

    private fun buildPillView(): LinearLayout {
        val bg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(999).toFloat()
            setColor(Color.parseColor("#E61C1D22"))
            setStroke(dp(1), Color.parseColor("#33FFFFFF"))
        }

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = bg
            // Avoid elevation shadow pass on translucent overlay (costly GPU blur on Exynos Mali).
            setPadding(dp(12), dp(6), dp(8), dp(6))
            layoutDirection = View.LAYOUT_DIRECTION_LTR
        }

        val dot = View(context).apply {
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#FFFF453A"))
            }
        }
        container.addView(dot, LinearLayout.LayoutParams(dp(9), dp(9)).apply {
            marginEnd = dp(8)
        })
        dotView = dot

        val timer = TextView(context).apply {
            text = "00:00"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.MONOSPACE
            fontFeatureSettings = "tnum"
        }
        container.addView(timer, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply {
            marginEnd = dp(8)
        })
        timerView = timer

        val pauseBtn = makeIconButton(R.drawable.ic_pill_pause, Color.parseColor("#24FFFFFF")) {
            it.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            listener.onPauseResumeClicked()
        }
        container.addView(pauseBtn, LinearLayout.LayoutParams(dp(30), dp(30)).apply {
            marginEnd = dp(4)
        })
        pauseButton = pauseBtn

        val stopBtn = makeIconButton(R.drawable.ic_pill_stop, Color.parseColor("#CCFF453A")) {
            it.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
            listener.onStopClicked()
        }
        container.addView(stopBtn, LinearLayout.LayoutParams(dp(30), dp(30)))

        return container
    }

    private fun makeIconButton(resId: Int, bgColor: Int, onClick: (View) -> Unit): ImageButton {
        return ImageButton(context).apply {
            setImageResource(resId)
            setColorFilter(Color.WHITE)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(bgColor)
            }
            scaleType = android.widget.ImageView.ScaleType.CENTER_INSIDE
            setPadding(dp(7), dp(7), dp(7), dp(7))
            setOnClickListener(onClick)
        }
    }

    private fun applyAppearance() {
        rootView?.let { v ->
            v.alpha = currentOpacity
            v.scaleX = currentScale
            v.scaleY = currentScale
        }
    }

    private fun startPulse() {
        // Intentionally static dot: continuous ObjectAnimator on TYPE_APPLICATION_OVERLAY
        // forces SurfaceFlinger GPU client composition on every vsync and lags low/mid SoCs.
        pulseAnimator?.cancel()
        pulseAnimator = null
        dotView?.alpha = if (isPaused) 0.4f else 1.0f
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun attachDragBehavior(view: View, params: WindowManager.LayoutParams) {
        var initX = 0
        var initY = 0
        var touchX = 0f
        var touchY = 0f
        var dragging = false

        view.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initX = params.x
                    initY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    dragging = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).roundToInt()
                    val dy = (event.rawY - touchY).roundToInt()
                    if (abs(dx) > dp(4) || abs(dy) > dp(4)) {
                        dragging = true
                        params.x = initX + dx
                        params.y = initY + dy
                        runCatching { wm.updateViewLayout(view, params) }
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    if (dragging) snapToEdge(view, params)
                    dragging
                }
                else -> false
            }
        }
    }

    private fun snapToEdge(view: View, params: WindowManager.LayoutParams) {
        val screenW = context.resources.displayMetrics.widthPixels
        val margin = dp(12)
        val center = params.x + view.width / 2
        val targetX = if (center < screenW / 2) margin else (screenW - view.width - margin).coerceAtLeast(margin)
        ValueAnimator.ofInt(params.x, targetX).apply {
            duration = 200L
            interpolator = DecelerateInterpolator()
            addUpdateListener {
                params.x = it.animatedValue as Int
                runCatching { wm.updateViewLayout(view, params) }
            }
            start()
        }
    }

    private fun dp(value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            context.resources.displayMetrics
        ).roundToInt()
    }
}
