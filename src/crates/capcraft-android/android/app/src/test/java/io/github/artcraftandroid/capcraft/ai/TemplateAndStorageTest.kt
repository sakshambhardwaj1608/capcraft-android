package io.github.artcraftandroid.capcraft.ai

import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class TemplateAndStorageTest {
    @Test
    fun validAiTemplateInMarkdownFenceConvertsToPortableBundle() {
        val aiReply = """
            Here is your template:
            ```json
            {
              "schema_version": 1,
              "template_id": "dec_love",
              "template_name": "December <script>alert(1)</script> Memories",
              "category": "Romantic",
              "description": "Warm vertical couple reel",
              "aspect_ratio": "9:16",
              "filter_id": "concat.daydream",
              "clips": [
                { "name": "Opening", "kind": "image", "duration_ms": 2500, "transition_in": null },
                { "name": "Memory 2", "kind": "image", "duration_ms": 2500, "transition_in": "concat.blur-dissolve", "transition_duration_ms": 600 }
              ],
              "text_layers": [
                { "content": "Dec 2026", "start_ms": 200, "duration_ms": 2000, "animation": "fade", "align": "center" }
              ],
              "audio": [{ "mood": "Warm piano", "placeholder": true }],
              "export_settings": { "resolution": "1080p", "fps": 30 }
            }
            ```
        """.trimIndent()

        val result = TemplateSchemaEngine.validateAndConvert(aiReply)
        assertTrue("Expected valid template, got: ${result.errors}", result.valid)
        assertNotNull(result.capcraftPortableJson)
        val draft = result.draft!!
        assertFalse(draft.templateName.contains("<script>"))
        assertEquals(1080, draft.width)
        assertEquals(1920, draft.height)
        assertEquals(5000L, draft.durationMs)
        assertTrue(draft.includeMusicPlaceholder)

        // Verify exact PortableTemplate JSON structure consumed by Rust `import_template_bundle`.
        val portable = JsonCodec.parseObject(result.capcraftPortableJson!!)
        assertEquals("capcraft-template", portable.str("format"))
        assertEquals(1, portable.int("version"))
        val doc = portable.obj("document")!!
        assertEquals("0.1.0", doc.str("concat"))
        val clips = doc.arr("clips")!!.objList()
        assertEquals("concat.blur-dissolve", clips[1].obj("transitionIn")?.str("id"))
    }

    @Test
    fun templateEngineRejectsUnsupportedEffectsBadVersionAndMalformedJson() {
        val badEffect = """
            {
              "schema_version": 1,
              "template_name": "Unsafe",
              "aspect_ratio": "9:16",
              "filter_id": "evil.exec",
              "clips": [{ "kind": "image", "duration_ms": 2000, "transition_in": "fake.wipe" }],
              "export_settings": { "resolution": "1080p", "fps": 30 }
            }
        """.trimIndent()
        val r1 = TemplateSchemaEngine.validateAndConvert(badEffect)
        assertFalse(r1.valid)
        assertTrue(r1.errors.any { it.contains("evil.exec") })
        assertTrue(r1.errors.any { it.contains("fake.wipe") })

        val badVer = """{"schema_version":99,"clips":[{"kind":"image","duration_ms":1000}]}"""
        assertFalse(TemplateSchemaEngine.validateAndConvert(badVer).valid)

        val broken = """{"schema_version":1,"clips":["""
        assertFalse(TemplateSchemaEngine.validateAndConvert(broken).valid)

        // > 100 placeholders rejected
        val tooMany = (1..101).joinToString(",") { """{"kind":"image","duration_ms":1000}""" }
        val rMany = TemplateSchemaEngine.validateAndConvert("""{"schema_version":1,"clips":[$tooMany]}""")
        assertFalse(rMany.valid)
        assertTrue(rMany.errors.any { it.contains("100") })
    }

    @Test
    fun imageAnalysisParserBuildsStructuredFieldsAndTemplatePrompt() {
        val raw = """
            {
              "main_subject": "Couple at sunset beach",
              "color_palette": ["#F4A261", "#264653"],
              "mood": "Romantic warm",
              "recommended_aspect_ratio": "9:16",
              "suggested_filter_id": "capcraft.warm",
              "transition_suggestions": ["concat.blur-dissolve"],
              "timeline_duration_sec": 30,
              "editing_instructions": ["Trim to beat", "Add fade title"]
            }
        """.trimIndent()
        val rep = AiPrompts.parseImageAnalysis(raw)
        assertTrue(rep.fields.any { it.first == "Main Subject" && it.second.contains("sunset") })
        assertTrue(rep.suggestedTemplatePrompt.contains("capcraft.warm"))
    }

    @Test
    fun usageTrackerAndResultStorePersistCleanlyOffline() {
        val dir = Files.createTempDirectory("capcraft-ai-test").toFile()
        try {
            val usageFile = dir.resolve("usage.json")
            val tracker = AiUsageTracker(usageFile) { 1000L }
            tracker.recordSuccess(
                AiResponse("ok", ProviderId.GROQ, "llama-3.3-70b", 120L, QuotaSource.PROVIDER_REPORTED, 50, 20, 70),
                AiTaskType.CAPTION,
            )
            tracker.recordSuccess(
                AiResponse("ok2", ProviderId.NVIDIA, "nim-model", 300L, QuotaSource.LOCALLY_ESTIMATED, null, null, 85),
                AiTaskType.SCRIPT,
            )
            tracker.recordFallback(ProviderId.NVIDIA, ProviderId.GEMINI, AiTaskType.SCRIPT, "Timeout")
            tracker.setPreferredProvider(ProviderId.GEMINI)

            val reloaded = AiUsageTracker(usageFile)
            val snap = reloaded.snapshot()
            assertEquals(ProviderId.GEMINI, snap.preferredProvider)
            assertEquals(70L, snap.statsByProvider[ProviderId.GROQ]?.providerReportedTokens)
            assertEquals(85L, snap.statsByProvider[ProviderId.NVIDIA]?.locallyEstimatedTokens)
            assertEquals(1, snap.fallbackHistory.size)

            val resFile = dir.resolve("results.json")
            val store = AiResultStore(resFile) { 2000L }
            val saved = store.save("caption", "Dec Reel", "prompt", "line 1\nline 2", "hinglish", "groq", "llama-3.3")
            store.updateContent(saved.id, "Dec Reel v2", "updated text")
            val storeReloaded = AiResultStore(resFile)
            val hit = storeReloaded.list(taskFilter = "caption", query = "updated")
            assertEquals(1, hit.size)
            assertEquals("Dec Reel v2", hit.first().title)
            storeReloaded.delete(saved.id)
            assertTrue(storeReloaded.list().isEmpty())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun jsonCodecHandlesUnicodeEscapesAndRejectsExcessiveDepth() {
        val obj = JsonCodec.parseObject("""{"msg":"नमस्ते \"Pro\"\n","n":42.5,"ok":true,"nil":null}""")
        assertEquals("नमस्ते \"Pro\"\n", obj.str("msg"))
        assertEquals(42.5, obj.num("n")!!, 0.0001)
        assertTrue(obj.bool("ok") == true)
        assertTrue(obj.isNull("nil"))

        val deep = "[".repeat(80) + "]".repeat(80)
        try {
            JsonCodec.parse(deep)
            fail("Expected JsonParseException on deep nesting")
        } catch (_: JsonParseException) {
            // expected
        }
    }
}
