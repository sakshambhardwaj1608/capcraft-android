package io.github.artcraftandroid.capcraft.ui.editor.panels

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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.artcraftandroid.capcraft.core.RowKind
import io.github.artcraftandroid.capcraft.ui.Palette
import io.github.artcraftandroid.capcraft.ui.Type
import io.github.artcraftandroid.capcraft.ui.editor.EditorViewModel
import io.github.artcraftandroid.capcraft.ui.editor.Panel
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.min

/**
 * Phase G — Smart Reframe Studio.
 * Combines aspect-ratio presets, custom even dimensions, safe-area preview,
 * Fill / Fit+Blur / Fit+Black framing across the selected clip or all main clips,
 * manual focus/offset/zoom, and one-tap jump to AI person-tracking AutoReframe.
 */
@Composable
fun SmartReframePanel(vm: EditorViewModel) {
    val tl = vm.timeline ?: return
    val canvasW = tl.width.toInt().coerceAtLeast(1)
    val canvasH = tl.height.toInt().coerceAtLeast(1)
    val mainRow = tl.rows.firstOrNull { it.kind == RowKind.MAIN }
    val selectedClip = vm.selectedClip?.takeIf { it.kind == "video" || it.kind == "image" }
    val targetClip = selectedClip ?: mainRow?.clips?.firstOrNull { vm.playhead >= it.startUs && vm.playhead < it.startUs + it.durationUs }
        ?: mainRow?.clips?.firstOrNull()

    var tab by remember { mutableIntStateOf(0) }
    var customWText by remember(canvasW) { mutableStateOf(canvasW.toString()) }
    var customHText by remember(canvasH) { mutableStateOf(canvasH.toString()) }
    var mode by remember { mutableStateOf(FramingMode.FIT_BLUR) }
    var focus by remember { mutableStateOf(FocusPreset.CENTER) }
    var blurLevel by remember { mutableIntStateOf(2) }
    var zoom by remember { mutableDoubleStateOf(1.0) }
    var panX by remember { mutableDoubleStateOf(0.0) }
    var panY by remember { mutableDoubleStateOf(0.0) }
    var showSafeArea by remember { mutableStateOf(true) }

    val matchingIdx = SmartReframeLogic.matchingPresetIndex(canvasW, canvasH)
    val safe = SmartReframeLogic.safeAreaFor(canvasW, canvasH)
    val previewMediaW = targetClip?.mediaWidth?.toInt()?.takeIf { it > 0 } ?: canvasW
    val previewMediaH = targetClip?.mediaHeight?.toInt()?.takeIf { it > 0 } ?: canvasH
    val previewPlan = SmartReframeLogic.computePlan(
        mediaW = previewMediaW,
        mediaH = previewMediaH,
        canvasW = canvasW,
        canvasH = canvasH,
        mode = mode,
        focus = focus,
        userZoom = zoom,
        manualOffsetX = panX,
        manualOffsetY = panY,
        blurLevel = blurLevel,
    )

    fun applyCanvas(w: Int, h: Int) {
        val (cw, ch) = SmartReframeLogic.clampEvenDimensions(w, h)
        vm.edit {
            val resized = setCanvas(cw.toUInt(), ch.toUInt())
            resized
        }
        vm.message = "Canvas set to ${cw}×${ch}"
    }

    fun applyFraming(allMain: Boolean) {
        val targets = if (allMain) {
            mainRow?.clips.orEmpty().filter { it.kind == "video" || it.kind == "image" }
        } else {
            listOfNotNull(targetClip)
        }
        if (targets.isEmpty()) {
            vm.message = "Add a photo or video clip first"
            return
        }
        val locked = targets.firstOrNull { vm.isClipLocked(it.id) }
        if (locked != null) {
            vm.message = "Track is locked — unlock it in Tracks first"
            return
        }
        val batch = JSONArray()
        targets.forEach { clip ->
            val rot = vm.clipJson(clip.id)?.optDouble("rotation", 0.0) ?: 0.0
            val p = SmartReframeLogic.computePlan(
                mediaW = clip.mediaWidth.toInt(),
                mediaH = clip.mediaHeight.toInt(),
                canvasW = canvasW,
                canvasH = canvasH,
                mode = mode,
                focus = focus,
                userZoom = zoom,
                manualOffsetX = panX,
                manualOffsetY = panY,
                blurLevel = blurLevel,
            )
            batch.put(
                JSONObject()
                    .put("op", "setClipTransform")
                    .put("clipId", clip.id)
                    .put("scale", p.scale)
                    .put("offsetX", p.offsetX)
                    .put("offsetY", p.offsetY)
                    .put("rotation", rot),
            )
        }
        val bgJson = SmartReframeLogic.backgroundJson(previewPlan.backgroundKind, previewPlan.blurLevel)
        vm.edit {
            applyBatch(batch.toString())
            if (allMain) {
                setBackground(bgJson)
            } else {
                setClipBackground(targets.first().id, bgJson)
            }
        }
        vm.message = if (allMain) {
            "Applied ${mode.label} to ${targets.size} clip(s)"
        } else {
            "Reframed clip (${mode.label})"
        }
    }

    PanelFrame("Smart Reframe", vm, height = 325.dp, titleOnTop = true) {
        Column(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 12.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                ReframeTabChip("Ratio & Guide", tab == 0, Modifier.weight(1f)) { tab = 0 }
                ReframeTabChip("Fill & Focus", tab == 1, Modifier.weight(1f)) { tab = 1 }
                ReframeTabChip("AI Track", tab == 2, Modifier.weight(1f)) { tab = 2 }
            }
            Spacer(Modifier.height(8.dp))

            Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())) {
                when (tab) {
                    0 -> {
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            ReframePreset.entries.forEachIndexed { idx, preset ->
                                val active = idx == matchingIdx
                                Column(
                                    Modifier.clip(RoundedCornerShape(8.dp))
                                        .background(if (active) Palette.Accent.copy(alpha = 0.22f) else Palette.Card)
                                        .border(1.dp, if (active) Palette.Accent else Palette.Divider, RoundedCornerShape(8.dp))
                                        .clickable {
                                            val (fw, fh) = SmartReframeLogic.canvasForRatio(preset.ratioW, preset.ratioH)
                                            applyCanvas(fw, fh)
                                        }
                                        .padding(horizontal = 10.dp, vertical = 7.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                ) {
                                    Text(preset.label, style = Type.Small.copy(color = if (active) Palette.Accent else Palette.Text, fontWeight = FontWeight.Bold))
                                    Text(preset.subtitle, style = Type.Tiny.copy(fontSize = 9.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            SafeAreaPreviewCanvas(
                                canvasW = canvasW,
                                canvasH = canvasH,
                                mediaW = previewMediaW,
                                mediaH = previewMediaH,
                                plan = previewPlan,
                                safe = if (showSafeArea) safe else null,
                                modifier = Modifier.size(width = 96.dp, height = 96.dp),
                            )
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text("Active: ${canvasW}×${canvasH}", style = Type.Small.copy(color = Palette.Text, fontWeight = FontWeight.SemiBold))
                                Text(safe.label, style = Type.Tiny)
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    NumBox("W", customWText, Modifier.weight(1f)) { customWText = it }
                                    NumBox("H", customHText, Modifier.weight(1f)) { customHText = it }
                                    ReframeSmallBtn("Apply") {
                                        val w = customWText.toIntOrNull()
                                        val h = customHText.toIntOrNull()
                                        if (w == null || h == null) {
                                            vm.message = "Enter valid pixel dimensions (320–4096)"
                                        } else {
                                            applyCanvas(w, h)
                                        }
                                    }
                                }
                                Text(
                                    if (showSafeArea) "Safe guide: ON (tap to hide)" else "Safe guide: OFF (tap to show)",
                                    style = Type.Tiny.copy(color = Color(0xFF93C5FD)),
                                    modifier = Modifier.clickable { showSafeArea = !showSafeArea },
                                )
                            }
                        }
                    }

                    1 -> {
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FramingMode.entries.forEach { m ->
                                ReframeTabChip(m.label, mode == m, Modifier.weight(1f)) {
                                    mode = m
                                    zoom = 1.0
                                    panX = 0.0
                                    panY = 0.0
                                }
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        if (mode == FramingMode.FIT_BLUR) {
                            Text("Blur level: $blurLevel", style = Type.Tiny)
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                (1..4).forEach { lvl ->
                                    ReframeTabChip("L$lvl", blurLevel == lvl, Modifier.weight(1f)) { blurLevel = lvl }
                                }
                            }
                            Spacer(Modifier.height(6.dp))
                        } else if (mode == FramingMode.FILL) {
                            Text("Focus anchor (edge-safe)", style = Type.Tiny)
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                FocusPreset.entries.forEach { f ->
                                    ReframeTabChip(f.label, focus == f, Modifier.weight(1f)) {
                                        focus = f
                                        panX = 0.0
                                        panY = 0.0
                                    }
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Zoom ${"%.2f".format(zoom)}x", style = Type.Tiny, modifier = Modifier.width(72.dp))
                            Slider(
                                value = zoom.toFloat(),
                                onValueChange = { zoom = it.toDouble() },
                                valueRange = if (mode == FramingMode.FILL) 1f..2.5f else 0.5f..2.5f,
                                colors = SliderDefaults.colors(thumbColor = Palette.Accent, activeTrackColor = Palette.Accent),
                                modifier = Modifier.weight(1f).height(26.dp),
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Pan X ${"%.2f".format(panX)}", style = Type.Tiny, modifier = Modifier.width(72.dp))
                            Slider(
                                value = panX.toFloat(),
                                onValueChange = { panX = it.toDouble() },
                                valueRange = -0.35f..0.35f,
                                colors = SliderDefaults.colors(thumbColor = Palette.Accent, activeTrackColor = Palette.Accent),
                                modifier = Modifier.weight(1f).height(26.dp),
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Pan Y ${"%.2f".format(panY)}", style = Type.Tiny, modifier = Modifier.width(72.dp))
                            Slider(
                                value = panY.toFloat(),
                                onValueChange = { panY = it.toDouble() },
                                valueRange = -0.35f..0.35f,
                                colors = SliderDefaults.colors(thumbColor = Palette.Accent, activeTrackColor = Palette.Accent),
                                modifier = Modifier.weight(1f).height(26.dp),
                            )
                        }
                        Spacer(Modifier.height(4.dp))
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ReframeActionBtn("Apply to Clip", Modifier.weight(1f), accent = false) { applyFraming(allMain = false) }
                            ReframeActionBtn("Apply to All Main", Modifier.weight(1f), accent = true) { applyFraming(allMain = true) }
                        }
                    }

                    else -> {
                        Column(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Palette.Card)
                                .border(1.dp, Palette.Divider, RoundedCornerShape(10.dp)).padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text("Offline AI Subject Tracking", style = Type.BodyStrong)
                            Text(
                                "Uses the built-in person segmentation model locally on your phone (downloaded once on first use) to generate smooth position keyframes that follow the subject inside the new aspect ratio.",
                                style = Type.Tiny,
                            )
                            Text(
                                "Tip: Set your target aspect ratio in Tab 1 first, then launch AI Person Reframe.",
                                style = Type.Tiny.copy(color = Color(0xFF93C5FD)),
                            )
                            val canTrack = targetClip != null && targetClip.kind == "video"
                            ReframeActionBtn(
                                label = if (canTrack) "Open AI Person Auto-Reframe" else "Select a video clip first",
                                modifier = Modifier.fillMaxWidth(),
                                accent = canTrack,
                            ) {
                                if (targetClip != null) {
                                    vm.select(targetClip.id)
                                    vm.panel = Panel.AutoReframe
                                } else {
                                    vm.message = "Add and select a video clip first"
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
private fun SafeAreaPreviewCanvas(
    canvasW: Int,
    canvasH: Int,
    mediaW: Int,
    mediaH: Int,
    plan: ReframePlan,
    safe: SafeAreaMargins?,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier.clip(RoundedCornerShape(8.dp)).background(Color(0xFF141418))) {
        val pad = 6.dp.toPx()
        val availW = size.width - pad * 2
        val availH = size.height - pad * 2
        val cAspect = canvasW.toFloat() / canvasH.coerceAtLeast(1)
        val boxW: Float
        val boxH: Float
        if (cAspect >= availW / availH) {
            boxW = availW
            boxH = availW / cAspect
        } else {
            boxH = availH
            boxW = availH * cAspect
        }
        val left = (size.width - boxW) / 2f
        val top = (size.height - boxH) / 2f

        // Background fill representation
        drawRoundRect(
            color = if (plan.backgroundKind == "blur") Color(0xFF283044) else Color.Black,
            topLeft = Offset(left, top),
            size = Size(boxW, boxH),
            cornerRadius = CornerRadius(4f, 4f),
        )
        // Media rectangle representation inside canvas
        val mAspect = mediaW.toFloat() / mediaH.coerceAtLeast(1)
        val baseW = if (mAspect >= cAspect) boxW else boxH * mAspect
        val baseH = if (mAspect >= cAspect) boxW / mAspect else boxH
        val drawW = (baseW * plan.scale.toFloat()).coerceAtMost(boxW * 1.4f)
        val drawH = (baseH * plan.scale.toFloat()).coerceAtMost(boxH * 1.4f)
        val cx = left + boxW / 2f + plan.offsetX.toFloat() * boxW
        val cy = top + boxH / 2f + plan.offsetY.toFloat() * boxH
        drawRect(
            color = Palette.Accent.copy(alpha = 0.45f),
            topLeft = Offset(cx - drawW / 2f, cy - drawH / 2f),
            size = Size(drawW, drawH),
        )
        // Canvas outline
        drawRoundRect(
            color = Color.White.copy(alpha = 0.85f),
            topLeft = Offset(left, top),
            size = Size(boxW, boxH),
            cornerRadius = CornerRadius(4f, 4f),
            style = Stroke(width = 2f),
        )
        // Safe area dashed box
        if (safe != null) {
            val sx = left + boxW * safe.left
            val sy = top + boxH * safe.top
            val sw = boxW * (1f - safe.left - safe.right)
            val sh = boxH * (1f - safe.top - safe.bottom)
            drawRect(
                color = Color(0xFFFBBF24),
                topLeft = Offset(sx, sy),
                size = Size(sw, sh),
                style = Stroke(width = 1.5f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 4f))),
            )
        }
    }
}

@Composable
private fun ReframeTabChip(label: String, active: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier
            .height(30.dp)
            .clip(RoundedCornerShape(7.dp))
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
private fun NumBox(label: String, value: String, modifier: Modifier = Modifier, onValue: (String) -> Unit) {
    Row(
        modifier.height(30.dp).clip(RoundedCornerShape(6.dp)).background(Palette.Card)
            .border(1.dp, Palette.Divider, RoundedCornerShape(6.dp)).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = Type.Tiny.copy(color = Palette.TextSecondary), modifier = Modifier.padding(end = 4.dp))
        BasicTextField(
            value = value,
            onValueChange = { s -> onValue(s.filter { it.isDigit() }.take(4)) },
            singleLine = true,
            textStyle = Type.Tiny.copy(color = Palette.Text, fontWeight = FontWeight.Medium),
            cursorBrush = SolidColor(Palette.Accent),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun ReframeSmallBtn(label: String, onClick: () -> Unit) {
    Box(
        Modifier.height(30.dp).clip(RoundedCornerShape(6.dp)).background(Palette.Accent)
            .clickable(onClick = onClick).padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Palette.OnAccent)
    }
}

@Composable
private fun ReframeActionBtn(label: String, modifier: Modifier = Modifier, accent: Boolean, onClick: () -> Unit) {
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
