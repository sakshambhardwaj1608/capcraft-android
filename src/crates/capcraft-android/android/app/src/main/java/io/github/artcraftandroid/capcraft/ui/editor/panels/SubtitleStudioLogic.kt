package io.github.artcraftandroid.capcraft.ui.editor.panels

/** Preset look applied across all captions (or a single text clip) in Subtitle Studio. */
data class SubtitlePreset(
    val id: String,
    val name: String,
    val badge: String,
    val sampleText: String,
    val color: String,
    val strokeColor: String?,
    val strokeWidth: Double,
    val plateColor: String,
    val shadow: Boolean,
    val fontFamily: String,
    val fontWeight: Int,
)

/** Vertical safe-area position presets expressed as normalized canvas `offsetY` fractions. */
enum class CaptionPositionPreset(val label: String, val offsetY: Double) {
    TOP_SAFE("Top Safe", -0.32),
    CENTER("Center", 0.0),
    REELS_SAFE("Reels Safe", 0.18),
    LOWER_THIRD("Lower 3rd", 0.25),
    BOTTOM("Bottom", 0.36),
}

/** One timed karaoke / short-form caption chunk preserving original span boundaries. */
data class KaraokeChunk(
    val text: String,
    val startUs: Long,
    val endUs: Long,
) {
    val durationUs: Long get() = (endUs - startUs).coerceAtLeast(1L)
}

/** One caption cue for SRT / WebVTT export. */
data class SubtitleCue(
    val startUs: Long,
    val endUs: Long,
    val text: String,
)

/**
 * Pure-Kotlin Subtitle Studio logic for Phase G:
 * - Hindi / Hinglish (`Noto Sans Devanagari`, embedded inside `concat-text`) + Reel/Karaoke templates
 * - Timing-conserving karaoke word-chunk splitter
 * - Speaker label prefix/strip helper
 * - Real SRT and WebVTT formatters
 */
object SubtitleStudioLogic {
    val PRESETS: List<SubtitlePreset> = listOf(
        SubtitlePreset(
            id = "hindi_clean",
            name = "Hindi Clean",
            badge = "हिन्दी",
            sampleText = "नमस्ते दोस्तों",
            color = "#ffffff",
            strokeColor = "#000000",
            strokeWidth = 0.004,
            plateColor = "",
            shadow = true,
            fontFamily = "Noto Sans Devanagari",
            fontWeight = 700,
        ),
        SubtitlePreset(
            id = "hindi_gold",
            name = "Hindi Gold",
            badge = "Cinema",
            sampleText = "दिल की बात",
            color = "#ffd60a",
            strokeColor = "#000000",
            strokeWidth = 0.0045,
            plateColor = "",
            shadow = true,
            fontFamily = "Noto Sans Devanagari",
            fontWeight = 700,
        ),
        SubtitlePreset(
            id = "karaoke_pop",
            name = "Karaoke Pop",
            badge = "Reels",
            sampleText = "WAIT FOR IT",
            color = "#ffe600",
            strokeColor = "#000000",
            strokeWidth = 0.005,
            plateColor = "",
            shadow = true,
            fontFamily = "Montserrat",
            fontWeight = 900,
        ),
        SubtitlePreset(
            id = "broadcast_box",
            name = "Boxed Dark",
            badge = "Docu",
            sampleText = "Breaking news",
            color = "#ffffff",
            strokeColor = null,
            strokeWidth = 0.0,
            plateColor = "#000000",
            shadow = false,
            fontFamily = "Inter",
            fontWeight = 700,
        ),
        SubtitlePreset(
            id = "bold_outline",
            name = "Bold Impact",
            badge = "Shorts",
            sampleText = "STORY TIME",
            color = "#ffffff",
            strokeColor = "#000000",
            strokeWidth = 0.0055,
            plateColor = "",
            shadow = false,
            fontFamily = "Anton",
            fontWeight = 400,
        ),
        SubtitlePreset(
            id = "minimal_clean",
            name = "Clean Card",
            badge = "Vlog",
            sampleText = "Morning vibe",
            color = "#111111",
            strokeColor = null,
            strokeWidth = 0.0,
            plateColor = "#f2f2f2",
            shadow = false,
            fontFamily = "Inter",
            fontWeight = 700,
        ),
        SubtitlePreset(
            id = "rose_reel",
            name = "Rose Highlight",
            badge = "Couple",
            sampleText = "Forever ours",
            color = "#ffffff",
            strokeColor = null,
            strokeWidth = 0.0,
            plateColor = "#e11d48",
            shadow = true,
            fontFamily = "Montserrat",
            fontWeight = 700,
        ),
    )

    private val SPEAKER_TAG_REGEX = Regex("""^\[[^\]]{1,32}\]\s*""")

    /**
     * Splits [text] into short-form karaoke chunks of [wordsPerChunk] whitespace-separated words,
     * distributing [durationUs] proportionally by character count and guaranteeing exact start/end conservation.
     */
    fun splitIntoKaraokeChunks(
        text: String,
        startUs: Long,
        durationUs: Long,
        wordsPerChunk: Int = 2,
    ): List<KaraokeChunk> {
        val safeStart = startUs.coerceAtLeast(0L)
        val safeDur = durationUs.coerceAtLeast(1L)
        val words = text.trim().split(Regex("""\s+""")).filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()

        val size = wordsPerChunk.coerceIn(1, 5)
        val grouped = words.chunked(size).map { it.joinToString(" ") }
        if (grouped.size == 1) {
            return listOf(KaraokeChunk(grouped[0], safeStart, safeStart + safeDur))
        }

        val weights = grouped.map { it.length.coerceAtLeast(1).toLong() }
        val totalWeight = weights.sum().coerceAtLeast(1L)
        var cursor = safeStart
        return grouped.mapIndexed { idx, chunkText ->
            val end = if (idx == grouped.lastIndex) {
                safeStart + safeDur
            } else {
                val share = (safeDur * weights[idx]) / totalWeight
                (cursor + share.coerceAtLeast(1L)).coerceAtMost(safeStart + safeDur - (grouped.lastIndex - idx))
            }
            val item = KaraokeChunk(chunkText, cursor, end)
            cursor = end
            item
        }
    }

    /** Applies or replaces a `[Speaker]` label prefix cleanly without double-tagging. */
    fun applySpeakerPrefix(content: String, speaker: String): String {
        val cleanContent = stripSpeakerPrefix(content)
        val cleanSpeaker = speaker.trim().replace("[", "").replace("]", "").take(24)
        return if (cleanSpeaker.isEmpty()) cleanContent else "[$cleanSpeaker] $cleanContent".trimEnd()
    }

    /** Strips any leading `[Speaker] ` prefix from a caption. */
    fun stripSpeakerPrefix(content: String): String =
        content.replaceFirst(SPEAKER_TAG_REGEX, "").trimStart()

    /** Formats cues as standard SubRip (`.srt`) UTF-8 text. */
    fun formatSrt(cues: List<SubtitleCue>): String {
        val sorted = cues.filter { it.text.isNotBlank() && it.endUs > it.startUs }
            .sortedBy { it.startUs }
        return buildString {
            sorted.forEachIndexed { idx, cue ->
                append(idx + 1).append('\n')
                append(formatTimestamp(cue.startUs, ',')).append(" --> ").append(formatTimestamp(cue.endUs, ',')).append('\n')
                append(cue.text.trim()).append("\n\n")
            }
        }
    }

    /** Formats cues as standard WebVTT (`.vtt`) UTF-8 text. */
    fun formatWebVtt(cues: List<SubtitleCue>): String {
        val sorted = cues.filter { it.text.isNotBlank() && it.endUs > it.startUs }
            .sortedBy { it.startUs }
        return buildString {
            append("WEBVTT\n\n")
            sorted.forEachIndexed { idx, cue ->
                append(idx + 1).append('\n')
                append(formatTimestamp(cue.startUs, '.')).append(" --> ").append(formatTimestamp(cue.endUs, '.')).append('\n')
                append(cue.text.trim()).append("\n\n")
            }
        }
    }

    /** Formats microseconds as `HH:MM:SS,mmm` (SRT) or `HH:MM:SS.mmm` (WebVTT). */
    fun formatTimestamp(us: Long, millisSep: Char): String {
        val totalMs = (us.coerceAtLeast(0L) / 1000L)
        val ms = totalMs % 1000L
        val totalSec = totalMs / 1000L
        val sec = totalSec % 60L
        val totalMin = totalSec / 60L
        val min = totalMin % 60L
        val hours = totalMin / 60L
        return "%02d:%02d:%02d%c%03d".format(hours, min, sec, millisSep, ms)
    }
}
