package io.github.artcraftandroid.capcraft.ui.editor.panels

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.artcraftandroid.capcraft.ai.AiMessage
import io.github.artcraftandroid.capcraft.ai.AiRequest
import io.github.artcraftandroid.capcraft.ai.AiStudioManager
import io.github.artcraftandroid.capcraft.ai.AiTaskType
import io.github.artcraftandroid.capcraft.core.RowKind
import io.github.artcraftandroid.capcraft.engine.Threads
import io.github.artcraftandroid.capcraft.engine.userMessage
import io.github.artcraftandroid.capcraft.ui.Palette
import io.github.artcraftandroid.capcraft.ui.Type
import io.github.artcraftandroid.capcraft.ui.editor.EditorViewModel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** In-memory session command history for AI Director / Edit by Text. */
private object AiDirectorHistory {
    val entries = mutableStateListOf<DirectorHistoryEntry>()
}

/**
 * Phase E — AI Director & Edit by Text workspace.
 * Every plan (offline rule planner OR optional BYOK cloud AI) is strictly allowlist-validated,
 * previewed step-by-step, requires explicit user approval before modifying the timeline,
 * never executes arbitrary LLM code, and preserves full undo/redo.
 */
@Composable
fun AiDirectorPanel(vm: EditorViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by remember { mutableIntStateOf(0) }
    var prompt by remember { mutableStateOf("") }
    var brief by remember { mutableStateOf("") }
    var pendingPlan by remember { mutableStateOf<DirectorPlan?>(null) }
    var planningCloud by remember { mutableStateOf(false) }

    fun snapshotContext(): DirectorContext {
        val tl = vm.timeline
        val clips = tl?.rows.orEmpty().flatMap { row ->
            row.clips.map { c ->
                DirectorClipSummary(
                    id = c.id,
                    kind = c.kind,
                    name = c.name.ifBlank { c.kind },
                    trackId = c.trackId,
                    isMain = row.kind == RowKind.MAIN,
                    locked = vm.isClipLocked(c.id),
                    mutedTrack = row.muted,
                    audible = c.audible,
                    muted = c.muted,
                    startUs = c.startUs,
                    durationUs = c.durationUs,
                    volume = c.volume,
                    json = c.json,
                )
            }
        }
        return DirectorContext(
            canvasWidth = tl?.width?.toInt() ?: 1080,
            canvasHeight = tl?.height?.toInt() ?: 1920,
            playheadUs = vm.playhead,
            selectedClipId = vm.selected,
            clips = clips,
        )
    }

    fun executeApprovedPlan(plan: DirectorPlan) {
        pendingPlan = null
        scope.launch {
            var appliedCount = 0
            var failedMsg: String? = null
            if (plan.commands.isNotEmpty()) {
                vm.busy = "Applying AI plan..."
                val batchJson = plan.toBatchJson()
                val res = withContext(Threads.commands) { runCatching { vm.session?.applyBatch(batchJson) } }
                vm.busy = null
                res.getOrNull()?.let {
                    vm.applyView(it)
                    appliedCount += plan.commands.size
                } ?: run { failedMsg = res.exceptionOrNull()?.userMessage ?: "Batch apply failed" }
            }

            if (failedMsg == null) {
                plan.sessionActions.forEach { action ->
                    when (action) {
                        is DirectorSessionAction.SetCanvas -> {
                            val r = withContext(Threads.commands) {
                                runCatching { vm.session?.setCanvas(action.width.toUInt(), action.height.toUInt()) }
                            }
                            r.getOrNull()?.let { vm.applyView(it); appliedCount++ }
                                ?: run { failedMsg = r.exceptionOrNull()?.userMessage }
                        }
                        is DirectorSessionAction.AddTitle -> {
                            val style = JSONObject().put("text", action.text).put("fontSize", 54.0).put("color", "#FFFFFF")
                            vm.addText(style, action.durationUs)
                            appliedCount++
                        }
                        is DirectorSessionAction.RemovePauses -> {
                            vm.busy = "Removing silent pauses..."
                            val r = withContext(Threads.commands) {
                                runCatching { vm.session?.removePauses(action.shortestUs, emptyList()) }
                            }
                            vm.busy = null
                            r.getOrNull()?.let { vm.applyView(it.view); appliedCount++ }
                                ?: run { failedMsg = r.exceptionOrNull()?.userMessage }
                        }
                    }
                }
            }

            if (appliedCount > 0) {
                AiDirectorHistory.entries.add(
                    0,
                    DirectorHistoryEntry(
                        prompt = plan.prompt,
                        title = plan.title,
                        sourceLabel = plan.sourceLabel,
                        appliedOps = appliedCount,
                        timestampMs = System.currentTimeMillis(),
                    ),
                )
                if (AiDirectorHistory.entries.size > 30) {
                    AiDirectorHistory.entries.removeAt(AiDirectorHistory.entries.lastIndex)
                }
            }
            vm.message = when {
                failedMsg != null && appliedCount == 0 -> "Plan failed: $failedMsg"
                failedMsg != null -> "Applied $appliedCount edit(s); warning: $failedMsg"
                appliedCount > 0 -> "Applied $appliedCount edit(s) (Undoable)"
                else -> "Nothing applied"
            }
        }
    }

    PanelFrame("AI Director", vm, height = 435.dp) {
        Column(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val preview = pendingPlan
            if (preview != null) {
                PlanPreviewApprovalView(
                    plan = preview,
                    modifier = Modifier.fillMaxWidth().weight(1f),
                    onApprove = { executeApprovedPlan(preview) },
                    onCancel = { pendingPlan = null },
                )
                return@Column
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("Edit by Text", "AI Director", "History (${AiDirectorHistory.entries.size})").forEachIndexed { i, label ->
                    StudioPill(label, tab == i, Modifier.weight(1f)) { tab = i }
                }
            }

            Box(Modifier.fillMaxWidth().weight(1f)) {
                when (tab) {
                    0 -> Column(
                        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            "Describe an edit in English, Hindi, or Hinglish. Every plan is previewed before applying.",
                            style = Type.Tiny,
                        )
                        DirectorTextInput(
                            value = prompt,
                            placeholder = "e.g., Make this video more cinematic with Hindi title",
                            onChange = { prompt = it },
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            StudioPill("Plan Offline", true, Modifier.weight(1f)) {
                                pendingPlan = AiDirectorLogic.planFromPromptOffline(prompt, snapshotContext())
                            }
                            StudioPill(
                                if (planningCloud) "Thinking..." else "Plan w/ Cloud AI",
                                false,
                                Modifier.weight(1f),
                            ) {
                                if (planningCloud) return@StudioPill
                                if (prompt.isBlank()) {
                                    vm.message = "Enter an editing instruction first"
                                    return@StudioPill
                                }
                                AiStudioManager.ensureInitialized(context)
                                if (!AiStudioManager.usageSnapshot.cloudAiEnabled) {
                                    vm.message = "Cloud AI is disabled — use Plan Offline or enable it in AI Studio."
                                    return@StudioPill
                                }
                                planningCloud = true
                                val ctx = snapshotContext()
                                scope.launch {
                                    val req = AiRequest(
                                        task = AiTaskType.TEMPLATE_GENERATION,
                                        messages = listOf(AiMessage("user", AiDirectorLogic.buildCloudDirectorPrompt(prompt, ctx))),
                                        systemPrompt = "Return strictly valid JSON following the CapCraft Pro allowlist schema. Never output code.",
                                        requireJson = true,
                                        consentConfirmed = true,
                                    )
                                    val res = AiStudioManager.sendRequest(req)
                                    planningCloud = false
                                    res.onSuccess { reply ->
                                        pendingPlan = AiDirectorLogic.validateCloudPlanJson(
                                            rawResponse = reply.text,
                                            prompt = prompt,
                                            sourceLabel = "Cloud AI (${reply.providerId.shortName} · ${reply.modelId})",
                                            ctx = ctx,
                                        )
                                    }.onFailure { err ->
                                        vm.message = "Cloud AI unavailable: ${err.userMessage} — try Plan Offline."
                                    }
                                }
                            }
                        }

                        Text("Quick Commands", style = Type.Small.copy(color = Palette.Text, fontWeight = FontWeight.SemiBold))
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            AiDirectorLogic.QUICK_PROMPTS.forEach { chip ->
                                StudioPill(chip, false) {
                                    prompt = chip
                                    pendingPlan = AiDirectorLogic.planFromPromptOffline(chip, snapshotContext())
                                }
                            }
                        }

                        Text(
                            "Safety: AI responses are strictly validated against allowlisted timeline commands. Zero arbitrary code execution; locked tracks are skipped.",
                            style = Type.Tiny,
                        )
                    }

                    1 -> Column(
                        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        DirectorTextInput(
                            value = brief,
                            placeholder = "Optional title or note (e.g., \"December 2026 Wedding\" Hindi)",
                            onChange = { brief = it },
                        )
                        Text("Pick a Creative Direction (10)", style = Type.Small.copy(color = Palette.Text, fontWeight = FontWeight.SemiBold))
                        DirectorStyle.entries.chunked(2).forEach { pair ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                pair.forEach { style ->
                                    Column(
                                        Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(Palette.Card)
                                            .border(1.dp, Palette.Divider, RoundedCornerShape(10.dp))
                                            .clickable { pendingPlan = AiDirectorLogic.planForStyle(style, brief, snapshotContext()) }
                                            .padding(10.dp),
                                        verticalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        Text(style.title, style = Type.Small.copy(color = Palette.Text, fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(style.subtitle, style = Type.Tiny, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                                if (pair.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }

                    else -> Column(
                        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        StudioPill("Undo Last Edit", false, Modifier.fillMaxWidth()) { vm.edit { undo() } }
                        if (AiDirectorHistory.entries.isEmpty()) {
                            Text("No AI Director edits applied yet in this session.", style = Type.Tiny)
                        } else {
                            AiDirectorHistory.entries.forEach { entry ->
                                Column(
                                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Palette.Card)
                                        .border(1.dp, Palette.Divider, RoundedCornerShape(10.dp)).padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    Text("${entry.title} (${entry.appliedOps} op(s))", style = Type.Small.copy(color = Palette.Text, fontWeight = FontWeight.SemiBold))
                                    Text(entry.sourceLabel, style = Type.Tiny.copy(color = Palette.Accent))
                                    Text(entry.prompt, style = Type.Tiny, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlanPreviewApprovalView(
    plan: DirectorPlan,
    modifier: Modifier,
    onApprove: () -> Unit,
    onCancel: () -> Unit,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(plan.title, style = Type.BodyStrong)
            Text("Source: ${plan.sourceLabel}", style = Type.Tiny.copy(color = Palette.Accent))

            plan.warnings.forEach { w ->
                Text("⚠ $w", style = Type.Tiny.copy(color = Color(0xFFFBBF24)))
            }

            if (plan.storyboardNotes.isNotEmpty()) {
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Palette.Card).padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text("Storyboard Notes", style = Type.Tiny.copy(color = Palette.Text, fontWeight = FontWeight.SemiBold))
                    plan.storyboardNotes.forEach { Text("• $it", style = Type.Tiny) }
                }
            }

            Text("Planned Operations (${plan.commands.size + plan.sessionActions.size})", style = Type.Small.copy(color = Palette.Text, fontWeight = FontWeight.SemiBold))
            if (plan.isEmpty) {
                Text("No runnable operations in this plan.", style = Type.Tiny)
            } else {
                var idx = 1
                plan.sessionActions.forEach { act ->
                    val label = when (act) {
                        is DirectorSessionAction.SetCanvas -> act.label
                        is DirectorSessionAction.AddTitle -> "Add text overlay: \"${act.text}\""
                        is DirectorSessionAction.RemovePauses -> "Detect & remove silent pauses (≥ ${act.shortestUs / 1000} ms)"
                    }
                    Text("${idx++}. $label", style = Type.Tiny.copy(color = Palette.Text))
                }
                plan.commands.forEach { op ->
                    Text("${idx++}. ${op.description}", style = Type.Tiny.copy(color = Palette.Text))
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StudioPill("Cancel", false, Modifier.weight(0.8f), onClick = onCancel)
            if (!plan.isEmpty) {
                StudioPill("Approve & Apply", true, Modifier.weight(1.2f), onClick = onApprove)
            }
        }
    }
}

@Composable
private fun DirectorTextInput(value: String, placeholder: String, onChange: (String) -> Unit) {
    Box(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Palette.Card)
            .border(1.dp, Palette.Divider, RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        if (value.isEmpty()) {
            Text(placeholder, style = Type.Small.copy(color = Palette.TextSecondary))
        }
        BasicTextField(
            value = value,
            onValueChange = onChange,
            textStyle = Type.Small.copy(color = Palette.Text),
            cursorBrush = SolidColor(Palette.Accent),
            maxLines = 3,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
