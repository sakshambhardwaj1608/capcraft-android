package io.github.artcraftandroid.capcraft.ai

import kotlin.math.roundToInt

/**
 * Validated, sanitized CapCraft AI-to-Template v1 draft plus its engine-ready `capcraft-template`
 * portable bundle JSON compatible with Rust `import_template_bundle()`.
 */
data class TemplateClipDraft(
    val id: String,
    val label: String,
    val kind: String,
    val startMs: Long,
    val durationMs: Long,
    val transitionId: String? = null,
    val transitionDurationMs: Long = 0L,
)

data class TemplateTextDraft(
    val content: String,
    val startMs: Long,
    val durationMs: Long,
    val animation: String,
    val align: String,
)

data class TemplateDraft(
    val schemaVersion: Int,
    val templateId: String,
    val templateName: String,
    val description: String,
    val category: String,
    val aspectRatio: String,
    val width: Int,
    val height: Int,
    val fps: Int,
    val resolutionLabel: String,
    val durationMs: Long,
    val clips: List<TemplateClipDraft>,
    val textLayers: List<TemplateTextDraft>,
    val filterId: String?,
    val includeMusicPlaceholder: Boolean,
    val musicMood: String,
    val beatMarkersMs: List<Long>,
)

data class TemplateValidationResult(
    val valid: Boolean,
    val draft: TemplateDraft? = null,
    val capcraftPortableJson: String? = null,
    val errors: List<String> = emptyList(),
    val warnings: List<String> = emptyList(),
)

/**
 * Strict schema validator & converter for AI-generated CapCraft template JSON.
 *
 * Security & correctness invariants:
 * - Never executes arbitrary code or raw Rust commands from AI output.
 * - Allowlists ONLY verified CapCraft transitions & filters present in `concat-effects/packages/`.
 * - Rejects malformed JSON, wrong `schema_version`, unsupported effects/ops, bad durations/ratios,
 *   and out-of-range placeholder counts (> 100).
 * - Sanitizes every string (removes control chars, strips script tags/null bytes, enforces length caps).
 * - Emits exact `capcraft-template` portable JSON validated again in Rust via `concat_project::from_document`.
 */
object TemplateSchemaEngine {
    const val SUPPORTED_SCHEMA_VERSION = 1
    const val MAX_CLIPS = 100
    const val MAX_TEXT_LAYERS = 24
    const val MAX_TOTAL_DURATION_MS = 600_000L // 10 minutes
    const val MIN_CLIP_DURATION_MS = 500L
    const val MAX_CLIP_DURATION_MS = 30_000L

    /** Verified transition IDs from `src/crates/concat-effects/packages/` & `templates.rs`. */
    val ALLOWED_TRANSITIONS: Set<String> = setOf(
        "capcraft.soft-mix",
        "concat.blur-dissolve",
        "capcraft.heart",
        "concat.film-burn",
        "concat.dissolve",
        "concat.whip-pan",
        "concat.zoom-blur-transition",
        "concat.light-leak-transition",
        "concat.zoom-transition",
        "capcraft.flash-zoom",
        "concat.rgb-split-wipe",
        "capcraft.camera-shake",
        "concat.push",
        "concat.slide",
        "concat.fade-white",
        "concat.fade-black",
    )

    /** Verified filter IDs from `src/crates/concat-effects/packages/` & `templates.rs`. */
    val ALLOWED_FILTERS: Set<String> = setOf(
        "concat.daydream",
        "concat.dreamy",
        "capcraft.warm",
        "concat.film",
        "concat.teal-orange",
        "capcraft.neon-night",
        "concat.moody",
        "concat.noir",
        "concat.cool-blue",
    )

    val ALLOWED_ASPECT_RATIOS: Set<String> = setOf("9:16", "16:9", "1:1")
    val ALLOWED_FPS: Set<Int> = setOf(24, 30, 60)
    val ALLOWED_RESOLUTIONS: Set<String> = setOf("720p", "1080p", "2k", "4k")
    val ALLOWED_TEXT_ANIMATIONS: Set<String> = setOf("fade", "slide_up", "pop", "typewriter", "none")

    /**
     * Safely extracts a JSON object string from raw LLM output (handling ```json fences or prose).
     */
    fun extractJsonObject(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return null
        // 1. Direct JSON object.
        if (trimmed.startsWith("{") && trimmed.endsWith("}")) return trimmed
        // 2. Fenced code block (```json ... ``` or ``` ... ```).
        val fenceStart = trimmed.indexOf("```")
        if (fenceStart >= 0) {
            val lineEnd = trimmed.indexOf('\n', fenceStart + 3)
            val contentStart = if (lineEnd >= 0) lineEnd + 1 else fenceStart + 3
            val fenceEnd = trimmed.indexOf("```", contentStart)
            if (fenceEnd > contentStart) {
                val inner = trimmed.substring(contentStart, fenceEnd).trim()
                if (inner.startsWith("{")) return inner
            }
        }
        // 3. First balanced `{ ... }` span (respecting quoted strings & escapes).
        val start = trimmed.indexOf('{')
        if (start < 0) return null
        var depth = 0
        var inString = false
        var escaped = false
        for (i in start until trimmed.length) {
            val c = trimmed[i]
            if (inString) {
                if (escaped) {
                    escaped = false
                } else if (c == '\\') {
                    escaped = true
                } else if (c == '"') {
                    inString = false
                }
            } else {
                when (c) {
                    '"' -> inString = true
                    '{' -> depth++
                    '}' -> {
                        depth--
                        if (depth == 0) return trimmed.substring(start, i + 1)
                    }
                }
            }
        }
        return null
    }

    fun validateAndConvert(rawOutput: String): TemplateValidationResult {
        val errors = mutableListOf<String>()
        val warnings = mutableListOf<String>()

        val jsonText = extractJsonObject(rawOutput)
            ?: return TemplateValidationResult(
                valid = false,
                errors = listOf("No valid JSON object found in AI output."),
            )

        val root = try {
            JsonCodec.parseObject(jsonText)
        } catch (e: JsonParseException) {
            return TemplateValidationResult(
                valid = false,
                errors = listOf("Malformed JSON: ${e.message}"),
            )
        }

        // Schema version check.
        val schemaVersion = root.int("schema_version") ?: root.int("version") ?: SUPPORTED_SCHEMA_VERSION
        if (schemaVersion != SUPPORTED_SCHEMA_VERSION) {
            errors += "Unsupported schema_version '$schemaVersion' (expected $SUPPORTED_SCHEMA_VERSION)."
        }

        // Sanitize template metadata.
        val templateName = sanitizeText(root.str("template_name") ?: root.str("name") ?: "", maxLen = 64)
            .ifBlank {
                warnings += "Missing template_name; defaulted to 'AI CapCraft Template'."
                "AI CapCraft Template"
            }
        val description = sanitizeText(root.str("description").orEmpty(), maxLen = 280)
        val category = sanitizeText(root.str("category") ?: "AI Generated", maxLen = 32)
            .ifBlank { "AI Generated" }
        val templateId = sanitizeId(root.str("template_id") ?: "ai_${templateName.lowercase().replace(Regex("[^a-z0-9]+"), "_").take(24)}")

        // Aspect ratio & export settings.
        val aspectRatio = (root.str("aspect_ratio") ?: "9:16").trim()
        if (aspectRatio !in ALLOWED_ASPECT_RATIOS) {
            errors += "Unsupported aspect_ratio '$aspectRatio' (allowed: 9:16, 16:9, 1:1)."
        }
        val exportObj = root.obj("export_settings")
        val rawRes = (exportObj?.str("resolution") ?: "1080p").trim().lowercase()
        val resLabel = if (rawRes in ALLOWED_RESOLUTIONS) rawRes else {
            errors += "Unsupported export resolution '$rawRes' (allowed: 720p, 1080p, 2k, 4k)."
            "1080p"
        }
        val fps = exportObj?.int("fps") ?: 30
        if (fps !in ALLOWED_FPS) {
            errors += "Unsupported export fps '$fps' (allowed: 24, 30, 60)."
        }
        val (width, height) = dimensionsFor(aspectRatio, resLabel)

        // Filter validation (reject unsupported filter IDs!).
        val rawFilters = buildList {
            root.str("filter_id")?.takeIf { it.isNotBlank() }?.let(::add)
            root.arr("filters")?.items?.forEach { item ->
                when (item) {
                    is JsonValue.Str -> if (item.value.isNotBlank()) add(item.value)
                    is JsonValue.Obj -> item.str("id")?.takeIf { it.isNotBlank() }?.let(::add)
                    else -> {}
                }
            }
        }
        var chosenFilter: String? = null
        for (f in rawFilters) {
            val clean = f.trim()
            if (clean !in ALLOWED_FILTERS) {
                errors += "Unsupported filter ID '$clean'. Allowed: ${ALLOWED_FILTERS.sorted().joinToString(", ")}."
            } else if (chosenFilter == null) {
                chosenFilter = clean
            }
        }

        // Check unsupported arbitrary effects array explicitly.
        val rawEffects = root.arr("effects")?.items.orEmpty()
        for (eff in rawEffects) {
            val effId = when (eff) {
                is JsonValue.Str -> eff.value.trim()
                is JsonValue.Obj -> eff.str("id")?.trim().orEmpty()
                else -> ""
            }
            if (effId.isNotEmpty() && effId !in ALLOWED_FILTERS && effId !in ALLOWED_TRANSITIONS) {
                errors += "Unsupported effect '$effId' — rejected for timeline safety."
            }
        }

        // Optional transition lookup table from top-level `transitions`.
        val topTransitions = mutableListOf<String>()
        root.arr("transitions")?.items?.forEach { item ->
            val tid = when (item) {
                is JsonValue.Str -> item.value.trim()
                is JsonValue.Obj -> item.str("id")?.trim().orEmpty()
                else -> ""
            }
            if (tid.isNotEmpty()) {
                if (tid !in ALLOWED_TRANSITIONS) {
                    errors += "Unsupported transition ID '$tid'."
                } else {
                    topTransitions += tid
                }
            }
        }

        // Clips / placeholders.
        val rawClips = root.arr("clips")?.objList().orEmpty()
        if (rawClips.isEmpty()) {
            errors += "Template must contain at least 1 clip placeholder in 'clips'."
        } else if (rawClips.size > MAX_CLIPS) {
            errors += "Template has ${rawClips.size} clips, exceeding CapCraft's max of $MAX_CLIPS placeholders."
        }
        val clips = mutableListOf<TemplateClipDraft>()
        var cursorMs = 0L
        rawClips.take(MAX_CLIPS).forEachIndexed { idx, obj ->
            val kind = (obj.str("kind") ?: obj.str("type") ?: "image").trim().lowercase()
            if (kind !in setOf("image", "photo", "video")) {
                errors += "Clip #${idx + 1} has unsupported kind '$kind' (allowed: image, video)."
            }
            val normalizedKind = if (kind == "video") "video" else "image"
            val durMs = obj.long("duration_ms")
                ?: obj.num("duration")?.let { (it * 1000.0).toLong() }
                ?: run {
                    val s = obj.long("start_time") ?: obj.long("start_ms")
                    val e = obj.long("end_time") ?: obj.long("end_ms")
                    if (s != null && e != null && e > s) e - s else null
                }
                ?: 2500L
            if (durMs < MIN_CLIP_DURATION_MS || durMs > MAX_CLIP_DURATION_MS) {
                errors += "Clip #${idx + 1} duration ${durMs}ms is outside allowed range (${MIN_CLIP_DURATION_MS}..${MAX_CLIP_DURATION_MS}ms)."
            }
            val rawTid = obj.str("transition_in")?.trim()
                ?: obj.str("transition")?.trim()
                ?: obj.obj("transition")?.str("id")?.trim()
                ?: if (idx > 0 && topTransitions.isNotEmpty()) topTransitions[(idx - 1) % topTransitions.size] else null
            val tid = rawTid?.takeIf { it.isNotEmpty() }
            if (tid != null && tid !in ALLOWED_TRANSITIONS) {
                errors += "Clip #${idx + 1} references unsupported transition '$tid'."
            }
            val rawTransDur = obj.long("transition_duration_ms")
                ?: obj.obj("transition")?.num("duration")?.let { (it * 1000.0).toLong() }
                ?: 500L
            val safeTransDur = if (idx == 0 || tid == null) 0L else rawTransDur.coerceIn(150L, (durMs * 45L / 100L).coerceAtLeast(150L))
            val label = sanitizeText(obj.str("name") ?: obj.str("placeholder_label") ?: "Memory ${idx + 1}", maxLen = 40)
                .ifBlank { "Memory ${idx + 1}" }
            clips += TemplateClipDraft(
                id = "slot_${idx + 1}",
                label = label,
                kind = normalizedKind,
                startMs = cursorMs,
                durationMs = durMs.coerceIn(MIN_CLIP_DURATION_MS, MAX_CLIP_DURATION_MS),
                transitionId = if (idx == 0) null else tid,
                transitionDurationMs = safeTransDur,
            )
            cursorMs += durMs.coerceIn(MIN_CLIP_DURATION_MS, MAX_CLIP_DURATION_MS)
        }

        if (cursorMs > MAX_TOTAL_DURATION_MS) {
            errors += "Total template duration (${cursorMs / 1000}s) exceeds maximum ${MAX_TOTAL_DURATION_MS / 1000}s."
        }

        // Check unsafe keyframes payload if present.
        root.arr("keyframes")?.objList()?.forEachIndexed { idx, kf ->
            val prop = kf.str("property")?.trim()?.lowercase().orEmpty()
            if (prop.isNotEmpty() && prop !in setOf("scale", "opacity", "rotation", "offsetx", "offsety", "offset_x", "offset_y")) {
                warnings += "Ignored unsupported keyframe property '$prop' at index $idx."
            }
        }

        // Text layers.
        val rawTexts = root.arr("text_layers")?.objList().orEmpty()
        if (rawTexts.size > MAX_TEXT_LAYERS) {
            warnings += "Trimmed text_layers from ${rawTexts.size} to $MAX_TEXT_LAYERS."
        }
        val textLayers = rawTexts.take(MAX_TEXT_LAYERS).mapNotNull { t ->
            val content = sanitizeText(t.str("content") ?: t.str("text").orEmpty(), maxLen = 120)
            if (content.isBlank()) return@mapNotNull null
            val startMs = (t.long("start_ms") ?: t.long("start_time") ?: 0L).coerceIn(0L, (cursorMs - 500L).coerceAtLeast(0L))
            val durMs = (t.long("duration_ms") ?: 2500L).coerceIn(500L, (cursorMs - startMs).coerceAtLeast(500L))
            val anim = (t.str("animation") ?: "fade").trim().lowercase()
            val safeAnim = if (anim in ALLOWED_TEXT_ANIMATIONS) anim else "fade"
            val align = (t.str("align") ?: "center").trim().lowercase()
            val safeAlign = if (align in setOf("left", "center", "right")) align else "center"
            TemplateTextDraft(content, startMs, durMs, safeAnim, safeAlign)
        }

        // Audio placeholder & beat markers.
        val audioArr = root.arr("audio")?.objList().orEmpty()
        val includeMusic = root.bool("include_music") ?: audioArr.isNotEmpty()
        val musicMood = sanitizeText(
            audioArr.firstOrNull()?.str("mood")
                ?: root.str("music_mood")
                ?: "Upbeat / Cinematic",
            maxLen = 60,
        )
        val beatMarkers = root.arr("beat_markers")?.items.orEmpty()
            .mapNotNull { (it as? JsonValue.Num)?.value?.toLong() }
            .filter { it in 0L..cursorMs }
            .take(200)

        if (errors.isNotEmpty()) {
            return TemplateValidationResult(
                valid = false,
                draft = null,
                capcraftPortableJson = null,
                errors = errors.distinct(),
                warnings = warnings.distinct(),
            )
        }

        val draft = TemplateDraft(
            schemaVersion = SUPPORTED_SCHEMA_VERSION,
            templateId = templateId,
            templateName = templateName,
            description = description,
            category = category,
            aspectRatio = aspectRatio,
            width = width,
            height = height,
            fps = fps,
            resolutionLabel = resLabel,
            durationMs = cursorMs,
            clips = clips,
            textLayers = textLayers,
            filterId = chosenFilter,
            includeMusicPlaceholder = includeMusic,
            musicMood = musicMood,
            beatMarkersMs = beatMarkers,
        )

        val portableJson = toPortableTemplateJson(draft)
        return TemplateValidationResult(
            valid = true,
            draft = draft,
            capcraftPortableJson = portableJson,
            warnings = warnings.distinct(),
        )
    }

    /**
     * Converts a validated [TemplateDraft] to CapCraft's exact `PortableTemplate` JSON schema
     * (`format: "capcraft-template"`, `version: 1`) consumed by Rust `import_template_bundle()`.
     */
    fun toPortableTemplateJson(draft: TemplateDraft): String {
        val totalSec = draft.durationMs / 1000.0
        val tracks = mutableListOf<JsonValue>(
            JsonCodec.objOf(
                "id" to JsonCodec.str("T1"),
                "name" to JsonCodec.str("Main"),
                "visible" to JsonCodec.bool(true),
                "muted" to JsonCodec.bool(false),
            ),
        )
        val media = mutableListOf<JsonValue>()
        val clips = mutableListOf<JsonValue>()

        draft.clips.forEachIndexed { idx, clip ->
            val durSec = clip.durationMs / 1000.0
            val startSec = clip.startMs / 1000.0
            media += JsonCodec.objOf(
                "id" to JsonCodec.str(clip.id),
                "path" to JsonCodec.str(""),
                "name" to JsonCodec.str(clip.label),
                "duration" to JsonCodec.num(durSec),
                "kind" to JsonCodec.str(clip.kind),
                "width" to JsonCodec.num(draft.width),
                "height" to JsonCodec.num(draft.height),
                "hasAudio" to JsonCodec.bool(clip.kind == "video"),
                "placeholder" to JsonCodec.bool(true),
            )
            val transitionJson: JsonValue = if (idx > 0 && clip.transitionId != null) {
                JsonCodec.objOf(
                    "id" to JsonCodec.str(clip.transitionId),
                    "duration" to JsonCodec.num(clip.transitionDurationMs / 1000.0),
                    "params" to JsonCodec.objOf(),
                )
            } else {
                JsonValue.Null
            }
            clips += JsonCodec.objOf(
                "id" to JsonCodec.str("c_${idx + 1}"),
                "trackId" to JsonCodec.str("T1"),
                "mediaId" to JsonCodec.str(clip.id),
                "name" to JsonCodec.str(clip.label),
                "kind" to JsonCodec.str(clip.kind),
                "start" to JsonCodec.num(startSec),
                "duration" to JsonCodec.num(durSec),
                "sourceStart" to JsonCodec.num(0.0),
                "volume" to JsonCodec.num(if (clip.kind == "video") 1.0 else 0.0),
                "fadeIn" to JsonCodec.num(0.0),
                "fadeOut" to JsonCodec.num(0.0),
                "scale" to JsonCodec.num(1.0),
                "offsetX" to JsonCodec.num(0.0),
                "offsetY" to JsonCodec.num(0.0),
                "rotation" to JsonCodec.num(0.0),
                "opacity" to JsonCodec.num(1.0),
                "speed" to JsonCodec.num(1.0),
                "preservePitch" to JsonCodec.bool(true),
                "transitionIn" to transitionJson,
                "filters" to JsonCodec.arrOf(emptyList()),
                "videoEffects" to JsonCodec.arrOf(emptyList()),
            )
        }

        if (draft.filterId != null) {
            tracks += JsonCodec.objOf(
                "id" to JsonCodec.str("T_FILTER"),
                "name" to JsonCodec.str("Filter"),
                "visible" to JsonCodec.bool(true),
                "muted" to JsonCodec.bool(false),
            )
            clips += JsonCodec.objOf(
                "id" to JsonCodec.str("c_filter_layer"),
                "trackId" to JsonCodec.str("T_FILTER"),
                "mediaId" to JsonCodec.str(""),
                "name" to JsonCodec.str("AI Colour Grade"),
                "kind" to JsonCodec.str("layer"),
                "start" to JsonCodec.num(0.0),
                "duration" to JsonCodec.num(totalSec),
                "sourceStart" to JsonCodec.num(0.0),
                "volume" to JsonCodec.num(0.0),
                "fadeIn" to JsonCodec.num(0.3),
                "fadeOut" to JsonCodec.num(0.5),
                "scale" to JsonCodec.num(1.0),
                "offsetX" to JsonCodec.num(0.0),
                "offsetY" to JsonCodec.num(0.0),
                "rotation" to JsonCodec.num(0.0),
                "opacity" to JsonCodec.num(0.75),
                "speed" to JsonCodec.num(1.0),
                "preservePitch" to JsonCodec.bool(true),
                "filters" to JsonCodec.arrOf(emptyList()),
                "videoEffects" to JsonCodec.arrOf(
                    listOf(
                        JsonCodec.objOf(
                            "id" to JsonCodec.str(draft.filterId),
                            "params" to JsonCodec.objOf(),
                        ),
                    ),
                ),
            )
        }

        if (draft.textLayers.isNotEmpty()) {
            tracks += JsonCodec.objOf(
                "id" to JsonCodec.str("T_TEXT"),
                "name" to JsonCodec.str("Titles"),
                "visible" to JsonCodec.bool(true),
                "muted" to JsonCodec.bool(false),
            )
            draft.textLayers.forEachIndexed { idx, txt ->
                clips += JsonCodec.objOf(
                    "id" to JsonCodec.str("c_title_${idx + 1}"),
                    "trackId" to JsonCodec.str("T_TEXT"),
                    "mediaId" to JsonCodec.str(""),
                    "name" to JsonCodec.str("Title ${idx + 1}"),
                    "kind" to JsonCodec.str("text"),
                    "start" to JsonCodec.num(txt.startMs / 1000.0),
                    "duration" to JsonCodec.num(txt.durationMs / 1000.0),
                    "sourceStart" to JsonCodec.num(0.0),
                    "volume" to JsonCodec.num(0.0),
                    "fadeIn" to JsonCodec.num(if (txt.animation == "none") 0.0 else 0.35),
                    "fadeOut" to JsonCodec.num(if (txt.animation == "none") 0.0 else 0.35),
                    "scale" to JsonCodec.num(1.0),
                    "offsetX" to JsonCodec.num(0.0),
                    "offsetY" to JsonCodec.num(0.0),
                    "rotation" to JsonCodec.num(0.0),
                    "opacity" to JsonCodec.num(1.0),
                    "speed" to JsonCodec.num(1.0),
                    "preservePitch" to JsonCodec.bool(true),
                    "text" to JsonCodec.objOf(
                        "content" to JsonCodec.str(txt.content),
                        "fontFamily" to JsonCodec.str("DM Serif Display"),
                        "fontSize" to JsonCodec.num(0.068),
                        "color" to JsonCodec.arrOf(listOf(255, 245, 236, 255).map { JsonCodec.num(it) }),
                        "align" to JsonCodec.str(txt.align),
                    ),
                    "filters" to JsonCodec.arrOf(emptyList()),
                    "videoEffects" to JsonCodec.arrOf(emptyList()),
                )
            }
        }

        if (draft.includeMusicPlaceholder) {
            media += JsonCodec.objOf(
                "id" to JsonCodec.str("slot_music"),
                "path" to JsonCodec.str(""),
                "name" to JsonCodec.str("Music (${draft.musicMood})"),
                "duration" to JsonCodec.num(totalSec),
                "kind" to JsonCodec.str("audio"),
                "hasAudio" to JsonCodec.bool(true),
                "placeholder" to JsonCodec.bool(true),
            )
            tracks += JsonCodec.objOf(
                "id" to JsonCodec.str("T_AUDIO"),
                "name" to JsonCodec.str("Music"),
                "visible" to JsonCodec.bool(true),
                "muted" to JsonCodec.bool(false),
            )
            clips += JsonCodec.objOf(
                "id" to JsonCodec.str("c_music"),
                "trackId" to JsonCodec.str("T_AUDIO"),
                "mediaId" to JsonCodec.str("slot_music"),
                "name" to JsonCodec.str("Soundtrack"),
                "kind" to JsonCodec.str("audio"),
                "start" to JsonCodec.num(0.0),
                "duration" to JsonCodec.num(totalSec),
                "sourceStart" to JsonCodec.num(0.0),
                "volume" to JsonCodec.num(0.85),
                "fadeIn" to JsonCodec.num(0.8),
                "fadeOut" to JsonCodec.num(1.2),
                "scale" to JsonCodec.num(1.0),
                "offsetX" to JsonCodec.num(0.0),
                "offsetY" to JsonCodec.num(0.0),
                "rotation" to JsonCodec.num(0.0),
                "opacity" to JsonCodec.num(1.0),
                "speed" to JsonCodec.num(1.0),
                "preservePitch" to JsonCodec.bool(true),
                "filters" to JsonCodec.arrOf(emptyList()),
                "videoEffects" to JsonCodec.arrOf(emptyList()),
            )
        }

        val document = JsonCodec.objOf(
            "concat" to JsonCodec.str("0.1.0"),
            "version" to JsonCodec.num(1),
            "name" to JsonCodec.str(draft.templateName),
            "video" to JsonCodec.objOf(
                "width" to JsonCodec.num(draft.width),
                "height" to JsonCodec.num(draft.height),
                "rateNum" to JsonCodec.num(draft.fps),
                "rateDen" to JsonCodec.num(1),
            ),
            "media" to JsonCodec.arrOf(media),
            "tracks" to JsonCodec.arrOf(tracks),
            "clips" to JsonCodec.arrOf(clips),
        )

        val portable = JsonCodec.objOf(
            "format" to JsonCodec.str("capcraft-template"),
            "version" to JsonCodec.num(1),
            "name" to JsonCodec.str(draft.templateName),
            "meta" to JsonCodec.objOf(
                "category" to JsonCodec.str(draft.category),
                "description" to JsonCodec.str(
                    draft.description.ifBlank { "${draft.clips.size}-slot ${draft.aspectRatio} AI template (${draft.resolutionLabel} ${draft.fps}fps)." },
                ),
                "builtIn" to JsonCodec.bool(false),
            ),
            "document" to document,
        )
        return JsonCodec.stringify(portable, pretty = true)
    }

    fun sanitizeText(raw: String, maxLen: Int): String {
        val noControl = buildString(raw.length) {
            for (c in raw) {
                when {
                    c == '\n' || c == '\t' -> append(c)
                    c.code >= 0x20 && c.code != 0x7F -> append(c)
                }
            }
        }
        return noControl
            .replace(Regex("<\\s*/?\\s*script[^>]*>", RegexOption.IGNORE_CASE), "")
            .replace("javascript:", "", ignoreCase = true)
            .trim()
            .take(maxLen)
    }

    fun sanitizeId(raw: String): String {
        val cleaned = raw.lowercase().replace(Regex("[^a-z0-9_-]"), "_").trim('_').take(48)
        return cleaned.ifEmpty { "ai_template" }
    }

    private fun dimensionsFor(aspectRatio: String, resolution: String): Pair<Int, Int> {
        val shortEdge = when (resolution) {
            "720p" -> 720
            "2k" -> 1440
            "4k" -> 2160
            else -> 1080
        }
        return when (aspectRatio) {
            "16:9" -> ((shortEdge * 16.0 / 9.0).roundToInt() and -2) to shortEdge
            "1:1" -> shortEdge to shortEdge
            else -> shortEdge to ((shortEdge * 16.0 / 9.0).roundToInt() and -2)
        }
    }
}
