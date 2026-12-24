package io.github.artcraftandroid.capcraft.ui.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhaseATimelineTest {
    @Test
    fun frameStepCalculatesExactFrameAndClamps() {
        // 30 fps -> ~33333 us per frame
        assertEquals(33_333L, TimelineProLogic.stepFrameUs(0L, 1_000_000L, 30L, 1L, forward = true))
        assertEquals(0L, TimelineProLogic.stepFrameUs(10_000L, 1_000_000L, 30L, 1L, forward = false))
        assertEquals(1_000_000L, TimelineProLogic.stepFrameUs(990_000L, 1_000_000L, 30L, 1L, forward = true))
        // 29.97 fps (30000/1001) -> ~33367 us
        assertEquals(33_367L, TimelineProLogic.stepFrameUs(0L, 5_000_000L, 30000L, 1001L, forward = true))
        // 60 fps -> ~16667 us
        assertEquals(16_667L, TimelineProLogic.stepFrameUs(0L, 1_000_000L, 60L, 1L, forward = true))
    }

    @Test
    fun markersRoundTripAndNavigateCorrectly() {
        val raw = TimelineProLogic.encodeMarkers(
            listOf(
                TimelineMarker("m2", 5_000_000L, "Drop"),
                TimelineMarker("m1", 1_000_000L, "Intro"),
            ),
        )
        val parsed = TimelineProLogic.parseMarkers(raw)
        assertEquals(listOf("m1", "m2"), parsed.map { it.id })
        assertEquals("m1", TimelineProLogic.nextMarker(parsed, 0L)?.id)
        assertEquals("m2", TimelineProLogic.nextMarker(parsed, 1_000_000L)?.id)
        assertNull(TimelineProLogic.nextMarker(parsed, 5_000_000L))
        assertEquals("m1", TimelineProLogic.prevMarker(parsed, 5_000_000L)?.id)
    }

    @Test
    fun lockedTracksAndCustomNamesRoundTrip() {
        val locks = TimelineProLogic.parseLockedTracks(TimelineProLogic.encodeLockedTracks(setOf("t2", "t1")))
        assertEquals(setOf("t1", "t2"), locks)
        val names = TimelineProLogic.parseTrackNames(TimelineProLogic.encodeTrackNames(mapOf("t1" to "Main A-Roll", "t2" to "Hindi Voice")))
        assertEquals("Hindi Voice", names["t2"])
    }

    @Test
    fun soloToggleMutesOthersThenRestoresAll() {
        val tracks = listOf(TrackMuteState("t1", false), TrackMuteState("t2", false), TrackMuteState("t3", false))
        val solo = TimelineProLogic.computeSoloUpdates(tracks, "t2")
        assertEquals(mapOf("t1" to true, "t3" to true), solo)

        val alreadySoloed = listOf(TrackMuteState("t1", true), TrackMuteState("t2", false), TrackMuteState("t3", true))
        val unsolo = TimelineProLogic.computeSoloUpdates(alreadySoloed, "t2")
        assertEquals(mapOf("t1" to false, "t3" to false), unsolo)
    }

    @Test
    fun clipSearchMatchesNameTextAndKindAndRamBudgetScalesHonestly() {
        val clips = listOf(
            ClipSearchEntry("c2", "t2", "Title", "शुभ दीपावली Hindi", "text", 3_000_000L, 2_000_000L),
            ClipSearchEntry("c1", "t1", "Beach Sunset", "", "video", 0L, 4_000_000L),
        )
        assertEquals(listOf("c1"), TimelineProLogic.searchClips(clips, "beach").map { it.id })
        assertEquals(listOf("c2"), TimelineProLogic.searchClips(clips, "hindi").map { it.id })
        assertEquals(listOf("c1", "c2"), TimelineProLogic.searchClips(clips, "").map { it.id })
        assertEquals(6, TimelineProLogic.recommendedActiveTrackBudget(6L * 1024 * 1024 * 1024))
        assertEquals(4, TimelineProLogic.recommendedActiveTrackBudget(4L * 1024 * 1024 * 1024))
    }
}
