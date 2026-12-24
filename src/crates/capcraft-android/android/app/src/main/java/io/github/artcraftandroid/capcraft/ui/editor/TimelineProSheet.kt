package io.github.artcraftandroid.capcraft.ui.editor

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.artcraftandroid.capcraft.core.ProjectHealthReport
import io.github.artcraftandroid.capcraft.core.ProjectSnapshot
import io.github.artcraftandroid.capcraft.core.RowKind
import io.github.artcraftandroid.capcraft.core.checkProjectIntegrity
import io.github.artcraftandroid.capcraft.core.cleanProjectCache
import io.github.artcraftandroid.capcraft.core.createProjectSnapshot
import io.github.artcraftandroid.capcraft.core.deleteProjectSnapshot
import io.github.artcraftandroid.capcraft.core.listProjectSnapshots
import io.github.artcraftandroid.capcraft.core.restoreProjectSnapshot
import io.github.artcraftandroid.capcraft.engine.DeviceCapabilities
import io.github.artcraftandroid.capcraft.engine.Threads
import io.github.artcraftandroid.capcraft.engine.clock
import io.github.artcraftandroid.capcraft.engine.formatBytes
import io.github.artcraftandroid.capcraft.engine.userMessage
import io.github.artcraftandroid.capcraft.ui.Glyph
import io.github.artcraftandroid.capcraft.ui.LucideIcons
import io.github.artcraftandroid.capcraft.ui.Palette
import io.github.artcraftandroid.capcraft.ui.Type
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Phase A Professional Timeline & Project Stability Sheet:
 * - Tracks: Mute, Hide/Show, Solo, Lock, Rename, RAM-aware track budget
 * - Markers: Add at playhead, jump prev/next, delete (all undoable via Timeline.extra)
 * - Find: Live search across all clips on every track, tap to seek & select
 * - Health & Snapshots: Integrity audit, missing media relink, safe cache cleanup, version snapshots
 */
@Composable
fun TimelineProSheet(vm: EditorViewModel, onDismiss: () -> Unit) {
    BackHandler(onBack = onDismiss)
    val context = LocalContext.current
    var tab by remember { mutableIntStateOf(0) }

    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0xB3000000))
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .height(470.dp)
                .clip(RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
                .background(Palette.Panel)
                .border(1.dp, Palette.Divider, RoundedCornerShape(topStart = 18.dp, topEnd = 18.dp))
                .clickable(enabled = false) {}
                .navigationBarsPadding()
                .imePadding(),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Timeline & Project", style = Type.Title, modifier = Modifier.weight(1f))
                SheetPill(if (vm.timelineExpanded) "Compact View" else "Expand View", vm.timelineExpanded) {
                    vm.timelineExpanded = !vm.timelineExpanded
                }
                Spacer(Modifier.width(8.dp))
                SheetPill(if (vm.snappingEnabled) "Snap ON" else "Snap OFF", vm.snappingEnabled) {
                    vm.snappingEnabled = !vm.snappingEnabled
                }
                Spacer(Modifier.width(6.dp))
                Box(Modifier.size(32.dp).clickable(onClick = onDismiss), contentAlignment = Alignment.Center) {
                    Glyph(LucideIcons.X, Palette.TextSecondary, size = 18.dp, description = "Close")
                }
            }

            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                listOf("Tracks", "Markers", "Find", "Health & Snapshots").forEachIndexed { idx, label ->
                    val on = tab == idx
                    Box(
                        Modifier
                            .weight(if (idx == 3) 1.35f else 0.9f)
                            .height(32.dp)
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (on) Palette.Accent else Palette.Card)
                            .clickable { tab = idx },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            label,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            style = Type.Tiny.copy(
                                color = if (on) Palette.OnAccent else Palette.DockText,
                                fontWeight = FontWeight.SemiBold,
                            ),
                        )
                    }
                }
            }

            Box(Modifier.weight(1f).fillMaxWidth()) {
                when (tab) {
                    0 -> TracksTab(vm, context)
                    1 -> MarkersTab(vm)
                    2 -> FindClipsTab(vm, onDismiss)
                    else -> HealthAndSnapshotsTab(vm)
                }
            }
        }
    }
}

@Composable
private fun TracksTab(vm: EditorViewModel, context: android.content.Context) {
    val rows = orderedRows(vm.timeline?.rows.orEmpty())
    val locked = vm.lockedTracks()
    val customNames = vm.trackNames()
    val ramBytes = remember { DeviceCapabilities.liveSnapshot(context).totalRamBytes }
    val budget = remember(ramBytes) { TimelineProLogic.recommendedActiveTrackBudget(ramBytes) }
    var renamingTrack by remember { mutableStateOf<Pair<String, String>?>(null) }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                "Active tracks: ${rows.size} (6 GB RAM target recommends ≤ $budget)",
                style = Type.Tiny.copy(color = if (rows.size > budget) Color(0xFFFBBF24) else Palette.TextSecondary),
                modifier = Modifier.weight(1f),
            )
        }
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(rows, key = { it.trackId }) { row ->
                val isLocked = row.trackId in locked
                val roleLabel = row.kind.name.lowercase().replaceFirstChar { it.uppercase() }
                val displayName = customNames[row.trackId] ?: roleLabel
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Palette.Card)
                        .border(1.dp, if (isLocked) Color(0xFFFBBF24).copy(alpha = 0.4f) else Palette.Divider, RoundedCornerShape(10.dp))
                        .padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            "$displayName ($roleLabel)",
                            style = Type.Small.copy(color = Palette.Text, fontWeight = FontWeight.SemiBold),
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text("${row.clips.size} clips", style = Type.Tiny)
                        Spacer(Modifier.width(8.dp))
                        Text(
                            "Rename",
                            style = Type.Tiny.copy(color = Palette.Accent),
                            modifier = Modifier.clickable { renamingTrack = row.trackId to displayName },
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        SheetPill(if (row.muted) "Unmute" else "Mute", row.muted, Modifier.weight(1f)) {
                            vm.setTrackMuted(row.trackId, !row.muted)
                        }
                        SheetPill(if (row.visible) "Hide" else "Show", !row.visible, Modifier.weight(1f)) {
                            vm.setTrackVisible(row.trackId, !row.visible)
                        }
                        val soloed = rows.size > 1 && !row.muted && rows.filter { it.trackId != row.trackId }.all { it.muted }
                        SheetPill("Solo", soloed, Modifier.weight(0.85f)) {
                            vm.toggleTrackSolo(row.trackId)
                        }
                        SheetPill(if (isLocked) "Unlock" else "Lock", isLocked, Modifier.weight(1f)) {
                            vm.toggleTrackLock(row.trackId)
                        }
                    }
                }
            }
        }
    }

    renamingTrack?.let { (trackId, current) ->
        var text by remember(trackId) { mutableStateOf(current) }
        Box(
            Modifier.fillMaxSize().background(Color(0xAA000000)).clickable { renamingTrack = null },
            contentAlignment = Alignment.Center,
        ) {
            Column(
                Modifier.padding(24.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Palette.Panel).clickable(enabled = false) {}.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("Rename Track", style = Type.BodyStrong)
                MiniInput(text, { text = it.take(32) }, "Track name")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    SheetPill("Cancel", false, Modifier.weight(1f)) { renamingTrack = null }
                    SheetPill("Save", true, Modifier.weight(1f)) {
                        vm.renameTrack(trackId, text)
                        renamingTrack = null
                    }
                }
            }
        }
    }
}

@Composable
private fun MarkersTab(vm: EditorViewModel) {
    val markers = vm.markers()
    var label by remember { mutableStateOf("") }

    Column(Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.weight(1f)) { MiniInput(label, { label = it.take(40) }, "Marker at ${clock(vm.playhead)}") }
            SheetPill("+ Add", true) {
                vm.addMarkerAtPlayhead(label.ifBlank { "Marker @ ${clock(vm.playhead)}" })
                label = ""
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SheetPill("◀ Prev Marker", false, Modifier.weight(1f)) { vm.jumpMarker(forward = false) }
            SheetPill("Next Marker ▶", false, Modifier.weight(1f)) { vm.jumpMarker(forward = true) }
        }
        if (markers.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("No markers yet. Markers save with the project and support Undo.", style = Type.Small)
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(markers, key = { it.id }) { m ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(9.dp))
                            .background(Palette.Card)
                            .clickable { vm.stop(); vm.scrub(m.timeUs) }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(clock(m.timeUs), style = Type.Small.copy(color = Palette.Accent, fontWeight = FontWeight.Bold))
                        Spacer(Modifier.width(10.dp))
                        Text(m.label, style = Type.Small.copy(color = Palette.Text), modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("Del", style = Type.Tiny.copy(color = Palette.Danger), modifier = Modifier.clickable { vm.removeMarker(m.id) })
                    }
                }
            }
        }
    }
}

@Composable
private fun FindClipsTab(vm: EditorViewModel, onDismiss: () -> Unit) {
    var query by remember { mutableStateOf("") }
    val allClips = remember(vm.timeline?.revision) {
        vm.timeline?.rows.orEmpty().flatMap { row ->
            row.clips.map { c ->
                ClipSearchEntry(c.id, c.trackId, c.name, c.text, c.kind, c.startUs, c.durationUs)
            }
        }
    }
    val matches = remember(allClips, query) { TimelineProLogic.searchClips(allClips, query) }

    Column(Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        MiniInput(query, { query = it }, "Search clips by name, caption text, or kind...")
        if (matches.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("No matching clips.", style = Type.Small)
            }
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(matches, key = { it.id }) { clip ->
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(9.dp))
                            .background(Palette.Card)
                            .clickable {
                                vm.stop()
                                vm.select(clip.id)
                                vm.scrub(clip.startUs)
                                onDismiss()
                            }
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                clip.text.ifBlank { clip.name }.ifBlank { clip.kind },
                                style = Type.Small.copy(color = Palette.Text, fontWeight = FontWeight.Medium),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text("${clip.kind.uppercase()} · ${clock(clip.startUs)} (${"%.1f".format(clip.durationUs / 1_000_000.0)}s)", style = Type.Tiny)
                        }
                        Text("Jump", style = Type.Tiny.copy(color = Palette.Accent, fontWeight = FontWeight.SemiBold))
                    }
                }
            }
        }
    }
}

@Composable
private fun HealthAndSnapshotsTab(vm: EditorViewModel) {
    val scope = rememberCoroutineScope()
    var refresh by remember { mutableIntStateOf(0) }
    var health by remember { mutableStateOf<ProjectHealthReport?>(null) }
    var snapshots by remember { mutableStateOf<List<ProjectSnapshot>>(emptyList()) }
    var snapLabel by remember { mutableStateOf("") }
    var relinkTargetId by remember { mutableStateOf<String?>(null) }

    val relinkLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        val mediaId = relinkTargetId
        relinkTargetId = null
        if (uri != null && mediaId != null) {
            vm.relinkMedia(mediaId, uri) { refresh++ }
        }
    }

    LaunchedEffect(refresh, vm.timeline?.revision) {
        health = withContext(Threads.commands) { runCatching { checkProjectIntegrity(vm.path) }.getOrNull() }
        snapshots = withContext(Threads.commands) { runCatching { listProjectSnapshots(vm.path) }.getOrDefault(emptyList()) }
    }

    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        health?.let { h ->
            item {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Palette.Card)
                        .border(1.dp, if (h.documentValid && h.missingMedia.isEmpty()) Color(0xFF4ADE80).copy(alpha = 0.4f) else Color(0xFFFBBF24).copy(alpha = 0.5f), RoundedCornerShape(10.dp))
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        if (h.documentValid) "Project Schema Valid (${h.clipCount} clips)" else "Project Schema Issue Detected",
                        style = Type.Small.copy(color = if (h.documentValid) Color(0xFF4ADE80) else Palette.Danger, fontWeight = FontWeight.Bold),
                    )
                    Text(
                        "Media: ${formatBytes(h.mediaBytes.toLong())} · Cache: ${formatBytes(h.disposableCacheBytes.toLong())} · Snapshots: ${formatBytes(h.snapshotBytes.toLong())}",
                        style = Type.Tiny,
                    )
                    h.issues.forEach { Text("• $it", style = Type.Tiny.copy(color = Color(0xFFFBBF24))) }
                    Spacer(Modifier.height(4.dp))
                    SheetPill("Clean Disposable Cache (${formatBytes(h.disposableCacheBytes.toLong())})", false, Modifier.fillMaxWidth()) {
                        scope.launch {
                            val freed = withContext(Threads.commands) { runCatching { cleanProjectCache(vm.path) }.getOrDefault(0uL).toLong() }
                            vm.message = "Cleaned ${formatBytes(freed)} (source media & reversed copies kept)"
                            refresh++
                        }
                    }
                }
            }
            if (h.missingMedia.isNotEmpty()) {
                items(h.missingMedia, key = { it.mediaId }) { m ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp)).background(Palette.Danger.copy(alpha = 0.12f)).padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Missing: ${m.name}", style = Type.Small.copy(color = Palette.Text))
                            Text(m.kind.uppercase(), style = Type.Tiny)
                        }
                        SheetPill("Relink", true) {
                            relinkTargetId = m.mediaId
                            relinkLauncher.launch(arrayOf("video/*", "image/*", "audio/*"))
                        }
                    }
                }
            }
        }

        item {
            Spacer(Modifier.height(4.dp))
            Text("Version Snapshots (manifest-only, no media duplication)", style = Type.Small.copy(color = Palette.Text, fontWeight = FontWeight.SemiBold))
            Spacer(Modifier.height(4.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { MiniInput(snapLabel, { snapLabel = it.take(40) }, "Snapshot label (e.g. Before color)") }
                SheetPill("Save", true) {
                    scope.launch {
                        vm.saveNow()
                        withContext(Threads.commands) {
                            runCatching { createProjectSnapshot(vm.path, snapLabel.ifBlank { "Manual Snapshot" }) }
                        }.onSuccess {
                            snapLabel = ""
                            vm.message = "Saved snapshot '${it.label}'"
                            refresh++
                        }.onFailure { vm.message = it.userMessage }
                    }
                }
            }
        }

        if (snapshots.isEmpty()) {
            item { Text("No snapshots saved yet.", style = Type.Tiny) }
        } else {
            items(snapshots, key = { it.id }) { s ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp)).background(Palette.Card).padding(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(s.label, style = Type.Small.copy(color = Palette.Text, fontWeight = FontWeight.Medium), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            "${fmtSnapTime(s.createdMs)} · ${s.clipCount} clips · ${clock(s.durationUs)}",
                            style = Type.Tiny,
                        )
                    }
                    SheetPill("Restore", true) {
                        scope.launch {
                            vm.saveNow()
                            withContext(Threads.commands) {
                                runCatching { restoreProjectSnapshot(vm.path, s.id) }
                            }.onSuccess {
                                vm.reloadSessionAfterRestore()
                                refresh++
                            }.onFailure { vm.message = it.userMessage }
                        }
                    }
                    Spacer(Modifier.width(6.dp))
                    Text("Del", style = Type.Tiny.copy(color = Palette.Danger), modifier = Modifier.clickable {
                        scope.launch {
                            withContext(Threads.commands) { runCatching { deleteProjectSnapshot(vm.path, s.id) } }
                            refresh++
                        }
                    })
                }
            }
        }
    }
}

@Composable
private fun SheetPill(label: String, active: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Box(
        modifier
            .height(32.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(if (active) Palette.Accent else Palette.Panel)
            .border(1.dp, if (active) Palette.Accent else Palette.Divider, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            style = TextStyle(color = if (active) Palette.OnAccent else Palette.Text, fontSize = 11.sp, fontWeight = FontWeight.SemiBold),
        )
    }
}

@Composable
private fun MiniInput(value: String, onChange: (String) -> Unit, placeholder: String) {
    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(Palette.Black)
            .border(1.dp, Palette.Divider, RoundedCornerShape(8.dp))
            .padding(horizontal = 10.dp, vertical = 9.dp),
    ) {
        if (value.isEmpty()) Text(placeholder, style = Type.Small.copy(color = Palette.TextTertiary))
        BasicTextField(
            value = value,
            onValueChange = onChange,
            singleLine = true,
            textStyle = Type.Small.copy(color = Palette.Text),
            cursorBrush = SolidColor(Palette.Accent),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

private fun fmtSnapTime(ms: Long): String = if (ms <= 0L) "—" else {
    SimpleDateFormat("MMM d, HH:mm", Locale.US).format(Date(ms))
}
