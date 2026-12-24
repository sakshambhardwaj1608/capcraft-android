package io.github.artcraftandroid.capcraft.ui.editor.panels

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.artcraftandroid.capcraft.engine.Threads
import io.github.artcraftandroid.capcraft.engine.userMessage
import io.github.artcraftandroid.capcraft.ui.Palette
import io.github.artcraftandroid.capcraft.ui.Type
import io.github.artcraftandroid.capcraft.ui.editor.EditorViewModel
import io.github.artcraftandroid.capcraft.ui.editor.Panel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Phase C — Audio Studio backed by real FFmpeg filter packages (`concat.loudness`, `concat.denoise`,
 * `concat.enhance-voice`, `concat.bass`, `concat.treble`, `capcraft.sub-boost`, `capcraft.crisp`,
 * `capcraft.broadcast`), Rust `matchLoudness` / `removePauses`, and real undoable Auto-Ducking
 * volume keyframes.
 */
@Composable
fun AudioStudioPanel(vm: EditorViewModel) {
    val clip = vm.selectedClip ?: run { vm.panel = null; return }
    val locked = vm.isClipLocked(clip.id)
    val scope = rememberCoroutineScope()
    var tab by remember { mutableIntStateOf(0) }
    val activeEffects = remember(clip.json) { AudioStudioLogic.extractActiveEffects(clip.json) }

    fun guardLocked(): Boolean {
        if (locked) {
            vm.message = "Track is locked — unlock it in Tracks to edit audio"
            return true
        }
        return false
    }

    fun setEffect(id: String, value: Double?, gesture: String? = null) {
        if (guardLocked()) return
        val nextArr = AudioStudioLogic.upsertEffectJson(clip.json, id, value)
        vm.patch(clip.id, JSONObject().put("filters", JSONArray(nextArr)), gesture)
    }

    PanelFrame("Audio Studio", vm, height = 395.dp) {
        Column(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf("Clean & Master", "Tone & EQ", "Auto-Duck").forEachIndexed { idx, label ->
                    StudioPill(label, tab == idx, Modifier.weight(1f)) { tab = idx }
                }
            }

            when (tab) {
                0 -> {
                    Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("One-Tap Mastering Presets", style = Type.Small.copy(color = Palette.Text, fontWeight = FontWeight.SemiBold))
                        AudioStudioLogic.MASTERING_PRESETS.chunked(2).forEach { pair ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                pair.forEach { preset ->
                                    Column(
                                        Modifier.weight(1f).clip(RoundedCornerShape(10.dp)).background(Palette.Card)
                                            .border(1.dp, Palette.Divider, RoundedCornerShape(10.dp))
                                            .clickable {
                                                if (guardLocked()) return@clickable
                                                val nextArr = AudioStudioLogic.applyPresetFiltersJson(clip.json, preset)
                                                vm.patch(clip.id, JSONObject().put("filters", JSONArray(nextArr)))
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

                        AudioStudioLogic.EFFECTS.filter { it.group == "Clean" }.forEach { def ->
                            AudioEffectRow(
                                def = def,
                                activeValue = activeEffects[def.id],
                                onToggle = { on -> setEffect(def.id, if (on) def.defaultValue else null) },
                                onChange = { v -> setEffect(def.id, v, "audio-${def.id}") },
                                onDone = { vm.endGesture() },
                            )
                        }

                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            StudioPill("Match All Loudness", false, Modifier.weight(1f)) {
                                if (guardLocked()) return@StudioPill
                                scope.launch {
                                    vm.busy = "Measuring loudness..."
                                    val res = withContext(Threads.commands) { runCatching { vm.session?.matchLoudness(clip.id, true) } }
                                    vm.busy = null
                                    res.getOrNull()?.let { vm.applyView(it); vm.message = "Matched loudness across audible clips" }
                                        ?: res.exceptionOrNull()?.let { vm.message = it.userMessage }
                                }
                            }
                            StudioPill("Remove Pauses", false, Modifier.weight(1f)) {
                                if (guardLocked()) return@StudioPill
                                scope.launch {
                                    vm.busy = "Detecting silence..."
                                    val res = withContext(Threads.commands) { runCatching { vm.session?.removePauses(600_000L, emptyList()) } }
                                    vm.busy = null
                                    res.getOrNull()?.let { vm.applyView(it.view); vm.message = "Removed silent pauses" }
                                        ?: res.exceptionOrNull()?.let { vm.message = it.userMessage }
                                }
                            }
                        }
                    }
                }

                1 -> {
                    Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("FFmpeg Tone, EQ & Limiter Chains", style = Type.Small.copy(color = Palette.Text, fontWeight = FontWeight.SemiBold))
                        AudioStudioLogic.EFFECTS.filter { it.group == "EQ" }.forEach { def ->
                            AudioEffectRow(
                                def = def,
                                activeValue = activeEffects[def.id],
                                onToggle = { on -> setEffect(def.id, if (on) def.defaultValue else null) },
                                onChange = { v -> setEffect(def.id, v, "audio-${def.id}") },
                                onDone = { vm.endGesture() },
                            )
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            StudioPill("Voice Filters", false, Modifier.weight(1f)) { vm.panel = Panel.Packages("audio", Panel.Target.Clip) }
                            StudioPill("Isolate Voice", false, Modifier.weight(1f)) { vm.panel = Panel.IsolateVoice }
                        }
                    }
                }

                else -> {
                    var duckLevel by remember { mutableDoubleStateOf(0.25) }
                    Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Automatic Music Ducking", style = Type.BodyStrong)
                        Text(
                            "Lowers this clip's volume with smooth undoable keyframes whenever speech or other audible clips play on another track.",
                            style = Type.Tiny,
                        )
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            listOf(0.15 to "15%", 0.25 to "25%", 0.35 to "35%", 0.50 to "50%").forEach { (lvl, lbl) ->
                                StudioPill(lbl, duckLevel == lvl, Modifier.weight(1f)) { duckLevel = lvl }
                            }
                        }
                        StudioPill("Apply Auto-Duck Under Other Audio", true, Modifier.fillMaxWidth()) {
                            if (guardLocked()) return@StudioPill
                            val targetEnd = clip.startUs + clip.durationUs
                            val others = vm.timeline?.rows.orEmpty()
                                .filter { !it.muted }
                                .flatMap { it.clips }
                                .filter { it.id != clip.id && it.trackId != clip.trackId && it.audible && !it.muted }
                                .filter { it.startUs < targetEnd && it.startUs + it.durationUs > clip.startUs }
                                .map { TimeRangeUs(it.startUs, it.startUs + it.durationUs) }
                            val batch = AudioStudioLogic.buildAutoDuckingBatchJson(
                                targetClipId = clip.id,
                                targetStartUs = clip.startUs,
                                targetDurationUs = clip.durationUs,
                                speechRanges = others,
                                normalVolume = clip.volume.coerceIn(0.2, 2.0),
                                duckVolume = duckLevel,
                            )
                            if (batch == null) {
                                vm.message = "No overlapping speech/audio clips found on other tracks"
                            } else {
                                vm.edit { applyBatch(batch) }
                                vm.message = "Auto-ducked to ${(duckLevel * 100).toInt()}% under ${others.size} overlapping clip(s)"
                            }
                        }
                        StudioPill("Clear Volume Keyframes", false, Modifier.fillMaxWidth(), danger = true) {
                            if (guardLocked()) return@StudioPill
                            val clear = MotionStudioLogic.clearClipKeysJson(clip.id, "volume")
                            vm.edit { apply(clear, null) }
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            StudioPill("Volume", false, Modifier.weight(1f)) { vm.panel = Panel.Volume }
                            StudioPill("Fade", false, Modifier.weight(1f)) { vm.panel = Panel.Fade }
                            StudioPill("Voiceover", false, Modifier.weight(1f)) { vm.panel = Panel.Voiceover }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AudioEffectRow(
    def: AudioEffectDef,
    activeValue: Double?,
    onToggle: (Boolean) -> Unit,
    onChange: (Double) -> Unit,
    onDone: () -> Unit,
) {
    val enabled = activeValue != null
    var sliderVal by remember(def.id, activeValue) { mutableFloatStateOf((activeValue ?: def.defaultValue).toFloat()) }

    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Palette.Card)
            .border(1.dp, if (enabled) Palette.Accent.copy(alpha = 0.45f) else Palette.Divider, RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(def.label, style = Type.Small.copy(color = Palette.Text, fontWeight = FontWeight.SemiBold))
                Text(def.description, style = Type.Tiny)
            }
            Switch(
                checked = enabled,
                onCheckedChange = onToggle,
                colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = Palette.Accent),
            )
        }
        if (enabled) {
            Spacer(Modifier.height(2.dp))
            Text("${"%.1f".format(sliderVal)}${def.unit}", style = Type.Tiny.copy(color = Palette.Accent))
            Slider(
                value = sliderVal.coerceIn(def.min.toFloat(), def.max.toFloat()),
                onValueChange = {
                    sliderVal = it
                    onChange(it.toDouble())
                },
                onValueChangeFinished = onDone,
                valueRange = def.min.toFloat()..def.max.toFloat(),
                colors = SliderDefaults.colors(thumbColor = Palette.Accent, activeTrackColor = Palette.Accent),
            )
        }
    }
}
