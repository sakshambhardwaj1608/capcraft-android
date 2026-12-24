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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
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

/**
 * Phase C — Color Studio targeting real `concat.adjust` & `capcraft.adjust-plus` packages.
 * Reuses existing `WheelsSheet`, `HslSheet`, and `GraphsSheet` from `AdjustSheets.kt`.
 * Explicitly operates in SDR (8-bit Rec.709).
 */
@Composable
fun ColorStudioPanel(vm: EditorViewModel) {
    val clip = vm.selectedClip ?: run { vm.panel = null; return }
    val locked = vm.isClipLocked(clip.id)
    var tab by remember { mutableIntStateOf(0) }
    var beforeBackup by remember(clip.id) { mutableStateOf<Map<String, Double>?>(null) }
    val adjustMap = remember(clip.json) { ColorStudioLogic.extractParams(clip.json, ColorStudioLogic.ADJUST_PKG) }
    val plusMap = remember(clip.json) { ColorStudioLogic.extractParams(clip.json, ColorStudioLogic.ADJUST_PLUS_PKG) }
    val adjustJsonObj = remember(adjustMap) { JSONObject().apply { adjustMap.forEach { (k, v) -> put(k, v) } } }
    val plusJsonObj = remember(plusMap) { JSONObject().apply { plusMap.forEach { (k, v) -> put(k, v) } } }

    fun guardLocked(): Boolean {
        if (locked) {
            vm.message = "Track is locked — unlock it in Tracks to adjust color"
            return true
        }
        return false
    }

    fun writePkgParams(pkgId: String, nextParams: Map<String, Double>, gesture: String? = null) {
        if (guardLocked()) return
        val updatedArr = ColorStudioLogic.updateVideoEffectParamsJson(clip.json, pkgId, nextParams)
        vm.patch(clip.id, JSONObject().put("videoEffects", JSONArray(updatedArr)), gesture)
    }

    fun patchPkgKeys(pkgId: String, current: Map<String, Double>, delta: Map<String, Double?>, gesture: String?) {
        val next = current.toMutableMap()
        delta.forEach { (k, v) -> if (v == null) next.remove(k) else next[k] = v }
        writePkgParams(pkgId, next, gesture)
    }

    PanelFrame("Color Studio", vm, height = 395.dp) {
        Column(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("Presets", "Tone", "Wheels", "HSL", "Curves").forEachIndexed { idx, label ->
                    StudioPill(label, tab == idx, Modifier.weight(1f)) { tab = idx }
                }
            }

            when (tab) {
                0 -> {
                    Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "Pipeline: SDR (8-bit Rec.709) · HDR editing/export is not yet active on mobile.",
                            style = Type.Tiny.copy(color = Palette.TextSecondary),
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            StudioPill(if (beforeBackup != null) "Show After" else "Compare Before", beforeBackup != null, Modifier.weight(1.1f)) {
                                if (guardLocked()) return@StudioPill
                                val saved = beforeBackup
                                if (saved == null) {
                                    beforeBackup = adjustMap
                                    writePkgParams(ColorStudioLogic.ADJUST_PKG, emptyMap())
                                } else {
                                    beforeBackup = null
                                    writePkgParams(ColorStudioLogic.ADJUST_PKG, saved)
                                }
                            }
                            StudioPill("Auto Balance", false, Modifier.weight(1f)) {
                                if (guardLocked()) return@StudioPill
                                val bmp = vm.lastFrame
                                if (bmp == null || bmp.isRecycled) {
                                    vm.message = "Pause on a video frame first"
                                    return@StudioPill
                                }
                                val sug = computeMeanRgbSuggestion(bmp)
                                val next = adjustMap.toMutableMap().apply {
                                    put("exposure", sug.exposureEv)
                                    put("temperature", sug.temperatureKelvin)
                                    put("contrast", sug.contrastDelta)
                                }
                                writePkgParams(ColorStudioLogic.ADJUST_PKG, next)
                                vm.message = "Auto-balanced (${"%.2f".format(sug.exposureEv)} EV, ${sug.temperatureKelvin.toInt()}K)"
                            }
                        }

                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            StudioPill("Copy Grade", false, Modifier.weight(1f)) {
                                ColorGradeClipboard.adjustParams = adjustMap
                                vm.message = "Copied color grade (${adjustMap.size} params)"
                            }
                            StudioPill("Paste", ColorGradeClipboard.adjustParams.isNotEmpty(), Modifier.weight(0.7f)) {
                                if (guardLocked()) return@StudioPill
                                if (ColorGradeClipboard.adjustParams.isEmpty()) vm.message = "Copy a grade first"
                                else writePkgParams(ColorStudioLogic.ADJUST_PKG, ColorGradeClipboard.adjustParams)
                            }
                            StudioPill("Match All", false, Modifier.weight(0.9f)) {
                                if (guardLocked()) return@StudioPill
                                val targets = vm.timeline?.rows.orEmpty()
                                    .filter { it.kind == RowKind.MAIN || it.kind == RowKind.OVERLAY }
                                    .flatMap { it.clips }
                                    .filter { !vm.isClipLocked(it.id) && (it.kind == "video" || it.kind == "image") }
                                    .map { it.id to it.json }
                                if (targets.isEmpty()) return@StudioPill
                                val batch = ColorStudioLogic.buildMatchGradeBatchJson(targets, adjustMap)
                                vm.edit { applyBatch(batch) }
                                vm.message = "Matched grade across ${targets.size} clip(s)"
                            }
                        }

                        ColorStudioLogic.PRESETS.chunked(2).forEach { pair ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                pair.forEach { preset ->
                                    Column(
                                        Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(Palette.Card)
                                            .border(1.dp, Palette.Divider, RoundedCornerShape(10.dp))
                                            .clickable {
                                                if (guardLocked()) return@clickable
                                                beforeBackup = null
                                                writePkgParams(ColorStudioLogic.ADJUST_PKG, preset.adjustParams)
                                                vm.message = "Applied '${preset.title}'"
                                            }
                                            .padding(10.dp),
                                        verticalArrangement = Arrangement.spacedBy(2.dp),
                                    ) {
                                        Text(preset.title, style = Type.Small.copy(color = Palette.Text, fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(preset.subtitle, style = Type.Tiny, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                                if (pair.size == 1) Spacer(Modifier.weight(1f))
                            }
                        }

                        StudioPill("Open Imported .cube LUTs & Filters →", false, Modifier.fillMaxWidth()) {
                            vm.panel = Panel.Packages("filter", Panel.Target.Clip)
                        }
                    }
                }

                1 -> {
                    var activeKnob by remember { mutableStateOf(ColorStudioLogic.KNOBS.first()) }
                    val stored = adjustMap[activeKnob.key] ?: activeKnob.defaultValue
                    var value by remember(activeKnob.key, clip.id, stored) { mutableFloatStateOf(stored.toFloat()) }

                    Column(Modifier.fillMaxWidth().weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            ColorStudioLogic.KNOBS.forEach { knob ->
                                StudioPill(knob.label, activeKnob.key == knob.key) { activeKnob = knob }
                            }
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "${activeKnob.label}: ${if (activeKnob.unit == " EV") "%.2f".format(value) else value.toInt().toString()}${activeKnob.unit}",
                                style = Type.BodyStrong,
                                modifier = Modifier.weight(1f),
                            )
                            Text(
                                "Reset",
                                style = Type.Tiny.copy(color = Palette.Accent),
                                modifier = Modifier.clickable {
                                    value = activeKnob.defaultValue.toFloat()
                                    patchPkgKeys(ColorStudioLogic.ADJUST_PKG, adjustMap, mapOf(activeKnob.key to null), null)
                                },
                            )
                        }
                        Slider(
                            value = value.coerceIn(activeKnob.min.toFloat(), activeKnob.max.toFloat()),
                            onValueChange = {
                                value = it
                                patchPkgKeys(ColorStudioLogic.ADJUST_PKG, adjustMap, mapOf(activeKnob.key to it.toDouble()), "color-${activeKnob.key}")
                            },
                            onValueChangeFinished = { vm.endGesture() },
                            valueRange = activeKnob.min.toFloat()..activeKnob.max.toFloat(),
                            colors = SliderDefaults.colors(thumbColor = Palette.Accent, activeTrackColor = Palette.Accent),
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            StudioPill("Reset All Tone", false, Modifier.weight(1f)) {
                                writePkgParams(ColorStudioLogic.ADJUST_PKG, emptyMap())
                            }
                            StudioPill("LUTs & Filters", false, Modifier.weight(1f)) {
                                vm.panel = Panel.Packages("filter", Panel.Target.Clip)
                            }
                        }
                    }
                }

                2 -> {
                    Column(Modifier.fillMaxWidth().weight(1f)) {
                        WheelsSheet(
                            params = adjustJsonObj,
                            set = { delta, gesture -> patchPkgKeys(ColorStudioLogic.ADJUST_PKG, adjustMap, delta, gesture) },
                            done = { vm.endGesture() },
                            close = { tab = 0 },
                        )
                    }
                }

                3 -> {
                    Column(Modifier.fillMaxWidth().weight(1f)) {
                        HslSheet(
                            params = plusJsonObj,
                            set = { delta, gesture -> patchPkgKeys(ColorStudioLogic.ADJUST_PLUS_PKG, plusMap, delta, gesture) },
                            done = { vm.endGesture() },
                            close = { tab = 0 },
                        )
                    }
                }

                else -> {
                    Column(Modifier.fillMaxWidth().weight(1f)) {
                        GraphsSheet(
                            params = adjustJsonObj,
                            set = { delta, gesture -> patchPkgKeys(ColorStudioLogic.ADJUST_PKG, adjustMap, delta, gesture) },
                            done = { vm.endGesture() },
                            close = { tab = 0 },
                        )
                    }
                }
            }
        }
    }
}

private fun computeMeanRgbSuggestion(bmp: android.graphics.Bitmap): AutoBalanceSuggestion {
    val w = bmp.width.coerceAtLeast(1)
    val h = bmp.height.coerceAtLeast(1)
    val steps = 16
    var sumR = 0.0
    var sumG = 0.0
    var sumB = 0.0
    var count = 0
    for (iy in 0 until steps) {
        val y = (iy * h / steps).coerceIn(0, h - 1)
        for (ix in 0 until steps) {
            val x = (ix * w / steps).coerceIn(0, w - 1)
            val px = bmp.getPixel(x, y)
            sumR += (px shr 16) and 0xFF
            sumG += (px shr 8) and 0xFF
            sumB += px and 0xFF
            count++
        }
    }
    return ColorStudioLogic.suggestAutoBalanceFromMeanRgb(sumR / count, sumG / count, sumB / count)
}

@Composable
internal fun StudioPill(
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
            .padding(horizontal = 8.dp),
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
