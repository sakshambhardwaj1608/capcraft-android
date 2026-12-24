package io.github.artcraftandroid.capcraft.ui.editor.panels

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.ui.unit.sp
import io.github.artcraftandroid.capcraft.engine.Threads
import io.github.artcraftandroid.capcraft.engine.userMessage
import io.github.artcraftandroid.capcraft.ui.Palette
import io.github.artcraftandroid.capcraft.ui.Type
import io.github.artcraftandroid.capcraft.ui.editor.EditorViewModel
import io.github.artcraftandroid.capcraft.ui.editor.Panel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Phase G — Advanced Subtitle & Text Studio.
 * - Hindi / Hinglish (`Noto Sans Devanagari` embedded in `concat-text`) & Karaoke templates
 * - One-undo Karaoke word-chunk splitter
 * - Speaker label tagging & safe-area vertical positioning
 * - Real UTF-8 SRT and WebVTT export
 */
@Composable
fun SubtitleStudioPanel(vm: EditorViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by remember { mutableIntStateOf(0) }
    var wordsPerChunk by remember { mutableIntStateOf(2) }
    var speakerInput by remember { mutableStateOf("") }
    var pendingExportText by remember { mutableStateOf<String?>(null) }

    val selectedText = vm.selectedClip?.takeIf { it.kind == "text" }

    val captionIds = remember(vm.timeline?.revision) {
        runCatching { vm.session?.extra("capcraftCaptions")?.takeIf { it.isNotBlank() }?.let(::JSONArray) }
            .getOrNull()
            ?.let { arr -> (0 until arr.length()).map { arr.optString(it) } }
            ?.filter { vm.clipJson(it) != null }
            .orEmpty()
    }

    fun targetIds(): List<String> = when {
        captionIds.isNotEmpty() -> captionIds
        selectedText != null -> listOf(selectedText.id)
        else -> emptyList()
    }

    fun collectCues(): List<SubtitleCue> {
        val ids = targetIds()
        if (ids.isEmpty()) return emptyList()
        val allClips = vm.timeline?.rows.orEmpty().flatMap { it.clips }.associateBy { it.id }
        return ids.mapNotNull { id ->
            val clip = allClips[id] ?: return@mapNotNull null
            val content = vm.clipJson(id)?.optJSONObject("text")?.optString("content").orEmpty()
            if (content.isBlank()) return@mapNotNull null
            SubtitleCue(clip.startUs, clip.startUs + clip.durationUs, content)
        }.sortedBy { it.startUs }
    }

    fun writeExportUri(uri: Uri) {
        val text = pendingExportText ?: return
        pendingExportText = null
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri, "wt")?.use { out ->
                        out.write(text.toByteArray(Charsets.UTF_8))
                    } ?: error("Could not open output file.")
                }
            }
            res.onSuccess { vm.message = "Subtitles exported" }
                .onFailure { vm.message = it.userMessage }
        }
    }

    val srtLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/x-subrip")) { uri ->
        uri?.let(::writeExportUri)
    }
    val vttLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/vtt")) { uri ->
        uri?.let(::writeExportUri)
    }

    fun applyPreset(preset: SubtitlePreset) {
        val ids = targetIds()
        if (ids.isEmpty()) {
            vm.message = "Add captions or select a text clip first"
            return
        }
        if (ids.any { vm.isClipLocked(it) }) {
            vm.message = "Track is locked — unlock it in Tracks first"
            return
        }
        val batch = JSONArray()
        ids.forEach { id ->
            val text = vm.clipJson(id)?.optJSONObject("text") ?: return@forEach
            text.put("color", preset.color)
            if (preset.strokeColor != null) {
                text.put("strokeWidth", preset.strokeWidth)
                text.put("strokeColor", preset.strokeColor)
            } else {
                text.put("strokeWidth", 0.0)
            }
            text.put("background", preset.plateColor)
            text.put("shadow", preset.shadow)
            text.put("fontFamily", preset.fontFamily)
            text.put("fontWeight", preset.fontWeight)
            batch.put(JSONObject().put("op", "updateClip").put("clipId", id).put("patch", JSONObject().put("text", text)))
        }
        if (batch.length() > 0) {
            vm.edit { applyBatch(batch.toString()) }
            vm.message = "Applied \"${preset.name}\" to ${batch.length()} clip(s)"
        }
    }

    fun applyPosition(pos: CaptionPositionPreset) {
        val ids = targetIds()
        if (ids.isEmpty()) {
            vm.message = "Add captions or select a text clip first"
            return
        }
        if (ids.any { vm.isClipLocked(it) }) {
            vm.message = "Track is locked — unlock it in Tracks first"
            return
        }
        val batch = JSONArray()
        ids.forEach { id ->
            batch.put(
                JSONObject()
                    .put("op", "setClipTransform")
                    .put("clipId", id)
                    .put("offsetX", 0.0)
                    .put("offsetY", pos.offsetY),
            )
        }
        vm.edit { applyBatch(batch.toString()) }
        vm.message = "Moved ${ids.size} clip(s) to ${pos.label}"
    }

    fun applySpeaker(remove: Boolean) {
        val clip = selectedText
        if (clip == null) {
            vm.message = "Select a text or caption clip first"
            return
        }
        if (vm.isClipLocked(clip.id)) {
            vm.message = "Track is locked — unlock it in Tracks first"
            return
        }
        val text = vm.clipJson(clip.id)?.optJSONObject("text") ?: return
        val current = text.optString("content")
        val next = if (remove) {
            SubtitleStudioLogic.stripSpeakerPrefix(current)
        } else {
            if (speakerInput.isBlank()) {
                vm.message = "Enter a speaker name first"
                return
            }
            SubtitleStudioLogic.applySpeakerPrefix(current, speakerInput)
        }
        text.put("content", next)
        vm.edit { apply(JSONObject().put("op", "updateClip").put("clipId", clip.id).put("patch", JSONObject().put("text", text)).toString(), null) }
        vm.message = if (remove) "Speaker tag removed" else "Speaker tag applied"
    }

    fun runKaraokeSplit() {
        val clip = selectedText
        val session = vm.session
        if (clip == null || session == null) {
            vm.message = "Select a caption or text clip first"
            return
        }
        if (vm.isClipLocked(clip.id)) {
            vm.message = "Track is locked — unlock it in Tracks first"
            return
        }
        val row = vm.rowOf(clip.id) ?: return
        val origTextObj = vm.clipJson(clip.id)?.optJSONObject("text") ?: return
        val chunks = SubtitleStudioLogic.splitIntoKaraokeChunks(
            text = origTextObj.optString("content"),
            startUs = clip.startUs,
            durationUs = clip.durationUs,
            wordsPerChunk = wordsPerChunk,
        )
        if (chunks.size < 2) {
            vm.message = "Need more words to split into $wordsPerChunk-word chunks"
            return
        }
        scope.launch {
            val result = withContext(Threads.commands) {
                runCatching {
                    val gesture = "karaoke-${System.currentTimeMillis()}"
                    try {
                        // Cut from last boundary to first so the original clipId holds all remaining text.
                        for (i in chunks.lastIndex downTo 1) {
                            val cutSec = chunks[i].startUs / 1_000_000.0
                            val splitCmd = JSONObject()
                                .put("op", "splitClips")
                                .put("clipIds", JSONArray().put(clip.id))
                                .put("time", cutSec)
                            session.apply(splitCmd.toString(), gesture)
                        }
                        val after = session.view()
                        val trackRow = after.rows.firstOrNull { it.trackId == row.trackId }
                        val pieces = trackRow?.clips.orEmpty()
                            .filter { it.startUs >= clip.startUs - 5_000L && it.startUs < clip.startUs + clip.durationUs - 5_000L }
                            .sortedBy { it.startUs }
                        pieces.zip(chunks).forEach { (piece, chunk) ->
                            val tJson = JSONObject(origTextObj.toString()).put("content", chunk.text)
                            val upd = JSONObject()
                                .put("op", "updateClip")
                                .put("clipId", piece.id)
                                .put("patch", JSONObject().put("text", tJson))
                            session.apply(upd.toString(), gesture)
                        }
                        // Preserve caption list membership if the original clip was registered as a caption.
                        if (captionIds.contains(clip.id)) {
                            val updatedCaps = (captionIds - clip.id) + pieces.map { it.id }
                            session.apply(
                                JSONObject()
                                    .put("op", "setTimelineExtra")
                                    .put("key", "capcraftCaptions")
                                    .put("value", JSONArray(updatedCaps))
                                    .toString(),
                                gesture,
                            )
                        }
                        session.view()
                    } finally {
                        session.endGesture()
                    }
                }
            }
            result.onSuccess { view ->
                vm.applyView(view)
                vm.message = "Split into ${chunks.size} karaoke chunks (1 undo step)"
            }.onFailure { err ->
                vm.message = err.userMessage
            }
        }
    }

    PanelFrame("Subtitle Studio", vm, height = 325.dp, titleOnTop = true) {
        Column(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 12.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                SubTabChip("Templates", tab == 0, Modifier.weight(1f)) { tab = 0 }
                SubTabChip("Karaoke", tab == 1, Modifier.weight(1f)) { tab = 1 }
                SubTabChip("Position", tab == 2, Modifier.weight(1f)) { tab = 2 }
                SubTabChip("Export", tab == 3, Modifier.weight(1f)) { tab = 3 }
            }
            Spacer(Modifier.height(8.dp))

            Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())) {
                when (tab) {
                    0 -> {
                        val count = targetIds().size
                        Text(
                            if (count > 0) "Applies to $count caption/text clip(s) in 1 undo step. Uses embedded Noto Sans Devanagari for Hindi."
                            else "Add captions first (Auto Captions / Enter Captions) or select a text clip.",
                            style = Type.Tiny,
                        )
                        Spacer(Modifier.height(8.dp))
                        SubtitleStudioLogic.PRESETS.chunked(2).forEach { pair ->
                            Row(
                                Modifier.fillMaxWidth().padding(bottom = 8.dp),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                pair.forEach { preset ->
                                    Column(
                                        Modifier.weight(1f)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(Palette.Card)
                                            .border(1.dp, Palette.Divider, RoundedCornerShape(10.dp))
                                            .clickable { applyPreset(preset) }
                                            .padding(10.dp),
                                        verticalArrangement = Arrangement.spacedBy(4.dp),
                                    ) {
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                            Text(preset.name, style = Type.Small.copy(color = Palette.Text, fontWeight = FontWeight.Bold))
                                            Text(preset.badge, style = Type.Tiny.copy(color = Palette.Accent))
                                        }
                                        val fillCol = runCatching { Color(android.graphics.Color.parseColor(preset.color)) }.getOrDefault(Color.White)
                                        val bgCol = if (preset.plateColor.isNotEmpty()) {
                                            runCatching { Color(android.graphics.Color.parseColor(preset.plateColor)) }.getOrDefault(Color.Transparent)
                                        } else Color.Transparent
                                        Box(
                                            Modifier.clip(RoundedCornerShape(4.dp)).background(bgCol)
                                                .padding(horizontal = 6.dp, vertical = 2.dp),
                                        ) {
                                            Text(
                                                preset.sampleText,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight(preset.fontWeight),
                                                color = fillCol,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                }
                                if (pair.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            SubBtn("Auto Captions", Modifier.weight(1f)) { vm.panel = Panel.Captions }
                            SubBtn("Enter Text", Modifier.weight(1f)) { vm.panel = Panel.EnterCaptions }
                        }
                    }

                    1 -> {
                        Column(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Palette.Card)
                                .border(1.dp, Palette.Divider, RoundedCornerShape(10.dp)).padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text("Karaoke Word-Chunk Splitter", style = Type.BodyStrong)
                            Text(
                                "Splits the selected text or caption clip into fast short-form chunks with proportional timing (exact start/end conserved, 1 undo step).",
                                style = Type.Tiny,
                            )
                            Text("Words per chunk: $wordsPerChunk", style = Type.Small.copy(color = Palette.Text))
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                (1..4).forEach { w ->
                                    SubTabChip("$w word${if (w > 1) "s" else ""}", wordsPerChunk == w, Modifier.weight(1f)) {
                                        wordsPerChunk = w
                                    }
                                }
                            }
                            SubBtn(
                                if (selectedText != null) "Split Selected Caption" else "Select a caption clip first",
                                Modifier.fillMaxWidth(),
                                accent = selectedText != null,
                            ) { runKaraokeSplit() }
                        }
                        Spacer(Modifier.height(10.dp))
                        Column(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Palette.Card)
                                .border(1.dp, Palette.Divider, RoundedCornerShape(10.dp)).padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text("Speaker Label Prefix", style = Type.BodyStrong)
                            Row(
                                Modifier.fillMaxWidth().height(36.dp).clip(RoundedCornerShape(8.dp))
                                    .background(Palette.Black).border(1.dp, Palette.Divider, RoundedCornerShape(8.dp))
                                    .padding(horizontal = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                BasicTextField(
                                    value = speakerInput,
                                    onValueChange = { speakerInput = it.take(24) },
                                    singleLine = true,
                                    textStyle = Type.Small.copy(color = Palette.Text),
                                    cursorBrush = SolidColor(Palette.Accent),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                SubBtn("Tag [Speaker]", Modifier.weight(1f), accent = selectedText != null) { applySpeaker(remove = false) }
                                SubBtn("Strip Tag", Modifier.weight(1f)) { applySpeaker(remove = true) }
                            }
                        }
                    }

                    2 -> {
                        Text("Safe-Area Caption Placement (${targetIds().size} clip(s))", style = Type.BodyStrong)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "\"Reels Safe\" keeps captions clear of bottom descriptions and right-hand icons on 9:16 social players.",
                            style = Type.Tiny,
                        )
                        Spacer(Modifier.height(10.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            CaptionPositionPreset.entries.forEach { pos ->
                                Row(
                                    Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                                        .background(Palette.Card).border(1.dp, Palette.Divider, RoundedCornerShape(8.dp))
                                        .clickable { applyPosition(pos) }
                                        .padding(horizontal = 12.dp, vertical = 10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(pos.label, style = Type.Small.copy(color = Palette.Text, fontWeight = FontWeight.SemiBold))
                                    Text("offsetY = ${pos.offsetY}", style = Type.Tiny.copy(color = Palette.Accent))
                                }
                            }
                        }
                    }

                    else -> {
                        val cues = remember(vm.timeline?.revision, selectedText?.id) { collectCues() }
                        Column(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Palette.Card)
                                .border(1.dp, Palette.Divider, RoundedCornerShape(10.dp)).padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text("Export Editable Subtitles", style = Type.BodyStrong)
                            Text(
                                if (cues.isNotEmpty()) "${cues.size} cue(s) ready for UTF-8 export (Hindi/Devanagari preserved)."
                                else "No captions or selected text clips found.",
                                style = Type.Tiny,
                            )
                            val stamp = remember { SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                SubBtn("Export .SRT", Modifier.weight(1f), accent = cues.isNotEmpty()) {
                                    if (cues.isEmpty()) {
                                        vm.message = "Add captions first"
                                    } else {
                                        pendingExportText = SubtitleStudioLogic.formatSrt(cues)
                                        srtLauncher.launch("CapCraft_$stamp.srt")
                                    }
                                }
                                SubBtn("Export .VTT", Modifier.weight(1f), accent = cues.isNotEmpty()) {
                                    if (cues.isEmpty()) {
                                        vm.message = "Add captions first"
                                    } else {
                                        pendingExportText = SubtitleStudioLogic.formatWebVtt(cues)
                                        vttLauncher.launch("CapCraft_$stamp.vtt")
                                    }
                                }
                            }
                            if (cues.isNotEmpty()) {
                                val preview = remember(cues) { SubtitleStudioLogic.formatWebVtt(cues.take(3)) }
                                Box(
                                    Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(Palette.Black)
                                        .padding(8.dp).horizontalScroll(rememberScrollState()),
                                ) {
                                    Text(preview, style = Type.Tiny.copy(color = Color(0xFF93C5FD)))
                                }
                            }
                            SubBtn("Batch Edit Words", Modifier.fillMaxWidth()) { vm.panel = Panel.BatchEdit }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SubTabChip(label: String, active: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier.height(30.dp).clip(RoundedCornerShape(7.dp))
            .background(if (active) Palette.Accent else Palette.Card)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            color = if (active) Palette.OnAccent else Palette.DockText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
    }
}

@Composable
private fun SubBtn(label: String, modifier: Modifier = Modifier, accent: Boolean = false, onClick: () -> Unit) {
    Box(
        modifier.height(36.dp).clip(RoundedCornerShape(8.dp))
            .background(if (accent) Palette.Accent else Palette.Card)
            .border(1.dp, if (accent) Palette.Accent else Palette.Divider, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            color = if (accent) Palette.OnAccent else Palette.DockText,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
