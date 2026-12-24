package io.github.artcraftandroid.capcraft.ui.editor.panels

import io.github.artcraftandroid.capcraft.ai.JsonCodec
import io.github.artcraftandroid.capcraft.ai.JsonValue
import kotlin.math.abs

/**
 * Real engine-supported keyframe properties from `concat-project/src/model.rs` (`KeyProperty::ALL`).
 */
enum class MotionProperty(
    val engineName: String,
    val label: String,
    val min: Double,
    val max: Double,
    val defaultValue: Double,
    val unit: String,
    val isMask: Boolean = false,
    val isAudio: Boolean = false,
) {
    SCALE("scale", "Scale", 0.1, 4.0, 1.0, "x"),
    OFFSET_X("offsetX", "Pos X", -1.0, 1.0, 0.0, ""),
    OFFSET_Y("offsetY", "Pos Y", -1.0, 1.0, 0.0, ""),
    ROTATION("rotation", "Rotate", -180.0, 180.0, 0.0, "°"),
    OPACITY("opacity", "Opacity", 0.0, 1.0, 1.0, ""),
    VOLUME("volume", "Volume", 0.0, 2.0, 1.0, "x", isAudio = true),
    MASK_X("maskX", "Mask X", -1.0, 1.0, 0.0, "", isMask = true),
    MASK_Y("maskY", "Mask Y", -1.0, 1.0, 0.0, "", isMask = true),
    MASK_WIDTH("maskWidth", "Mask W", 0.05, 2.0, 0.6, "", isMask = true),
    MASK_HEIGHT("maskHeight", "Mask H", 0.05, 2.0, 0.6, "", isMask = true),
    MASK_ROTATION("maskRotation", "Mask Rot", -180.0, 180.0, 0.0, "°", isMask = true),
    MASK_ROUNDNESS("maskRoundness", "Round", 0.0, 1.0, 0.0, "", isMask = true),
    MASK_FEATHER("maskFeather", "Feather", 0.0, 1.0, 0.05, "", isMask = true),
    ;

    companion object {
        fun fromEngineName(name: String): MotionProperty? = entries.firstOrNull { it.engineName == name }
    }
}

data class MotionEasePreset(
    val id: String,
    val label: String,
    val points: List<Double>,
)

data class MotionKey(
    val property: String,
    val at: Double,
    val value: Double,
    val ease: List<Double> = LINEAR_EASE,
)

data class MotionPresetKeyframe(
    val property: MotionProperty,
    val at: Double,
    val value: Double,
    val ease: List<Double> = EASE_IN_OUT,
)

data class MotionPreset(
    val id: String,
    val title: String,
    val subtitle: String,
    val visualOnly: Boolean = true,
    val audioAllowed: Boolean = false,
    val keys: List<MotionPresetKeyframe>,
)

val LINEAR_EASE = listOf(0.0, 0.0, 1.0, 1.0)
val EASE_IN = listOf(0.42, 0.0, 1.0, 1.0)
val EASE_OUT = listOf(0.0, 0.0, 0.58, 1.0)
val EASE_IN_OUT = listOf(0.42, 0.0, 0.58, 1.0)

/** Cross-clip in-memory pose clipboard for Motion Studio Copy/Paste. */
object MotionClipboard {
    @Volatile
    var copiedKeys: List<MotionKey> = emptyList()
}

/**
 * Pure-Kotlin keyframe math, command builders, presets, and Bezier interpolation
 * strictly targeting `concat-project` `setClipKey` / `clearClipKey` / `clearClipKeys` commands.
 */
object MotionStudioLogic {
    const val KEY_EPSILON = 0.002

    val EASE_PRESETS: List<MotionEasePreset> = listOf(
        MotionEasePreset("linear", "Linear", LINEAR_EASE),
        MotionEasePreset("ease_in", "Ease in", EASE_IN),
        MotionEasePreset("ease_out", "Ease out", EASE_OUT),
        MotionEasePreset("ease_in_out", "Ease in-out", EASE_IN_OUT),
        MotionEasePreset("rush", "Rush", listOf(0.8, 0.0, 0.2, 1.0)),
        MotionEasePreset("glide", "Glide", listOf(0.1, 0.6, 0.3, 1.0)),
        MotionEasePreset("overshoot", "Overshoot", listOf(0.34, 1.56, 0.64, 1.0)),
        MotionEasePreset("wind_up", "Wind-up", listOf(0.36, -0.4, 0.64, 1.0)),
        MotionEasePreset("elastic", "Elastic", listOf(0.5, -0.6, 0.5, 1.6)),
    )

    val MOTION_PRESETS: List<MotionPreset> = listOf(
        MotionPreset(
            id = "ken_burns_in",
            title = "Ken Burns In",
            subtitle = "Gentle slow zoom 1.0× → 1.18×",
            keys = listOf(
                MotionPresetKeyframe(MotionProperty.SCALE, 0.0, 1.0, LINEAR_EASE),
                MotionPresetKeyframe(MotionProperty.SCALE, 1.0, 1.18, EASE_IN_OUT),
            ),
        ),
        MotionPreset(
            id = "ken_burns_out",
            title = "Ken Burns Out",
            subtitle = "Reveal pull-back 1.20× → 1.0×",
            keys = listOf(
                MotionPresetKeyframe(MotionProperty.SCALE, 0.0, 1.20, LINEAR_EASE),
                MotionPresetKeyframe(MotionProperty.SCALE, 1.0, 1.0, EASE_OUT),
            ),
        ),
        MotionPreset(
            id = "pan_lr",
            title = "Pan L → R",
            subtitle = "Cinematic horizontal sweep",
            keys = listOf(
                MotionPresetKeyframe(MotionProperty.SCALE, 0.0, 1.16, LINEAR_EASE),
                MotionPresetKeyframe(MotionProperty.SCALE, 1.0, 1.16, LINEAR_EASE),
                MotionPresetKeyframe(MotionProperty.OFFSET_X, 0.0, -0.07, LINEAR_EASE),
                MotionPresetKeyframe(MotionProperty.OFFSET_X, 1.0, 0.07, EASE_IN_OUT),
            ),
        ),
        MotionPreset(
            id = "pan_rl",
            title = "Pan R → L",
            subtitle = "Reverse horizontal sweep",
            keys = listOf(
                MotionPresetKeyframe(MotionProperty.SCALE, 0.0, 1.16, LINEAR_EASE),
                MotionPresetKeyframe(MotionProperty.SCALE, 1.0, 1.16, LINEAR_EASE),
                MotionPresetKeyframe(MotionProperty.OFFSET_X, 0.0, 0.07, LINEAR_EASE),
                MotionPresetKeyframe(MotionProperty.OFFSET_X, 1.0, -0.07, EASE_IN_OUT),
            ),
        ),
        MotionPreset(
            id = "cinematic_drift",
            title = "Cinematic Drift",
            subtitle = "Subtle zoom + diagonal glide + fade",
            keys = listOf(
                MotionPresetKeyframe(MotionProperty.SCALE, 0.0, 1.05, LINEAR_EASE),
                MotionPresetKeyframe(MotionProperty.SCALE, 1.0, 1.18, EASE_IN_OUT),
                MotionPresetKeyframe(MotionProperty.OFFSET_X, 0.0, -0.03, LINEAR_EASE),
                MotionPresetKeyframe(MotionProperty.OFFSET_X, 1.0, 0.03, EASE_IN_OUT),
                MotionPresetKeyframe(MotionProperty.OFFSET_Y, 0.0, 0.02, LINEAR_EASE),
                MotionPresetKeyframe(MotionProperty.OFFSET_Y, 1.0, -0.02, EASE_IN_OUT),
                MotionPresetKeyframe(MotionProperty.OPACITY, 0.0, 0.0, LINEAR_EASE),
                MotionPresetKeyframe(MotionProperty.OPACITY, 0.14, 1.0, EASE_OUT),
            ),
        ),
        MotionPreset(
            id = "punch_pop",
            title = "Punch Pop",
            subtitle = "Snappy overshoot intro pop",
            keys = listOf(
                MotionPresetKeyframe(MotionProperty.SCALE, 0.0, 0.85, LINEAR_EASE),
                MotionPresetKeyframe(MotionProperty.SCALE, 0.22, 1.05, listOf(0.34, 1.56, 0.64, 1.0)),
                MotionPresetKeyframe(MotionProperty.SCALE, 0.38, 1.0, EASE_OUT),
            ),
        ),
        MotionPreset(
            id = "tilt_zoom",
            title = "Tilt & Zoom",
            subtitle = "Subtle ±2.5° film roll + zoom",
            keys = listOf(
                MotionPresetKeyframe(MotionProperty.SCALE, 0.0, 1.08, LINEAR_EASE),
                MotionPresetKeyframe(MotionProperty.SCALE, 1.0, 1.20, EASE_IN_OUT),
                MotionPresetKeyframe(MotionProperty.ROTATION, 0.0, -2.5, LINEAR_EASE),
                MotionPresetKeyframe(MotionProperty.ROTATION, 1.0, 2.5, EASE_IN_OUT),
            ),
        ),
        MotionPreset(
            id = "parallax_2d",
            title = "2D Parallax",
            subtitle = "Depth-feel lateral shift + push",
            keys = listOf(
                MotionPresetKeyframe(MotionProperty.SCALE, 0.0, 1.12, LINEAR_EASE),
                MotionPresetKeyframe(MotionProperty.SCALE, 1.0, 1.26, listOf(0.1, 0.6, 0.3, 1.0)),
                MotionPresetKeyframe(MotionProperty.OFFSET_X, 0.0, -0.05, LINEAR_EASE),
                MotionPresetKeyframe(MotionProperty.OFFSET_X, 1.0, 0.05, listOf(0.1, 0.6, 0.3, 1.0)),
            ),
        ),
        MotionPreset(
            id = "fade_in_out",
            title = "Fade In / Out",
            subtitle = "Smooth opacity ramp head & tail",
            keys = listOf(
                MotionPresetKeyframe(MotionProperty.OPACITY, 0.0, 0.0, LINEAR_EASE),
                MotionPresetKeyframe(MotionProperty.OPACITY, 0.18, 1.0, EASE_OUT),
                MotionPresetKeyframe(MotionProperty.OPACITY, 0.82, 1.0, LINEAR_EASE),
                MotionPresetKeyframe(MotionProperty.OPACITY, 1.0, 0.0, EASE_IN),
            ),
        ),
        MotionPreset(
            id = "audio_swell",
            title = "Audio Swell",
            subtitle = "Fade volume 0 → 1 → 0",
            visualOnly = false,
            audioAllowed = true,
            keys = listOf(
                MotionPresetKeyframe(MotionProperty.VOLUME, 0.0, 0.0, LINEAR_EASE),
                MotionPresetKeyframe(MotionProperty.VOLUME, 0.2, 1.0, EASE_OUT),
                MotionPresetKeyframe(MotionProperty.VOLUME, 0.8, 1.0, LINEAR_EASE),
                MotionPresetKeyframe(MotionProperty.VOLUME, 1.0, 0.0, EASE_IN),
            ),
        ),
    )

    fun parseClipKeys(clipJsonRaw: String): List<MotionKey> = runCatching {
        val obj = JsonCodec.parseObject(clipJsonRaw)
        obj.arr("keys")?.objList().orEmpty().mapNotNull { k ->
            val prop = k.str("property")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val at = k.num("at") ?: return@mapNotNull null
            val value = k.num("value") ?: return@mapNotNull null
            val ease = parseEase(k["ease"])
            MotionKey(prop, at.coerceIn(0.0, 1.0), value, ease)
        }.sortedWith(compareBy<MotionKey> { it.at }.thenBy { it.property })
    }.getOrDefault(emptyList())

    fun parseEase(raw: JsonValue?): List<Double> = when (raw) {
        is JsonValue.Arr -> if (raw.size == 4) {
            List(4) { i -> (raw[i] as? JsonValue.Num)?.value?.takeIf { it.isFinite() } ?: LINEAR_EASE[i] }
        } else {
            LINEAR_EASE
        }
        is JsonValue.Str -> when (raw.value) {
            "in" -> EASE_IN
            "out" -> EASE_OUT
            "inOut" -> EASE_IN_OUT
            else -> LINEAR_EASE
        }
        else -> LINEAR_EASE
    }

    /** Evaluates cubic-Bezier easing curve `y(t)` for normalized `t in [0, 1]`. */
    fun evalCubicBezier(ease: List<Double>, tRaw: Double): Double {
        val t = tRaw.coerceIn(0.0, 1.0)
        if (ease.size != 4) return t
        val x1 = ease[0].coerceIn(0.0, 1.0)
        val y1 = ease[1]
        val x2 = ease[2].coerceIn(0.0, 1.0)
        val y2 = ease[3]
        if (abs(x1 - y1) < 1e-6 && abs(x2 - y2) < 1e-6) return t

        // Solve Bx(u) = t using Newton-Raphson with bisection fallback.
        var u = t
        repeat(8) {
            val inv = 1.0 - u
            val bx = 3.0 * inv * inv * u * x1 + 3.0 * inv * u * u * x2 + u * u * u
            val dbx = 3.0 * inv * inv * x1 + 6.0 * inv * u * (x2 - x1) + 3.0 * u * u * (1.0 - x2)
            if (abs(dbx) < 1e-6) return@repeat
            u = (u - (bx - t) / dbx).coerceIn(0.0, 1.0)
        }
        val inv = 1.0 - u
        return 3.0 * inv * inv * u * y1 + 3.0 * inv * u * u * y2 + u * u * u
    }

    fun interpolateAt(keys: List<MotionKey>, property: String, atRaw: Double, fallback: Double): Double {
        val at = atRaw.coerceIn(0.0, 1.0)
        val list = keys.filter { it.property == property }.sortedBy { it.at }
        if (list.isEmpty()) return fallback
        if (at <= list.first().at) return list.first().value
        if (at >= list.last().at) return list.last().value
        for (i in 0 until list.lastIndex) {
            val a = list[i]
            val b = list[i + 1]
            if (at in a.at..b.at) {
                val span = (b.at - a.at).coerceAtLeast(1e-6)
                val localT = (at - a.at) / span
                val eased = evalCubicBezier(b.ease, localT)
                return a.value + (b.value - a.value) * eased
            }
        }
        return list.last().value
    }

    fun keysNear(keys: List<MotionKey>, at: Double): List<MotionKey> =
        keys.filter { abs(it.at - at) <= KEY_EPSILON }

    fun uniqueTimes(keys: List<MotionKey>): List<Double> {
        val out = mutableListOf<Double>()
        keys.map { it.at }.sorted().forEach { t ->
            if (out.isEmpty() || t - out.last() > KEY_EPSILON) out += t
        }
        return out
    }

    fun setClipKeyJson(clipId: String, property: String, at: Double, value: Double, ease: List<Double> = LINEAR_EASE): String =
        JsonCodec.stringify(
            JsonCodec.objOf(
                "op" to JsonCodec.str("setClipKey"),
                "clipId" to JsonCodec.str(clipId),
                "property" to JsonCodec.str(property),
                "at" to JsonCodec.num(at.coerceIn(0.0, 1.0)),
                "value" to JsonCodec.num(value),
                "ease" to JsonCodec.arrOf(ease.take(4).map { JsonCodec.num(it) }),
            ),
        )

    fun clearClipKeyJson(clipId: String, property: String, at: Double): String =
        JsonCodec.stringify(
            JsonCodec.objOf(
                "op" to JsonCodec.str("clearClipKey"),
                "clipId" to JsonCodec.str(clipId),
                "property" to JsonCodec.str(property),
                "at" to JsonCodec.num(at.coerceIn(0.0, 1.0)),
            ),
        )

    fun clearClipKeysJson(clipId: String, property: String): String =
        JsonCodec.stringify(
            JsonCodec.objOf(
                "op" to JsonCodec.str("clearClipKeys"),
                "clipId" to JsonCodec.str(clipId),
                "property" to JsonCodec.str(property),
            ),
        )

    /** Builds a JSON batch array string pasting copied keys onto [targetAt]. */
    fun buildPasteBatchJson(clipId: String, copied: List<MotionKey>, targetAt: Double): String {
        val clamped = targetAt.coerceIn(0.0, 1.0)
        val cmds = copied.map { k ->
            JsonCodec.objOf(
                "op" to JsonCodec.str("setClipKey"),
                "clipId" to JsonCodec.str(clipId),
                "property" to JsonCodec.str(k.property),
                "at" to JsonCodec.num(clamped),
                "value" to JsonCodec.num(k.value),
                "ease" to JsonCodec.arrOf(k.ease.take(4).map(JsonCodec::num)),
            )
        }
        return JsonCodec.stringify(JsonCodec.arrOf(cmds))
    }

    /** Distributes all keys of [property] evenly across `0.0..1.0` preserving values and curves. */
    fun buildAlignEvenlyBatchJson(clipId: String, keys: List<MotionKey>, property: String): String? {
        val propKeys = keys.filter { it.property == property }.sortedBy { it.at }
        if (propKeys.size < 2) return null
        val cmds = mutableListOf<JsonValue>()
        cmds += JsonCodec.objOf(
            "op" to JsonCodec.str("clearClipKeys"),
            "clipId" to JsonCodec.str(clipId),
            "property" to JsonCodec.str(property),
        )
        propKeys.forEachIndexed { idx, k ->
            val evenAt = idx.toDouble() / propKeys.lastIndex.toDouble()
            cmds += JsonCodec.objOf(
                "op" to JsonCodec.str("setClipKey"),
                "clipId" to JsonCodec.str(clipId),
                "property" to JsonCodec.str(property),
                "at" to JsonCodec.num(evenAt),
                "value" to JsonCodec.num(k.value),
                "ease" to JsonCodec.arrOf(k.ease.take(4).map(JsonCodec::num)),
            )
        }
        return JsonCodec.stringify(JsonCodec.arrOf(cmds))
    }

    /** Builds a single undoable batch applying a [MotionPreset] cleanly (clearing its touched props first). */
    fun buildPresetBatchJson(clipId: String, preset: MotionPreset): String {
        val touched = preset.keys.map { it.property.engineName }.distinct()
        val cmds = mutableListOf<JsonValue>()
        touched.forEach { prop ->
            cmds += JsonCodec.objOf(
                "op" to JsonCodec.str("clearClipKeys"),
                "clipId" to JsonCodec.str(clipId),
                "property" to JsonCodec.str(prop),
            )
        }
        preset.keys.forEach { kf ->
            cmds += JsonCodec.objOf(
                "op" to JsonCodec.str("setClipKey"),
                "clipId" to JsonCodec.str(clipId),
                "property" to JsonCodec.str(kf.property.engineName),
                "at" to JsonCodec.num(kf.at.coerceIn(0.0, 1.0)),
                "value" to JsonCodec.num(kf.value),
                "ease" to JsonCodec.arrOf(kf.ease.take(4).map(JsonCodec::num)),
            )
        }
        return JsonCodec.stringify(JsonCodec.arrOf(cmds))
    }
}
