package com.ahoura.literec.ui.components

import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import com.ahoura.literec.util.LocaleHelper
import java.util.Locale

@Composable
fun LtrText(
    text: String,
    modifier: Modifier = Modifier,
    color: Color = Color.Unspecified,
    style: TextStyle = LocalTextStyle.current,
    maxLines: Int = 1,
    overflow: TextOverflow = TextOverflow.Ellipsis
) {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Text(
            text = text,
            modifier = modifier,
            color = color,
            style = style,
            maxLines = maxLines,
            overflow = overflow
        )
    }
}

fun formatMbps(bps: Int): String =
    LocaleHelper.bidiLtr(String.format(Locale.US, "%.1f Mbps", bps / 1_000_000.0))

fun formatKbps(bps: Int): String =
    LocaleHelper.bidiLtr("${bps / 1000} kbps")

fun formatMbPerMin(bytesPerMin: Long): String =
    LocaleHelper.bidiLtr(String.format(Locale.US, "%.1f MB/min", bytesPerMin / (1024.0 * 1024.0)))

fun formatMb(bytes: Long): String =
    LocaleHelper.bidiLtr(String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0)))

fun formatResolution(width: Int, height: Int): String =
    LocaleHelper.bidiLtr("${width}×${height}")

fun formatFps(fps: Int): String =
    LocaleHelper.bidiLtr("$fps FPS")

fun formatPercent(fraction: Float): String =
    LocaleHelper.bidiLtr("${(fraction * 100f).toInt()}%")

fun formatSeconds(sec: Int): String =
    LocaleHelper.bidiLtr("${sec}s")
