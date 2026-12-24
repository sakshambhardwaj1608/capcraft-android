package io.github.artcraftandroid.capcraft.ui.editor.panels

import io.github.artcraftandroid.capcraft.ai.JsonCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MotionStudioLogicTest {
    @Test
    fun all13PropertiesMatchConcatProjectNames() {
        assertEquals(13, MotionProperty.entries.size)
        val names = MotionProperty.entries.map { it.engineName }.toSet()
        assertTrue(names.containsAll(setOf("scale", "offsetX", "offsetY", "rotation", "opacity", "volume", "maskX", "maskY", "maskWidth", "maskHeight", "maskRotation", "maskRoundness", "maskFeather")))
    }

    @Test
    fun bezierSolverAndInterpolationProduceSmoothValues() {
        assertEquals(0.0, MotionStudioLogic.evalCubicBezier(EASE_IN_OUT, 0.0), 1e-4)
        assertEquals(1.0, MotionStudioLogic.evalCubicBezier(EASE_IN_OUT, 1.0), 1e-4)
        assertTrue(MotionStudioLogic.evalCubicBezier(EASE_IN, 0.5) < 0.5)
        assertTrue(MotionStudioLogic.evalCubicBezier(EASE_OUT, 0.5) > 0.5)

        val keys = listOf(
            MotionKey("scale", 0.0, 1.0, LINEAR_EASE),
            MotionKey("scale", 1.0, 2.0, LINEAR_EASE),
        )
        assertEquals(1.5, MotionStudioLogic.interpolateAt(keys, "scale", 0.5, 1.0), 1e-3)
        assertEquals(1.0, MotionStudioLogic.interpolateAt(keys, "scale", -0.2, 1.0), 1e-3)
        assertEquals(2.0, MotionStudioLogic.interpolateAt(keys, "scale", 1.5, 1.0), 1e-3)
    }

    @Test
    fun parseClipKeysHandlesLegacyEaseStringsAndArrays() {
        val raw = """
            {
              "id": "c1",
              "keys": [
                {"property":"scale","at":0.0,"value":1.0,"ease":"in"},
                {"property":"scale","at":1.0,"value":1.2,"ease":[0.42,0.0,0.58,1.0]}
              ]
            }
        """.trimIndent()
        val parsed = MotionStudioLogic.parseClipKeys(raw)
        assertEquals(2, parsed.size)
        assertEquals(EASE_IN, parsed[0].ease)
        assertEquals(EASE_IN_OUT, parsed[1].ease)
    }

    @Test
    fun copyPasteAlignEvenlyAndAllPresetsEmitValidCommands() {
        val copied = listOf(MotionKey("scale", 0.1, 1.25, EASE_OUT), MotionKey("opacity", 0.1, 0.8, LINEAR_EASE))
        val pasteJson = MotionStudioLogic.buildPasteBatchJson("c1", copied, 0.75)
        val pasteArr = JsonCodec.parse(pasteJson) as io.github.artcraftandroid.capcraft.ai.JsonValue.Arr
        assertEquals(2, pasteArr.size)
        assertEquals("setClipKey", pasteArr.objList()[0].str("op"))
        assertEquals(0.75, pasteArr.objList()[0].num("at")!!, 1e-6)

        val uneven = listOf(
            MotionKey("scale", 0.05, 1.0),
            MotionKey("scale", 0.10, 1.2),
            MotionKey("scale", 0.90, 1.0),
        )
        val alignedJson = MotionStudioLogic.buildAlignEvenlyBatchJson("c1", uneven, "scale")
        assertNotNull(alignedJson)
        val alignedArr = (JsonCodec.parse(alignedJson!!) as io.github.artcraftandroid.capcraft.ai.JsonValue.Arr).objList()
        assertEquals("clearClipKeys", alignedArr[0].str("op"))
        assertEquals(0.0, alignedArr[1].num("at")!!, 1e-6)
        assertEquals(0.5, alignedArr[2].num("at")!!, 1e-6)
        assertEquals(1.0, alignedArr[3].num("at")!!, 1e-6)

        assertEquals(10, MotionStudioLogic.MOTION_PRESETS.size)
        MotionStudioLogic.MOTION_PRESETS.forEach { preset ->
            val batch = MotionStudioLogic.buildPresetBatchJson("c1", preset)
            val parsed = (JsonCodec.parse(batch) as io.github.artcraftandroid.capcraft.ai.JsonValue.Arr).objList()
            assertTrue("Preset ${preset.id} must emit commands", parsed.isNotEmpty())
        }
    }
}
