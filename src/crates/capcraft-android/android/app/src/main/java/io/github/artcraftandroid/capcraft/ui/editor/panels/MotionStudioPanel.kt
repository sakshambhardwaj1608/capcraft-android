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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.artcraftandroid.capcraft.ui.Palette
import io.github.artcraftandroid.capcraft.ui.Type
import io.github.artcraftandroid.capcraft.ui.editor.EditorViewModel
import io.github.artcraftandroid.capcraft.ui.editor.Panel
import kotlin.math.abs

/**
 * Phase B — Keyframe & Motion Studio over real `concat-project` `ClipKey` properties & cubic Beziers.
 *
 * Tabs:
 * - Keys: per-property inspector, slider, prev/next key, copy/paste/duplicate/align, clear
 * - Presets: 10 real undoable Ken Burns / Pan / Drift / Pop / Tilt / Parallax / Fade / Audio Swell presets
 * - Path & Graph: 2D (offsetX, offsetY) motion path visualization + quick jump to Graphs curve editor
 * - Masks: animate all 7 real Mask* keyframe properties when a clip has a mask
 */
@Composable
fun MotionStudioPanel(vm: EditorViewModel) {
    val clip = vm.selectedClip ?: run { vm.panel = null; return }
    val isAudioOnly = clip.kind == "audio"
    val locked = vm.isClipLocked(clip.id)
    val clipJsonObj = remember(clip.json) { vm.clipJson(clip.id) }
    val hasMask = remember(clip.json) { clipJsonObj?.optJSONObject("mask") != null }
    val keys = remember(clip.json) { MotionStudioLogic.parseClipKeys(clip.json) }
    val uniqueTimes = remember(keys) { MotionStudioLogic.uniqueTimes(keys) }
    val at = ((vm.playhead - clip.startUs).toDouble() / clip.durationUs.coerceAtLeast(1L)).coerceIn(0.0, 1.0)

    var tab by remember { mutableIntStateOf(0) }
    val availableProps = remember(isAudioOnly, hasMask) {
        when {
            isAudioOnly -> listOf(MotionProperty.VOLUME)
            else -> MotionProperty.entries.filter { !it.isMask && (!it.isAudio || clip.audible) }
        }
    }
    var activeProp by remember(clip.id, tab) {
        mutableStateOf(
            when {
                tab == 3 -> MotionProperty.MASK_X
                isAudioOnly -> MotionProperty.VOLUME
                else -> MotionProperty.SCALE
            },
        )
    }

    fun guardLocked(): Boolean {
        if (locked) {
            vm.message = "Track is locked — unlock it in Tracks to edit motion"
            return true
        }
        return false
    }

    fun fallbackValue(p: MotionProperty): Double =
        clipJsonObj?.optDouble(p.engineName)?.takeIf { it.isFinite() } ?: p.defaultValue

    fun applyKeyValue(p: MotionProperty, value: Double, targetAt: Double = at, ease: List<Double>? = null) {
        if (guardLocked()) return
        val existingEase = ease ?: keys.firstOrNull { it.property == p.engineName && abs(it.at - targetAt) <= MotionStudioLogic.KEY_EPSILON }?.ease ?: EASE_IN_OUT
        val json = MotionStudioLogic.setClipKeyJson(clip.id, p.engineName, targetAt, value, existingEase)
        vm.edit { apply(json, "motion-${p.engineName}") }
    }

    PanelFrame("Motion Studio", vm, height = 380.dp) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (locked) {
                Text(
                    "This track is locked. Unlock it in Tracks to modify keyframes.",
                    style = Type.Tiny.copy(color = Color(0xFFFBBF24)),
                )
            }

            // Tabs
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("Keys", "Presets", "Path & Curve", "Masks").forEachIndexed { idx, label ->
                    MotionPill(label, tab == idx, Modifier.weight(1f)) { tab = idx }
                }
            }

            when (tab) {
                0 -> {
                    val currentVal = remember(keys, activeProp, at) {
                        MotionStudioLogic.interpolateAt(keys, activeProp.engineName, at, fallbackValue(activeProp))
                    }
                    var sliderVal by remember(activeProp, clip.id, at) { mutableFloatStateOf(currentVal.toFloat()) }

                    // Property selector
                    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        availableProps.forEach { p ->
                            val count = keys.count { it.property == p.engineName }
                            MotionPill(if (count > 0) "${p.label} ($count)" else p.label, activeProp == p) {
                                activeProp = p
                            }
                        }
                    }

                    // Value slider + label
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "${activeProp.label}: ${"%.2f".format(sliderVal)}${activeProp.unit}",
                            style = Type.Small.copy(color = Palette.Text, fontWeight = FontWeight.SemiBold),
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            "t = ${(at * 100).toInt()}% (${uniqueTimes.size} key${if (uniqueTimes.size == 1) "" else "s"})",
                            style = Type.Tiny,
                        )
                    }
                    Slider(
                        value = sliderVal.coerceIn(activeProp.min.toFloat(), activeProp.max.toFloat()),
                        onValueChange = {
                            sliderVal = it
                            applyKeyValue(activeProp, it.toDouble())
                        },
                        onValueChangeFinished = { vm.endGesture() },
                        valueRange = activeProp.min.toFloat()..activeProp.max.toFloat(),
                        colors = SliderDefaults.colors(thumbColor = Palette.Accent, activeTrackColor = Palette.Accent),
                    )

                    // Keyframe action rows
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        val onKey = keys.any { it.property == activeProp.engineName && abs(it.at - at) <= MotionStudioLogic.KEY_EPSILON }
                        MotionPill(if (onKey) "Remove Key" else "+ Add Key", onKey, Modifier.weight(1.1f)) {
                            if (guardLocked()) return@MotionPill
                            if (onKey) {
                                val cmd = MotionStudioLogic.clearClipKeyJson(clip.id, activeProp.engineName, at)
                                vm.edit { apply(cmd, null) }
                            } else {
                                applyKeyValue(activeProp, sliderVal.toDouble())
                            }
                        }
                        MotionPill("◀ Prev", false, Modifier.weight(0.75f)) {
                            val prev = uniqueTimes.lastOrNull { it < at - MotionStudioLogic.KEY_EPSILON }
                            if (prev != null) {
                                vm.stop()
                                vm.scrub(clip.startUs + (prev * clip.durationUs).toLong())
                            } else {
                                vm.message = "No previous keyframe"
                            }
                        }
                        MotionPill("Next ▶", false, Modifier.weight(0.75f)) {
                            val next = uniqueTimes.firstOrNull { it > at + MotionStudioLogic.KEY_EPSILON }
                            if (next != null) {
                                vm.stop()
                                vm.scrub(clip.startUs + (next * clip.durationUs).toLong())
                            } else {
                                vm.message = "No next keyframe"
                            }
                        }
                    }

                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        MotionPill("Copy Pose", false, Modifier.weight(1f)) {
                            val pose = MotionStudioLogic.keysNear(keys, at)
                            if (pose.isEmpty()) {
                                vm.message = "Move playhead onto a keyframe to copy"
                            } else {
                                MotionClipboard.copiedKeys = pose
                                vm.message = "Copied ${pose.size} key property value(s)"
                            }
                        }
                        MotionPill("Paste Pose", MotionClipboard.copiedKeys.isNotEmpty(), Modifier.weight(1f)) {
                            if (guardLocked()) return@MotionPill
                            if (MotionClipboard.copiedKeys.isEmpty()) {
                                vm.message = "Copy a keyframe pose first"
                            } else {
                                val batch = MotionStudioLogic.buildPasteBatchJson(clip.id, MotionClipboard.copiedKeys, at)
                                vm.edit { applyBatch(batch) }
                                vm.message = "Pasted keyframe pose"
                            }
                        }
                        MotionPill("Dup +15%", false, Modifier.weight(0.95f)) {
                            if (guardLocked()) return@MotionPill
                            val pose = MotionStudioLogic.keysNear(keys, at)
                            if (pose.isEmpty()) {
                                vm.message = "Put playhead on a keyframe to duplicate"
                            } else {
                                val nextAt = (at + 0.15).coerceAtMost(1.0)
                                val batch = MotionStudioLogic.buildPasteBatchJson(clip.id, pose, nextAt)
                                vm.edit { applyBatch(batch) }
                                vm.scrub(clip.startUs + (nextAt * clip.durationUs).toLong())
                            }
                        }
                    }

                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        MotionPill("Align Evenly", false, Modifier.weight(1f)) {
                            if (guardLocked()) return@MotionPill
                            val batch = MotionStudioLogic.buildAlignEvenlyBatchJson(clip.id, keys, activeProp.engineName)
                            if (batch == null) {
                                vm.message = "Need at least 2 keyframes on ${activeProp.label}"
                            } else {
                                vm.edit { applyBatch(batch) }
                                vm.message = "Distributed ${activeProp.label} keyframes evenly"
                            }
                        }
                        MotionPill("Clear ${activeProp.label}", false, Modifier.weight(1f), danger = true) {
                            if (guardLocked()) return@MotionPill
                            val cmd = MotionStudioLogic.clearClipKeysJson(clip.id, activeProp.engineName)
                            vm.edit { apply(cmd, null) }
                        }
                    }

                    Text(
                        "2D engine keyframes (scale, position, rotation, opacity, volume, masks). 3D camera & parent-child rigs are not supported by the current engine.",
                        style = Type.Tiny,
                    )
                }

                1 -> {
                    val presets = remember(isAudioOnly) {
                        MotionStudioLogic.MOTION_PRESETS.filter { if (isAudioOnly) it.audioAllowed else it.visualOnly || (it.audioAllowed && clip.audible) }
                    }
                    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        presets.chunked(2).forEach { pair ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                pair.forEach { preset ->
                                    Column(
                                        Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(10.dp))
                                            .background(Palette.Card)
                                            .border(1.dp, Palette.Divider, RoundedCornerShape(10.dp))
                                            .clickable {
                                                if (guardLocked()) return@clickable
                                                val batch = MotionStudioLogic.buildPresetBatchJson(clip.id, preset)
                                                vm.edit { applyBatch(batch) }
                                                vm.message = "Applied '${preset.title}'"
                                            }
                                            .padding(10.dp),
                                        verticalArrangement = Arrangement.spacedBy(3.dp),
                                    ) {
                                        Text(preset.title, style = Type.Small.copy(color = Palette.Text, fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(preset.subtitle, style = Type.Tiny, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                                if (pair.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }
                    }
                }

                2 -> {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        MotionPathCanvas(keys = keys, fallbackX = fallbackValue(MotionProperty.OFFSET_X), fallbackY = fallbackValue(MotionProperty.OFFSET_Y), playheadAt = at)
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            MotionStudioLogic.EASE_PRESETS.forEach { ease ->
                                MotionPill(ease.label, false) {
                                    if (guardLocked()) return@MotionPill
                                    val target = uniqueTimes.drop(1).firstOrNull { it > at + MotionStudioLogic.KEY_EPSILON }
                                        ?: uniqueTimes.drop(1).lastOrNull()
                                    if (target == null) {
                                        vm.message = "Add at least 2 keyframes to apply an easing curve"
                                        return@MotionPill
                                    }
                                    val affected = keys.filter { abs(it.at - target) <= MotionStudioLogic.KEY_EPSILON }
                                    val batch = affected.joinToString(",", "[", "]") { k ->
                                        MotionStudioLogic.setClipKeyJson(clip.id, k.property, k.at, k.value, ease.points)
                                    }
                                    if (affected.isNotEmpty()) {
                                        vm.edit { applyBatch(batch) }
                                        vm.message = "Applied ${ease.label} easing"
                                    }
                                }
                            }
                        }
                        MotionPill("Open Custom Bezier Graph Editor →", uniqueTimes.size >= 2, Modifier.fillMaxWidth()) {
                            if (uniqueTimes.size >= 2) vm.panel = Panel.Graphs
                            else vm.message = "Add at least 2 keyframes first"
                        }
                    }
                }

                else -> {
                    if (!hasMask) {
                        Column(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Palette.Card).padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Text("No mask on this clip yet.", style = Type.BodyStrong)
                            Text("Add a shape mask in the Mask panel first, then return here to animate mask position, size, rotation, roundness, and feather.", style = Type.Small)
                            MotionPill("Open Mask Panel", true, Modifier.fillMaxWidth()) { vm.panel = Panel.Mask }
                        }
                    } else {
                        val maskProps = MotionProperty.entries.filter { it.isMask }
                        if (!activeProp.isMask) activeProp = MotionProperty.MASK_X
                        val cur = remember(keys, activeProp, at) {
                            MotionStudioLogic.interpolateAt(keys, activeProp.engineName, at, activeProp.defaultValue)
                        }
                        var mVal by remember(activeProp, clip.id, at) { mutableFloatStateOf(cur.toFloat()) }
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            maskProps.forEach { p ->
                                MotionPill(p.label, activeProp == p) { activeProp = p }
                            }
                        }
                        Text("${activeProp.label}: ${"%.2f".format(mVal)}${activeProp.unit}", style = Type.Small.copy(color = Palette.Text))
                        Slider(
                            value = mVal.coerceIn(activeProp.min.toFloat(), activeProp.max.toFloat()),
                            onValueChange = {
                                mVal = it
                                applyKeyValue(activeProp, it.toDouble())
                            },
                            onValueChangeFinished = { vm.endGesture() },
                            valueRange = activeProp.min.toFloat()..activeProp.max.toFloat(),
                            colors = SliderDefaults.colors(thumbColor = Palette.Accent, activeTrackColor = Palette.Accent),
                        )
                        MotionPill("Clear ${activeProp.label} Keys", false, Modifier.fillMaxWidth(), danger = true) {
                            if (guardLocked()) return@MotionPill
                            vm.edit { apply(MotionStudioLogic.clearClipKeysJson(clip.id, activeProp.engineName), null) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MotionPathCanvas(
    keys: List<MotionKey>,
    fallbackX: Double,
    fallbackY: Double,
    playheadAt: Double,
) {
    val samples = remember(keys, fallbackX, fallbackY) {
        (0..40).map { i ->
            val t = i / 40.0
            MotionStudioLogic.interpolateAt(keys, "offsetX", t, fallbackX) to
                MotionStudioLogic.interpolateAt(keys, "offsetY", t, fallbackY)
        }
    }
    val curX = MotionStudioLogic.interpolateAt(keys, "offsetX", playheadAt, fallbackX)
    val curY = MotionStudioLogic.interpolateAt(keys, "offsetY", playheadAt, fallbackY)

    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Color(0xFF141416)).border(1.dp, Palette.Divider, RoundedCornerShape(10.dp)).padding(8.dp),
    ) {
        Text("2D Motion Path (offsetX, offsetY)", style = Type.Tiny)
        Canvas(Modifier.fillMaxWidth().height(110.dp)) {
            val w = size.width
            val h = size.height
            fun px(x: Double) = ((x * 0.45 + 0.5) * w).toFloat().coerceIn(8f, w - 8f)
            fun py(y: Double) = ((y * 0.45 + 0.5) * h).toFloat().coerceIn(8f, h - 8f)

            drawLine(Color(0x22FFFFFF), Offset(0f, h / 2f), Offset(w, h / 2f), 1.dp.toPx())
            drawLine(Color(0x22FFFFFF), Offset(w / 2f, 0f), Offset(w / 2f, h), 1.dp.toPx())
            val path = Path().apply {
                samples.forEachIndexed { idx, (x, y) ->
                    if (idx == 0) moveTo(px(x), py(y)) else lineTo(px(x), py(y))
                }
            }
            drawPath(path, Palette.Accent.copy(alpha = 0.75f), style = Stroke(2.dp.toPx()))
            // Key dots
            MotionStudioLogic.uniqueTimes(keys).forEach { t ->
                val kx = MotionStudioLogic.interpolateAt(keys, "offsetX", t, fallbackX)
                val ky = MotionStudioLogic.interpolateAt(keys, "offsetY", t, fallbackY)
                drawCircle(Color.White, 4.dp.toPx(), Offset(px(kx), py(ky)))
            }
            // Playhead dot
            drawCircle(Palette.Accent, 6.dp.toPx(), Offset(px(curX), py(curY)))
        }
    }
}

@Composable
private fun MotionPill(
    label: String,
    active: Boolean,
    modifier: Modifier = Modifier,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    val bg = when {
        danger -> Palette.Danger.copy(alpha = 0.16f)
        active -> Palette.Accent
        else -> Palette.Card
    }
    val fg = when {
        danger -> Palette.Danger
        active -> Palette.OnAccent
        else -> Palette.DockText
    }
    Box(
        modifier
            .height(32.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            color = fg,
        )
    }
}
