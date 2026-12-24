package io.github.artcraftandroid.capcraft.ui.editor.panels

import io.github.artcraftandroid.capcraft.ai.JsonCodec
import io.github.artcraftandroid.capcraft.ai.JsonValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhaseCStudioTest {
    @Test
    fun colorStudioUpdatesAdjustPackageWhilePreservingOtherEffects() {
        val clipJson = """
            {
              "id": "c1",
              "videoEffects": [
                {"id": "concat.film", "params": {}},
                {"id": "concat.adjust", "params": {"contrast": 10}}
              ]
            }
        """.trimIndent()
        val updated = ColorStudioLogic.updateVideoEffectParamsJson(
            clipJson,
            ColorStudioLogic.ADJUST_PKG,
            mapOf("exposure" to 0.5, "contrast" to 25.0),
        )
        val arr = (JsonCodec.parse(updated) as JsonValue.Arr).objList()
        assertEquals(2, arr.size)
        assertEquals("concat.film", arr[0].str("id"))
        assertEquals(0.5, arr[1].obj("params")?.num("exposure")!!, 1e-6)
        assertEquals(25.0, arr[1].obj("params")?.num("contrast")!!, 1e-6)

        // Reset removes concat.adjust while keeping concat.film
        val reset = ColorStudioLogic.updateVideoEffectParamsJson(clipJson, ColorStudioLogic.ADJUST_PKG, emptyMap())
        val after = (JsonCodec.parse(reset) as JsonValue.Arr).objList()
        assertEquals(1, after.size)
        assertEquals("concat.film", after[0].str("id"))
    }

    @Test
    fun colorAutoBalanceProducesSaneBoundedAdjustments() {
        val darkBlue = ColorStudioLogic.suggestAutoBalanceFromMeanRgb(40.0, 50.0, 90.0)
        assertTrue(darkBlue.exposureEv > 0.0)
        assertTrue(darkBlue.temperatureKelvin > 6500.0) // warms cool shadow cast

        val brightWarm = ColorStudioLogic.suggestAutoBalanceFromMeanRgb(220.0, 180.0, 140.0)
        assertTrue(brightWarm.exposureEv < 0.0)
        assertTrue(brightWarm.temperatureKelvin < 6500.0) // cools warm cast
    }

    @Test
    fun audioStudioPreservesVoiceCharacterAndOrdersLoudnormLast() {
        val clipJson = """
            {
              "id": "a1",
              "filters": [{"id": "concat.radio", "params": {}}]
            }
        """.trimIndent()
        val preset = AudioStudioLogic.MASTERING_PRESETS.first { it.id == "podcast_clean" }
        val json = AudioStudioLogic.applyPresetFiltersJson(clipJson, preset)
        val ids = (JsonCodec.parse(json) as JsonValue.Arr).objList().map { it.str("id") }
        assertTrue("concat.radio" in ids)
        assertTrue("concat.enhance-voice" in ids)
        assertTrue("capcraft.broadcast" in ids)
        assertEquals("concat.loudness", ids.last()) // loudness last after cleanup/EQ
    }

    @Test
    fun autoDuckingMergesCloseSpeechGapsAndGeneratesVolumeKeyframes() {
        val batch = AudioStudioLogic.buildAutoDuckingBatchJson(
            targetClipId = "music1",
            targetStartUs = 0L,
            targetDurationUs = 10_000_000L,
            speechRanges = listOf(
                TimeRangeUs(2_000_000L, 4_000_000L),
                TimeRangeUs(4_300_000L, 6_000_000L), // gap 300ms <= 600ms -> merged!
            ),
            normalVolume = 1.0,
            duckVolume = 0.25,
            rampUs = 300_000L,
        )
        assertNotNull(batch)
        val cmds = (JsonCodec.parse(batch!!) as JsonValue.Arr).objList()
        assertEquals("clearClipKeys", cmds.first().str("op"))
        val duckKeys = cmds.drop(1).filter { it.num("value") == 0.25 }
        assertEquals(2, duckKeys.size) // merged single speech region [2s, 6s]
        assertEquals(0.2, duckKeys[0].num("at")!!, 1e-3)
        assertEquals(0.6, duckKeys[1].num("at")!!, 1e-3)

        // No overlapping speech -> returns null cleanly
        val none = AudioStudioLogic.buildAutoDuckingBatchJson(
            targetClipId = "music1",
            targetStartUs = 0L,
            targetDurationUs = 5_000_000L,
            speechRanges = listOf(TimeRangeUs(9_000_000L, 12_000_000L)),
        )
        assertNull(none)
    }
}
