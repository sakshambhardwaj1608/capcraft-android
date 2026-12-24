package io.github.artcraftandroid.capcraft.ui.editor.panels

import io.github.artcraftandroid.capcraft.ai.JsonCodec
import io.github.artcraftandroid.capcraft.ai.JsonValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhaseFMediaIntelTest {
    private fun solidFrame(w: Int, h: Int, r: Int, g: Int, b: Int): SampleFrame {
        val px = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
        return SampleFrame(w, h, IntArray(w * h) { px })
    }

    private fun checkerboardFrame(w: Int, h: Int): SampleFrame {
        val arr = IntArray(w * h) { idx ->
            val x = idx % w
            val y = idx / w
            if ((x + y) % 2 == 0) 0xFFFFFFFF.toInt() else 0xFF000000.toInt()
        }
        return SampleFrame(w, h, arr)
    }

    private fun gradientFrame(w: Int, h: Int, reverse: Boolean): SampleFrame {
        val arr = IntArray(w * h) { idx ->
            val x = idx % w
            val v = if (reverse) 255 - (x * 255 / w) else (x * 255 / w)
            (0xFF shl 24) or (v shl 16) or (v shl 8) or v
        }
        return SampleFrame(w, h, arr)
    }

    @Test
    fun sharpnessDistinguishesCrispPatternFromFlatBlur() {
        val flat = MediaIntelligenceLogic.analyzeClip("a", "flat", "image", 0L, 1_000_000L, false, 1080, 1920, solidFrame(32, 24, 128, 128, 128))
        val crisp = MediaIntelligenceLogic.analyzeClip("b", "crisp", "image", 0L, 1_000_000L, false, 1080, 1920, checkerboardFrame(32, 24))
        assertTrue(flat.isBlurry)
        assertTrue(crisp.sharpnessScore > flat.sharpnessScore + 40)
        assertTrue(crisp.qualityScore > flat.qualityScore)
    }

    @Test
    fun exposureClassifiesDarkBalancedAndBright() {
        val dark = MediaIntelligenceLogic.analyzeClip("1", "d", "image", 0L, 1L, false, 100, 100, solidFrame(16, 16, 18, 18, 18))
        val mid = MediaIntelligenceLogic.analyzeClip("2", "m", "image", 0L, 1L, false, 100, 100, solidFrame(16, 16, 128, 128, 128))
        val bright = MediaIntelligenceLogic.analyzeClip("3", "b", "image", 0L, 1L, false, 100, 100, solidFrame(16, 16, 245, 245, 245))
        assertEquals("Dark", dark.exposureLabel)
        assertEquals("Balanced", mid.exposureLabel)
        assertEquals("Overexposed", bright.exposureLabel)
    }

    @Test
    fun dHashClustersDuplicatesAndSelectsBestShot() {
        val g1 = MediaIntelligenceLogic.analyzeClip("c1", "grad1", "image", 0L, 1L, false, 1080, 1920, gradientFrame(32, 18, false))
        val g2 = MediaIntelligenceLogic.analyzeClip("c2", "grad2", "image", 1L, 1L, false, 1080, 1920, gradientFrame(32, 18, false))
            .copy(qualityScore = 88)
        val opp = MediaIntelligenceLogic.analyzeClip("c3", "opposite", "image", 2L, 1L, false, 1080, 1920, gradientFrame(32, 18, true))
        assertEquals(0, MediaIntelligenceLogic.hammingDistance(g1.dHash, g2.dHash))
        assertTrue(MediaIntelligenceLogic.hammingDistance(g1.dHash, opp.dHash) > 20)

        val (updated, clusters) = MediaIntelligenceLogic.clusterDuplicates(listOf(g1.copy(qualityScore = 40), g2, opp))
        assertEquals(1, clusters.size)
        assertEquals("c2", clusters[0].bestClipId)
        assertTrue(updated.first { it.clipId == "c2" }.isBestInGroup)
        assertFalse(updated.first { it.clipId == "c1" }.isBestInGroup)
    }

    @Test
    fun smartSearchFiltersByTagAndKeyword() {
        val sharpWarm = MediaIntelligenceLogic.analyzeClip("1", "sunset_beach.jpg", "image", 0L, 1L, false, 1080, 1920, checkerboardFrame(24, 16)).copy(tempLabel = "Warm", sharpnessScore = 85, sharpnessLabel = "Sharp")
        val blurryAudio = MediaIntelligenceLogic.analyzeClip("2", "talk_clip.mp4", "video", 0L, 1L, true, 1920, 1080, solidFrame(24, 16, 20, 20, 20))
        assertEquals(1, MediaIntelligenceLogic.filterClips(listOf(sharpWarm, blurryAudio), "", "Blurry").size)
        assertEquals(1, MediaIntelligenceLogic.filterClips(listOf(sharpWarm, blurryAudio), "", "With Audio").size)
        assertEquals(1, MediaIntelligenceLogic.filterClips(listOf(sharpWarm, blurryAudio), "sunset", "All").size)
    }

    @Test
    fun motionDeltaDetectsSceneChangeBetweenHeadAndTail() {
        val staticVid = MediaIntelligenceLogic.analyzeClip("v1", "s", "video", 0L, 1L, true, 1080, 1920, solidFrame(16, 16, 60, 60, 60), solidFrame(16, 16, 60, 60, 60))
        val cutVid = MediaIntelligenceLogic.analyzeClip("v2", "c", "video", 0L, 1L, true, 1080, 1920, solidFrame(16, 16, 20, 20, 20), solidFrame(16, 16, 220, 220, 220))
        assertEquals("Static", staticVid.motionLabel)
        assertEquals("Scene Cut", cutVid.motionLabel)
    }

    @Test
    fun trackingStabilityDetectsSpikeAndSmoothingBatchReducesJitter() {
        val noisyJson = """
            {
              "id": "txt1",
              "keys": [
                {"property": "offsetX", "at": 0.0, "value": 0.0},
                {"property": "offsetX", "at": 0.5, "value": 0.32},
                {"property": "offsetX", "at": 1.0, "value": 0.04},
                {"property": "offsetY", "at": 0.0, "value": 0.0},
                {"property": "offsetY", "at": 0.5, "value": 0.0},
                {"property": "offsetY", "at": 1.0, "value": 0.0}
              ]
            }
        """.trimIndent()
        val report = MediaIntelligenceLogic.analyzeTrackStability(noisyJson)
        assertEquals(3, report.keyCount)
        assertEquals(100, report.coveragePercent)
        assertTrue(report.jumpSpikeCount >= 1)

        val batch = MediaIntelligenceLogic.buildSmoothTrackBatchJson("txt1", noisyJson)
        assertNotNull(batch)
        val cmds = (JsonCodec.parse(batch!!) as JsonValue.Arr).objList()
        val midX = cmds.first { it.str("op") == "setClipKey" && it.str("property") == "offsetX" && it.num("at") == 0.5 }.num("value")!!
        assertTrue(midX < 0.32 && midX > 0.04) // (0 + 0.64 + 0.04)/4 = 0.17
    }
}
