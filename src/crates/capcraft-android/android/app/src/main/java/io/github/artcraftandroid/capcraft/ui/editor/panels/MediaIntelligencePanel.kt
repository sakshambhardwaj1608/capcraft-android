package io.github.artcraftandroid.capcraft.ui.editor.panels

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.artcraftandroid.capcraft.core.RowKind
import io.github.artcraftandroid.capcraft.ui.Palette
import io.github.artcraftandroid.capcraft.ui.Type
import io.github.artcraftandroid.capcraft.ui.editor.EditorViewModel
import io.github.artcraftandroid.capcraft.ui.editor.Panel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Phase F — Offline Media Intelligence & Tracking QA Studio.
 * Zero cloud uploads: analyzes tiny downsampled `Thumbs.still` frames (`64×36`) locally for
 * sharpness (Laplacian blur), exposure, contrast, perceptual duplicates (`dHash`), motion delta,
 * best-shot ranking, and tracks `(offsetX, offsetY)` stability + undoable smoothing.
 */
@Composable
fun MediaIntelligencePanel(vm: EditorViewModel) {
    val scope = rememberCoroutineScope()
    var tab by remember { mutableIntStateOf(0) }
    var scanning by remember { mutableStateOf(false) }
    var progressText by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<ClipMediaAnalysis>>(emptyList()) }
    var clusters by remember { mutableStateOf<List<DuplicateCluster>>(emptyList()) }

    val visualClips = remember(vm.timeline) {
        vm.timeline?.rows.orEmpty()
            .filter { it.kind == RowKind.MAIN || it.kind == RowKind.OVERLAY }
            .flatMap { it.clips }
            .filter { it.kind == "video" || it.kind == "image" }
    }

    fun runScan() {
        if (scanning) return
        if (visualClips.isEmpty()) {
            vm.message = "Add photos or videos to scan"
            return
        }
        scanning = true
        progressText = "0 / ${visualClips.size}"
        scope.launch {
            val scanned = withContext(Dispatchers.IO) {
                val raw = mutableListOf<ClipMediaAnalysis>()
                visualClips.forEachIndexed { idx, clip ->
                    val headBmp = cutFrame(clip, end = false)
                    val head = headBmp?.let(::toSampleFrame)
                    if (headBmp != null && head != null) {
                        val tail = if (clip.kind == "video") cutFrame(clip, end = true)?.let(::toSampleFrame) else null
                        raw += MediaIntelligenceLogic.analyzeClip(
                            clipId = clip.id,
                            name = clip.name.ifBlank { clip.kind },
                            kind = clip.kind,
                            startUs = clip.startUs,
                            durationUs = clip.durationUs,
                            audible = clip.audible,
                            sourceWidth = headBmp.width.coerceAtLeast(1),
                            sourceHeight = headBmp.height.coerceAtLeast(1),
                            headFrame = head,
                            tailFrame = tail,
                        )
                    }
                    withContext(Dispatchers.Main) { progressText = "${idx + 1} / ${visualClips.size}" }
                }
                MediaIntelligenceLogic.clusterDuplicates(raw)
            }
            results = scanned.first
            clusters = scanned.second
            scanning = false
            val blurry = scanned.first.count { it.isBlurry }
            vm.message = "Scanned ${scanned.first.size} clip(s) · ${scanned.second.size} dup group(s) · $blurry blurry"
        }
    }

    PanelFrame("Media Intelligence", vm, height = 425.dp) {
        Column(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("Quality", "Search", "Track QA", "Story").forEachIndexed { idx, label ->
                    StudioPill(label, tab == idx, Modifier.weight(1f)) { tab = idx }
                }
            }

            Box(Modifier.fillMaxWidth().weight(1f)) {
                when (tab) {
                    0 -> QualityScanTab(
                        scanning = scanning,
                        progressText = progressText,
                        results = results,
                        clipCount = visualClips.size,
                        onScan = ::runScan,
                        onSelectClip = { item ->
                            vm.playhead = item.startUs
                            vm.select(item.clipId)
                            vm.message = "Selected \"${item.name}\" (Score ${item.qualityScore})"
                        },
                    )

                    1 -> DuplicatesAndSearchTab(
                        results = results,
                        clusters = clusters,
                        onScan = ::runScan,
                        onSelectClip = { item ->
                            vm.playhead = item.startUs
                            vm.select(item.clipId)
                        },
                    )

                    2 -> TrackingQaTab(vm)

                    else -> StoryAndOrderTab(
                        results = results,
                        onScan = ::runScan,
                        onSelectClip = { item ->
                            vm.playhead = item.startUs
                            vm.select(item.clipId)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun QualityScanTab(
    scanning: Boolean,
    progressText: String,
    results: List<ClipMediaAnalysis>,
    clipCount: Int,
    onScan: () -> Unit,
    onSelectClip: (ClipMediaAnalysis) -> Unit,
) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            "100% offline local scan on 64×36 thumbnails (Laplacian blur, Rec.709 exposure, contrast, dHash duplicates, motion delta). Zero uploads.",
            style = Type.Tiny,
        )
        StudioPill(
            if (scanning) "Scanning locally… ($progressText)" else "Scan $clipCount Project Clip(s) Offline",
            true,
            Modifier.fillMaxWidth(),
            onClick = onScan,
        )

        if (results.isNotEmpty()) {
            val avg = results.map { it.qualityScore }.average().toInt()
            val blurry = results.count { it.isBlurry }
            val dark = results.count { it.isDark }
            Text("Summary: Avg Quality $avg/100 · $blurry blurry · $dark dark", style = Type.Small.copy(color = Palette.Text, fontWeight = FontWeight.SemiBold))
            results.sortedByDescending { it.qualityScore }.forEach { item ->
                AnalysisCard(item, onClick = { onSelectClip(item) })
            }
        }
    }
}

@Composable
private fun DuplicatesAndSearchTab(
    results: List<ClipMediaAnalysis>,
    clusters: List<DuplicateCluster>,
    onScan: () -> Unit,
    onSelectClip: (ClipMediaAnalysis) -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var activeTag by remember { mutableStateOf("All") }
    val filtered = remember(results, query, activeTag) {
        MediaIntelligenceLogic.filterClips(results, query, activeTag)
    }

    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (results.isEmpty()) {
            StudioPill("Run Offline Scan First", true, Modifier.fillMaxWidth(), onClick = onScan)
            return@Column
        }

        Box(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Palette.Card)
                .border(1.dp, Palette.Divider, RoundedCornerShape(8.dp))
                .padding(horizontal = 10.dp, vertical = 8.dp),
        ) {
            if (query.isEmpty()) Text("Search name, sharp, blurry, dark, warm, portrait…", style = Type.Tiny)
            BasicTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                textStyle = Type.Small.copy(color = Palette.Text),
                cursorBrush = SolidColor(Palette.Accent),
                modifier = Modifier.fillMaxWidth(),
            )
        }

        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("All", "Best Shots", "Blurry", "Dark", "Dynamic", "Portrait", "With Audio", "Duplicates").forEach { tag ->
                StudioPill(tag, activeTag == tag) { activeTag = tag }
            }
        }

        if (clusters.isNotEmpty()) {
            Text("Duplicate Groups Found (${clusters.size})", style = Type.Small.copy(color = Color(0xFFFBBF24), fontWeight = FontWeight.SemiBold))
            clusters.forEach { cluster ->
                val best = cluster.clips.firstOrNull { it.clipId == cluster.bestClipId }
                Column(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Palette.Card)
                        .border(1.dp, Color(0xFFFBBF24).copy(alpha = 0.4f), RoundedCornerShape(10.dp)).padding(8.dp),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text("Group #${cluster.groupId} (${cluster.clips.size} similar) · Best: ${best?.name ?: "-"}", style = Type.Tiny.copy(color = Palette.Text, fontWeight = FontWeight.SemiBold))
                    cluster.clips.forEach { c ->
                        Text(
                            "${if (c.isBestInGroup) "★ " else "  "}${c.name} — Score ${c.qualityScore} (${c.sharpnessLabel})",
                            style = Type.Tiny.copy(color = if (c.isBestInGroup) Color(0xFF4ADE80) else Palette.TextSecondary),
                            modifier = Modifier.clickable { onSelectClip(c) },
                        )
                    }
                }
            }
        }

        Text("Matching Clips (${filtered.size})", style = Type.Small.copy(color = Palette.Text, fontWeight = FontWeight.SemiBold))
        filtered.forEach { item -> AnalysisCard(item, onClick = { onSelectClip(item) }) }
    }
}

@Composable
private fun TrackingQaTab(vm: EditorViewModel) {
    val clip = vm.selectedClip
    val report = remember(clip?.id, clip?.json) {
        clip?.let { MediaIntelligenceLogic.analyzeTrackStability(it.json) }
    }

    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (clip == null) {
            Text("Select an overlay, sticker, text, or tracked video clip on the timeline to inspect its motion track.", style = Type.Small)
            return@Column
        }
        val locked = vm.isClipLocked(clip.id)
        Text("Selected: ${clip.name.ifBlank { clip.kind }}", style = Type.BodyStrong, maxLines = 1, overflow = TextOverflow.Ellipsis)

        if (report == null || report.keyCount == 0) {
            Text("No `(offsetX, offsetY)` tracking path yet on this clip.", style = Type.Tiny)
        } else {
            // 2D track path canvas highlighting jump spikes
            Box(
                Modifier.fillMaxWidth().height(110.dp).clip(RoundedCornerShape(10.dp))
                    .background(Color(0xFF14161A)).border(1.dp, Palette.Divider, RoundedCornerShape(10.dp)),
            ) {
                Canvas(Modifier.fillMaxWidth().height(110.dp).padding(12.dp)) {
                    val pts = report.points
                    val minX = pts.minOf { it.x }.coerceAtMost(-0.1)
                    val maxX = pts.maxOf { it.x }.coerceAtLeast(0.1)
                    val minY = pts.minOf { it.y }.coerceAtMost(-0.1)
                    val maxY = pts.maxOf { it.y }.coerceAtLeast(0.1)
                    val spanX = (maxX - minX).coerceAtLeast(1e-4)
                    val spanY = (maxY - minY).coerceAtLeast(1e-4)
                    fun toOffset(p: TrackPoint) = Offset(
                        ((p.x - minX) / spanX).toFloat() * size.width,
                        ((p.y - minY) / spanY).toFloat() * size.height,
                    )
                    val path = Path()
                    pts.forEachIndexed { idx, p ->
                        val o = toOffset(p)
                        if (idx == 0) path.moveTo(o.x, o.y) else path.lineTo(o.x, o.y)
                    }
                    drawPath(path, Palette.Accent, style = Stroke(width = 3f))
                    pts.forEach { p ->
                        drawCircle(
                            color = if (p.isJumpSpike) Palette.Danger else Color(0xFF4ADE80),
                            radius = if (p.isJumpSpike) 6f else 3.5f,
                            center = toOffset(p),
                        )
                    }
                }
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Stability: ${report.stabilityScore}/100", style = Type.Small.copy(color = if (report.stabilityScore >= 75) Color(0xFF4ADE80) else Color(0xFFFBBF24), fontWeight = FontWeight.SemiBold))
                Text("${report.keyCount} keys · ${report.coveragePercent}% span · ${report.jumpSpikeCount} spike(s)", style = Type.Tiny)
            }
            Text("Verdict: ${report.verdict}", style = Type.Tiny)

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                StudioPill("Smooth Track", true, Modifier.weight(1f)) {
                    if (locked) {
                        vm.message = "Track is locked — unlock in Tracks first"
                        return@StudioPill
                    }
                    val batch = MediaIntelligenceLogic.buildSmoothTrackBatchJson(clip.id, clip.json)
                    if (batch != null) {
                        vm.edit { applyBatch(batch) }
                        vm.message = "Smoothed ${report.keyCount} tracking keyframes (undoable)"
                    } else {
                        vm.message = "Need at least 3 keyframes to smooth"
                    }
                }
                StudioPill("Clear Path", false, Modifier.weight(0.8f), danger = true) {
                    if (locked) {
                        vm.message = "Track is locked — unlock in Tracks first"
                        return@StudioPill
                    }
                    val clearX = MotionStudioLogic.clearClipKeysJson(clip.id, "offsetX")
                    val clearY = MotionStudioLogic.clearClipKeysJson(clip.id, "offsetY")
                    vm.edit {
                        apply(clearX, null)
                        apply(clearY, null)
                    }
                    vm.message = "Cleared tracking path"
                }
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            StudioPill("Re-Track Subject", false, Modifier.weight(1f)) { vm.panel = Panel.Tracking }
            if (clip.kind == "video") {
                StudioPill("Camera Track", false, Modifier.weight(1f)) { vm.panel = Panel.CameraTracking }
            }
            StudioPill("Manual Keys", false, Modifier.weight(1f)) { vm.panel = Panel.MotionStudio }
        }
    }
}

@Composable
private fun StoryAndOrderTab(
    results: List<ClipMediaAnalysis>,
    onScan: () -> Unit,
    onSelectClip: (ClipMediaAnalysis) -> Unit,
) {
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (results.isEmpty()) {
            StudioPill("Scan Project Clips First", true, Modifier.fillMaxWidth(), onClick = onScan)
        } else {
            val highlights = remember(results) { MediaIntelligenceLogic.bestShotPicks(results, 5) }
            val energy = remember(results) { MediaIntelligenceLogic.suggestEnergyOrder(results) }
            Text("Top Highlight / Best-Shot Picks (${highlights.size})", style = Type.Small.copy(color = Color(0xFF4ADE80), fontWeight = FontWeight.SemiBold))
            highlights.forEachIndexed { idx, item ->
                Text(
                    "${idx + 1}. ★ ${item.name} — Quality ${item.qualityScore} · ${item.motionLabel} · ${item.tempLabel}",
                    style = Type.Tiny.copy(color = Palette.Text),
                    modifier = Modifier.clickable { onSelectClip(item) },
                )
            }
            Spacer(Modifier.height(4.dp))
            Text("Suggested Visual Energy Order (warm/cool flow)", style = Type.Small.copy(color = Palette.Text, fontWeight = FontWeight.SemiBold))
            energy.forEachIndexed { idx, item ->
                Text(
                    "${idx + 1}. ${item.name} (${item.tempLabel}, ${item.qualityScore})",
                    style = Type.Tiny,
                    modifier = Modifier.clickable { onSelectClip(item) },
                )
            }
        }
        Text(
            "Honest scope: On-device classical CV (Laplacian blur, dHash duplicates, Rec.709 exposure, patch SAD tracking). Semantic object/face detection requires loading a compatible local ONNX model in AI Studio.",
            style = Type.Tiny,
        )
    }
}

@Composable
private fun AnalysisCard(item: ClipMediaAnalysis, onClick: () -> Unit) {
    val scoreColor = when {
        item.qualityScore >= 70 -> Color(0xFF4ADE80)
        item.qualityScore >= 45 -> Color(0xFFFBBF24)
        else -> Palette.Danger
    }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Palette.Card)
            .border(1.dp, Palette.Divider, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                item.name + if (item.duplicateGroupId > 0) " [Dup #${item.duplicateGroupId}]" else "",
                style = Type.Small.copy(color = Palette.Text, fontWeight = FontWeight.SemiBold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "${item.sharpnessLabel} · ${item.exposureLabel} · ${item.motionLabel} · ${item.tempLabel} · ${item.orientation}",
                style = Type.Tiny,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text("${item.qualityScore}", style = Type.BodyStrong.copy(color = scoreColor, fontWeight = FontWeight.Bold))
    }
}

private fun toSampleFrame(bmp: Bitmap): SampleFrame {
    val tw = 64
    val th = 36
    val scaled = if (bmp.width == tw && bmp.height == th) bmp else Bitmap.createScaledBitmap(bmp, tw, th, true)
    val pixels = IntArray(tw * th)
    scaled.getPixels(pixels, 0, tw, 0, 0, tw, th)
    if (scaled !== bmp) scaled.recycle()
    return SampleFrame(tw, th, pixels)
}
