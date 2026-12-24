package io.github.artcraftandroid.capcraft.ui.editor.panels

import io.github.artcraftandroid.capcraft.ai.JsonCodec
import io.github.artcraftandroid.capcraft.ai.JsonValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhaseDVfxTest {
    private val sampleClipJson = """
        {
          "id": "v1",
          "videoEffects": [
            {
              "id": "concat.gaussian-blur",
              "params": {"radius": 14},
              "keys": {"radius": [{"at": 0, "value": 4}, {"at": 1, "value": 24}]}
            },
            {
              "id": "concat.glow",
              "params": {"amount": 60},
              "enabled": false
            },
            {
              "id": "concat.film-grain",
              "params": {"amount": 18}
            }
          ]
        }
    """.trimIndent()

    @Test
    fun parseAndSerializePreserveEnabledAndAnimatedKeys() {
        val stack = VfxStudioLogic.parseStack(sampleClipJson)
        assertEquals(3, stack.size)
        assertTrue(stack[0].enabled)
        assertTrue(stack[0].hasAnimatedKeys)
        assertFalse(stack[1].enabled)
        assertEquals(60.0, stack[1].params["amount"]!!, 1e-6)

        val roundTrip = VfxStudioLogic.parseStack("""{"videoEffects": ${VfxStudioLogic.serializeStack(stack)}}""")
        assertEquals(3, roundTrip.size)
        assertTrue(roundTrip[0].hasAnimatedKeys)
        assertFalse(roundTrip[1].enabled)
        assertEquals(18.0, roundTrip[2].params["amount"]!!, 1e-6)
    }

    @Test
    fun toggleBypassPreservesSettingsAndKeys() {
        val stack = VfxStudioLogic.parseStack(sampleClipJson)
        val bypassed = VfxStudioLogic.toggleEnabled(stack, 0)
        assertFalse(bypassed[0].enabled)
        assertEquals(14.0, bypassed[0].params["radius"]!!, 1e-6)
        assertTrue(bypassed[0].hasAnimatedKeys)

        val reEnabled = VfxStudioLogic.toggleEnabled(bypassed, 0)
        assertTrue(reEnabled[0].enabled)

        val raw = (JsonCodec.parse(VfxStudioLogic.serializeStack(bypassed)) as JsonValue.Arr).objList()
        assertEquals(false, raw[0].bool("enabled"))
    }

    @Test
    fun reorderDuplicateResetAndRemoveRespectBounds() {
        val stack = VfxStudioLogic.parseStack(sampleClipJson)
        // Reorder grain up above glow
        val moved = VfxStudioLogic.moveItem(stack, 2, 1)
        assertEquals(listOf("concat.gaussian-blur", "concat.film-grain", "concat.glow"), moved.map { it.id })
        // Out of bounds no-op
        assertEquals(moved, VfxStudioLogic.moveItem(moved, 0, -1))

        // Duplicate preserves params & animated keys
        val duped = VfxStudioLogic.duplicateItem(moved, 0)
        assertEquals(4, duped.size)
        assertEquals("concat.gaussian-blur", duped[1].id)
        assertTrue(duped[1].hasAnimatedKeys)

        // Reset restores catalog defaults and clears animated keys
        val reset = VfxStudioLogic.resetItemParams(duped, 0)
        assertEquals(10.0, reset[0].params["radius"]!!, 1e-6)
        assertFalse(reset[0].hasAnimatedKeys)

        // Remove shrinks cleanly
        val removed = VfxStudioLogic.removeItem(reset, 1)
        assertEquals(3, removed.size)
    }

    @Test
    fun lumaAndChromaKeyersClampValuesAndToggleInvert() {
        var stack = emptyList<VfxStackItem>()
        stack = VfxStudioLogic.upsertKeyerParam(stack, VfxStudioLogic.LUMA_KEY_ID, "threshold", 150.0)
        assertTrue(VfxStudioLogic.isKeyerActive(stack, VfxStudioLogic.LUMA_KEY_ID))
        assertEquals(100.0, VfxStudioLogic.paramOf(stack, VfxStudioLogic.LUMA_KEY_ID, "threshold", 0.0), 1e-6)

        stack = VfxStudioLogic.upsertKeyerParam(stack, VfxStudioLogic.LUMA_KEY_ID, "invert", 1.0)
        assertEquals(1.0, VfxStudioLogic.paramOf(stack, VfxStudioLogic.LUMA_KEY_ID, "invert", 0.0), 1e-6)

        stack = VfxStudioLogic.upsertKeyerParam(stack, VfxStudioLogic.CHROMA_KEY_ID, "similarity", 95.0)
        assertEquals(60.0, VfxStudioLogic.paramOf(stack, VfxStudioLogic.CHROMA_KEY_ID, "similarity", 0.0), 1e-6)

        stack = VfxStudioLogic.upsertEffectEnabled(stack, VfxStudioLogic.CHROMA_KEY_ID, false)
        assertFalse(VfxStudioLogic.isKeyerActive(stack, VfxStudioLogic.CHROMA_KEY_ID))
        // Disabled chroma key retains tuned similarity value
        assertEquals(60.0, VfxStudioLogic.paramOf(stack, VfxStudioLogic.CHROMA_KEY_ID, "similarity", 0.0), 1e-6)
    }

    @Test
    fun curatedCatalogExcludesTransitionsAndMatchesSupportedBlendModes() {
        assertTrue(VfxStudioLogic.VFX_CATALOG.none { it.id.contains("transition") || it.id == "concat.film-burn" || it.id == "concat.light-leak-flash" || it.id == "concat.glitch-warp" })
        assertEquals(14, VfxStudioLogic.BLEND_MODES.size)
        assertEquals("normal", VfxStudioLogic.BLEND_MODES.first().id)
        assertEquals("Color Adjust", VfxStudioLogic.displayName(VfxStudioLogic.ADJUST_ID))
    }
}
