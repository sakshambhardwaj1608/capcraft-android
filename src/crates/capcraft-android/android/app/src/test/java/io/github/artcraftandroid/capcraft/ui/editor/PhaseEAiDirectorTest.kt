package io.github.artcraftandroid.capcraft.ui.editor.panels

import io.github.artcraftandroid.capcraft.ui.ai.ModelDownloadCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhaseEAiDirectorTest {
    private val sampleCtx = DirectorContext(
        canvasWidth = 1080,
        canvasHeight = 1920,
        playheadUs = 0L,
        selectedClipId = "v1",
        clips = listOf(
            DirectorClipSummary("v1", "video", "clip1.mp4", "t_main", true, false, false, true, false, 0L, 5_000_000L, 1.0, """{"id":"v1","videoEffects":[]}"""),
            DirectorClipSummary("v2", "image", "photo2.jpg", "t_main", true, false, false, false, false, 5_000_000L, 4_000_000L, 0.0, """{"id":"v2","videoEffects":[]}"""),
            DirectorClipSummary("v3", "video", "locked.mp4", "t_lock", false, true, false, true, false, 0L, 3_000_000L, 1.0, """{"id":"v3","videoEffects":[]}"""),
            DirectorClipSummary("m1", "audio", "music.mp3", "t_music", false, false, false, true, false, 0L, 9_000_000L, 0.9, """{"id":"m1"}"""),
        ),
    )

    @Test
    fun offlineWeddingPlanSkipsLockedTrackAndGeneratesGradeMotionTransitionAndHindiTitle() {
        val plan = AiDirectorLogic.planFromPromptOffline(
            "Create a romantic wedding montage with Hindi title",
            sampleCtx,
        )
        assertEquals(DirectorStyle.WEDDING, plan.style)
        assertFalse(plan.isEmpty)
        assertTrue(plan.commands.none { it.commandJson.contains(""""clipId":"v3"""") })
        assertTrue(plan.commands.any { it.commandJson.contains("concat.adjust") })
        assertTrue(plan.commands.any { it.commandJson.contains("concat.dissolve") })
        assertTrue(plan.sessionActions.any { it is DirectorSessionAction.AddTitle })
        assertTrue(plan.warnings.any { it.contains("locked") })
    }

    @Test
    fun offlineSlowMoVerticalSilenceAndDuckingProduceRealActions() {
        val plan = AiDirectorLogic.planFromPromptOffline(
            "Apply slow motion, make music quieter when speaking, remove silent sections, vertical 9:16",
            sampleCtx,
        )
        assertTrue(plan.commands.any { it.commandJson.contains(""""op":"setClipSpeed"""") && it.commandJson.contains("0.5") })
        assertTrue(plan.commands.any { it.commandJson.contains(""""clipId":"m1"""") && it.commandJson.contains("volume") })
        assertTrue(plan.sessionActions.any { it is DirectorSessionAction.SetCanvas && it.width == 1080 && it.height == 1920 })
        assertTrue(plan.sessionActions.any { it is DirectorSessionAction.RemovePauses })
    }

    @Test
    fun cloudValidatorRejectsArbitraryOpsLockedClipsAndForbiddenPatchKeys() {
        val llmOutput = """
            ```json
            {
              "title": "Cloud Test",
              "storyboard_notes": ["Safe edit test"],
              "commands": [
                {"description": "Safe opacity", "op": "updateClip", "clipId": "v1", "patch": {"opacity": 0.85}},
                {"description": "Unsafe shell", "op": "execShell", "clipId": "v1", "cmd": "rm -rf /"},
                {"description": "Locked clip", "op": "setClipSpeed", "clipId": "v3", "speed": 0.5},
                {"description": "Bad patch key", "op": "updateClip", "clipId": "v1", "patch": {"path": "/etc/passwd"}},
                {"description": "Bad transition", "op": "updateClip", "clipId": "v2", "patch": {"transitionIn": {"id": "evil.script"}}}
              ]
            }
            ```
        """.trimIndent()
        val plan = AiDirectorLogic.validateCloudPlanJson(llmOutput, "test", "Cloud AI (Gemini)", sampleCtx)
        assertEquals(1, plan.commands.size)
        assertEquals(4, plan.rejectedCount)
        assertTrue(plan.commands[0].commandJson.contains("0.85"))
        assertTrue(plan.warnings.any { it.contains("4") })
    }

    @Test
    fun cloudValidatorHandlesMalformedJsonGracefully() {
        val plan = AiDirectorLogic.validateCloudPlanJson("not json at all", "test", "Cloud", sampleCtx)
        assertTrue(plan.isEmpty)
        assertEquals(1, plan.rejectedCount)
    }

    @Test
    fun modelDownloadCatalogContainsOnlyHttpsVerifiedHuggingFaceAndUpstreamUrls() {
        assertEquals(5, ModelDownloadCatalog.ENGINE_LINKS.size)
        assertTrue(ModelDownloadCatalog.ENGINE_LINKS.values.all {
            it.directUrl.startsWith("https://") && it.repoUrl.startsWith("https://")
        })
        assertTrue(ModelDownloadCatalog.HUGGING_FACE_HUB.size >= 6)
        assertTrue(ModelDownloadCatalog.HUGGING_FACE_HUB.all {
            it.url.startsWith("https://huggingface.co/")
        })
    }
}
