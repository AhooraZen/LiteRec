package com.ahoura.literec.util

import android.content.Context
import android.os.Build
import android.util.DisplayMetrics
import android.view.Display
import android.view.WindowManager
import com.ahoura.literec.config.ResolutionMode
import com.ahoura.literec.core.NativeCore
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class DisplayMetricsInfo(
    val width: Int,
    val height: Int,
    val densityDpi: Int
)

object DisplayInfoHelper {

    fun getOverrideDisplay(context: Context): DisplayMetricsInfo {
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val densityDpi = context.resources.displayMetrics.densityDpi
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = wm.maximumWindowMetrics.bounds
            DisplayMetricsInfo(bounds.width(), bounds.height(), densityDpi)
        } else {
            val dm = DisplayMetrics()
            @Suppress("DEPRECATION")
            wm.defaultDisplay.getRealMetrics(dm)
            DisplayMetricsInfo(dm.widthPixels, dm.heightPixels, dm.densityDpi)
        }
    }

    @Suppress("DEPRECATION")
    fun getPhysicalDisplay(context: Context): DisplayMetricsInfo {
        val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val display: Display? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            context.display ?: wm.defaultDisplay
        } else {
            wm.defaultDisplay
        }
        val override = getOverrideDisplay(context)
        val bestMode = display?.supportedModes
            ?.maxByOrNull { it.physicalWidth.toLong() * it.physicalHeight.toLong() }
            ?: return override

        val isLandscape = override.width > override.height
        val physShort = min(bestMode.physicalWidth, bestMode.physicalHeight)
        val physLong = max(bestMode.physicalWidth, bestMode.physicalHeight)
        val w = if (isLandscape) physLong else physShort
        val h = if (isLandscape) physShort else physLong
        return DisplayMetricsInfo(w, h, override.densityDpi)
    }

    fun targetShortSide(mode: ResolutionMode): Int? = when (mode) {
        ResolutionMode.P1080 -> 1080
        ResolutionMode.P720 -> 720
        ResolutionMode.P540 -> 540
        ResolutionMode.P480 -> 480
        ResolutionMode.OVERRIDE, ResolutionMode.PHYSICAL -> null
    }

    fun resolveResolution(context: Context, mode: ResolutionMode): DisplayMetricsInfo {
        val override = getOverrideDisplay(context)
        val raw = when (mode) {
            ResolutionMode.OVERRIDE -> override
            ResolutionMode.PHYSICAL -> getPhysicalDisplay(context)
            else -> targetShortSide(mode)?.let { scaleToShortSide(override, it) } ?: override
        }
        return raw.copy(
            width = NativeCore.alignDimension(raw.width, 16),
            height = NativeCore.alignDimension(raw.height, 16)
        )
    }

    private fun scaleToShortSide(base: DisplayMetricsInfo, targetShortSide: Int): DisplayMetricsInfo {
        val shortSide = min(base.width, base.height).coerceAtLeast(1)
        val scale = (targetShortSide.toFloat() / shortSide.toFloat()).coerceAtMost(1.0f)
        return DisplayMetricsInfo(
            width = (base.width * scale).roundToInt(),
            height = (base.height * scale).roundToInt(),
            densityDpi = base.densityDpi
        )
    }
}
