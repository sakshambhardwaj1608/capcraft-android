package io.github.artcraftandroid.capcraft.ui.editor.panels

import io.github.artcraftandroid.capcraft.ai.JsonCodec
import io.github.artcraftandroid.capcraft.ai.JsonValue

/**
 * Verified `concat.adjust` parameter definitions matching `concat-effects/packages/concat.adjust/effect.toml`.
 */
data class ColorKnobDef(
    val key: String,
    val label: String,
    val group: String,
    val min: Double,
    val max: Double,
    val defaultValue: Double,
    val unit: String,
    val pkgId: String = ColorStudioLogic.ADJUST_PKG,
)

data class ColorPreset(
    val id: String,
    val title: String,
    val subtitle: String,
    val adjustParams: Map<String, Double>,
)

data class AutoBalanceSuggestion(
    val exposureEv: Double,
    val temperatureKelvin: Double,
    val contrastDelta: Double,
    val note: String,
)

/** Cross-clip in-memory color grade clipboard for shot matching. */
object ColorGradeClipboard {
    @Volatile
    var adjustParams: Map<String, Double> = emptyMap()
}

/**
 * Pure-Kotlin Color Studio logic targeting verified `concat.adjust` and `capcraft.adjust-plus` packages.
 * Pipeline is explicitly SDR (8-bit Rec.709) on mobile.
 */
object ColorStudioLogic {
    const val ADJUST_PKG = "concat.adjust"
    const val ADJUST_PLUS_PKG = "capcraft.adjust-plus"

    val KNOBS: List<ColorKnobDef> = listOf(
        ColorKnobDef("exposure", "Exposure", "Light", -3.0, 3.0, 0.0, " EV"),
        ColorKnobDef("brightness", "Brightness", "Light", -100.0, 100.0, 0.0, "%"),
        ColorKnobDef("contrast", "Contrast", "Light", -100.0, 100.0, 0.0, "%"),
        ColorKnobDef("highlights", "Highlights", "Light", -100.0, 100.0, 0.0, "%"),
        ColorKnobDef("shadows", "Shadows", "Light", -100.0, 100.0, 0.0, "%"),
        ColorKnobDef("whites", "Whites", "Light", -100.0, 100.0, 0.0, "%"),
        ColorKnobDef("blacks", "Blacks", "Light", -100.0, 100.0, 0.0, "%"),
        ColorKnobDef("temperature", "Temp", "Color", 2000.0, 11000.0, 6500.0, "K"),
        ColorKnobDef("tint", "Tint", "Color", -100.0, 100.0, 0.0, "%"),
        ColorKnobDef("saturation", "Saturation", "Color", -100.0, 100.0, 0.0, "%"),
        ColorKnobDef("sharpen", "Sharpen", "Detail", 0.0, 100.0, 0.0, "%"),
        ColorKnobDef("fade", "Fade", "Detail", 0.0, 100.0, 0.0, "%"),
        ColorKnobDef("vignette", "Vignette", "Detail", 0.0, 100.0, 0.0, "%"),
    )

    val PRESETS: List<ColorPreset> = listOf(
        ColorPreset("neutral", "Neutral Reset", "Clear manual grade", emptyMap()),
        ColorPreset(
            id = "cinema_teal_orange",
            title = "Teal & Orange",
            subtitle = "Rich cinema contrast & split tone",
            adjustParams = mapOf(
                "contrast" to 22.0,
                "highlights" to -12.0,
                "shadows" to -8.0,
                "saturation" to 12.0,
                "temperature" to 6200.0,
                "vignette" to 18.0,
                "lift.x" to -0.18,
                "lift.y" to 0.08,
                "gain.x" to 0.16,
                "gain.y" to -0.05,
            ),
        ),
        ColorPreset(
            id = "golden_hour",
            title = "Golden Hour",
            subtitle = "Warm sunset glow & soft highlights",
            adjustParams = mapOf(
                "temperature" to 7600.0,
                "exposure" to 0.25,
                "highlights" to -18.0,
                "shadows" to 14.0,
                "saturation" to 16.0,
                "fade" to 8.0,
            ),
        ),
        ColorPreset(
            id = "wedding_soft",
            title = "Wedding Dream",
            subtitle = "Airy lifted shadows & clean skin",
            adjustParams = mapOf(
                "exposure" to 0.3,
                "contrast" to -10.0,
                "highlights" to -15.0,
                "shadows" to 24.0,
                "temperature" to 6800.0,
                "fade" to 12.0,
                "saturation" to -6.0,
            ),
        ),
        ColorPreset(
            id = "moody_dark",
            title = "Moody Drama",
            subtitle = "Deep blacks & muted greens",
            adjustParams = mapOf(
                "exposure" to -0.35,
                "contrast" to 28.0,
                "blacks" to -18.0,
                "saturation" to -20.0,
                "vignette" to 32.0,
                "sharpen" to 14.0,
            ),
        ),
        ColorPreset(
            id = "classic_film",
            title = "Classic Film",
            subtitle = "Matte blacks & gentle warmth",
            adjustParams = mapOf(
                "contrast" to 14.0,
                "fade" to 22.0,
                "temperature" to 6950.0,
                "saturation" to -10.0,
                "sharpen" to 8.0,
            ),
        ),
        ColorPreset(
            id = "crisp_day",
            title = "Crisp Daylight",
            subtitle = "Punchy clarity for travel/vlogs",
            adjustParams = mapOf(
                "contrast" to 16.0,
                "highlights" to -10.0,
                "shadows" to 12.0,
                "saturation" to 14.0,
                "sharpen" to 20.0,
            ),
        ),
        ColorPreset(
            id = "clean_noir",
            title = "Clean Noir",
            subtitle = "High-contrast monochrome B&W",
            adjustParams = mapOf(
                "saturation" to -100.0,
                "contrast" to 36.0,
                "whites" to 10.0,
                "blacks" to -16.0,
                "vignette" to 28.0,
            ),
        ),
    )

    /** Reads numeric params for a given effect package ID (`concat.adjust` or `capcraft.adjust-plus`) from clip JSON. */
    fun extractParams(clipJsonRaw: String, pkgId: String = ADJUST_PKG): Map<String, Double> = runCatching {
        val obj = JsonCodec.parseObject(clipJsonRaw)
        val link = obj.arr("videoEffects")?.objList().orEmpty()
            .firstOrNull { it.str("id") == pkgId } ?: return emptyMap()
        val p = link.obj("params") ?: return emptyMap()
        p.entries.mapNotNull { (k, v) ->
            (v as? JsonValue.Num)?.value?.takeIf { it.isFinite() }?.let { k to it }
        }.toMap()
    }.getOrDefault(emptyMap())

    /**
     * Replaces or updates `pkgId` inside a clip's `videoEffects` array while preserving all other
     * effects & order. Passing empty [newParams] removes `pkgId` cleanly.
     */
    fun updateVideoEffectParamsJson(
        clipJsonRaw: String,
        pkgId: String,
        newParams: Map<String, Double>,
    ): String {
        val obj = runCatching { JsonCodec.parseObject(clipJsonRaw) }.getOrNull()
        val existing = obj?.arr("videoEffects")?.objList().orEmpty()
        val out = mutableListOf<JsonValue>()
        var replaced = false
        for (link in existing) {
            if (link.str("id") == pkgId) {
                if (newParams.isNotEmpty()) {
                    out += JsonCodec.objOf(
                        "id" to JsonCodec.str(pkgId),
                        "params" to paramsToJson(newParams),
                    )
                }
                replaced = true
            } else {
                out += link
            }
        }
        if (!replaced && newParams.isNotEmpty()) {
            out += JsonCodec.objOf(
                "id" to JsonCodec.str(pkgId),
                "params" to paramsToJson(newParams),
            )
        }
        return JsonCodec.stringify(JsonCodec.arrOf(out))
    }

    /** Builds a single undoable batch applying a color grade to multiple clips (shot matching). */
    fun buildMatchGradeBatchJson(
        clipIdsAndJson: List<Pair<String, String>>,
        adjustParams: Map<String, Double>,
    ): String {
        val cmds = clipIdsAndJson.map { (clipId, rawJson) ->
            val updated = updateVideoEffectParamsJson(rawJson, ADJUST_PKG, adjustParams)
            val arrVal = JsonCodec.parse(updated)
            JsonCodec.objOf(
                "op" to JsonCodec.str("updateClip"),
                "clipId" to JsonCodec.str(clipId),
                "patch" to JsonCodec.objOf("videoEffects" to arrVal),
            )
        }
        return JsonCodec.stringify(JsonCodec.arrOf(cmds))
    }

    /**
     * Suggests honest exposure/white-balance correction from mean RGB sample `[0..255]`.
     * Pure deterministic math — no cloud upload required!
     */
    fun suggestAutoBalanceFromMeanRgb(meanR: Double, meanG: Double, meanB: Double): AutoBalanceSuggestion {
        val r = meanR.coerceIn(1.0, 255.0)
        val g = meanG.coerceIn(1.0, 255.0)
        val b = meanB.coerceIn(1.0, 255.0)
        val luma = 0.2126 * r + 0.7152 * g + 0.0722 * b
        // Target mid-gray around ~122/255 in display space, clamped safely to [-1.2, +1.2] EV.
        val exposure = kotlin.math.ln(122.0 / luma) / kotlin.math.ln(2.0) * 0.55
        val safeEv = (exposure.coerceIn(-1.2, 1.2) * 20.0).toInt() / 20.0
        // If blue dominates red -> warm up (>6500K); if red dominates blue -> cool down (<6500K).
        val rbRatio = (b - r) / (r + b)
        val temp = (6500.0 + rbRatio * 2400.0).coerceIn(4500.0, 8500.0)
        val roundedTemp = (temp / 50.0).toInt() * 50.0
        val contrast = if (luma > 160 || luma < 75) 10.0 else 6.0
        return AutoBalanceSuggestion(
            exposureEv = safeEv,
            temperatureKelvin = roundedTemp,
            contrastDelta = contrast,
            note = "Estimated from current preview frame mean RGB (${r.toInt()}, ${g.toInt()}, ${b.toInt()})",
        )
    }

    private fun paramsToJson(params: Map<String, Double>): JsonValue.Obj = JsonValue.Obj(
        LinkedHashMap<String, JsonValue>().apply {
            params.toSortedMap().forEach { (k, v) ->
                if (v.isFinite()) put(k, JsonCodec.num(v))
            }
        },
    )
}
