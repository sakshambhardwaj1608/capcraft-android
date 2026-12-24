package io.github.artcraftandroid.capcraft.ui.settings

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.artcraftandroid.capcraft.core.AiStorageSummary
import io.github.artcraftandroid.capcraft.core.aiStorageSummary
import io.github.artcraftandroid.capcraft.core.backupAllTemplates
import io.github.artcraftandroid.capcraft.core.importLook
import io.github.artcraftandroid.capcraft.core.restoreTemplatesBackup
import io.github.artcraftandroid.capcraft.engine.AppSettings
import io.github.artcraftandroid.capcraft.engine.DeviceCapabilities
import io.github.artcraftandroid.capcraft.engine.PerformanceMonitor
import io.github.artcraftandroid.capcraft.engine.PreviewQuality
import io.github.artcraftandroid.capcraft.engine.Threads
import io.github.artcraftandroid.capcraft.engine.formatBytes
import io.github.artcraftandroid.capcraft.engine.userMessage
import io.github.artcraftandroid.capcraft.ui.Glyph
import io.github.artcraftandroid.capcraft.ui.LucideIcons
import io.github.artcraftandroid.capcraft.ui.Palette
import io.github.artcraftandroid.capcraft.ui.Type
import io.github.artcraftandroid.capcraft.ui.editor.Thumbs
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * CapCraft Pro Advanced Settings:
 * Device & MediaCodec capability diagnostics, preview & export quality defaults,
 * RAM/storage management, custom fonts, custom `.cube` LUT filters, template
 * backup & restore, performance toggles, experimental flags, licences & about.
 */
@Composable
fun ProSettingsScreen(
    cacheBytes: Long?,
    onClearCache: () -> Unit,
    onOpenAiStudio: () -> Unit,
    onLicences: () -> Unit,
    onAbout: () -> Unit,
    onToast: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var profile by remember { mutableStateOf(DeviceCapabilities.detect(context)) }
    var aiStorage by remember { mutableStateOf<AiStorageSummary?>(null) }
    var thumbDiskBytes by remember { mutableStateOf(0L) }
    var fontCount by remember { mutableIntStateOf(0) }
    var refresh by remember { mutableIntStateOf(0) }
    val version = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: ""
    }

    LaunchedEffect(refresh) {
        profile = DeviceCapabilities.liveSnapshot(context)
        aiStorage = withContext(Threads.commands) { runCatching { aiStorageSummary() }.getOrNull() }
        thumbDiskBytes = withContext(Dispatchers.IO) { Thumbs.diskCacheBytes(context) }
        fontCount = File(context.filesDir, "engine/fonts").listFiles().orEmpty()
            .count { it.extension.lowercase() in setOf("ttf", "otf") }
    }

    val fontLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val name = queryName(context, uri) ?: "custom-${System.currentTimeMillis()}.ttf"
                    val ext = name.substringAfterLast('.', "").lowercase()
                    require(ext == "ttf" || ext == "otf") { "Select a .ttf or .otf font file." }
                    val dir = File(context.filesDir, "engine/fonts").apply { mkdirs() }
                    val dst = File(dir, name.replace(Regex("[^A-Za-z0-9._-]+"), "_"))
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        dst.outputStream().use { out -> input.copyTo(out) }
                    } ?: error("Could not read font file.")
                    dst.name
                }
            }
            res.onSuccess {
                onToast("Installed font $it")
                refresh++
            }.onFailure { onToast(it.userMessage) }
        }
    }

    val lutLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val name = queryName(context, uri) ?: "CustomLook.cube"
                    val tmp = File(context.cacheDir, name.replace(Regex("[^A-Za-z0-9._-]+"), "_"))
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        tmp.outputStream().use { out -> input.copyTo(out) }
                    } ?: error("Could not read .cube file.")
                    val id = importLook(tmp.absolutePath)
                    tmp.delete()
                    id
                }
            }
            res.onSuccess { onToast("Imported filter: $it") }
                .onFailure { onToast(it.userMessage) }
        }
    }

    val backupLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/json"),
    ) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val tmp = File(context.cacheDir, "backup-${System.currentTimeMillis()}.json")
                    val n = backupAllTemplates(tmp.absolutePath)
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        tmp.inputStream().use { input -> input.copyTo(out) }
                    } ?: error("Could not save backup.")
                    tmp.delete()
                    n
                }
            }
            res.onSuccess { onToast("Backed up $it template(s)") }
                .onFailure { onToast(it.userMessage) }
        }
    }

    val restoreLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val tmp = File(context.cacheDir, "restore-${System.currentTimeMillis()}.json")
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        tmp.outputStream().use { out -> input.copyTo(out) }
                    } ?: error("Could not read backup.")
                    val n = restoreTemplatesBackup(tmp.absolutePath)
                    tmp.delete()
                    n
                }
            }
            res.onSuccess { onToast("Restored $it template(s)") }
                .onFailure { onToast(it.userMessage) }
        }
    }

    val projectRestoreLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val tmp = File(context.cacheDir, "proj-restore-${System.currentTimeMillis()}.json")
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        tmp.outputStream().use { out -> input.copyTo(out) }
                    } ?: error("Could not read project backup.")
                    val restored = io.github.artcraftandroid.capcraft.core.importProjectBackup(tmp.absolutePath)
                    tmp.delete()
                    restored
                }
            }
            res.onSuccess { onToast("Restored project \"${it.name}\"") }
                .onFailure { onToast(it.userMessage) }
        }
    }

    Column(
        Modifier.fillMaxSize().background(Palette.Black).statusBarsPadding()
            .verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
    ) {
        Spacer(Modifier.height(14.dp))
        Text("Settings", style = TextStyle(color = Palette.Text, fontSize = 22.sp, fontWeight = FontWeight.Bold))
        Text("CapCraft Pro · Device tuning & offline tools", style = Type.Small)
        Spacer(Modifier.height(14.dp))

        // Device & Codec Capabilities card
        SectionTitle("Device & Hardware Capabilities")
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Palette.Panel)
                .border(1.dp, Palette.Divider, RoundedCornerShape(14.dp)).padding(14.dp),
        ) {
            Text("${profile.manufacturer} ${profile.model} · Android ${profile.androidVersion} (API ${profile.apiLevel})", style = Type.BodyStrong)
            Spacer(Modifier.height(4.dp))
            Text("SoC: ${profile.socName} · ${profile.cpuThreads} cores · ${profile.abis.joinToString()}", style = Type.Tiny)
            Text("GLES: ${profile.glEsVersion} · Tier: ${profile.tier.uppercase()} · Thermal: ${profile.thermalLabel}", style = Type.Tiny)
            Spacer(Modifier.height(10.dp))
            Text(
                "RAM: ${formatBytes(profile.usedRamBytes)} used / ${formatBytes(profile.totalRamBytes)} (${formatBytes(profile.availableRamBytes)} free)",
                style = Type.Small.copy(color = Palette.Text),
            )
            Spacer(Modifier.height(4.dp))
            LinearProgressIndicator(
                progress = { profile.ramUsageFraction },
                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                color = if (profile.ramUsageFraction > 0.85f) Palette.Danger else Palette.Accent,
                trackColor = Palette.Card,
            )
            Spacer(Modifier.height(8.dp))
            Text(
                "Storage free: ${formatBytes(profile.freeStorageBytes)} / ${formatBytes(profile.totalStorageBytes)}",
                style = Type.Tiny,
            )
            Spacer(Modifier.height(8.dp))
            CodecLine(profile.h264)
            CodecLine(profile.hevc)
        }

        Spacer(Modifier.height(16.dp))
        SectionTitle("Preview Quality")
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PreviewQuality.entries.forEach { q ->
                val active = AppSettings.previewQuality == q
                Box(
                    Modifier.weight(1f).clip(RoundedCornerShape(8.dp))
                        .background(if (active) Palette.Accent else Palette.Card)
                        .clickable {
                            AppSettings.updatePreviewQuality(q)
                            onToast("Preview: ${q.label}")
                        }
                        .padding(vertical = 10.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        q.name.lowercase().replaceFirstChar { it.uppercase() },
                        style = Type.Small.copy(color = if (active) Palette.OnAccent else Palette.DockText, fontWeight = FontWeight.Medium),
                    )
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(AppSettings.previewQuality.hint, style = Type.Tiny)

        Spacer(Modifier.height(16.dp))
        SectionTitle("Default Export Quality")
        GroupCard {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(720 to "720p", 1080 to "1080p", 1440 to "2K", 2160 to "4K").forEach { (res, lbl) ->
                    val supported = profile.codecFor(AppSettings.defaultExportHevc).supports(res, AppSettings.defaultExportFps)
                    val active = AppSettings.defaultExportRes == res
                    Box(
                        Modifier.weight(1f).clip(RoundedCornerShape(8.dp))
                            .background(if (active) Palette.Accent else Palette.Card)
                            .clickable {
                                if (!supported && !AppSettings.experimental4kOverride) {
                                    onToast("$lbl @ ${AppSettings.defaultExportFps}fps not reported by MediaCodec")
                                } else {
                                    AppSettings.updateDefaultExport(res, AppSettings.defaultExportFps, AppSettings.defaultExportHevc)
                                }
                            }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            lbl,
                            style = Type.Small.copy(
                                color = when {
                                    active -> Palette.OnAccent
                                    !supported -> Palette.TextTertiary
                                    else -> Palette.Text
                                },
                                fontWeight = FontWeight.Medium,
                            ),
                        )
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(24, 30, 60).forEach { fps ->
                    val active = AppSettings.defaultExportFps == fps
                    Box(
                        Modifier.weight(1f).clip(RoundedCornerShape(8.dp))
                            .background(if (active) Palette.Accent else Palette.Card)
                            .clickable { AppSettings.updateDefaultExport(AppSettings.defaultExportRes, fps, AppSettings.defaultExportHevc) }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text("$fps FPS", style = Type.Small.copy(color = if (active) Palette.OnAccent else Palette.Text))
                    }
                }
                val hevc = AppSettings.defaultExportHevc
                Box(
                    Modifier.weight(1f).clip(RoundedCornerShape(8.dp))
                        .background(if (hevc) Palette.Accent else Palette.Card)
                        .clickable {
                            if (!hevc && !profile.hevc.available) {
                                onToast("H.265 encoder not available on this device")
                            } else {
                                AppSettings.updateDefaultExport(AppSettings.defaultExportRes, AppSettings.defaultExportFps, !hevc)
                            }
                        }
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(if (hevc) "H.265" else "H.264", style = Type.Small.copy(color = if (hevc) Palette.OnAccent else Palette.Text))
                }
            }
        }

        Spacer(Modifier.height(16.dp))
        SectionTitle("Storage & Memory Management")
        GroupCard {
            NavRow("Clear app & project caches", cacheBytes?.let(::formatBytes) ?: "—", onClearCache)
            NavRow("Clear thumbnail disk cache", formatBytes(thumbDiskBytes)) {
                scope.launch {
                    val freed = withContext(Dispatchers.IO) { Thumbs.clearDiskCache(context) }
                    refresh++
                    onToast("Freed ${formatBytes(freed)}")
                }
            }
            NavRow("Release AI & preview RAM", "Now") {
                scope.launch {
                    withContext(Threads.commands) { PerformanceMonitor.releaseHeavyMemory() }
                    refresh++
                    onToast("Released AI sessions & frame caches")
                }
            }
            NavRow("AI model storage", formatBytes(aiStorage?.totalBytes?.toLong() ?: 0L), onOpenAiStudio)
        }

        Spacer(Modifier.height(16.dp))
        SectionTitle("Custom Fonts, Filters & Backup")
        GroupCard {
            NavRow("Import custom font (.ttf / .otf)", "$fontCount installed") {
                fontLauncher.launch(arrayOf("*/*"))
            }
            NavRow("Import custom filter (.cube LUT)", "Add") {
                lutLauncher.launch(arrayOf("*/*"))
            }
            NavRow("Backup all templates", "Export JSON") {
                val stamp = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
                backupLauncher.launch("capcraft-templates-$stamp.json")
            }
            NavRow("Restore templates backup", "Import JSON") {
                restoreLauncher.launch(arrayOf("application/json", "*/*"))
            }
            NavRow("Restore project backup", "Import JSON") {
                projectRestoreLauncher.launch(arrayOf("application/json", "*/*"))
            }
        }

        Spacer(Modifier.height(16.dp))
        SectionTitle("Performance")
        GroupCard {
            ToggleRow("Adaptive preview resolution", "Lower scale under RAM/heat load", AppSettings.adaptiveResolution, AppSettings::updateAdaptiveResolution)
            ToggleRow("Thermal throttling guard", "Warn & ease preview when device warms", AppSettings.thermalGuard, AppSettings::updateThermalGuard)
            ToggleRow("Low-memory auto-trim", "Unload AI models on memory pressure", AppSettings.lowMemoryAutoTrim, AppSettings::updateLowMemoryAutoTrim)
            ToggleRow("Background scrub proxies", "Generate smooth scrub copies", AppSettings.backgroundScrubProxies, AppSettings::updateBackgroundScrubProxies)
        }

        Spacer(Modifier.height(16.dp))
        SectionTitle("Experimental")
        GroupCard {
            ToggleRow("NNAPI compatibility testing", "Deprecated on Android 15; test only", AppSettings.experimentalNnapiTesting, AppSettings::updateExperimentalNnapi)
            ToggleRow("Allow 4K export override", "Bypass MediaCodec capability lock", AppSettings.experimental4kOverride, AppSettings::updateExperimental4kOverride)
            ToggleRow("ONNX animation slots", "Allow importing animation .onnx graphs", AppSettings.experimentalAnimationSlots, AppSettings::updateExperimentalAnimation)
        }

        Spacer(Modifier.height(16.dp))
        SectionTitle("App Updates")
        GroupCard {
            var showUpdateModal by remember { mutableStateOf(false) }
            val upd = io.github.artcraftandroid.capcraft.engine.AppUpdater.available
            val updStatus = io.github.artcraftandroid.capcraft.engine.AppUpdater.statusText.ifBlank {
                "Installed v$version"
            }
            ToggleRow(
                "Auto-check on launch",
                "Check GitHub Releases silently (every 6 hrs)",
                io.github.artcraftandroid.capcraft.engine.AppUpdater.autoCheckEnabled,
            ) { io.github.artcraftandroid.capcraft.engine.AppUpdater.setAutoCheck(context, it) }
            NavRow(
                if (io.github.artcraftandroid.capcraft.engine.AppUpdater.checking) "Checking for updates…" else "Check for Updates",
                upd?.tagName ?: "v$version",
            ) {
                scope.launch {
                    val found = io.github.artcraftandroid.capcraft.engine.AppUpdater.checkForUpdates(context, force = true)
                    if (found != null) {
                        showUpdateModal = true
                    } else {
                        val err = io.github.artcraftandroid.capcraft.engine.AppUpdater.errorText
                        onToast(err ?: "You are on the latest version (v$version)")
                    }
                }
            }
            Text(updStatus, style = Type.Tiny, modifier = Modifier.padding(bottom = 4.dp))
            if (upd != null) {
                NavRow("Update to ${upd.tagName}", "Install") { showUpdateModal = true }
            }
            if (showUpdateModal && upd != null) {
                AppUpdateDialog(
                    update = upd,
                    onDismiss = { showUpdateModal = false },
                    onToast = onToast,
                )
            }
        }

        Spacer(Modifier.height(16.dp))
        SectionTitle("About & Licence")
        GroupCard {
            NavRow("Open-source licences (AGPL-3.0+)", null, onLicences)
            NavRow("About CapCraft Pro", null, onAbout)
            NavRow("Version", version, null)
        }
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun CodecLine(cap: io.github.artcraftandroid.capcraft.engine.CodecCapability) {
    val hw = if (!cap.available) "Unavailable" else if (cap.hardwareAccelerated) "HW" else "SW"
    val max4k = if (cap.supports4k60) "4K60" else if (cap.supports4k30) "4K30" else if (cap.supports2k30) "2K30" else if (cap.supports1080p60) "1080p60" else if (cap.supports1080p30) "1080p30" else "720p"
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("${cap.label} ($hw)", style = Type.Tiny.copy(color = Palette.DockText), modifier = Modifier.weight(1f))
        Text(
            if (cap.available) "Up to $max4k" else "Not supported",
            style = Type.Tiny.copy(color = if (cap.available) Palette.Accent else Palette.TextTertiary, fontWeight = FontWeight.Medium),
        )
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text.uppercase(),
        style = TextStyle(color = Palette.TextSecondary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp),
        modifier = Modifier.padding(start = 4.dp, bottom = 6.dp),
    )
}

@Composable
private fun GroupCard(content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Palette.Panel)
            .border(1.dp, Palette.Divider, RoundedCornerShape(14.dp))
            .padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        content()
    }
}

@Composable
private fun NavRow(label: String, value: String?, onClick: (() -> Unit)?) {
    Row(
        Modifier.fillMaxWidth().height(46.dp)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = Type.Body, modifier = Modifier.weight(1f))
        if (!value.isNullOrEmpty()) {
            Text(value, style = Type.Small)
        } else if (onClick != null) {
            Glyph(LucideIcons.ChevronRight, Palette.TextSecondary, size = 18.dp)
        }
    }
}

@Composable
private fun ToggleRow(label: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, style = Type.Body)
            Text(subtitle, style = Type.Tiny)
        }
        Spacer(Modifier.width(8.dp))
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = Palette.Accent),
        )
    }
}

private fun queryName(context: android.content.Context, uri: Uri): String? = runCatching {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0) else null
    }
}.getOrNull()
