package io.github.artcraftandroid.capcraft.engine

import android.app.ActivityManager
import android.content.Context
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.Build
import android.os.Environment
import android.os.PowerManager
import android.os.StatFs
import io.github.artcraftandroid.capcraft.core.NativeDeviceInfo
import io.github.artcraftandroid.capcraft.core.nativeDeviceInfo

/** Detected hardware/software encoder capability for one codec (H.264 or H.265). */
data class CodecCapability(
    val mime: String,
    val label: String,
    val available: Boolean,
    val hardwareAccelerated: Boolean,
    val codecName: String,
    val maxWidth: Int,
    val maxHeight: Int,
    val maxBitrateBps: Int,
    val supports720p30: Boolean,
    val supports1080p30: Boolean,
    val supports1080p60: Boolean,
    val supports2k30: Boolean,
    val supports2k60: Boolean,
    val supports4k30: Boolean,
    val supports4k60: Boolean,
) {
    /** Returns true if the requested short-side resolution and fps fit inside MediaCodec limits. */
    fun supports(resolution: Int, fps: Int): Boolean {
        if (!available) return false
        return when (resolution) {
            480, 720 -> true
            1080 -> if (fps > 30) supports1080p60 else supports1080p30
            1440 -> if (fps > 30) supports2k60 else supports2k30
            2160 -> if (fps > 30) supports4k60 else supports4k30
            else -> true
        }
    }

    /** Highest short-side resolution safely supported at [fps]. */
    fun maxSupportedResolution(fps: Int): Int = listOf(2160, 1440, 1080, 720, 480)
        .firstOrNull { supports(it, fps) } ?: 720
}

/** Complete runtime hardware & MediaCodec profile for this Android device. */
data class DeviceProfile(
    val androidVersion: String,
    val apiLevel: Int,
    val manufacturer: String,
    val model: String,
    val socName: String,
    val hardware: String,
    val abis: List<String>,
    val isArm64: Boolean,
    val totalRamBytes: Long,
    val availableRamBytes: Long,
    val lowRamDevice: Boolean,
    val totalStorageBytes: Long,
    val freeStorageBytes: Long,
    val glEsVersion: String,
    val thermalStatus: Int,
    val thermalLabel: String,
    val cpuThreads: Int,
    val cpuSummary: String,
    val tier: String,
    val recommendedPreviewScale: Float,
    val recommendedThumbCacheBytes: Long,
    val h264: CodecCapability,
    val hevc: CodecCapability,
    val engineBuild: String,
) {
    val usedRamBytes: Long get() = (totalRamBytes - availableRamBytes).coerceAtLeast(0L)
    val ramUsageFraction: Float
        get() = if (totalRamBytes > 0) (usedRamBytes.toFloat() / totalRamBytes.toFloat()).coerceIn(0f, 1f) else 0f

    fun codecFor(hevc: Boolean): CodecCapability = if (hevc) this.hevc else h264
}

/** Detects actual device processor, RAM, storage, GPU, thermal state, and MediaCodec limits. */
object DeviceCapabilities {
    @Volatile
    private var cached: DeviceProfile? = null

    fun detect(context: Context, forceRefresh: Boolean = false): DeviceProfile {
        if (!forceRefresh) cached?.let { return it }
        val app = context.applicationContext
        val am = app.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(memInfo)

        val storageStats = runCatching {
            val sf = StatFs(Environment.getDataDirectory().absolutePath)
            sf.totalBytes to sf.availableBytes
        }.getOrDefault(0L to 0L)

        val pm = app.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val thermal = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching { pm?.currentThermalStatus ?: PowerManager.THERMAL_STATUS_NONE }.getOrDefault(0)
        } else {
            0
        }

        val native: NativeDeviceInfo? = runCatching { nativeDeviceInfo() }.getOrNull()
        val abis = Build.SUPPORTED_ABIS.orEmpty().toList()
        val soc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Build.SOC_MODEL.takeIf { !it.isNullOrBlank() && it != "unknown" } ?: Build.HARDWARE
        } else {
            Build.HARDWARE
        }

        val totalRam = memInfo.totalMem.takeIf { it > 0 } ?: (native?.totalRamBytes?.toLong() ?: 0L)
        val availRam = memInfo.availMem.coerceAtLeast(0L)
        val glEs = runCatching { am?.deviceConfigurationInfo?.glEsVersion ?: "unknown" }.getOrDefault("unknown")

        val profile = DeviceProfile(
            androidVersion = Build.VERSION.RELEASE ?: "unknown",
            apiLevel = Build.VERSION.SDK_INT,
            manufacturer = Build.MANUFACTURER ?: "",
            model = Build.MODEL ?: "Android",
            socName = soc ?: "unknown",
            hardware = Build.HARDWARE ?: "unknown",
            abis = abis,
            isArm64 = abis.any { it.contains("arm64") },
            totalRamBytes = totalRam,
            availableRamBytes = availRam,
            lowRamDevice = am?.isLowRamDevice == true,
            totalStorageBytes = storageStats.first,
            freeStorageBytes = storageStats.second,
            glEsVersion = glEs,
            thermalStatus = thermal,
            thermalLabel = thermalLabel(thermal),
            cpuThreads = native?.cpuThreads?.toInt() ?: Runtime.getRuntime().availableProcessors(),
            cpuSummary = native?.cpuSummary ?: System.getProperty("os.arch").orEmpty(),
            tier = native?.tier ?: if (totalRam <= 4_800_000_000L) "entry" else if (totalRam <= 7_800_000_000L) "balanced" else "flagship",
            recommendedPreviewScale = native?.recommendedPreviewScale ?: 0.75f,
            recommendedThumbCacheBytes = native?.recommendedThumbCacheBytes?.toLong() ?: (48L * 1024 * 1024),
            h264 = probeEncoder(MediaFormat.MIMETYPE_VIDEO_AVC, "H.264 (AVC)"),
            hevc = probeEncoder(MediaFormat.MIMETYPE_VIDEO_HEVC, "H.265 (HEVC)"),
            engineBuild = native?.engineBuild ?: "CapCraft Engine",
        )
        cached = profile
        return profile
    }

    /** Fast live refresh of volatile telemetry (RAM + thermal) without re-probing codecs. */
    fun liveSnapshot(context: Context): DeviceProfile {
        val base = detect(context)
        val am = context.applicationContext.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(memInfo)
        val pm = context.applicationContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
        val thermal = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching { pm?.currentThermalStatus ?: PowerManager.THERMAL_STATUS_NONE }.getOrDefault(0)
        } else {
            0
        }
        return base.copy(
            availableRamBytes = memInfo.availMem.coerceAtLeast(0L),
            thermalStatus = thermal,
            thermalLabel = thermalLabel(thermal),
        ).also { cached = it }
    }

    fun thermalLabel(status: Int): String = when (status) {
        PowerManager.THERMAL_STATUS_NONE -> "Cool"
        PowerManager.THERMAL_STATUS_LIGHT -> "Light"
        PowerManager.THERMAL_STATUS_MODERATE -> "Warm"
        PowerManager.THERMAL_STATUS_SEVERE -> "Hot"
        PowerManager.THERMAL_STATUS_CRITICAL -> "Critical"
        PowerManager.THERMAL_STATUS_EMERGENCY,
        PowerManager.THERMAL_STATUS_SHUTDOWN,
        -> "Throttling"
        else -> "Normal"
    }

    private fun probeEncoder(mime: String, label: String): CodecCapability {
        val infos = runCatching {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
        }.getOrDefault(emptyArray())

        // Prefer hardware-accelerated encoders first.
        val matching = infos.filter { info ->
            info.isEncoder && info.supportedTypes.any { it.equals(mime, ignoreCase = true) }
        }
        if (matching.isEmpty()) {
            return CodecCapability(
                mime = mime,
                label = label,
                available = false,
                hardwareAccelerated = false,
                codecName = "Unavailable",
                maxWidth = 0,
                maxHeight = 0,
                maxBitrateBps = 0,
                supports720p30 = false,
                supports1080p30 = false,
                supports1080p60 = false,
                supports2k30 = false,
                supports2k60 = false,
                supports4k30 = false,
                supports4k60 = false,
            )
        }

        val best = matching.firstOrNull { isHardware(it) } ?: matching.first()
        val caps = runCatching { best.getCapabilitiesForType(mime) }.getOrNull()
        val vc = caps?.videoCapabilities
        val maxW = vc?.supportedWidths?.upper ?: 1920
        val maxH = vc?.supportedHeights?.upper ?: 1080
        val maxBps = vc?.bitrateRange?.upper ?: 20_000_000

        fun check(w: Int, h: Int, fps: Double): Boolean {
            if (vc == null) return w <= maxW && h <= maxH && fps <= 30.0
            // Check either landscape or portrait orientation.
            return runCatching {
                vc.areSizeAndRateSupported(w, h, fps) || vc.areSizeAndRateSupported(h, w, fps)
            }.getOrDefault(false)
        }

        return CodecCapability(
            mime = mime,
            label = label,
            available = true,
            hardwareAccelerated = isHardware(best),
            codecName = best.name,
            maxWidth = maxW,
            maxHeight = maxH,
            maxBitrateBps = maxBps,
            supports720p30 = check(1280, 720, 30.0),
            supports1080p30 = check(1920, 1080, 30.0),
            supports1080p60 = check(1920, 1080, 60.0),
            supports2k30 = check(2560, 1440, 30.0),
            supports2k60 = check(2560, 1440, 60.0),
            supports4k30 = check(3840, 2160, 30.0),
            supports4k60 = check(3840, 2160, 60.0),
        )
    }

    private fun isHardware(info: MediaCodecInfo): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            info.isHardwareAccelerated
        } else {
            !info.name.startsWith("OMX.google.", ignoreCase = true) &&
                !info.name.startsWith("c2.android.", ignoreCase = true)
        }
}

/** Formats bytes cleanly for mobile UI (`128 MB`, `5.8 GB`). */
fun formatBytes(bytes: Long): String = when {
    bytes >= 1L shl 30 -> "%.1f GB".format(bytes / (1L shl 30).toDouble())
    bytes >= 1L shl 20 -> "%.0f MB".format(bytes / (1L shl 20).toDouble())
    bytes >= 1L shl 10 -> "%.0f KB".format(bytes / (1L shl 10).toDouble())
    else -> "$bytes B"
}
