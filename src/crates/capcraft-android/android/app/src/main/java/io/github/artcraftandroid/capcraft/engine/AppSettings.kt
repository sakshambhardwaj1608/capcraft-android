package io.github.artcraftandroid.capcraft.engine

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** Preview resolution strategy for 6 GB RAM phones. */
enum class PreviewQuality(val id: String, val label: String, val scale: Float, val hint: String) {
    AUTO("auto", "Auto Adaptive", 0.75f, "Adapts to RAM and thermal state"),
    FULL("full", "Full (100%)", 1.0f, "Sharpest preview, highest RAM use"),
    BALANCED("balanced", "Balanced (75%)", 0.75f, "Recommended for 6 GB RAM"),
    PROXY("proxy", "Proxy (50%)", 0.5f, "Smoothest scrubbing, lowest memory"),
    ;

    companion object {
        fun fromId(id: String?): PreviewQuality = entries.firstOrNull { it.id == id } ?: AUTO
    }
}

/** Persistent app-wide preferences for CapCraft Pro. */
object AppSettings {
    private const val PREFS = "capcraft-pro-settings"

    private const val KEY_PREVIEW = "preview_quality"
    private const val KEY_DEFAULT_RES = "default_export_res"
    private const val KEY_DEFAULT_FPS = "default_export_fps"
    private const val KEY_DEFAULT_HEVC = "default_export_hevc"
    private const val KEY_AI_PROVIDER = "ai_provider"
    private const val KEY_THERMAL_GUARD = "thermal_guard"
    private const val KEY_LOW_MEM_TRIM = "low_mem_trim"
    private const val KEY_ADAPTIVE_RES = "adaptive_res"
    private const val KEY_PROXY_SCRUB = "proxy_scrub"
    private const val KEY_EXP_NNAPI = "exp_nnapi_testing"
    private const val KEY_EXP_4K_OVERRIDE = "exp_4k_override"
    private const val KEY_EXP_ANIMATION = "exp_onnx_animation"

    var previewQuality by mutableStateOf(PreviewQuality.AUTO)
        private set
    var defaultExportRes by mutableStateOf(1080)
        private set
    var defaultExportFps by mutableStateOf(30)
        private set
    var defaultExportHevc by mutableStateOf(false)
        private set
    var aiProvider by mutableStateOf("cpu")
        private set
    var thermalGuard by mutableStateOf(true)
        private set
    var lowMemoryAutoTrim by mutableStateOf(true)
        private set
    var adaptiveResolution by mutableStateOf(true)
        private set
    var backgroundScrubProxies by mutableStateOf(true)
        private set
    var experimentalNnapiTesting by mutableStateOf(false)
        private set
    var experimental4kOverride by mutableStateOf(false)
        private set
    var experimentalAnimationSlots by mutableStateOf(false)
        private set

    private var prefs: SharedPreferences? = null

    fun init(context: Context) {
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = p
        previewQuality = PreviewQuality.fromId(p.getString(KEY_PREVIEW, PreviewQuality.AUTO.id))
        defaultExportRes = p.getInt(KEY_DEFAULT_RES, 1080)
        defaultExportFps = p.getInt(KEY_DEFAULT_FPS, 30)
        defaultExportHevc = p.getBoolean(KEY_DEFAULT_HEVC, false)
        aiProvider = p.getString(KEY_AI_PROVIDER, "cpu") ?: "cpu"
        thermalGuard = p.getBoolean(KEY_THERMAL_GUARD, true)
        lowMemoryAutoTrim = p.getBoolean(KEY_LOW_MEM_TRIM, true)
        adaptiveResolution = p.getBoolean(KEY_ADAPTIVE_RES, true)
        backgroundScrubProxies = p.getBoolean(KEY_PROXY_SCRUB, true)
        runCatching { io.github.artcraftandroid.capcraft.core.setScrubProxiesEnabled(backgroundScrubProxies) }
        experimentalNnapiTesting = p.getBoolean(KEY_EXP_NNAPI, false)
        experimental4kOverride = p.getBoolean(KEY_EXP_4K_OVERRIDE, false)
        experimentalAnimationSlots = p.getBoolean(KEY_EXP_ANIMATION, false)
    }

    fun updatePreviewQuality(value: PreviewQuality) {
        previewQuality = value
        prefs?.edit()?.putString(KEY_PREVIEW, value.id)?.apply()
    }

    fun updateDefaultExport(res: Int, fps: Int, hevc: Boolean) {
        defaultExportRes = res
        defaultExportFps = fps
        defaultExportHevc = hevc
        prefs?.edit()
            ?.putInt(KEY_DEFAULT_RES, res)
            ?.putInt(KEY_DEFAULT_FPS, fps)
            ?.putBoolean(KEY_DEFAULT_HEVC, hevc)
            ?.apply()
    }

    fun updateAiProvider(value: String) {
        val safe = when (value.lowercase()) {
            "xnnpack" -> "xnnpack"
            "nnapi" -> "nnapi"
            else -> "cpu"
        }
        aiProvider = safe
        prefs?.edit()?.putString(KEY_AI_PROVIDER, safe)?.apply()
    }

    fun updateThermalGuard(on: Boolean) {
        thermalGuard = on
        prefs?.edit()?.putBoolean(KEY_THERMAL_GUARD, on)?.apply()
    }

    fun updateLowMemoryAutoTrim(on: Boolean) {
        lowMemoryAutoTrim = on
        prefs?.edit()?.putBoolean(KEY_LOW_MEM_TRIM, on)?.apply()
    }

    fun updateAdaptiveResolution(on: Boolean) {
        adaptiveResolution = on
        prefs?.edit()?.putBoolean(KEY_ADAPTIVE_RES, on)?.apply()
    }

    fun updateBackgroundScrubProxies(on: Boolean) {
        backgroundScrubProxies = on
        prefs?.edit()?.putBoolean(KEY_PROXY_SCRUB, on)?.apply()
        runCatching { io.github.artcraftandroid.capcraft.core.setScrubProxiesEnabled(on) }
    }

    fun updateExperimentalNnapi(on: Boolean) {
        experimentalNnapiTesting = on
        prefs?.edit()?.putBoolean(KEY_EXP_NNAPI, on)?.apply()
    }

    fun updateExperimental4kOverride(on: Boolean) {
        experimental4kOverride = on
        prefs?.edit()?.putBoolean(KEY_EXP_4K_OVERRIDE, on)?.apply()
    }

    fun updateExperimentalAnimation(on: Boolean) {
        experimentalAnimationSlots = on
        prefs?.edit()?.putBoolean(KEY_EXP_ANIMATION, on)?.apply()
    }
}
