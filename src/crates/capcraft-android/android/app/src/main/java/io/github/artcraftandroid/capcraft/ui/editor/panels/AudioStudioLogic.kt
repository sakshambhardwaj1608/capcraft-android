package io.github.artcraftandroid.capcraft.ui.editor.panels

import io.github.artcraftandroid.capcraft.ai.JsonCodec
import io.github.artcraftandroid.capcraft.ai.JsonValue

/**
 * Verified audio processing packages from `src/crates/concat-effects/packages/`.
 */
data class AudioEffectDef(
    val id: String,
    val label: String,
    val group: String,
    val paramKey: String,
    val min: Double,
    val max: Double,
    val defaultValue: Double,
    val unit: String,
    val description: String,
)

data class AudioPreset(
    val id: String,
    val title: String,
    val subtitle: String,
    val chain: Map<String, Double>,
)

data class TimeRangeUs(val startUs: Long, val endUs: Long)

/**
 * Pure-Kotlin Audio Studio logic for real FFmpeg filter chains (`concat.loudness`, `concat.denoise`,
 * `concat.enhance-voice`, `concat.bass`, `concat.treble`, `capcraft.sub-boost`, `capcraft.crisp`,
 * `capcraft.broadcast`) and automatic volume-keyframe music ducking under speech/overlapping clips.
 */
object AudioStudioLogic {
    val EFFECTS: List<AudioEffectDef> = listOf(
        AudioEffectDef("concat.loudness", "Normalize Loudness", "Clean", "target", -30.0, -12.0, -16.0, " dB", "Broadcast loudnorm (TP -1.5, LRA 11)"),
        AudioEffectDef("concat.denoise", "Noise Reduction", "Clean", "strength", 0.0, 100.0, 50.0, "%", "FFT hum & hiss removal (afftdn)"),
        AudioEffectDef("concat.enhance-voice", "Enhance Voice", "Clean", "amount", 0.0, 100.0, 60.0, "%", "Highpass + denoise + deesser + compressor + limiter"),
        AudioEffectDef("concat.bass", "Bass Boost", "EQ", "gain", 0.0, 12.0, 4.0, " dB", "Low shelf @ 110 Hz + limiter"),
        AudioEffectDef("concat.treble", "Treble Air", "EQ", "gain", 0.0, 12.0, 3.5, " dB", "High shelf @ 9 kHz + limiter"),
        AudioEffectDef("capcraft.sub-boost", "Sub Boost", "EQ", "boost", 0.0, 10.0, 4.0, "", "Sub-bass thickening < 100 Hz + limiter"),
        AudioEffectDef("capcraft.crisp", "Crisp Presence", "EQ", "amount", 0.0, 10.0, 5.0, "", "Clarity crystalizer + limiter"),
        AudioEffectDef("capcraft.broadcast", "Broadcast Voice", "EQ", "presence", 0.0, 10.0, 5.0, "", "80 Hz HPF + compressor + 3 kHz EQ + limiter"),
    )

    val STUDIO_IDS: Set<String> = EFFECTS.map { it.id }.toSet()

    val MASTERING_PRESETS: List<AudioPreset> = listOf(
        AudioPreset(
            id = "podcast_clean",
            title = "Clean Podcast",
            subtitle = "Voice cleanup + broadcast EQ @ -16 dB",
            chain = mapOf(
                "concat.enhance-voice" to 65.0,
                "capcraft.broadcast" to 5.0,
                "concat.loudness" to -16.0,
            ),
        ),
        AudioPreset(
            id = "youtube_crisp",
            title = "YouTube Crisp",
            subtitle = "Balanced speech clarity @ -14 dB",
            chain = mapOf(
                "concat.denoise" to 40.0,
                "capcraft.crisp" to 4.5,
                "concat.loudness" to -14.0,
            ),
        ),
        AudioPreset(
            id = "reels_punch",
            title = "Reels Punch",
            subtitle = "Light bass + treble lift @ -14 dB",
            chain = mapOf(
                "concat.bass" to 3.5,
                "concat.treble" to 3.0,
                "concat.loudness" to -14.0,
            ),
        ),
        AudioPreset(
            id = "warm_bed",
            title = "Warm Music Bed",
            subtitle = "Smooth background music @ -22 dB",
            chain = mapOf(
                "concat.bass" to 2.5,
                "concat.loudness" to -22.0,
            ),
        ),
        AudioPreset(
            id = "clear_all",
            title = "Clear Studio FX",
            subtitle = "Remove cleaning, EQ & loudnorm",
            chain = emptyMap(),
        ),
    )

    fun extractActiveEffects(clipJsonRaw: String): Map<String, Double> = runCatching {
        val obj = JsonCodec.parseObject(clipJsonRaw)
        val out = LinkedHashMap<String, Double>()
        obj.arr("filters")?.objList().orEmpty().forEach { link ->
            val id = link.str("id") ?: return@forEach
            val def = EFFECTS.firstOrNull { it.id == id } ?: return@forEach
            val value = link.obj("params")?.num(def.paramKey) ?: def.defaultValue
            out[id] = value.coerceIn(def.min, def.max)
        }
        out
    }.getOrDefault(emptyMap())

    /** Updates one studio effect inside `filters` while preserving unrelated voice character FX. */
    fun upsertEffectJson(clipJsonRaw: String, effectId: String, value: Double?): String {
        val def = EFFECTS.firstOrNull { it.id == effectId } ?: return "[]"
        val obj = runCatching { JsonCodec.parseObject(clipJsonRaw) }.getOrNull()
        val existing = obj?.arr("filters")?.objList().orEmpty()
        val out = mutableListOf<JsonValue>()
        var found = false
        for (link in existing) {
            if (link.str("id") == effectId) {
                if (value != null) {
                    out += JsonCodec.objOf(
                        "id" to JsonCodec.str(effectId),
                        "params" to JsonCodec.objOf(def.paramKey to JsonCodec.num(value.coerceIn(def.min, def.max))),
                    )
                }
                found = true
            } else {
                out += link
            }
        }
        if (!found && value != null) {
            val entry = JsonCodec.objOf(
                "id" to JsonCodec.str(effectId),
                "params" to JsonCodec.objOf(def.paramKey to JsonCodec.num(value.coerceIn(def.min, def.max))),
            )
            if (effectId == "concat.loudness") {
                out += entry
            } else {
                val loudIdx = out.indexOfFirst { (it as? JsonValue.Obj)?.str("id") == "concat.loudness" }
                if (loudIdx >= 0) out.add(loudIdx, entry) else out += entry
            }
        }
        return JsonCodec.stringify(JsonCodec.arrOf(out))
    }

    /** Replaces all studio effects (keeping non-studio voice FX) with a mastering preset. */
    fun applyPresetFiltersJson(clipJsonRaw: String, preset: AudioPreset): String {
        val obj = runCatching { JsonCodec.parseObject(clipJsonRaw) }.getOrNull()
        val preserved = obj?.arr("filters")?.objList().orEmpty()
            .filter { it.str("id") !in STUDIO_IDS }
        val next = preserved.toMutableList<JsonValue>()
        // Clean first, then EQ, then loudness normalization last (matches loudness.rs order).
        val ordered = EFFECTS.filter { it.id != "concat.loudness" } +
            EFFECTS.filter { it.id == "concat.loudness" }
        ordered.forEach { def ->
            val v = preset.chain[def.id] ?: return@forEach
            next += JsonCodec.objOf(
                "id" to JsonCodec.str(def.id),
                "params" to JsonCodec.objOf(def.paramKey to JsonCodec.num(v.coerceIn(def.min, def.max))),
            )
        }
        return JsonCodec.stringify(JsonCodec.arrOf(next))
    }

    /**
     * Computes merged overlapping intervals and emits undoable `setClipKey("volume")` keyframes
     * lowering [targetClipId]'s volume to [duckVolume] whenever any range in [speechRanges] overlaps.
     */
    fun buildAutoDuckingBatchJson(
        targetClipId: String,
        targetStartUs: Long,
        targetDurationUs: Long,
        speechRanges: List<TimeRangeUs>,
        normalVolume: Double = 1.0,
        duckVolume: Double = 0.25,
        rampUs: Long = 300_000L,
        mergeGapUs: Long = 600_000L,
    ): String? {
        if (targetDurationUs <= 0L) return null
        val targetEnd = targetStartUs + targetDurationUs
        val clipped = speechRanges
            .map { r -> TimeRangeUs(r.startUs.coerceAtLeast(targetStartUs), r.endUs.coerceAtMost(targetEnd)) }
            .filter { it.endUs - it.startUs >= 100_000L }
            .sortedBy { it.startUs }
        if (clipped.isEmpty()) return null

        val merged = mutableListOf<TimeRangeUs>()
        for (r in clipped) {
            val prev = merged.lastOrNull()
            if (prev != null && r.startUs <= prev.endUs + mergeGapUs) {
                merged[merged.lastIndex] = TimeRangeUs(prev.startUs, maxOf(prev.endUs, r.endUs))
            } else {
                merged += r
            }
        }

        val dur = targetDurationUs.toDouble()
        fun atOf(us: Long): Double = ((us - targetStartUs).toDouble() / dur).coerceIn(0.0, 1.0)
        val safeNormal = normalVolume.coerceIn(0.0, 2.0)
        val safeDuck = duckVolume.coerceIn(0.0, safeNormal)
        val safeRamp = rampUs.coerceIn(50_000L, 1_500_000L)

        val cmds = mutableListOf<JsonValue>()
        cmds += JsonCodec.objOf(
            "op" to JsonCodec.str("clearClipKeys"),
            "clipId" to JsonCodec.str(targetClipId),
            "property" to JsonCodec.str("volume"),
        )
        fun addKey(at: Double, vol: Double) {
            cmds += JsonCodec.objOf(
                "op" to JsonCodec.str("setClipKey"),
                "clipId" to JsonCodec.str(targetClipId),
                "property" to JsonCodec.str("volume"),
                "at" to JsonCodec.num(at),
                "value" to JsonCodec.num(vol),
                "ease" to JsonCodec.arrOf(EASE_IN_OUT.map(JsonCodec::num)),
            )
        }

        if (merged.first().startUs > targetStartUs + safeRamp) {
            addKey(0.0, safeNormal)
        }
        for (r in merged) {
            val pre = (r.startUs - safeRamp).coerceAtLeast(targetStartUs)
            val post = (r.endUs + safeRamp).coerceAtMost(targetEnd)
            if (pre < r.startUs) addKey(atOf(pre), safeNormal)
            addKey(atOf(r.startUs), safeDuck)
            addKey(atOf(r.endUs), safeDuck)
            if (post > r.endUs) addKey(atOf(post), safeNormal)
        }
        if (merged.last().endUs < targetEnd - safeRamp) {
            addKey(1.0, safeNormal)
        }
        return JsonCodec.stringify(JsonCodec.arrOf(cmds))
    }
}
