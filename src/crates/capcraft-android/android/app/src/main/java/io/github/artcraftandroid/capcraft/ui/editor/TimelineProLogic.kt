package io.github.artcraftandroid.capcraft.ui.editor

import io.github.artcraftandroid.capcraft.ai.JsonCodec
import io.github.artcraftandroid.capcraft.ai.JsonValue
import kotlin.math.roundToLong

data class TimelineMarker(
    val id: String,
    val timeUs: Long,
    val label: String,
    val colorHex: String = "#00CAE0",
)

data class TrackMuteState(
    val trackId: String,
    val muted: Boolean,
)

data class ClipSearchEntry(
    val id: String,
    val trackId: String,
    val name: String,
    val text: String,
    val kind: String,
    val startUs: Long,
    val durationUs: Long,
)

/**
 * Pure Kotlin timeline helpers (frame stepping, undoable markers, track locks/names/solo,
 * clip search, and RAM-aware track budget) shared between Android Compose UI and JVM unit tests.
 */
object TimelineProLogic {
    const val MARKERS_EXTRA_KEY = "capcraftMarkers"
    const val LOCKED_TRACKS_EXTRA_KEY = "capcraftLockedTracks"
    const val TRACK_NAMES_EXTRA_KEY = "capcraftTrackNames"
    private const val MARKER_EPSILON_US = 30_000L

    /** Steps playhead by exactly one frame, clamped within `[0, durationUs]`. */
    fun stepFrameUs(
        playheadUs: Long,
        durationUs: Long,
        fpsNum: Long,
        fpsDen: Long,
        forward: Boolean,
    ): Long {
        val num = fpsNum.coerceAtLeast(1L).toDouble()
        val den = fpsDen.coerceAtLeast(1L).toDouble()
        val frameUs = ((den * 1_000_000.0) / num).roundToLong().coerceAtLeast(1_000L)
        val next = if (forward) playheadUs + frameUs else playheadUs - frameUs
        return next.coerceIn(0L, durationUs.coerceAtLeast(0L))
    }

    fun parseMarkers(rawJson: String?): List<TimelineMarker> {
        if (rawJson.isNullOrBlank()) return emptyList()
        return runCatching {
            val arr = JsonCodec.parse(rawJson) as? JsonValue.Arr ?: return emptyList()
            arr.objList().mapNotNull { o ->
                val id = o.str("id")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val timeUs = o.long("timeUs") ?: return@mapNotNull null
                TimelineMarker(
                    id = id,
                    timeUs = timeUs.coerceAtLeast(0L),
                    label = o.str("label")?.trim().orEmpty().ifBlank { "Marker" }.take(40),
                    colorHex = o.str("color") ?: "#00CAE0",
                )
            }.sortedBy { it.timeUs }
        }.getOrDefault(emptyList())
    }

    fun encodeMarkers(markers: List<TimelineMarker>): String = JsonCodec.stringify(
        JsonCodec.arrOf(
            markers.sortedBy { it.timeUs }.map { m ->
                JsonCodec.objOf(
                    "id" to JsonCodec.str(m.id),
                    "timeUs" to JsonCodec.num(m.timeUs),
                    "label" to JsonCodec.str(m.label.trim().ifBlank { "Marker" }.take(40)),
                    "color" to JsonCodec.str(m.colorHex),
                )
            },
        ),
    )

    fun nextMarker(markers: List<TimelineMarker>, playheadUs: Long): TimelineMarker? =
        markers.sortedBy { it.timeUs }.firstOrNull { it.timeUs > playheadUs + MARKER_EPSILON_US }

    fun prevMarker(markers: List<TimelineMarker>, playheadUs: Long): TimelineMarker? =
        markers.sortedBy { it.timeUs }.lastOrNull { it.timeUs < playheadUs - MARKER_EPSILON_US }

    fun parseLockedTracks(rawJson: String?): Set<String> {
        if (rawJson.isNullOrBlank()) return emptySet()
        return runCatching {
            val arr = JsonCodec.parse(rawJson) as? JsonValue.Arr ?: return emptySet()
            arr.strList().filter { it.isNotBlank() }.toSet()
        }.getOrDefault(emptySet())
    }

    fun encodeLockedTracks(ids: Set<String>): String =
        JsonCodec.stringify(JsonCodec.arrOf(ids.sorted().map(JsonCodec::str)))

    fun parseTrackNames(rawJson: String?): Map<String, String> {
        if (rawJson.isNullOrBlank()) return emptyMap()
        return runCatching {
            val obj = JsonCodec.parseObject(rawJson)
            obj.entries.mapNotNull { (k, v) ->
                val s = (v as? JsonValue.Str)?.value?.trim().orEmpty()
                if (k.isNotBlank() && s.isNotBlank()) k to s.take(32) else null
            }.toMap()
        }.getOrDefault(emptyMap())
    }

    fun encodeTrackNames(names: Map<String, String>): String = JsonCodec.stringify(
        JsonValue.Obj(
            LinkedHashMap<String, JsonValue>().apply {
                names.toSortedMap().forEach { (k, v) ->
                    val clean = v.trim().take(32)
                    if (k.isNotBlank() && clean.isNotBlank()) put(k, JsonCodec.str(clean))
                }
            },
        ),
    )

    /**
     * Computes new mute flags for Solo:
     * - If `targetTrackId` is currently the ONLY unmuted track (and there are >= 2 tracks),
     *   unmute all tracks.
     * - Otherwise unmute `targetTrackId` and mute every other track.
     */
    fun computeSoloUpdates(tracks: List<TrackMuteState>, targetTrackId: String): Map<String, Boolean> {
        if (tracks.size <= 1) return mapOf(targetTrackId to false)
        val alreadySoloed = tracks.all { t -> if (t.trackId == targetTrackId) !t.muted else t.muted }
        return if (alreadySoloed) {
            tracks.filter { it.muted }.associate { it.trackId to false }
        } else {
            tracks.mapNotNull { t ->
                val desired = t.trackId != targetTrackId
                if (t.muted != desired) t.trackId to desired else null
            }.toMap()
        }
    }

    fun searchClips(clips: List<ClipSearchEntry>, query: String): List<ClipSearchEntry> {
        val q = query.trim().lowercase()
        val sorted = clips.sortedBy { it.startUs }
        if (q.isEmpty()) return sorted
        return sorted.filter { c ->
            c.name.lowercase().contains(q) ||
                c.text.lowercase().contains(q) ||
                c.kind.lowercase().contains(q) ||
                c.id.lowercase().contains(q)
        }
    }

    /** Honest practical overlay/audio layer budget based on phone RAM. */
    fun recommendedActiveTrackBudget(totalRamBytes: Long): Int = when {
        totalRamBytes >= 10L * 1024 * 1024 * 1024 -> 12
        totalRamBytes >= 7L * 1024 * 1024 * 1024 -> 8
        totalRamBytes >= 5L * 1024 * 1024 * 1024 -> 6 // 6 GB RAM primary target
        else -> 4
    }
}
