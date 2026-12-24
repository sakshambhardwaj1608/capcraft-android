package io.github.artcraftandroid.capcraft.ui.editor.panels

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import io.github.artcraftandroid.capcraft.core.RowKind
import io.github.artcraftandroid.capcraft.ui.Palette
import io.github.artcraftandroid.capcraft.ui.Type
import io.github.artcraftandroid.capcraft.ui.editor.EditorViewModel
import io.github.artcraftandroid.capcraft.ui.editor.Panel
import org.json.JSONArray
import org.json.JSONObject

/**
 * Phase D — VFX & Compositing Studio.
 * Manages the full non-destructive `videoEffects` stack (`enabled` bypass, reorder, duplicate,
 * reset, remove, preserving `AppliedFilter.keys`), curated verified effects, Luma/Chroma/Feather
 * keyers, blend modes, opacity, masks, and adjustment layers.
 */
@Composable
fun VfxStudioPanel(vm: EditorViewModel) {
    val clip = vm.selectedClip ?: run { vm.panel = null; return }
    val locked = vm.isClipLocked(clip.id)
    val rowKind = vm.rowOf(clip.id)?.kind
    val isLayer = clip.kind == "layer"
    val isOverlay = rowKind == RowKind.OVERLAY
    var tab by remember { mutableIntStateOf(0) }
    val stack = remember(clip.json) { VfxStudioLogic.parseStack(clip.json) }
    val clipJsonObj = remember(clip.json) { runCatching { JSONObject(clip.json) }.getOrNull() }

    fun guardLocked(): Boolean {
        if (locked) {
            vm.message = "Track is locked — unlock it in Tracks to edit VFX"
            return true
        }
        return false
    }

    fun writeStack(next: List<VfxStackItem>, gesture: String? = null) {
        if (guardLocked()) return
        val serialized = VfxStudioLogic.serializeStack(next)
        vm.patch(clip.id, JSONObject().put("videoEffects", JSONArray(serialized)), gesture)
    }

    PanelFrame("VFX & Compositing", vm, height = 415.dp) {
        Column(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("Stack (${stack.size})", "Add FX", "Keying", "Composite").forEachIndexed { idx, label ->
                    StudioPill(label, tab == idx, Modifier.weight(1f)) { tab = idx }
                }
            }

            androidx.compose.foundation.layout.Box(Modifier.fillMaxWidth().weight(1f)) {
                when (tab) {
                    0 -> StackTab(
                    stack = stack,
                    isLayer = isLayer,
                    onToggle = { idx -> writeStack(VfxStudioLogic.toggleEnabled(stack, idx)) },
                    onMove = { from, to -> writeStack(VfxStudioLogic.moveItem(stack, from, to)) },
                    onDuplicate = { idx ->
                        writeStack(VfxStudioLogic.duplicateItem(stack, idx))
                        vm.message = "Duplicated '${VfxStudioLogic.displayName(stack[idx].id)}'"
                    },
                    onReset = { idx ->
                        writeStack(VfxStudioLogic.resetItemParams(stack, idx))
                        vm.message = "Reset '${VfxStudioLogic.displayName(stack[idx].id)}'"
                    },
                    onRemove = { idx ->
                        val name = VfxStudioLogic.displayName(stack[idx].id)
                        writeStack(VfxStudioLogic.removeItem(stack, idx))
                        vm.message = "Removed '$name'"
                    },
                    onClearAll = {
                        writeStack(emptyList())
                        vm.message = "Cleared effect stack (undoable)"
                    },
                    onOpenAdd = { tab = 1 },
                    onOpenColor = { vm.panel = Panel.ColorStudio },
                    onOpenLayerAdjust = { vm.panel = Panel.LayerAdjust },
                )

                1 -> AddFxTab(
                    onAdd = { def ->
                        writeStack(VfxStudioLogic.addEffect(stack, def))
                        vm.message = "Added '${def.name}'"
                    },
                    onAddAdjustmentLayer = {
                        vm.addLayer(VfxStudioLogic.ADJUST_ID, "Adjustment Layer")
                        vm.message = "Added Adjustment Layer at playhead"
                    },
                    onAddBlurLayer = {
                        vm.addLayer(VfxStudioLogic.GAUSSIAN_BLUR_ID, "Gaussian Blur Layer")
                        vm.message = "Added Blur Layer at playhead"
                    },
                    onOpenLibrary = {
                        vm.panel = Panel.Packages("effect", if (isLayer) Panel.Target.Layer else Panel.Target.Clip)
                    },
                )

                2 -> KeyingTab(
                    stack = stack,
                    onToggle = { id, on -> writeStack(VfxStudioLogic.upsertEffectEnabled(stack, id, on)) },
                    onParam = { id, key, v, gesture -> writeStack(VfxStudioLogic.upsertKeyerParam(stack, id, key, v), gesture) },
                    onDone = { vm.endGesture() },
                    onOpenChromaPicker = { vm.panel = Panel.Chroma },
                    onOpenRemoveBg = { vm.panel = Panel.RemoveBg },
                )

                else -> CompositeTab(
                    currentBlend = clipJsonObj?.optString("blend")?.ifEmpty { "normal" } ?: "normal",
                    currentOpacity = clipJsonObj?.optDouble("opacity", 1.0)?.toFloat() ?: 1f,
                    isOverlay = isOverlay,
                    isLayer = isLayer,
                    onBlend = { blendId ->
                        if (guardLocked()) return@CompositeTab
                        vm.patch(clip.id, JSONObject().put("blend", if (blendId == "normal") "" else blendId))
                    },
                    onOpacity = { v ->
                        if (guardLocked()) return@CompositeTab
                        vm.patch(clip.id, JSONObject().put("opacity", v.toDouble()), "vfx-opacity")
                    },
                    onDone = { vm.endGesture() },
                    onOpenMask = { vm.panel = Panel.Mask },
                    onOpenMotion = { vm.panel = Panel.MotionStudio },
                    onOpenLayerOrder = { vm.panel = Panel.Layer },
                    onOpenObjectScope = { vm.panel = Panel.EffectObject },
                    onAddAdjustmentLayer = {
                        vm.addLayer(VfxStudioLogic.ADJUST_ID, "Adjustment Layer")
                        vm.message = "Added Adjustment Layer at playhead"
                    },
                )
                }
            }
        }
    }
}

@Composable
private fun StackTab(
    stack: List<VfxStackItem>,
    isLayer: Boolean,
    onToggle: (Int) -> Unit,
    onMove: (Int, Int) -> Unit,
    onDuplicate: (Int) -> Unit,
    onReset: (Int) -> Unit,
    onRemove: (Int) -> Unit,
    onClearAll: () -> Unit,
    onOpenAdd: () -> Unit,
    onOpenColor: () -> Unit,
    onOpenLayerAdjust: () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (stack.isEmpty()) {
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Palette.Card)
                    .border(1.dp, Palette.Divider, RoundedCornerShape(10.dp)).padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text("No effects in this stack yet", style = Type.BodyStrong)
                Text("Add blur, glow, grain, glitch, light leaks, or keyers non-destructively.", style = Type.Tiny)
                StudioPill("+ Add VFX Effect", true, Modifier.fillMaxWidth(), onClick = onOpenAdd)
            }
            return@Column
        }

        Text(
            "Top-to-bottom render order. Toggle OFF to bypass without losing settings.",
            style = Type.Tiny,
        )

        stack.forEachIndexed { idx, item ->
            val name = VfxStudioLogic.displayName(item.id)
            val cat = VfxStudioLogic.categoryOf(item.id)
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Palette.Card)
                    .border(1.dp, if (item.enabled) Palette.Accent.copy(alpha = 0.45f) else Palette.Divider, RoundedCornerShape(10.dp))
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            "${idx + 1}. $name",
                            style = Type.Small.copy(
                                color = if (item.enabled) Palette.Text else Palette.TextSecondary,
                                fontWeight = FontWeight.SemiBold,
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val meta = buildString {
                            append(cat)
                            if (item.params.isNotEmpty()) append(" · ${item.params.size} param(s)")
                            if (item.hasAnimatedKeys) append(" · Animated")
                            if (!item.enabled) append(" · Bypassed")
                        }
                        Text(meta, style = Type.Tiny, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    StudioPill(if (item.enabled) "ON" else "OFF", item.enabled) { onToggle(idx) }
                }

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    StudioPill("▲", false, Modifier.weight(0.6f)) { if (idx > 0) onMove(idx, idx - 1) }
                    StudioPill("▼", false, Modifier.weight(0.6f)) { if (idx < stack.lastIndex) onMove(idx, idx + 1) }
                    StudioPill("Copy", false, Modifier.weight(1f)) { onDuplicate(idx) }
                    StudioPill("Reset", false, Modifier.weight(1f)) { onReset(idx) }
                    StudioPill("✕", false, Modifier.weight(0.7f), danger = true) { onRemove(idx) }
                }
            }
        }

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (isLayer) {
                StudioPill("Layer Settings", false, Modifier.weight(1f), onClick = onOpenLayerAdjust)
            } else {
                StudioPill("Color Studio", false, Modifier.weight(1f), onClick = onOpenColor)
            }
            StudioPill("Clear All FX", false, Modifier.weight(1f), danger = true, onClick = onClearAll)
        }
    }
}

@Composable
private fun AddFxTab(
    onAdd: (VfxCatalogItem) -> Unit,
    onAddAdjustmentLayer: () -> Unit,
    onAddBlurLayer: () -> Unit,
    onOpenLibrary: () -> Unit,
) {
    var selectedCat by remember { mutableStateOf("All") }
    val filtered = remember(selectedCat) {
        if (selectedCat == "All") VfxStudioLogic.VFX_CATALOG
        else VfxStudioLogic.VFX_CATALOG.filter { it.category == selectedCat }
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            VfxStudioLogic.CATEGORIES.forEach { cat ->
                StudioPill(cat, selectedCat == cat) { selectedCat = cat }
            }
        }
        Column(
            Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                StudioPill("+ Adjustment Layer", true, Modifier.weight(1f), onClick = onAddAdjustmentLayer)
                StudioPill("+ Blur Layer", false, Modifier.weight(1f), onClick = onAddBlurLayer)
            }
            filtered.chunked(2).forEach { pair ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    pair.forEach { def ->
                        Column(
                            Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(Palette.Card)
                                .border(1.dp, Palette.Divider, RoundedCornerShape(10.dp))
                                .clickable { onAdd(def) }
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(def.name, style = Type.Small.copy(color = Palette.Text, fontWeight = FontWeight.SemiBold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(def.category, style = Type.Tiny.copy(color = Palette.Accent))
                            Text(def.description, style = Type.Tiny, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
            StudioPill("Browse Full Effect Library (250+) →", false, Modifier.fillMaxWidth(), onClick = onOpenLibrary)
        }
    }
}

@Composable
private fun KeyingTab(
    stack: List<VfxStackItem>,
    onToggle: (String, Boolean) -> Unit,
    onParam: (String, String, Double, String?) -> Unit,
    onDone: () -> Unit,
    onOpenChromaPicker: () -> Unit,
    onOpenRemoveBg: () -> Unit,
) {
    val lumaOn = VfxStudioLogic.isKeyerActive(stack, VfxStudioLogic.LUMA_KEY_ID)
    val chromaOn = VfxStudioLogic.isKeyerActive(stack, VfxStudioLogic.CHROMA_KEY_ID)
    val featherOn = VfxStudioLogic.isKeyerActive(stack, VfxStudioLogic.FEATHER_EDGE_ID)

    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // Luma Key card
        KeyerCard(
            title = "Luma Key",
            subtitle = "Remove dark backgrounds (fire/smoke) or invert to key lights.",
            enabled = lumaOn,
            onToggle = { onToggle(VfxStudioLogic.LUMA_KEY_ID, it) },
        ) {
            InlineParamSlider(
                label = "Threshold",
                unit = "%",
                stored = VfxStudioLogic.paramOf(stack, VfxStudioLogic.LUMA_KEY_ID, "threshold", 10.0),
                range = 0f..100f,
                onChange = { onParam(VfxStudioLogic.LUMA_KEY_ID, "threshold", it, "luma-threshold") },
                onDone = onDone,
            )
            InlineParamSlider(
                label = "Softness",
                unit = "%",
                stored = VfxStudioLogic.paramOf(stack, VfxStudioLogic.LUMA_KEY_ID, "softness", 10.0),
                range = 0f..50f,
                onChange = { onParam(VfxStudioLogic.LUMA_KEY_ID, "softness", it, "luma-softness") },
                onDone = onDone,
            )
            val inverted = VfxStudioLogic.paramOf(stack, VfxStudioLogic.LUMA_KEY_ID, "invert", 0.0) >= 0.5
            StudioPill(if (inverted) "Mode: Key Highlights (Inverted)" else "Mode: Key Shadows (Dark)", inverted, Modifier.fillMaxWidth()) {
                onParam(VfxStudioLogic.LUMA_KEY_ID, "invert", if (inverted) 0.0 else 1.0, null)
            }
        }

        // Chroma Key card
        KeyerCard(
            title = "Chroma / Color Key",
            subtitle = "Remove green, blue, or custom screen colors with spill suppression.",
            enabled = chromaOn,
            onToggle = { onToggle(VfxStudioLogic.CHROMA_KEY_ID, it) },
        ) {
            InlineParamSlider(
                label = "Similarity",
                unit = "%",
                stored = VfxStudioLogic.paramOf(stack, VfxStudioLogic.CHROMA_KEY_ID, "similarity", 30.0),
                range = 1f..60f,
                onChange = { onParam(VfxStudioLogic.CHROMA_KEY_ID, "similarity", it, "chroma-sim") },
                onDone = onDone,
            )
            InlineParamSlider(
                label = "Softness",
                unit = "%",
                stored = VfxStudioLogic.paramOf(stack, VfxStudioLogic.CHROMA_KEY_ID, "softness", 10.0),
                range = 0f..50f,
                onChange = { onParam(VfxStudioLogic.CHROMA_KEY_ID, "softness", it, "chroma-soft") },
                onDone = onDone,
            )
            InlineParamSlider(
                label = "Spill Cleanup",
                unit = "%",
                stored = VfxStudioLogic.paramOf(stack, VfxStudioLogic.CHROMA_KEY_ID, "spill", 50.0),
                range = 0f..100f,
                onChange = { onParam(VfxStudioLogic.CHROMA_KEY_ID, "spill", it, "chroma-spill") },
                onDone = onDone,
            )
            StudioPill("Pick Screen Color on Frame →", false, Modifier.fillMaxWidth(), onClick = onOpenChromaPicker)
        }

        // Feather Edge card
        KeyerCard(
            title = "Feather Edge",
            subtitle = "Smooth hard cutout or overlay edges.",
            enabled = featherOn,
            onToggle = { onToggle(VfxStudioLogic.FEATHER_EDGE_ID, it) },
        ) {
            InlineParamSlider(
                label = "Amount",
                unit = "%",
                stored = VfxStudioLogic.paramOf(stack, VfxStudioLogic.FEATHER_EDGE_ID, "amount", 30.0),
                range = 0f..100f,
                onChange = { onParam(VfxStudioLogic.FEATHER_EDGE_ID, "amount", it, "feather-amt") },
                onDone = onDone,
            )
        }

        StudioPill("Open AI Background Removal →", false, Modifier.fillMaxWidth(), onClick = onOpenRemoveBg)
    }
}

@Composable
private fun CompositeTab(
    currentBlend: String,
    currentOpacity: Float,
    isOverlay: Boolean,
    isLayer: Boolean,
    onBlend: (String) -> Unit,
    onOpacity: (Float) -> Unit,
    onDone: () -> Unit,
    onOpenMask: () -> Unit,
    onOpenMotion: () -> Unit,
    onOpenLayerOrder: () -> Unit,
    onOpenObjectScope: () -> Unit,
    onAddAdjustmentLayer: () -> Unit,
) {
    var opacity by remember(currentOpacity) { mutableFloatStateOf(currentOpacity.coerceIn(0f, 1f)) }

    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Blend Mode (${VfxStudioLogic.BLEND_MODES.firstOrNull { it.id == currentBlend }?.label ?: "Normal"})", style = Type.Small.copy(color = Palette.Text, fontWeight = FontWeight.SemiBold))
        if (!isOverlay && !isLayer) {
            Text("Blend modes apply visibly when this clip sits above another track (Overlay).", style = Type.Tiny)
        }
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            VfxStudioLogic.BLEND_MODES.forEach { mode ->
                StudioPill(mode.label, currentBlend == mode.id) { onBlend(mode.id) }
            }
        }

        Text("Layer Opacity: ${(opacity * 100).toInt()}%", style = Type.Small.copy(color = Palette.Text, fontWeight = FontWeight.SemiBold))
        Slider(
            value = opacity,
            onValueChange = {
                opacity = it
                onOpacity(it)
            },
            onValueChangeFinished = onDone,
            valueRange = 0f..1f,
            colors = SliderDefaults.colors(thumbColor = Palette.Accent, activeTrackColor = Palette.Accent),
        )

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            StudioPill("Shape & Invert Mask", false, Modifier.weight(1f), onClick = onOpenMask)
            StudioPill("Animate Mask", false, Modifier.weight(1f), onClick = onOpenMotion)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            if (isOverlay || isLayer) {
                StudioPill("Layer Order", false, Modifier.weight(1f), onClick = onOpenLayerOrder)
            }
            if (isLayer) {
                StudioPill("Effect Reach", false, Modifier.weight(1f), onClick = onOpenObjectScope)
            }
            StudioPill("+ Adjustment Layer", true, Modifier.weight(1f), onClick = onAddAdjustmentLayer)
        }

        Text(
            "Note: Alpha compositing, 14 blend modes, shape/feathered/inverted/animated masks, and adjustment layers are live. Track mattes and node-graph compositing are not yet supported on mobile.",
            style = Type.Tiny,
        )
    }
}

@Composable
private fun KeyerCard(
    title: String,
    subtitle: String,
    enabled: Boolean,
    onToggle: (Boolean) -> Unit,
    content: @Composable () -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Palette.Card)
            .border(1.dp, if (enabled) Palette.Accent.copy(alpha = 0.45f) else Palette.Divider, RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = Type.Small.copy(color = Palette.Text, fontWeight = FontWeight.SemiBold))
                Text(subtitle, style = Type.Tiny)
            }
            Switch(
                checked = enabled,
                onCheckedChange = onToggle,
                colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = Palette.Accent),
            )
        }
        if (enabled) {
            Spacer(Modifier.height(2.dp))
            content()
        }
    }
}

@Composable
private fun InlineParamSlider(
    label: String,
    unit: String,
    stored: Double,
    range: ClosedFloatingPointRange<Float>,
    onChange: (Double) -> Unit,
    onDone: () -> Unit,
) {
    var value by remember(label, stored) { mutableFloatStateOf(stored.toFloat().coerceIn(range.start, range.endInclusive)) }
    Column {
        Text("$label: ${value.toInt()}$unit", style = Type.Tiny.copy(color = Palette.Accent))
        Slider(
            value = value,
            onValueChange = {
                value = it
                onChange(it.toDouble())
            },
            onValueChangeFinished = onDone,
            valueRange = range,
            colors = SliderDefaults.colors(thumbColor = Palette.Accent, activeTrackColor = Palette.Accent),
        )
    }
}
