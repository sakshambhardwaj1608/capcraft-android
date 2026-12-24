package io.github.artcraftandroid.capcraft.ui.editor.panels

import io.github.artcraftandroid.capcraft.ai.JsonCodec
import io.github.artcraftandroid.capcraft.ai.JsonValue

/**
 * Pure-Kotlin representation of `concat-project/src/model.rs` `AppliedFilter`:
 * preserves `id`, `params`, `enabled` (bypass toggle without losing settings), and `keys` verbatim.
 */
data class VfxStackItem(
    val id: String,
    val params: Map<String, Double> = emptyMap(),
    val enabled: Boolean = true,
    /** Raw JSON object string for `AppliedFilter.keys`, preserved verbatim across stack operations. */
    val keysJsonRaw: String? = null,
) {
    val hasAnimatedKeys: Boolean get() = !keysJsonRaw.isNullOrBlank() && keysJsonRaw != "{}"
}

/** Verified `kind = "effect"` package definition from `src/crates/concat-effects/packages/`. */
data class VfxCatalogItem(
    val id: String,
    val name: String,
    val category: String,
    val description: String,
    val defaultParams: Map<String, Double>,
)

/** Verified clip blend modes matching `PanelHost.kt` `BLENDS` & `concat-project`. */
data class BlendModeDef(val id: String, val label: String)

/**
 * Pure-Kotlin VFX & Compositing stack engine over `videoEffects` JSON arrays.
 * Zero Android dependencies so unit tests execute offline on JVM.
 */
object VfxStudioLogic {
    const val CHROMA_KEY_ID = "concat.chroma-key"
    const val LUMA_KEY_ID = "concat.luma-key"
    const val FEATHER_EDGE_ID = "capcraft.feather-edge"
    const val ADJUST_ID = "concat.adjust"
    const val ADJUST_PLUS_ID = "capcraft.adjust-plus"
    const val GAUSSIAN_BLUR_ID = "concat.gaussian-blur"

    val BLEND_MODES: List<BlendModeDef> = listOf(
        BlendModeDef("normal", "Normal"),
        BlendModeDef("screen", "Screen"),
        BlendModeDef("darken", "Darken"),
        BlendModeDef("overlay", "Overlay"),
        BlendModeDef("multiply", "Multiply"),
        BlendModeDef("lighten", "Lighten"),
        BlendModeDef("hardLight", "Hard Light"),
        BlendModeDef("softLight", "Soft Light"),
        BlendModeDef("linearBurn", "Burn"),
        BlendModeDef("colorBurn", "Color Burn"),
        BlendModeDef("colorDodge", "Dodge"),
        BlendModeDef("add", "Add"),
        BlendModeDef("difference", "Difference"),
        BlendModeDef("exclusion", "Exclusion"),
    )

    /** Curated non-transition `kind = "effect"` packages verified against `effect.toml`. */
    val VFX_CATALOG: List<VfxCatalogItem> = listOf(
        // Blur
        VfxCatalogItem(GAUSSIAN_BLUR_ID, "Gaussian Blur", "Blur", "Smooth box-approximated defocus blur (1–50 px)", mapOf("radius" to 10.0)),
        VfxCatalogItem("concat.motion-blur", "Motion Blur", "Blur", "Directional smear (length 2–60 px, angle -90..90°)", mapOf("length" to 18.0, "angle" to 0.0)),
        VfxCatalogItem("concat.zoom-blur", "Zoom Blur", "Blur", "Radial speed blur centered at (x, y)", mapOf("amount" to 25.0, "x" to 50.0, "y" to 50.0)),
        // Light & Glow
        VfxCatalogItem("concat.glow", "Glow", "Light", "Soft highlight bloom halo (10–100%)", mapOf("amount" to 45.0)),
        VfxCatalogItem("concat.bloom-pulse", "Bloom Pulse", "Light", "Animated pulsing glow (amount, speed)", mapOf("amount" to 50.0, "speed" to 2.0)),
        VfxCatalogItem("capcraft.light-leak", "Light Leak", "Light", "Drifting warm analog lens flare", mapOf("amount" to 60.0, "speed" to 40.0)),
        // Texture & Retro
        VfxCatalogItem("concat.film-grain", "Film Grain", "Texture", "Organic cinema noise texture (2–40)", mapOf("amount" to 12.0)),
        VfxCatalogItem("concat.vignette", "Vignette", "Texture", "Edge darkening frame focus (10–100%)", mapOf("strength" to 50.0)),
        VfxCatalogItem("capcraft.old-film", "Old Film", "Texture", "Sepia print, flicker, dust & moving grain", mapOf("tone" to 80.0, "grain" to 35.0)),
        // Distort & Edge
        VfxCatalogItem("concat.chromatic-aberration", "Chromatic Aberration", "Distort", "RGB channel edge fringe shift (1–24 px)", mapOf("shift" to 4.0)),
        VfxCatalogItem("capcraft.glitch", "Glitch", "Distort", "Digital slice & sync-tear distortion", mapOf("amount" to 50.0)),
        VfxCatalogItem("capcraft.neon-edges", "Neon Edges", "Distort", "Glowing animated edge outlines", mapOf("amount" to 50.0, "speed" to 50.0)),
        VfxCatalogItem("concat.sharpen", "Sharpen", "Distort", "Edge clarity enhancement (0.2–3.0)", mapOf("amount" to 1.0)),
        // Keying & Edge
        VfxCatalogItem(CHROMA_KEY_ID, "Chroma Key", "Keying", "Green/blue/custom screen key + spill cleanup", mapOf("color" to 11616511.0, "similarity" to 30.0, "softness" to 10.0, "spill" to 50.0)),
        VfxCatalogItem(LUMA_KEY_ID, "Luma Key", "Keying", "Key out darks (fire/smoke) or invert for lights", mapOf("threshold" to 10.0, "softness" to 10.0, "invert" to 0.0)),
        VfxCatalogItem(FEATHER_EDGE_ID, "Feather Edge", "Keying", "Soften alpha border on overlays/cutouts", mapOf("amount" to 30.0)),
    )

    val CATEGORIES: List<String> = listOf("All", "Blur", "Light", "Texture", "Distort", "Keying")

    fun displayName(id: String): String = when (id) {
        ADJUST_ID -> "Color Adjust"
        ADJUST_PLUS_ID -> "HSL Plus"
        else -> VFX_CATALOG.firstOrNull { it.id == id }?.name
            ?: id.substringAfter('.').replace('-', ' ').replaceFirstChar { it.uppercaseChar() }
    }

    fun categoryOf(id: String): String = when (id) {
        ADJUST_ID, ADJUST_PLUS_ID -> "Color"
        else -> VFX_CATALOG.firstOrNull { it.id == id }?.category ?: "Effect"
    }

    /** Parses `videoEffects` array from clip JSON preserving `enabled`, `params`, and `keys`. */
    fun parseStack(clipJsonRaw: String): List<VfxStackItem> = runCatching {
        val obj = JsonCodec.parseObject(clipJsonRaw)
        obj.arr("videoEffects")?.objList().orEmpty().mapNotNull { link ->
            val id = link.str("id")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val params = link.obj("params")?.entries?.mapNotNull { (k, v) ->
                (v as? JsonValue.Num)?.value?.takeIf { it.isFinite() }?.let { k to it }
            }?.toMap().orEmpty()
            val enabled = link.bool("enabled") ?: true
            val keysRaw = link.obj("keys")?.takeIf { it.entries.isNotEmpty() }?.let { JsonCodec.stringify(it) }
            VfxStackItem(id = id, params = params, enabled = enabled, keysJsonRaw = keysRaw)
        }
    }.getOrDefault(emptyList())

    /** Serializes stack back to a deterministic JSON array string for `updateClip.videoEffects`. */
    fun serializeStack(items: List<VfxStackItem>): String {
        val encoded = items.map { item ->
            val fields = LinkedHashMap<String, JsonValue>()
            fields["id"] = JsonCodec.str(item.id)
            val paramFields = LinkedHashMap<String, JsonValue>()
            item.params.toSortedMap().forEach { (k, v) ->
                if (v.isFinite()) paramFields[k] = JsonCodec.num(v)
            }
            fields["params"] = JsonValue.Obj(paramFields)
            if (!item.enabled) {
                fields["enabled"] = JsonCodec.bool(false)
            }
            item.keysJsonRaw?.takeIf { it.isNotBlank() && it != "{}" }?.let { raw ->
                runCatching { JsonCodec.parseObject(raw) }.getOrNull()?.let { fields["keys"] = it }
            }
            JsonValue.Obj(fields)
        }
        return JsonCodec.stringify(JsonCodec.arrOf(encoded))
    }

    /** Non-destructive bypass toggle matching `AppliedFilter.enabled`. */
    fun toggleEnabled(items: List<VfxStackItem>, index: Int): List<VfxStackItem> {
        if (index !in items.indices) return items
        return items.mapIndexed { i, item ->
            if (i == index) item.copy(enabled = !item.enabled) else item
        }
    }

    /** Moves stack entry from [fromIndex] to [toIndex] preserving order and metadata. */
    fun moveItem(items: List<VfxStackItem>, fromIndex: Int, toIndex: Int): List<VfxStackItem> {
        if (fromIndex !in items.indices || toIndex !in items.indices || fromIndex == toIndex) return items
        val next = items.toMutableList()
        val moved = next.removeAt(fromIndex)
        next.add(toIndex, moved)
        return next
    }

    /** Inserts a copy immediately after [index] preserving params, enabled flag, and animated keys. */
    fun duplicateItem(items: List<VfxStackItem>, index: Int): List<VfxStackItem> {
        if (index !in items.indices) return items
        val next = items.toMutableList()
        next.add(index + 1, items[index].copy())
        return next
    }

    fun removeItem(items: List<VfxStackItem>, index: Int): List<VfxStackItem> {
        if (index !in items.indices) return items
        return items.toMutableList().apply { removeAt(index) }
    }

    /** Resets one stack entry's manual params and clears its parameter keyframes. */
    fun resetItemParams(items: List<VfxStackItem>, index: Int): List<VfxStackItem> {
        if (index !in items.indices) return items
        val defaults = VFX_CATALOG.firstOrNull { it.id == items[index].id }?.defaultParams.orEmpty()
        return items.mapIndexed { i, item ->
            if (i == index) item.copy(params = defaults, keysJsonRaw = null) else item
        }
    }

    fun addEffect(items: List<VfxStackItem>, def: VfxCatalogItem): List<VfxStackItem> =
        items + VfxStackItem(id = def.id, params = def.defaultParams, enabled = true)

    fun upsertEffectEnabled(items: List<VfxStackItem>, effectId: String, enabled: Boolean): List<VfxStackItem> {
        val idx = items.indexOfFirst { it.id == effectId }
        return if (idx >= 0) {
            items.mapIndexed { i, item -> if (i == idx) item.copy(enabled = enabled) else item }
        } else if (enabled) {
            val def = VFX_CATALOG.firstOrNull { it.id == effectId } ?: return items
            items + VfxStackItem(id = effectId, params = def.defaultParams, enabled = true)
        } else {
            items
        }
    }

    fun upsertKeyerParam(
        items: List<VfxStackItem>,
        effectId: String,
        paramKey: String,
        value: Double,
    ): List<VfxStackItem> {
        val def = VFX_CATALOG.firstOrNull { it.id == effectId } ?: return items
        val clamped = clampKeyerParam(effectId, paramKey, value)
        val idx = items.indexOfFirst { it.id == effectId }
        return if (idx >= 0) {
            items.mapIndexed { i, item ->
                if (i == idx) item.copy(params = item.params + (paramKey to clamped), enabled = true) else item
            }
        } else {
            items + VfxStackItem(id = effectId, params = def.defaultParams + (paramKey to clamped), enabled = true)
        }
    }

    fun isKeyerActive(items: List<VfxStackItem>, effectId: String): Boolean =
        items.any { it.id == effectId && it.enabled }

    fun paramOf(items: List<VfxStackItem>, effectId: String, paramKey: String, fallback: Double): Double =
        items.firstOrNull { it.id == effectId }?.params?.get(paramKey) ?: fallback

    private fun clampKeyerParam(effectId: String, key: String, value: Double): Double = when (effectId to key) {
        LUMA_KEY_ID to "threshold" -> value.coerceIn(0.0, 100.0)
        LUMA_KEY_ID to "softness" -> value.coerceIn(0.0, 50.0)
        LUMA_KEY_ID to "invert" -> if (value >= 0.5) 1.0 else 0.0
        CHROMA_KEY_ID to "similarity" -> value.coerceIn(1.0, 60.0)
        CHROMA_KEY_ID to "softness" -> value.coerceIn(0.0, 50.0)
        CHROMA_KEY_ID to "spill" -> value.coerceIn(0.0, 100.0)
        FEATHER_EDGE_ID to "amount" -> value.coerceIn(0.0, 100.0)
        else -> value
    }
}
