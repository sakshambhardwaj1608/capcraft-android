package io.github.artcraftandroid.capcraft.ui.templates

import android.graphics.BitmapFactory
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.artcraftandroid.capcraft.core.CustomTemplateSpec
import io.github.artcraftandroid.capcraft.core.TemplateCard
import io.github.artcraftandroid.capcraft.core.TemplateSlotInput
import io.github.artcraftandroid.capcraft.core.backupAllTemplates
import io.github.artcraftandroid.capcraft.core.createCustomTemplate
import io.github.artcraftandroid.capcraft.core.deleteTemplate
import io.github.artcraftandroid.capcraft.core.duplicateTemplate
import io.github.artcraftandroid.capcraft.core.exportTemplateBundle
import io.github.artcraftandroid.capcraft.core.importTemplateBundle
import io.github.artcraftandroid.capcraft.core.instantiateTemplate
import io.github.artcraftandroid.capcraft.core.listTemplates
import io.github.artcraftandroid.capcraft.core.renameTemplate
import io.github.artcraftandroid.capcraft.core.restoreTemplatesBackup
import io.github.artcraftandroid.capcraft.engine.Media
import io.github.artcraftandroid.capcraft.engine.Threads
import io.github.artcraftandroid.capcraft.engine.clock
import io.github.artcraftandroid.capcraft.engine.formatBytes
import io.github.artcraftandroid.capcraft.engine.userMessage
import io.github.artcraftandroid.capcraft.ui.Glyph
import io.github.artcraftandroid.capcraft.ui.LucideIcons
import io.github.artcraftandroid.capcraft.ui.Palette
import io.github.artcraftandroid.capcraft.ui.Type
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * CapCraft Pro Template Studio:
 * - Featured "December 2026 Romantic Memories" template (24 photo slots, 9:16)
 * - Create custom templates (9:16, 16:9, 1:1 with 20-100 photo placeholders)
 * - Preview, duplicate, rename, delete, export/import, backup & restore
 * - Instantiate directly into an editable project using Command::FillSlot
 */
@Composable
fun TemplateStudioScreen(
    onOpenProject: (path: String) -> Unit,
    onToast: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var templates by remember { mutableStateOf<List<TemplateCard>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var refresh by remember { mutableIntStateOf(0) }
    var filterAspect by remember { mutableStateOf("All") }
    var showCreate by remember { mutableStateOf(false) }
    var selectedTemplate by remember { mutableStateOf<TemplateCard?>(null) }
    var renamingTemplate by remember { mutableStateOf<TemplateCard?>(null) }
    var working by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(refresh) {
        loading = true
        templates = withContext(Threads.commands) {
            runCatching { listTemplates() }.getOrDefault(emptyList())
        }
        loading = false
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            working = "Importing template..."
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val tmp = File(context.cacheDir, "tpl-import-${System.currentTimeMillis()}.json")
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        tmp.outputStream().use { out -> input.copyTo(out) }
                    } ?: error("Could not read selected file.")
                    val card = importTemplateBundle(tmp.absolutePath)
                    tmp.delete()
                    card
                }
            }
            working = null
            result.onSuccess {
                onToast("Imported \"${it.name}\"")
                refresh++
            }.onFailure { onToast(it.userMessage) }
        }
    }

    val restoreLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            working = "Restoring backup..."
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val tmp = File(context.cacheDir, "tpl-restore-${System.currentTimeMillis()}.json")
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        tmp.outputStream().use { out -> input.copyTo(out) }
                    } ?: error("Could not read backup file.")
                    val count = restoreTemplatesBackup(tmp.absolutePath)
                    tmp.delete()
                    count
                }
            }
            working = null
            result.onSuccess {
                onToast("Restored $it template(s)")
                refresh++
            }.onFailure { onToast(it.userMessage) }
        }
    }

    val backupExportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            working = "Backing up templates..."
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val tmp = File(context.cacheDir, "tpl-backup-${System.currentTimeMillis()}.json")
                    val count = backupAllTemplates(tmp.absolutePath)
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        tmp.inputStream().use { input -> input.copyTo(out) }
                    } ?: error("Could not write backup file.")
                    tmp.delete()
                    count
                }
            }
            working = null
            result.onSuccess { onToast("Backed up $it template(s)") }
                .onFailure { onToast(it.userMessage) }
        }
    }

    val visible = remember(templates, filterAspect) {
        if (filterAspect == "All") templates
        else templates.filter { it.aspectLabel == filterAspect }
    }

    Box(Modifier.fillMaxSize().background(Palette.Black).statusBarsPadding()) {
        Column(Modifier.fillMaxSize()) {
            // Header
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Template Studio", style = TextStyle(color = Palette.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold))
                    Text("4 starter packs · 20–100 photo slots · Offline", style = Type.Small)
                }
                Box(
                    Modifier.clip(RoundedCornerShape(10.dp)).background(Palette.Card)
                        .clickable { importLauncher.launch(arrayOf("application/json", "*/*")) }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                ) {
                    Text("Import", style = Type.Small.copy(color = Palette.Text, fontWeight = FontWeight.Medium))
                }
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier.clip(RoundedCornerShape(10.dp)).background(Palette.Accent)
                        .clickable { showCreate = true }
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Text("+ Create", style = Type.Small.copy(color = Palette.OnAccent, fontWeight = FontWeight.SemiBold))
                }
            }

            // Aspect ratio chips & backup actions
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                listOf("All", "9:16", "16:9", "1:1").forEach { ratio ->
                    val active = filterAspect == ratio
                    Box(
                        Modifier.clip(RoundedCornerShape(18.dp))
                            .background(if (active) Palette.Accent else Palette.Card)
                            .clickable { filterAspect = ratio }
                            .padding(horizontal = 14.dp, vertical = 7.dp),
                    ) {
                        Text(
                            ratio,
                            style = Type.Small.copy(
                                color = if (active) Palette.OnAccent else Palette.DockText,
                                fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                            ),
                        )
                    }
                }
                Spacer(Modifier.width(8.dp))
                Box(
                    Modifier.clip(RoundedCornerShape(18.dp)).background(Palette.Card)
                        .clickable {
                            val stamp = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
                            backupExportLauncher.launch("capcraft-templates-backup-$stamp.json")
                        }
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                ) {
                    Text("Backup All", style = Type.Small.copy(color = Palette.DockText))
                }
                Box(
                    Modifier.clip(RoundedCornerShape(18.dp)).background(Palette.Card)
                        .clickable { restoreLauncher.launch(arrayOf("application/json", "*/*")) }
                        .padding(horizontal = 12.dp, vertical = 7.dp),
                ) {
                    Text("Restore", style = Type.Small.copy(color = Palette.DockText))
                }
            }

            Spacer(Modifier.height(12.dp))

            if (loading) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Palette.Accent)
                }
            } else if (visible.isEmpty()) {
                Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
                    Text(
                        "No templates for $filterAspect yet. Tap + Create to build a 20–100 photo template.",
                        style = Type.Body.copy(color = Palette.TextSecondary),
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    items(visible, key = { it.path }) { card ->
                        TemplateCardRow(
                            card = card,
                            onClick = { selectedTemplate = card },
                            onDuplicate = {
                                scope.launch {
                                    withContext(Threads.commands) {
                                        runCatching { duplicateTemplate(card.path, "${card.name} Copy") }
                                    }.onSuccess {
                                        onToast("Duplicated template")
                                        refresh++
                                    }.onFailure { onToast(it.userMessage) }
                                }
                            },
                        )
                    }
                    item { Spacer(Modifier.height(16.dp)) }
                }
            }
        }

        selectedTemplate?.let { card ->
            TemplateDetailSheet(
                card = card,
                onDismiss = { selectedTemplate = null },
                onUse = { fills, cycle, projectName ->
                    selectedTemplate = null
                    scope.launch {
                        working = "Building timeline..."
                        val result = withContext(Threads.commands) {
                            runCatching {
                                val resolved = fills.mapNotNull { (mid, uri) ->
                                    runCatching {
                                        val tmpDir = File(context.cacheDir, "tpl-media").apply { mkdirs() }
                                        val copied = Media.importUri(context, tmpDir.absolutePath, uri)
                                        TemplateSlotInput(mid, copied.absolutePath)
                                    }.getOrNull()
                                }
                                instantiateTemplate(card.path, projectName, resolved, cycle)
                            }
                        }
                        working = null
                        result.onSuccess(onOpenProject).onFailure { onToast(it.userMessage) }
                    }
                },
                onDuplicate = {
                    selectedTemplate = null
                    scope.launch {
                        withContext(Threads.commands) {
                            runCatching { duplicateTemplate(card.path, "${card.name} Copy") }
                        }.onSuccess {
                            onToast("Duplicated \"${it.name}\"")
                            refresh++
                        }.onFailure { onToast(it.userMessage) }
                    }
                },
                onRename = {
                    selectedTemplate = null
                    renamingTemplate = card
                },
                onExport = {
                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            runCatching {
                                val outDir = File(context.getExternalFilesDir(null) ?: context.filesDir, "templates-export").apply { mkdirs() }
                                val safe = card.name.replace(Regex("[^A-Za-z0-9_-]+"), "_")
                                val target = File(outDir, "$safe.json")
                                exportTemplateBundle(card.path, target.absolutePath)
                            }
                        }
                        result.onSuccess { onToast("Exported to ${File(it).name}") }
                            .onFailure { onToast(it.userMessage) }
                    }
                },
                onDelete = {
                    selectedTemplate = null
                    scope.launch {
                        withContext(Threads.commands) { runCatching { deleteTemplate(card.path) } }
                            .onSuccess {
                                onToast("Deleted template")
                                refresh++
                            }.onFailure { onToast(it.userMessage) }
                    }
                },
            )
        }

        if (showCreate) {
            CreateTemplateSheet(
                onDismiss = { showCreate = false },
                onCreate = { spec ->
                    showCreate = false
                    scope.launch {
                        working = "Creating template..."
                        val result = withContext(Threads.commands) { runCatching { createCustomTemplate(spec) } }
                        working = null
                        result.onSuccess {
                            onToast("Created \"${it.name}\" (${it.slotCount} slots)")
                            refresh++
                        }.onFailure { onToast(it.userMessage) }
                    }
                },
            )
        }

        renamingTemplate?.let { card ->
            RenameTemplateDialog(
                current = card.name,
                onDismiss = { renamingTemplate = null },
                onConfirm = { newName ->
                    renamingTemplate = null
                    scope.launch {
                        withContext(Threads.commands) { runCatching { renameTemplate(card.path, newName) } }
                            .onSuccess {
                                onToast("Renamed template")
                                refresh++
                            }.onFailure { onToast(it.userMessage) }
                    }
                },
            )
        }

        working?.let { label ->
            Box(Modifier.fillMaxSize().background(Color(0xB3000000)), contentAlignment = Alignment.Center) {
                Column(
                    Modifier.clip(RoundedCornerShape(14.dp)).background(Palette.Panel).padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    CircularProgressIndicator(color = Palette.Accent, modifier = Modifier.size(30.dp))
                    Spacer(Modifier.height(12.dp))
                    Text(label, style = Type.BodyStrong)
                }
            }
        }
    }
}

@Composable
private fun TemplateCardRow(
    card: TemplateCard,
    onClick: () -> Unit,
    onDuplicate: () -> Unit,
) {
    val romantic = card.category.equals("Romantic", ignoreCase = true)
    val poster = remember(card.posterPath) {
        card.posterPath?.let { runCatching { BitmapFactory.decodeFile(it) }.getOrNull() }
    }
    val gradient = if (romantic) {
        Brush.linearGradient(listOf(Color(0xFF3E1929), Color(0xFF1D1321), Color(0xFF15151A)))
    } else {
        Brush.linearGradient(listOf(Color(0xFF16272E), Color(0xFF18191D)))
    }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(gradient)
            .border(1.dp, if (card.builtIn) Color(0x55FF8FB1) else Palette.Divider, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(width = 68.dp, height = 90.dp).clip(RoundedCornerShape(10.dp))
                .background(if (romantic) Color(0xFF562238) else Palette.Card),
            contentAlignment = Alignment.Center,
        ) {
            if (poster != null) {
                Image(poster.asImageBitmap(), contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            } else {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Glyph(
                        if (romantic) LucideIcons.Heart else LucideIcons.LayoutTemplate,
                        if (romantic) Color(0xFFFFB3C6) else Palette.Accent,
                        size = 24.dp,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(card.aspectLabel, style = Type.Tiny.copy(color = Color.White, fontWeight = FontWeight.SemiBold))
                }
            }
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (card.builtIn) {
                    Box(
                        Modifier.clip(RoundedCornerShape(4.dp)).background(Color(0x33FF8FB1))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    ) {
                        Text("FEATURED", style = TextStyle(color = Color(0xFFFFB3C6), fontSize = 9.sp, fontWeight = FontWeight.Bold))
                    }
                    Spacer(Modifier.width(6.dp))
                }
                Text(card.category, style = Type.Tiny.copy(color = Palette.Accent))
            }
            Spacer(Modifier.height(4.dp))
            Text(card.name, style = Type.Title.copy(fontSize = 15.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (card.description.isNotBlank()) {
                Spacer(Modifier.height(4.dp))
                Text(card.description, style = Type.Small, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                MetaPill("${card.slotCount} slots")
                MetaPill(clock(card.durationUs))
                MetaPill("${card.width}×${card.height}")
                MetaPill("${card.rateNum}fps")
            }
        }
        Box(
            Modifier.size(36.dp).clip(RoundedCornerShape(8.dp)).clickable(onClick = onDuplicate),
            contentAlignment = Alignment.Center,
        ) {
            Glyph(LucideIcons.Copy, Palette.TextSecondary, size = 18.dp, description = "Duplicate")
        }
    }
}

@Composable
private fun MetaPill(text: String) {
    Box(
        Modifier.clip(RoundedCornerShape(6.dp)).background(Color(0x33000000))
            .padding(horizontal = 6.dp, vertical = 3.dp),
    ) {
        Text(text, style = Type.Tiny.copy(color = Palette.DockText))
    }
}

@Composable
private fun TemplateDetailSheet(
    card: TemplateCard,
    onDismiss: () -> Unit,
    onUse: (fills: List<Pair<String, Uri>>, cycleRemaining: Boolean, projectName: String) -> Unit,
    onDuplicate: () -> Unit,
    onRename: () -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit,
) {
    BackHandler(onBack = onDismiss)
    val visualSlots = remember(card) { card.slots.filter { it.kind != "audio" } }
    val audioSlot = remember(card) { card.slots.firstOrNull { it.kind == "audio" } }
    var pickedMedia by remember { mutableStateOf<List<Uri>>(emptyList()) }
    var pickedAudio by remember { mutableStateOf<Uri?>(null) }
    var cycleRemaining by remember { mutableStateOf(true) }
    var projectName by remember { mutableStateOf(card.name) }

    val mediaPicker = rememberLauncherForActivityResult(
        ActivityResultContracts.PickMultipleVisualMedia(100),
    ) { uris -> if (uris.isNotEmpty()) pickedMedia = uris }

    val audioPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) pickedAudio = uri
    }

    Box(Modifier.fillMaxSize().background(Color(0xAA000000)).clickable(onClick = onDismiss), contentAlignment = Alignment.BottomCenter) {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                .background(Palette.Panel).clickable(enabled = false) {}
                .navigationBarsPadding().imePadding()
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(card.name, style = Type.Title)
                    Text(
                        "${card.aspectLabel} · ${card.width}×${card.height} · ${card.rateNum}fps · ${clock(card.durationUs)} · ${formatBytes(card.sizeBytes.toLong())}",
                        style = Type.Small,
                    )
                }
                Box(Modifier.size(36.dp).clickable(onClick = onDismiss), contentAlignment = Alignment.Center) {
                    Glyph(LucideIcons.X, Palette.TextSecondary, size = 20.dp)
                }
            }
            Spacer(Modifier.height(12.dp))
            if (card.description.isNotBlank()) {
                Text(card.description, style = Type.Small.copy(color = Palette.DockText))
                Spacer(Modifier.height(12.dp))
            }

            Text("Project name", style = Type.Small)
            Spacer(Modifier.height(4.dp))
            Box(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Palette.Card).padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                BasicTextField(
                    value = projectName,
                    onValueChange = { projectName = it.take(60) },
                    singleLine = true,
                    textStyle = Type.Body,
                    cursorBrush = SolidColor(Palette.Accent),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(Modifier.height(12.dp))

            // Media replacement picker
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Palette.Card)
                    .clickable { mediaPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) }
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Glyph(LucideIcons.Image, Palette.Accent, size = 20.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        if (pickedMedia.isEmpty()) "Select photos & videos (${visualSlots.size} slots)"
                        else "${pickedMedia.size} selected for ${visualSlots.size} slots",
                        style = Type.BodyStrong,
                    )
                    Text("Tap to pick up to 100 items without rebuilding the timeline", style = Type.Tiny)
                }
            }
            if (audioSlot != null) {
                Spacer(Modifier.height(8.dp))
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Palette.Card)
                        .clickable { audioPicker.launch(arrayOf("audio/*")) }
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Glyph(LucideIcons.Music, Color(0xFFFFB3C6), size = 20.dp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(if (pickedAudio == null) "Optional music track" else "Music selected", style = Type.BodyStrong)
                        Text("Fills the template's soundtrack placeholder", style = Type.Tiny)
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Loop selected media for remaining slots", style = Type.Small.copy(color = Palette.Text))
                    Text("Helpful when testing with fewer than ${visualSlots.size} photos", style = Type.Tiny)
                }
                Switch(
                    checked = cycleRemaining,
                    onCheckedChange = { cycleRemaining = it },
                    colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = Palette.Accent),
                )
            }
            Spacer(Modifier.height(14.dp))
            Box(
                Modifier.fillMaxWidth().height(46.dp).clip(RoundedCornerShape(10.dp))
                    .background(if (pickedMedia.isNotEmpty()) Palette.Accent else Palette.CardPressed)
                    .clickable(enabled = pickedMedia.isNotEmpty()) {
                        val fills = mutableListOf<Pair<String, Uri>>()
                        visualSlots.forEachIndexed { idx, slot ->
                            if (idx < pickedMedia.size) fills += slot.mediaId to pickedMedia[idx]
                        }
                        if (audioSlot != null && pickedAudio != null) {
                            fills += audioSlot.mediaId to pickedAudio!!
                        }
                        onUse(fills, cycleRemaining, projectName.ifBlank { card.name })
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    "Use Template",
                    style = Type.BodyStrong.copy(color = if (pickedMedia.isNotEmpty()) Palette.OnAccent else Palette.TextSecondary),
                )
            }
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ActionChip("Duplicate", Modifier.weight(1f), onDuplicate)
                ActionChip("Rename", Modifier.weight(1f), onRename)
                ActionChip("Export", Modifier.weight(1f), onExport)
                if (!card.builtIn) ActionChip("Delete", Modifier.weight(1f), onDelete, danger = true)
            }
        }
    }
}

@Composable
private fun ActionChip(label: String, modifier: Modifier, onClick: () -> Unit, danger: Boolean = false) {
    Box(
        modifier.height(38.dp).clip(RoundedCornerShape(8.dp)).background(Palette.Card).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, style = Type.Small.copy(color = if (danger) Palette.Danger else Palette.Text, fontWeight = FontWeight.Medium))
    }
}

@Composable
private fun CreateTemplateSheet(
    onDismiss: () -> Unit,
    onCreate: (CustomTemplateSpec) -> Unit,
) {
    BackHandler(onBack = onDismiss)
    var name by remember { mutableStateOf("My Memories Template") }
    var category by remember { mutableStateOf("Memories") }
    var description by remember { mutableStateOf("") }
    var ratio by remember { mutableStateOf("9:16") }
    var photoCount by remember { mutableFloatStateOf(24f) }
    var secondsPerPhoto by remember { mutableFloatStateOf(2.5f) }
    var transitionId by remember { mutableStateOf("concat.blur-dissolve") }
    var filterId by remember { mutableStateOf("concat.daydream") }
    var openingTitle by remember { mutableStateOf("Our Story") }
    var closingTitle by remember { mutableStateOf("Memories Forever") }
    var musicSlot by remember { mutableStateOf(true) }

    val ratios = listOf("9:16" to (1080u to 1920u), "16:9" to (1920u to 1080u), "1:1" to (1080u to 1080u))
    val transitions = listOf(
        "concat.blur-dissolve" to "Blur",
        "concat.dissolve" to "Dissolve",
        "capcraft.heart" to "Heart",
        "concat.film-burn" to "Film Burn",
        "" to "Cut",
    )
    val filters = listOf(
        "concat.daydream" to "Daydream",
        "concat.dreamy" to "Dreamy",
        "capcraft.warm" to "Warm",
        "concat.film" to "Film",
        "" to "None",
    )

    Box(Modifier.fillMaxSize().background(Color(0xB3000000)).clickable(onClick = onDismiss), contentAlignment = Alignment.BottomCenter) {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                .background(Palette.Panel).clickable(enabled = false) {}
                .navigationBarsPadding().imePadding()
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
        ) {
            Text("Create Custom Template", style = Type.Title)
            Spacer(Modifier.height(12.dp))
            DarkInput("Template name", name) { name = it.take(60) }
            Spacer(Modifier.height(8.dp))
            DarkInput("Category (Romantic, Travel, Custom...)", category) { category = it.take(30) }
            Spacer(Modifier.height(8.dp))
            DarkInput("Description (optional)", description) { description = it.take(140) }
            Spacer(Modifier.height(12.dp))

            Text("Aspect ratio", style = Type.Small)
            Spacer(Modifier.height(6.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ratios.forEach { (label, _) ->
                    val on = ratio == label
                    Box(
                        Modifier.weight(1f).height(38.dp).clip(RoundedCornerShape(8.dp))
                            .background(if (on) Palette.Accent else Palette.Card)
                            .clickable { ratio = label },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(label, style = Type.Small.copy(color = if (on) Palette.OnAccent else Palette.Text, fontWeight = FontWeight.SemiBold))
                    }
                }
            }
            Spacer(Modifier.height(12.dp))

            Text("Photo placeholders: ${photoCount.toInt()} (20–100)", style = Type.Small.copy(color = Palette.Text))
            Slider(
                value = photoCount,
                onValueChange = { photoCount = it },
                valueRange = 20f..100f,
                colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Palette.Accent),
            )
            Text("Seconds per photo: ${"%.1f".format(secondsPerPhoto)}s", style = Type.Small.copy(color = Palette.Text))
            Slider(
                value = secondsPerPhoto,
                onValueChange = { secondsPerPhoto = it },
                valueRange = 1.0f..6.0f,
                colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Palette.Accent),
            )

            Text("Transition", style = Type.Small)
            Spacer(Modifier.height(6.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                transitions.forEach { (id, label) ->
                    val on = transitionId == id
                    Box(
                        Modifier.clip(RoundedCornerShape(8.dp)).background(if (on) Palette.Accent else Palette.Card)
                            .clickable { transitionId = id }.padding(horizontal = 12.dp, vertical = 7.dp),
                    ) {
                        Text(label, style = Type.Small.copy(color = if (on) Palette.OnAccent else Palette.DockText))
                    }
                }
            }
            Spacer(Modifier.height(10.dp))

            Text("Filter grade", style = Type.Small)
            Spacer(Modifier.height(6.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                filters.forEach { (id, label) ->
                    val on = filterId == id
                    Box(
                        Modifier.clip(RoundedCornerShape(8.dp)).background(if (on) Palette.Accent else Palette.Card)
                            .clickable { filterId = id }.padding(horizontal = 12.dp, vertical = 7.dp),
                    ) {
                        Text(label, style = Type.Small.copy(color = if (on) Palette.OnAccent else Palette.DockText))
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            DarkInput("Opening title (optional)", openingTitle) { openingTitle = it.take(60) }
            Spacer(Modifier.height(8.dp))
            DarkInput("Closing title (optional)", closingTitle) { closingTitle = it.take(60) }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Include music placeholder slot", style = Type.Small.copy(color = Palette.Text), modifier = Modifier.weight(1f))
                Switch(
                    checked = musicSlot,
                    onCheckedChange = { musicSlot = it },
                    colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = Palette.Accent),
                )
            }
            Spacer(Modifier.height(14.dp))
            val dims = ratios.first { it.first == ratio }.second
            Box(
                Modifier.fillMaxWidth().height(46.dp).clip(RoundedCornerShape(10.dp))
                    .background(if (name.isNotBlank()) Palette.Accent else Palette.CardPressed)
                    .clickable(enabled = name.isNotBlank()) {
                        onCreate(
                            CustomTemplateSpec(
                                name = name.trim(),
                                category = category.trim().ifEmpty { "Custom" },
                                description = description.trim(),
                                width = dims.first,
                                height = dims.second,
                                fps = 30u,
                                photoCount = photoCount.toInt().toUInt(),
                                secondsPerPhoto = secondsPerPhoto.toDouble(),
                                transitionId = transitionId,
                                transitionSeconds = if (transitionId.isEmpty()) 0.0 else 0.5,
                                filterId = filterId,
                                openingTitle = openingTitle.trim(),
                                closingTitle = closingTitle.trim(),
                                includeMusicSlot = musicSlot,
                            ),
                        )
                    },
                contentAlignment = Alignment.Center,
            ) {
                Text("Save Template", style = Type.BodyStrong.copy(color = Palette.OnAccent))
            }
        }
    }
}

@Composable
private fun DarkInput(label: String, value: String, onChange: (String) -> Unit) {
    Column {
        Text(label, style = Type.Tiny)
        Spacer(Modifier.height(3.dp))
        Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Palette.Card).padding(horizontal = 12.dp, vertical = 10.dp)) {
            BasicTextField(
                value = value,
                onValueChange = onChange,
                singleLine = true,
                textStyle = Type.Body,
                cursorBrush = SolidColor(Palette.Accent),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun RenameTemplateDialog(current: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var text by remember { mutableStateOf(current) }
    Box(Modifier.fillMaxSize().background(Color(0xB3000000)).clickable(onClick = onDismiss), contentAlignment = Alignment.Center) {
        Column(
            Modifier.padding(24.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Palette.Panel).clickable(enabled = false) {}.padding(20.dp),
        ) {
            Text("Rename Template", style = Type.Title)
            Spacer(Modifier.height(12.dp))
            DarkInput("Name", text) { text = it.take(60) }
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ActionChip("Cancel", Modifier.weight(1f), onDismiss)
                Box(
                    Modifier.weight(1f).height(38.dp).clip(RoundedCornerShape(8.dp)).background(Palette.Accent)
                        .clickable(enabled = text.isNotBlank()) { onConfirm(text.trim()) },
                    contentAlignment = Alignment.Center,
                ) { Text("Save", style = Type.Small.copy(color = Palette.OnAccent, fontWeight = FontWeight.SemiBold)) }
            }
        }
    }
}
