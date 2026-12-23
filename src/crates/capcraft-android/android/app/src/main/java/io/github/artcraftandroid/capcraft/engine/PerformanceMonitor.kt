package io.github.artcraftandroid.capcraft.engine

import android.content.ComponentCallbacks2
import android.content.Context
import android.os.PowerManager
import io.github.artcraftandroid.capcraft.core.trimMemory
import io.github.artcraftandroid.capcraft.core.unloadAiModels
import io.github.artcraftandroid.capcraft.ui.editor.Thumbs

/**
 * Runtime memory and thermal advisor tuned for 6 GB RAM Android 15 devices.
 *
 * Computes the safe preview render scale, reacts to `onTrimMemory`, and
 * safely releases heavy AI sessions before the OS kills the editor.
 */
object PerformanceMonitor {
    /** Effective preview resolution multiplier based on user setting, RAM, and thermal state. */
    fun effectivePreviewScale(context: Context): Float {
        val setting = AppSettings.previewQuality
        if (setting != PreviewQuality.AUTO) return setting.scale
        val profile = DeviceCapabilities.liveSnapshot(context)
        var scale = profile.recommendedPreviewScale
        if (AppSettings.adaptiveResolution) {
            if (profile.availableRamBytes in 1L..900L * 1024 * 1024) {
                scale = minOf(scale, 0.5f)
            }
            if (AppSettings.thermalGuard && profile.thermalStatus >= PowerManager.THERMAL_STATUS_SEVERE) {
                scale = minOf(scale, 0.5f)
            } else if (AppSettings.thermalGuard && profile.thermalStatus >= PowerManager.THERMAL_STATUS_MODERATE) {
                scale = minOf(scale, 0.65f)
            }
        }
        return scale.coerceIn(0.4f, 1.0f)
    }

    /** Handles Android memory-pressure callbacks safely. */
    fun onTrimMemory(level: Int) {
        if (!AppSettings.lowMemoryAutoTrim) return
        when {
            level >= ComponentCallbacks2.TRIM_MEMORY_BACKGROUND ||
                level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL -> {
                Thumbs.trim(keepFraction = 0.0f)
                runCatching { unloadAiModels() }
                runCatching { trimMemory() }
            }
            level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN ||
                level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW -> {
                Thumbs.trim(keepFraction = 0.35f)
                runCatching { trimMemory() }
            }
            level == ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE -> {
                Thumbs.trim(keepFraction = 0.65f)
            }
        }
    }

    /** Explicitly frees AI sessions, engine frame caches, and memory thumbnails. */
    fun releaseHeavyMemory() {
        Thumbs.trim(keepFraction = 0.0f)
        runCatching { unloadAiModels() }
    }
}
