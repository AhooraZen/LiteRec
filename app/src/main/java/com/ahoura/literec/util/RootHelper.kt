package com.ahoura.literec.util

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

object RootHelper {

    private val suCandidates = arrayOf(
        "/system/bin/su",
        "/system/xbin/su",
        "/sbin/su",
        "/debug_ramdisk/su",
        "/product/bin/su"
    )

    fun hasSuBinary(): Boolean = suCandidates.any { File(it).canExecute() }

    fun isRootAvailableSync(): Boolean {
        return try {
            val proc = ProcessBuilder("su", "-c", "id").redirectErrorStream(true).start()
            val finished = proc.waitFor(4, TimeUnit.SECONDS)
            if (!finished) {
                proc.destroyForcibly()
                return false
            }
            val output = proc.inputStream.bufferedReader().readText()
            proc.exitValue() == 0 && output.contains("uid=0")
        } catch (_: Throwable) {
            false
        }
    }

    suspend fun isRootAvailable(): Boolean = withContext(Dispatchers.IO) {
        isRootAvailableSync()
    }

    suspend fun execRoot(command: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val proc = ProcessBuilder("su", "-c", command).redirectErrorStream(true).start()
            val finished = proc.waitFor(6, TimeUnit.SECONDS)
            if (!finished) {
                proc.destroyForcibly()
                error("Root command timed out")
            }
            val output = proc.inputStream.bufferedReader().readText().trim()
            if (proc.exitValue() != 0) {
                error("su exited with ${proc.exitValue()}: $output")
            }
            output
        }
    }

    suspend fun setShowTouches(enabled: Boolean): Boolean {
        val value = if (enabled) 1 else 0
        return execRoot("settings put system show_touches $value").isSuccess
    }

    suspend fun setGpuMinClock(enabled: Boolean, minFreqKhz: Int = 676_000): Boolean {
        val value = if (enabled) minFreqKhz.coerceIn(343_000, 845_000).toString() else "0"
        val cmd = """for f in /sys/devices/platform/*.mali/dvfs_min_lock; do [ -w "${'$'}f" ] && echo $value > "${'$'}f"; done"""
        return execRoot(cmd).isSuccess
    }

    suspend fun boostCpuMaxFreqs(
        targetP0Khz: Int = 1_586_000,
        targetP6Khz: Int = 1_768_000
    ): Pair<Int, Int>? {
        val readCmd = """
            cat /sys/devices/system/cpu/cpufreq/policy0/scaling_max_freq \
                /sys/devices/system/cpu/cpufreq/policy0/cpuinfo_max_freq \
                /sys/devices/system/cpu/cpufreq/policy6/scaling_max_freq \
                /sys/devices/system/cpu/cpufreq/policy6/cpuinfo_max_freq
        """.trimIndent()
        val vals = execRoot(readCmd).getOrNull()
            ?.lines()?.mapNotNull { it.trim().toIntOrNull() }
            ?: return null
        if (vals.size < 4) return null
        val (cur0, hwMax0, cur6, hwMax6) = vals
        val next0 = maxOf(cur0, minOf(targetP0Khz, hwMax0))
        val next6 = maxOf(cur6, minOf(targetP6Khz, hwMax6))
        if (next0 == cur0 && next6 == cur6) return null
        val writeCmd = """
            [ -w /sys/devices/system/cpu/cpufreq/policy0/scaling_max_freq ] && echo $next0 > /sys/devices/system/cpu/cpufreq/policy0/scaling_max_freq
            [ -w /sys/devices/system/cpu/cpufreq/policy6/scaling_max_freq ] && echo $next6 > /sys/devices/system/cpu/cpufreq/policy6/scaling_max_freq
        """.trimIndent()
        return if (execRoot(writeCmd).isSuccess) cur0 to cur6 else null
    }

    suspend fun restoreCpuMaxFreqs(saved: Pair<Int, Int>): Boolean {
        val (p0, p6) = saved
        val cmd = """
            [ -w /sys/devices/system/cpu/cpufreq/policy0/scaling_max_freq ] && echo $p0 > /sys/devices/system/cpu/cpufreq/policy0/scaling_max_freq
            [ -w /sys/devices/system/cpu/cpufreq/policy6/scaling_max_freq ] && echo $p6 > /sys/devices/system/cpu/cpufreq/policy6/scaling_max_freq
        """.trimIndent()
        return execRoot(cmd).isSuccess
    }

    suspend fun grantProjectMedia(packageName: String): Boolean {
        return execRoot("appops set $packageName PROJECT_MEDIA allow").isSuccess
    }

    suspend fun grantSystemAlertWindow(packageName: String): Boolean {
        return execRoot("appops set $packageName SYSTEM_ALERT_WINDOW allow").isSuccess
    }

    suspend fun getPhysicalDisplaySize(): Pair<Int, Int>? {
        val output = execRoot("wm size").getOrNull() ?: return null
        val match = Regex("""Physical size:\s*(\d+)x(\d+)""").find(output) ?: return null
        val w = match.groupValues[1].toIntOrNull() ?: return null
        val h = match.groupValues[2].toIntOrNull() ?: return null
        return w to h
    }
}
