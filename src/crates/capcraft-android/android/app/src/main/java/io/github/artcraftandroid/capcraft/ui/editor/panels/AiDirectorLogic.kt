package io.github.artcraftandroid.capcraft.ui.editor.panels

import io.github.artcraftandroid.capcraft.ai.JsonCodec
import io.github.artcraftandroid.capcraft.ai.JsonValue

/** All 10 creative directions supported by the AI Director. */
enum class DirectorStyle(
    val id: String,
    val title: String,
    val subtitle: String,
    val colorPresetId: String,
    val motionPresetId: String,
    val transitionId: String?,
    val transitionSec: Double,
    val defaultHindiTitle: String,
    val defaultEnglishTitle: String,
    val duckVolume: Double,
) {
    CINEMATIC("cinematic", "Cinematic", "Teal & Orange · slow push · dissolve", "cinema_teal_orange", "ken_burns_in", "concat.dissolve", 0.6, "सिनेमैटिक कहानी", "CINEMATIC STORY", 0.22),
    ROMANTIC("romantic", "Romantic", "Warm airy tone · gentle drift · soft fade", "wedding_soft", "cinematic_drift", "concat.dissolve", 0.8, "खूबसूरत यादें", "OUR MEMORIES", 0.25),
    DOCUMENTARY("documentary", "Documentary", "Balanced classic print · calm pan", "classic_film", "pan_lr", "concat.fade-black", 0.5, "एक सफर की कहानी", "DOCUMENTARY", 0.20),
    MINIMAL("minimal", "Minimal", "Crisp daylight · subtle pull-back", "crisp_day", "ken_burns_out", null, 0.0, "सादा और खास", "MINIMAL CUT", 0.30),
    FAST_PACED("fast_paced", "Fast-Paced", "Crisp look · punch pops · clean cuts", "crisp_day", "punch_pop", null, 0.0, "धमाका हाईलाइट्स", "FAST REEL", 0.35),
    COMMERCIAL("commercial", "Commercial", "Bright clarity · zoom tilt · slick cut", "crisp_day", "tilt_zoom", "concat.blur-dissolve", 0.4, "स्पेशल ऑफर", "FEATURED", 0.25),
    TRAVEL("travel", "Travel", "Golden sunset · 2D parallax · dissolve", "golden_hour", "parallax_2d", "concat.dissolve", 0.5, "सफरनामा", "TRAVEL LOG", 0.28),
    WEDDING("wedding", "Wedding", "Soft skin & dreamy glow · slow drift", "wedding_soft", "cinematic_drift", "concat.dissolve", 0.9, "शुभ विवाह यादें", "WEDDING MEMORIES", 0.24),
    SOCIAL_MEDIA("social_media", "Social Media", "Punchy pop · vibrant grade · quick flow", "golden_hour", "punch_pop", "concat.blur-dissolve", 0.35, "ट्रेंडिंग रील", "NEW DROP", 0.30),
    MUSIC_VIDEO("music_video", "Music Video", "Moody contrast · tilt zoom · beat flow", "moody_dark", "tilt_zoom", "concat.fade-black", 0.45, "संगीत और जज़्बात", "MUSIC VIDEO", 0.40),
}

/** Snapshot of one clip on the active timeline passed to AI Director / Edit by Text. */
data class DirectorClipSummary(
    val id: String,
    val kind: String,
    val name: String,
    val trackId: String,
    val isMain: Boolean,
    val locked: Boolean,
    val mutedTrack: Boolean,
    val audible: Boolean,
    val muted: Boolean,
    val startUs: Long,
    val durationUs: Long,
    val volume: Double,
    val json: String,
)

/** Real project context passed to both the offline planner and optional cloud AI prompt builder. */
data class DirectorContext(
    val canvasWidth: Int,
    val canvasHeight: Int,
    val playheadUs: Long,
    val selectedClipId: String?,
    val clips: List<DirectorClipSummary>,
) {
    val visualClips: List<DirectorClipSummary>
        get() = clips.filter { it.kind == "video" || it.kind == "image" }

    val unlockedVisualClips: List<DirectorClipSummary>
        get() = visualClips.filter { !it.locked }

    val aspectLabel: String
        get() = when {
            canvasWidth <= 0 || canvasHeight <= 0 -> "unknown"
            canvasHeight > canvasWidth -> "9:16"
            canvasWidth > canvasHeight -> "16:9"
            else -> "1:1"
        }
}

/** One validated command inside an AI Director plan (never arbitrary code). */
data class PlannedCommand(
    val description: String,
    val commandJson: String,
)

/** Optional validated high-level session actions that require explicit user confirmation. */
sealed interface DirectorSessionAction {
    data class SetCanvas(val width: Int, val height: Int, val label: String) : DirectorSessionAction
    data class AddTitle(val text: String, val durationUs: Long = 3_000_000L) : DirectorSessionAction
    data class RemovePauses(val shortestUs: Long = 600_000L) : DirectorSessionAction
}

/** Full reviewable & reversible plan shown to the user before anything touches the timeline. */
data class DirectorPlan(
    val title: String,
    val prompt: String,
    val sourceLabel: String,
    val style: DirectorStyle? = null,
    val storyboardNotes: List<String> = emptyList(),
    val commands: List<PlannedCommand> = emptyList(),
    val sessionActions: List<DirectorSessionAction> = emptyList(),
    val warnings: List<String> = emptyList(),
    val rejectedCount: Int = 0,
) {
    val isEmpty: Boolean get() = commands.isEmpty() && sessionActions.isEmpty()

    /** Single atomic batch JSON string for `MobileSession.applyBatch`. */
    fun toBatchJson(): String {
        val values = commands.mapNotNull { runCatching { JsonCodec.parse(it.commandJson) }.getOrNull() }
        return JsonCodec.stringify(JsonCodec.arrOf(values))
    }
}

data class DirectorHistoryEntry(
    val prompt: String,
    val title: String,
    val sourceLabel: String,
    val appliedOps: Int,
    val timestampMs: Long,
)

/**
 * Pure-Kotlin AI Director & Edit-by-Text engine.
 *
 * Security invariants:
 * - Zero arbitrary code execution; zero shell/file/Rust pointer commands.
 * - Strict allowlist of `concat-project` command ops & patch keys.
 * - Skips locked tracks and caps max ops per batch (`MAX_OPS_PER_PLAN`).
 * - Always returns a reviewable [DirectorPlan]; callers must obtain explicit user approval before applying.
 */
object AiDirectorLogic {
    const val MAX_OPS_PER_PLAN = 120
    const val MAX_TEXT_LEN = 120

    val ALLOWED_OPS: Set<String> = setOf(
        "updateClip",
        "setClipKey",
        "clearClipKey",
        "clearClipKeys",
        "setClipTransform",
        "setClipSpeed",
    )

    val ALLOWED_PATCH_KEYS: Set<String> = setOf(
        "videoEffects",
        "filters",
        "blend",
        "opacity",
        "transitionIn",
        "text",
    )

    val ALLOWED_KEY_PROPS: Set<String> = MotionProperty.entries.map { it.engineName }.toSet()

    val ALLOWED_TRANSITIONS: Set<String> = setOf(
        "concat.dissolve",
        "concat.blur-dissolve",
        "concat.fade-black",
        "concat.fade-white",
    )

    val QUICK_PROMPTS: List<String> = listOf(
        "Make this video more cinematic",
        "Create a romantic wedding montage with Hindi title",
        "Apply slow motion to selected clip",
        "Match color grade across all clips",
        "Make music quieter when someone speaks",
        "Create a vertical 9:16 version",
        "Remove all silent sections",
        "Convert to clean black and white noir",
    )

    /** Builds a real, validated plan purely offline from natural-language English/Hinglish/Hindi input. */
    fun planFromPromptOffline(promptRaw: String, ctx: DirectorContext): DirectorPlan {
        val prompt = sanitizeText(promptRaw, 400)
        val p = prompt.lowercase()
        if (p.isBlank()) {
            return DirectorPlan(
                title = "Empty Request",
                prompt = prompt,
                sourceLabel = "Offline Rule Planner",
                warnings = listOf("Type an editing request or tap a creative direction."),
            )
        }

        val cmds = mutableListOf<PlannedCommand>()
        val actions = mutableListOf<DirectorSessionAction>()
        val notes = mutableListOf<String>()
        val warnings = mutableListOf<String>()

        val targetClips = ctx.unlockedVisualClips
        val lockedVisualCount = ctx.visualClips.count { it.locked }
        if (lockedVisualCount > 0) {
            warnings += "$lockedVisualCount visual clip(s) on locked tracks will be skipped."
        }
        val selected = ctx.clips.firstOrNull { it.id == ctx.selectedClipId }
        val selectedUnlockedVideo = selected?.takeIf { !it.locked && it.kind == "video" }
            ?: targetClips.firstOrNull { it.kind == "video" }

        // 1. Aspect ratio / Reframe actions
        when {
            p.contains("9:16") || p.contains("vertical") || p.contains("reel") || p.contains("short") -> {
                actions += DirectorSessionAction.SetCanvas(1080, 1920, "Switch canvas to Vertical 9:16 (1080×1920)")
                notes += "Canvas switches to 9:16 vertical format for Reels/Shorts."
            }
            p.contains("16:9") || p.contains("landscape") || p.contains("youtube") || p.contains("horizontal") -> {
                actions += DirectorSessionAction.SetCanvas(1920, 1080, "Switch canvas to Landscape 16:9 (1920×1080)")
                notes += "Canvas switches to 16:9 widescreen format."
            }
            p.contains("1:1") || p.contains("square") -> {
                actions += DirectorSessionAction.SetCanvas(1080, 1080, "Switch canvas to Square 1:1 (1080×1080)")
                notes += "Canvas switches to 1:1 square format."
            }
        }

        // 2. Silence removal
        if (p.contains("silent") || p.contains("silence") || p.contains("pause")) {
            actions += DirectorSessionAction.RemovePauses(600_000L)
            notes += "Runs Rust silence detector on the main track (pauses ≥ 600 ms)."
        }

        // 3. Speed edits
        when {
            p.contains("slow motion") || p.contains("slow mo") || p.contains("slowmo") || p.contains("dhima") || p.contains("0.5x") -> {
                if (selectedUnlockedVideo != null) {
                    cmds += PlannedCommand(
                        description = "Slow motion (0.5×) on \"${selectedUnlockedVideo.name}\"",
                        commandJson = JsonCodec.stringify(
                            JsonCodec.objOf(
                                "op" to JsonCodec.str("setClipSpeed"),
                                "clipId" to JsonCodec.str(selectedUnlockedVideo.id),
                                "speed" to JsonCodec.num(0.5),
                            ),
                        ),
                    )
                } else {
                    warnings += "No unlocked video clip found for slow motion."
                }
            }
            p.contains("2x") || p.contains("fast") || p.contains("speed up") || p.contains("timelapse") -> {
                if (selectedUnlockedVideo != null) {
                    val spd = if (p.contains("2x") || p.contains("timelapse")) 2.0 else 1.5
                    cmds += PlannedCommand(
                        description = "Speed up (${spd}×) on \"${selectedUnlockedVideo.name}\"",
                        commandJson = JsonCodec.stringify(
                            JsonCodec.objOf(
                                "op" to JsonCodec.str("setClipSpeed"),
                                "clipId" to JsonCodec.str(selectedUnlockedVideo.id),
                                "speed" to JsonCodec.num(spd),
                            ),
                        ),
                    )
                } else {
                    warnings += "No unlocked video clip found to speed up."
                }
            }
        }

        // 4. Match color across all unlocked clips
        if (p.contains("match color") || p.contains("match grade") || p.contains("match colour")) {
            val source = selected?.takeIf { it.kind == "video" || it.kind == "image" } ?: targetClips.firstOrNull()
            if (source != null) {
                val grade = ColorStudioLogic.extractParams(source.json, ColorStudioLogic.ADJUST_PKG)
                if (grade.isEmpty()) {
                    warnings += "Selected clip \"${source.name}\" has no manual color grade to copy yet."
                } else {
                    val batch = ColorStudioLogic.buildMatchGradeBatchJson(
                        targetClips.map { it.id to it.json },
                        grade,
                    )
                    (JsonCodec.parse(batch) as JsonValue.Arr).objList().forEachIndexed { i, obj ->
                        cmds += PlannedCommand(
                            description = "Match color grade from \"${source.name}\" → \"${targetClips[i].name}\"",
                            commandJson = JsonCodec.stringify(obj),
                        )
                    }
                }
            }
        }

        // 5. Auto-ducking background music under overlapping speech/audio
        if (p.contains("duck") || p.contains("quieter") || (p.contains("music") && p.contains("speak"))) {
            val music = selected?.takeIf { !it.locked && it.kind == "audio" }
                ?: ctx.clips.firstOrNull { !it.locked && it.kind == "audio" }
                ?: selected?.takeIf { !it.locked && it.audible }
            if (music != null) {
                val endUs = music.startUs + music.durationUs
                val others = ctx.clips
                    .filter { !it.mutedTrack && it.id != music.id && it.trackId != music.trackId && it.audible && !it.muted }
                    .filter { it.startUs < endUs && it.startUs + it.durationUs > music.startUs }
                    .map { TimeRangeUs(it.startUs, it.startUs + it.durationUs) }
                val duckBatch = AudioStudioLogic.buildAutoDuckingBatchJson(
                    targetClipId = music.id,
                    targetStartUs = music.startUs,
                    targetDurationUs = music.durationUs,
                    speechRanges = others,
                    normalVolume = music.volume.coerceIn(0.2, 2.0),
                    duckVolume = 0.25,
                )
                if (duckBatch != null) {
                    (JsonCodec.parse(duckBatch) as JsonValue.Arr).objList().forEach { obj ->
                        val desc = if (obj.str("op") == "clearClipKeys") {
                            "Clear old volume keyframes on \"${music.name}\""
                        } else {
                            "Set volume duck keyframe on \"${music.name}\""
                        }
                        cmds += PlannedCommand(desc, JsonCodec.stringify(obj))
                    }
                    notes += "Music ducks smoothly to 25% under ${others.size} overlapping clip(s)."
                } else {
                    warnings += "No overlapping speech/audio clips found on other unmuted tracks."
                }
            } else {
                warnings += "Select an unlocked music/audio clip first to auto-duck."
            }
        }

        // 6. Creative style detection (color + motion + transitions)
        val detectedStyle = detectStyle(p)
        val wantsNoir = p.contains("black and white") || p.contains("noir") || p.contains("b&w") || p.contains("monochrome")
        val wantsGolden = p.contains("golden") || p.contains("warm") || p.contains("sunset")

        if (detectedStyle != null || wantsNoir || wantsGolden) {
            val presetId = when {
                wantsNoir -> "clean_noir"
                wantsGolden -> "golden_hour"
                detectedStyle != null -> detectedStyle.colorPresetId
                else -> "neutral"
            }
            val preset = ColorStudioLogic.PRESETS.firstOrNull { it.id == presetId }
            if (preset != null && targetClips.isNotEmpty()) {
                val styleName = detectedStyle?.title ?: preset.title
                notes += "Color grading direction: ${preset.title} (${preset.subtitle})."
                targetClips.forEach { clip ->
                    val updatedArr = ColorStudioLogic.updateVideoEffectParamsJson(clip.json, ColorStudioLogic.ADJUST_PKG, preset.adjustParams)
                    cmds += PlannedCommand(
                        description = "Apply ${preset.title} grade on \"${clip.name}\"",
                        commandJson = JsonCodec.stringify(
                            JsonCodec.objOf(
                                "op" to JsonCodec.str("updateClip"),
                                "clipId" to JsonCodec.str(clip.id),
                                "patch" to JsonCodec.objOf("videoEffects" to JsonCodec.parse(updatedArr)),
                            ),
                        ),
                    )
                }
                if (detectedStyle != null) {
                    val motion = MotionStudioLogic.MOTION_PRESETS.firstOrNull { it.id == detectedStyle.motionPresetId }
                    if (motion != null) {
                        notes += "Motion direction: ${motion.title} (${motion.subtitle})."
                        targetClips.take(12).forEach { clip ->
                            val batch = MotionStudioLogic.buildPresetBatchJson(clip.id, motion)
                            val keyOps = (JsonCodec.parse(batch) as JsonValue.Arr).objList()
                            keyOps.forEach { opObj ->
                                cmds += PlannedCommand(
                                    description = "${motion.title} keyframe on \"${clip.name}\"",
                                    commandJson = JsonCodec.stringify(opObj),
                                )
                            }
                        }
                    }
                    if (detectedStyle.transitionId != null && targetClips.size > 1) {
                        notes += "Transition direction: ${detectedStyle.transitionId.substringAfter('.')} (${detectedStyle.transitionSec}s)."
                        targetClips.drop(1).take(20).forEach { clip ->
                            cmds += PlannedCommand(
                                description = "Add ${detectedStyle.transitionId.substringAfter('.')} transition into \"${clip.name}\"",
                                commandJson = JsonCodec.stringify(
                                    JsonCodec.objOf(
                                        "op" to JsonCodec.str("updateClip"),
                                        "clipId" to JsonCodec.str(clip.id),
                                        "patch" to JsonCodec.objOf(
                                            "transitionIn" to JsonCodec.objOf(
                                                "id" to JsonCodec.str(detectedStyle.transitionId),
                                                "duration" to JsonCodec.num(detectedStyle.transitionSec),
                                                "params" to JsonCodec.objOf(),
                                            ),
                                        ),
                                    ),
                                ),
                            )
                        }
                    }
                    notes += "Suggested music mood: $styleName (offline placeholder — add licensed music in Audio)."
                }
            } else if (targetClips.isEmpty()) {
                warnings += "Add at least one unlocked photo or video clip first."
            }
        }

        // 7. Title / Hindi title request
        if (p.contains("title") || p.contains("hindi") || p.contains("caption") && p.contains("add")) {
            val useHindi = p.contains("hindi") || p.contains("shaadi") || p.contains("vivah")
            val quoted = Regex("\"([^\"]{2,60})\"").find(prompt)?.groupValues?.get(1)
            val titleText = sanitizeText(
                quoted
                    ?: if (useHindi) (detectedStyle?.defaultHindiTitle ?: "खूबसूरत यादें")
                    else (detectedStyle?.defaultEnglishTitle ?: "FEATURED STORY"),
                60,
            )
            actions += DirectorSessionAction.AddTitle(titleText, 3_000_000L)
            notes += "Adds editable text overlay \"$titleText\" at the playhead."
        }

        if (cmds.isEmpty() && actions.isEmpty() && warnings.isEmpty()) {
            warnings += "Offline rule planner didn't match a specific edit. Try a style chip, or tap 'Plan w/ Cloud AI' if a BYOK provider is connected."
        }

        val bounded = cmds.take(MAX_OPS_PER_PLAN)
        if (cmds.size > MAX_OPS_PER_PLAN) {
            warnings += "Plan capped at $MAX_OPS_PER_PLAN ops for smooth 6 GB RAM execution."
        }
        return DirectorPlan(
            title = detectedStyle?.let { "${it.title} Director Plan" } ?: "Edit by Text Plan",
            prompt = prompt,
            sourceLabel = "Offline Rule Planner",
            style = detectedStyle,
            storyboardNotes = notes,
            commands = bounded,
            sessionActions = actions,
            warnings = warnings,
        )
    }

    /** Builds a full storyboard + editable timeline plan for one of the 10 AI Director styles. */
    fun planForStyle(style: DirectorStyle, brief: String, ctx: DirectorContext): DirectorPlan {
        val combined = buildString {
            append(style.title)
            if (brief.isNotBlank()) append(" ").append(sanitizeText(brief, 200))
        }
        val base = planFromPromptOffline(combined, ctx)
        return base.copy(
            title = "${style.title} Storyboard Draft",
            style = style,
            storyboardNotes = listOf(
                "Creative direction: ${style.title} — ${style.subtitle}.",
                "Active clips scanned: ${ctx.visualClips.size} visual (${ctx.unlockedVisualClips.size} unlocked), canvas ${ctx.aspectLabel}.",
            ) + base.storyboardNotes,
        )
    }

    /** Prompt handed to optional BYOK Cloud AI providers so responses follow the strict JSON schema. */
    fun buildCloudDirectorPrompt(userRequest: String, ctx: DirectorContext): String {
        val clipsJson = ctx.clips.take(30).joinToString(",\n") { c ->
            """{"id":"${c.id}","kind":"${c.kind}","name":"${sanitizeText(c.name, 40)}","startSec":${"%.2f".format(c.startUs / 1_000_000.0)},"durSec":${"%.2f".format(c.durationUs / 1_000_000.0)},"locked":${c.locked}}"""
        }
        return """
            You are CapCraft Pro AI Director for Android. Return ONLY valid JSON (no markdown commentary) matching:
            {
              "title": "short plan title",
              "storyboard_notes": ["note 1", "note 2"],
              "commands": [
                {"description": "short summary", "op": "updateClip|setClipKey|clearClipKeys|setClipSpeed", "clipId": "id", ...}
              ]
            }
            Allowed ops ONLY:
            - {"op":"setClipSpeed","clipId":"...","speed":0.25..4.0}
            - {"op":"setClipKey","clipId":"...","property":"scale|offsetX|offsetY|rotation|opacity|volume","at":0..1,"value":number,"ease":[x1,y1,x2,y2]}
            - {"op":"clearClipKeys","clipId":"...","property":"..."}
            - {"op":"updateClip","clipId":"...","patch":{"opacity":0..1,"blend":"normal|screen|overlay|multiply|...","transitionIn":{"id":"concat.dissolve|concat.blur-dissolve|concat.fade-black|concat.fade-white","duration":0.2..2.0,"params":{}},"text":"..."}}
            NEVER emit code, shell commands, URLs, file paths, or edits to locked clips.
            Project canvas: ${ctx.canvasWidth}x${ctx.canvasHeight} (${ctx.aspectLabel}), selectedClipId=${ctx.selectedClipId ?: "none"}.
            Clips:
            [$clipsJson]
            User request: ${sanitizeText(userRequest, 300)}
        """.trimIndent()
    }

    /**
     * Strictly validates an untrusted LLM JSON response against the command allowlist.
     * Drops any forbidden op, unknown patch field, locked target clip, or malformed command.
     */
    fun validateCloudPlanJson(
        rawResponse: String,
        prompt: String,
        sourceLabel: String,
        ctx: DirectorContext,
    ): DirectorPlan {
        val cleaned = extractJsonObject(rawResponse)
            ?: return DirectorPlan(
                title = "Invalid AI Response",
                prompt = prompt,
                sourceLabel = sourceLabel,
                warnings = listOf("Cloud AI did not return a valid JSON object. Timeline untouched."),
                rejectedCount = 1,
            )

        val root = runCatching { JsonCodec.parseObject(cleaned) }.getOrNull()
            ?: return DirectorPlan(
                title = "Invalid AI Response",
                prompt = prompt,
                sourceLabel = sourceLabel,
                warnings = listOf("Could not parse JSON plan. Timeline untouched."),
                rejectedCount = 1,
            )

        val title = sanitizeText(root.str("title") ?: "Cloud AI Plan", 60)
        val notes = root.arr("storyboard_notes")?.items.orEmpty()
            .mapNotNull { (it as? JsonValue.Str)?.value }
            .take(8)
            .map { sanitizeText(it, 140) }

        val clipById = ctx.clips.associateBy { it.id }
        val accepted = mutableListOf<PlannedCommand>()
        val warnings = mutableListOf<String>()
        var rejected = 0

        root.arr("commands")?.objList().orEmpty().forEach { cmd ->
            if (accepted.size >= MAX_OPS_PER_PLAN) {
                rejected++
                return@forEach
            }
            val op = cmd.str("op")
            val clipId = cmd.str("clipId")
            val target = clipId?.let { clipById[it] }
            if (op == null || op !in ALLOWED_OPS || target == null || target.locked) {
                rejected++
                return@forEach
            }
            val validated = validateSingleCommand(op, cmd, target.name)
            if (validated != null) {
                accepted += validated
            } else {
                rejected++
            }
        }

        if (rejected > 0) {
            warnings += "Safety filter rejected $rejected unsupported, locked, or malformed command(s)."
        }
        return DirectorPlan(
            title = title,
            prompt = prompt,
            sourceLabel = sourceLabel,
            storyboardNotes = notes,
            commands = accepted,
            warnings = warnings,
            rejectedCount = rejected,
        )
    }

    private fun validateSingleCommand(op: String, cmd: JsonValue.Obj, clipName: String): PlannedCommand? {
        val clipId = cmd.str("clipId") ?: return null
        val customDesc = cmd.str("description")?.let { sanitizeText(it, 90) }
        return when (op) {
            "setClipSpeed" -> {
                val spd = cmd.num("speed")?.takeIf { it.isFinite() && it in 0.25..4.0 } ?: return null
                PlannedCommand(
                    description = customDesc ?: "Set speed ${spd}× on \"$clipName\"",
                    commandJson = JsonCodec.stringify(
                        JsonCodec.objOf("op" to JsonCodec.str(op), "clipId" to JsonCodec.str(clipId), "speed" to JsonCodec.num(spd)),
                    ),
                )
            }
            "clearClipKeys" -> {
                val prop = cmd.str("property")?.takeIf { it in ALLOWED_KEY_PROPS } ?: return null
                PlannedCommand(
                    description = customDesc ?: "Clear $prop keyframes on \"$clipName\"",
                    commandJson = JsonCodec.stringify(
                        JsonCodec.objOf("op" to JsonCodec.str(op), "clipId" to JsonCodec.str(clipId), "property" to JsonCodec.str(prop)),
                    ),
                )
            }
            "setClipKey" -> {
                val prop = cmd.str("property")?.takeIf { it in ALLOWED_KEY_PROPS } ?: return null
                val at = cmd.num("at")?.takeIf { it.isFinite() }?.coerceIn(0.0, 1.0) ?: return null
                val value = cmd.num("value")?.takeIf { it.isFinite() } ?: return null
                val ease = MotionStudioLogic.parseEase(cmd["ease"])
                PlannedCommand(
                    description = customDesc ?: "Keyframe $prop=${"%.2f".format(value)} at ${(at * 100).toInt()}% on \"$clipName\"",
                    commandJson = JsonCodec.stringify(
                        JsonCodec.objOf(
                            "op" to JsonCodec.str(op),
                            "clipId" to JsonCodec.str(clipId),
                            "property" to JsonCodec.str(prop),
                            "at" to JsonCodec.num(at),
                            "value" to JsonCodec.num(value),
                            "ease" to JsonCodec.arrOf(ease.map(JsonCodec::num)),
                        ),
                    ),
                )
            }
            "updateClip" -> {
                val patch = cmd.obj("patch") ?: return null
                val safePatch = LinkedHashMap<String, JsonValue>()
                patch.entries.forEach { (k, v) ->
                    if (k !in ALLOWED_PATCH_KEYS) return null
                    when (k) {
                        "opacity" -> {
                            val n = (v as? JsonValue.Num)?.value?.takeIf { it.isFinite() }?.coerceIn(0.0, 1.0) ?: return null
                            safePatch[k] = JsonCodec.num(n)
                        }
                        "blend" -> {
                            val s = (v as? JsonValue.Str)?.value ?: return null
                            val allowedBlends = VfxStudioLogic.BLEND_MODES.map { it.id }.toSet() + ""
                            if (s !in allowedBlends) return null
                            safePatch[k] = JsonCodec.str(if (s == "normal") "" else s)
                        }
                        "text" -> {
                            val s = (v as? JsonValue.Str)?.value ?: return null
                            safePatch[k] = JsonCodec.str(sanitizeText(s, MAX_TEXT_LEN))
                        }
                        "transitionIn" -> {
                            if (v is JsonValue.Null) {
                                safePatch[k] = JsonValue.Null
                            } else {
                                val tObj = v as? JsonValue.Obj ?: return null
                                val tid = tObj.str("id") ?: return null
                                if (tid !in ALLOWED_TRANSITIONS) return null
                                val dur = (tObj.num("duration") ?: 0.5).coerceIn(0.15, 2.5)
                                safePatch[k] = JsonCodec.objOf(
                                    "id" to JsonCodec.str(tid),
                                    "duration" to JsonCodec.num(dur),
                                    "params" to JsonCodec.objOf(),
                                )
                            }
                        }
                        "videoEffects", "filters" -> {
                            if (v !is JsonValue.Arr) return null
                            safePatch[k] = v
                        }
                    }
                }
                if (safePatch.isEmpty()) return null
                PlannedCommand(
                    description = customDesc ?: "Update ${safePatch.keys.joinToString()} on \"$clipName\"",
                    commandJson = JsonCodec.stringify(
                        JsonCodec.objOf(
                            "op" to JsonCodec.str(op),
                            "clipId" to JsonCodec.str(clipId),
                            "patch" to JsonValue.Obj(safePatch),
                        ),
                    ),
                )
            }
            else -> null
        }
    }

    private fun detectStyle(lower: String): DirectorStyle? = when {
        lower.contains("wedding") || lower.contains("shaadi") || lower.contains("vivah") -> DirectorStyle.WEDDING
        lower.contains("romantic") || lower.contains("love") || lower.contains("couple") || lower.contains("pyaar") -> DirectorStyle.ROMANTIC
        lower.contains("documentary") -> DirectorStyle.DOCUMENTARY
        lower.contains("minimal") -> DirectorStyle.MINIMAL
        lower.contains("fast-paced") || lower.contains("fast paced") -> DirectorStyle.FAST_PACED
        lower.contains("commercial") || lower.contains("product") || lower.contains("ad ") -> DirectorStyle.COMMERCIAL
        lower.contains("travel") || lower.contains("trip") || lower.contains("vlog") -> DirectorStyle.TRAVEL
        lower.contains("social") || lower.contains("instagram") -> DirectorStyle.SOCIAL_MEDIA
        lower.contains("music video") -> DirectorStyle.MUSIC_VIDEO
        lower.contains("cinematic") -> DirectorStyle.CINEMATIC
        else -> null
    }

    fun extractJsonObject(raw: String): String? {
        val stripped = raw.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val start = stripped.indexOf('{')
        val end = stripped.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return stripped.substring(start, end + 1)
    }

    fun sanitizeText(raw: String, maxLen: Int): String =
        raw.replace(Regex("[\\u0000-\\u001F\\u007F]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(maxLen)
}
