package io.github.artcraftandroid.capcraft.ui.editor

import io.github.artcraftandroid.capcraft.ui.editor.panels.FocusPreset
import io.github.artcraftandroid.capcraft.ui.editor.panels.FramingMode
import io.github.artcraftandroid.capcraft.ui.editor.panels.SmartReframeLogic
import io.github.artcraftandroid.capcraft.ui.editor.panels.SubtitleCue
import io.github.artcraftandroid.capcraft.ui.editor.panels.SubtitleStudioLogic
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PhaseGStudioTest {
    @Test
    fun customDimensionsClampToEvenMobileBounds() {
        assertEquals(320 to 4096, SmartReframeLogic.clampEvenDimensions(101, 9999))
        assertEquals(1080 to 1350, SmartReframeLogic.canvasForRatio(4, 5))
        assertEquals(1920 to 1080, SmartReframeLogic.canvasForRatio(16, 9))
        assertEquals(1080 to 1920, SmartReframeLogic.canvasForRatio(9, 16))
        assertEquals(1080 to 1080, SmartReframeLogic.canvasForRatio(1, 1))
    }

    @Test
    fun coverScaleAndFocusOffsetsStayEdgeSafe() {
        val cover = SmartReframeLogic.coverScaleFor(mediaW = 1920, mediaH = 1080, canvasW = 1080, canvasH = 1920)
        assertTrue("Expected ~3.16x fill scale, got $cover", cover in 3.1..3.2)

        val leftPlan = SmartReframeLogic.computePlan(
            mediaW = 1920,
            mediaH = 1080,
            canvasW = 1080,
            canvasH = 1920,
            mode = FramingMode.FILL,
            focus = FocusPreset.LEFT,
        )
        val rightPlan = SmartReframeLogic.computePlan(
            mediaW = 1920,
            mediaH = 1080,
            canvasW = 1080,
            canvasH = 1920,
            mode = FramingMode.FILL,
            focus = FocusPreset.RIGHT,
        )
        assertTrue(leftPlan.offsetX > 0.0)
        assertTrue(rightPlan.offsetX < 0.0)
        val (maxX, _) = SmartReframeLogic.maxPanOffsets(1920, 1080, 1080, 1920, leftPlan.scale)
        assertTrue(leftPlan.offsetX <= maxX + 0.001)
        assertTrue(rightPlan.offsetX >= -maxX - 0.001)
    }

    @Test
    fun fitBlurPlanGeneratesValidBackgroundJson() {
        val plan = SmartReframeLogic.computePlan(
            mediaW = 1920,
            mediaH = 1080,
            canvasW = 1080,
            canvasH = 1920,
            mode = FramingMode.FIT_BLUR,
            blurLevel = 9, // clamped to 4
        )
        assertEquals(1.0, plan.scale, 0.001)
        assertEquals("blur", plan.backgroundKind)
        assertEquals(4, plan.blurLevel)
        assertEquals("""{"kind":"blur","level":4}""", SmartReframeLogic.backgroundJson(plan.backgroundKind, plan.blurLevel))
        assertEquals("""{"kind":"none"}""", SmartReframeLogic.backgroundJson("none", 2))
    }

    @Test
    fun hindiPresetUsesEmbeddedNotoSansDevanagari() {
        val hindi = SubtitleStudioLogic.PRESETS.first { it.id == "hindi_clean" }
        assertEquals("Noto Sans Devanagari", hindi.fontFamily)
        assertTrue(hindi.shadow)
        assertEquals("#000000", hindi.strokeColor)
    }

    @Test
    fun karaokeSplitterConservesExactStartAndDuration() {
        val chunks = SubtitleStudioLogic.splitIntoKaraokeChunks(
            text = "आज की शाम बहुत खूबसूरत है",
            startUs = 2_000_000L,
            durationUs = 6_000_000L,
            wordsPerChunk = 2,
        )
        assertEquals(3, chunks.size)
        assertEquals(2_000_000L, chunks.first().startUs)
        assertEquals(8_000_000L, chunks.last().endUs)
        for (i in 1 until chunks.size) {
            assertEquals(chunks[i - 1].endUs, chunks[i].startUs)
            assertTrue(chunks[i].durationUs > 0L)
        }
    }

    @Test
    fun speakerTagAndSrtVttFormattingWorkCleanly() {
        assertEquals("[Priya] Hello ji", SubtitleStudioLogic.applySpeakerPrefix("Hello ji", "Priya"))
        assertEquals("[Aman] Hello ji", SubtitleStudioLogic.applySpeakerPrefix("[Priya] Hello ji", "Aman"))
        assertEquals("Hello ji", SubtitleStudioLogic.stripSpeakerPrefix("[Aman] Hello ji"))

        val cues = listOf(
            SubtitleCue(startUs = 1_500_000L, endUs = 3_250_000L, text = "दूसरी लाइन"),
            SubtitleCue(startUs = 0L, endUs = 1_250_000L, text = "पहली लाइन"),
        )
        val srt = SubtitleStudioLogic.formatSrt(cues)
        assertTrue(srt.contains("1\n00:00:00,000 --> 00:00:01,250\nपहली लाइन"))
        assertTrue(srt.contains("2\n00:00:01,500 --> 00:00:03,250\nदूसरी लाइन"))

        val vtt = SubtitleStudioLogic.formatWebVtt(cues)
        assertTrue(vtt.startsWith("WEBVTT\n\n"))
        assertTrue(vtt.contains("00:00:00.000 --> 00:00:01.250\nपहली लाइन"))
    }
}
