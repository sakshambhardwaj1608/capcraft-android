package io.github.artcraftandroid.capcraft.ui.ai

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.artcraftandroid.capcraft.core.AiModelRecord
import io.github.artcraftandroid.capcraft.core.AiStorageSummary
import io.github.artcraftandroid.capcraft.core.CustomOnnxRunResult
import io.github.artcraftandroid.capcraft.core.ModelDownloadListener
import io.github.artcraftandroid.capcraft.core.OnnxInspectionView
import io.github.artcraftandroid.capcraft.core.OnnxTestResultView
import io.github.artcraftandroid.capcraft.core.aiStorageSummary
import io.github.artcraftandroid.capcraft.core.cancelEngineModelDownload
import io.github.artcraftandroid.capcraft.core.deleteCustomModel
import io.github.artcraftandroid.capcraft.core.deleteEngineModel
import io.github.artcraftandroid.capcraft.core.downloadEngineModel
import io.github.artcraftandroid.capcraft.core.importCustomOnnxModel
import io.github.artcraftandroid.capcraft.core.inspectOnnxModel
import io.github.artcraftandroid.capcraft.core.listAiModels
import io.github.artcraftandroid.capcraft.core.runCustomOnnxOnImage
import io.github.artcraftandroid.capcraft.core.testOnnxModel
import io.github.artcraftandroid.capcraft.core.unloadAiModels
import io.github.artcraftandroid.capcraft.core.updateCustomModel
import io.github.artcraftandroid.capcraft.engine.AppSettings
import io.github.artcraftandroid.capcraft.engine.DeviceCapabilities
import io.github.artcraftandroid.capcraft.engine.PerformanceMonitor
import io.github.artcraftandroid.capcraft.engine.Threads
import io.github.artcraftandroid.capcraft.engine.formatBytes
import io.github.artcraftandroid.capcraft.engine.userMessage
import io.github.artcraftandroid.capcraft.ui.Glyph
import io.github.artcraftandroid.capcraft.ui.LucideIcons
import io.github.artcraftandroid.capcraft.ui.Palette
import io.github.artcraftandroid.capcraft.ui.Type
import java.io.File
import io.github.artcraftandroid.capcraft.ai.AiTaskType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private sealed interface AiRoute {
    data object Home : AiRoute
    data class Chat(val seed: String = "") : AiRoute
    data object ImageAnalyzer : AiRoute
    data class TemplateGen(val seedPrompt: String = "", val seedJson: String = "") : AiRoute
    data class Tool(val task: AiTaskType, val seed: String = "") : AiRoute
    data object Providers : AiRoute
    data object Usage : AiRoute
    data object Saved : AiRoute
    data object LocalOnnx : AiRoute
}

@Composable
fun AiStudioScreen(
    onToast: (String) -> Unit,
    onOpenTemplates: () -> Unit = {},
) {
    val context = LocalContext.current
    LaunchedEffect(Unit) {
        io.github.artcraftandroid.capcraft.ai.AiStudioManager.ensureInitialized(context)
        io.github.artcraftandroid.capcraft.ai.AiStudioManager.refreshLocalState()
    }

    var route by remember { mutableStateOf<AiRoute>(AiRoute.Home) }
    BackHandler(enabled = route != AiRoute.Home) { route = AiRoute.Home }

    when (val r = route) {
        AiRoute.Home -> AiStudioHomeContent(
            onNavigate = { route = it },
            onToast = onToast,
        )
        is AiRoute.Chat -> AiChatScreen(
            initialPrompt = r.seed,
            onBack = { route = AiRoute.Home },
            onToast = onToast,
        )
        AiRoute.ImageAnalyzer -> ReferenceImageAnalyzerScreen(
            onBack = { route = AiRoute.Home },
            onCreateTemplateFromAnalysis = { prompt -> route = AiRoute.TemplateGen(seedPrompt = prompt) },
            onToast = onToast,
        )
        is AiRoute.TemplateGen -> AiTemplateGeneratorScreen(
            initialPrompt = r.seedPrompt,
            initialRawJson = r.seedJson,
            onBack = { route = AiRoute.Home },
            onOpenTemplates = onOpenTemplates,
            onToast = onToast,
        )
        is AiRoute.Tool -> AiTextToolScreen(
            task = r.task,
            initialPrompt = r.seed,
            onBack = { route = AiRoute.Home },
            onToast = onToast,
        )
        AiRoute.Providers -> ProviderSettingsScreen(
            onBack = { route = AiRoute.Home },
            onToast = onToast,
        )
        AiRoute.Usage -> AiUsageDashboardScreen(
            onBack = { route = AiRoute.Home },
            onToast = onToast,
        )
        AiRoute.Saved -> SavedAiResultsScreen(
            onBack = { route = AiRoute.Home },
            onReuseInTool = { task, prompt ->
                route = if (task == AiTaskType.CHAT) AiRoute.Chat(prompt) else AiRoute.Tool(task, prompt)
            },
            onReuseInTemplate = { rawJson -> route = AiRoute.TemplateGen(seedJson = rawJson) },
            onToast = onToast,
        )
        AiRoute.LocalOnnx -> LocalOnnxStudioContent(
            onBack = { route = AiRoute.Home },
            onToast = onToast,
        )
    }
}

@Composable
private fun AiStudioHomeContent(
    onNavigate: (AiRoute) -> Unit,
    onToast: (String) -> Unit,
) {
    val usage = io.github.artcraftandroid.capcraft.ai.AiStudioManager.usageSnapshot
    val statuses = io.github.artcraftandroid.capcraft.ai.AiStudioManager.providerStatuses
    val online = io.github.artcraftandroid.capcraft.ai.AiStudioManager.online
    val savedCount = io.github.artcraftandroid.capcraft.ai.AiStudioManager.savedResults.size
    val configuredCount = statuses.values.count { it.hasKey }

    LazyColumn(
        modifier = Modifier.fillMaxSize().background(Palette.Black).statusBarsPadding(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "AI Studio",
                        style = TextStyle(color = Palette.Text, fontSize = 23.sp, fontWeight = FontWeight.Bold),
                    )
                    Text("Offline-first ONNX + BYOK Multi-Provider AI", style = Type.Tiny)
                }
                AiBadge(
                    if (!usage.cloudAiEnabled) "OFFLINE MODE" else if (online) "ONLINE" else "NO NETWORK",
                    when {
                        !usage.cloudAiEnabled -> AiAmber
                        online -> AiGreen
                        else -> Palette.Danger
                    },
                )
            }
        }

        // Status + quick navigation row
        item {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Palette.Panel)
                    .border(1.dp, Palette.Divider, RoundedCornerShape(14.dp))
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "Cloud AI: ${if (usage.cloudAiEnabled) "Enabled ($configuredCount/4 keys)" else "Disabled (100% Offline)"}",
                        style = Type.Small.copy(color = Palette.Text, fontWeight = FontWeight.SemiBold),
                    )
                    Text(
                        "Preferred: ${usage.preferredProvider.shortName} · Saved: $savedCount",
                        style = Type.Tiny,
                    )
                }
                Switch(
                    checked = usage.cloudAiEnabled,
                    onCheckedChange = {
                        io.github.artcraftandroid.capcraft.ai.AiStudioManager.setCloudAiEnabled(it)
                        onToast(if (it) "Cloud AI enabled (optional)" else "Cloud AI disabled — offline mode active")
                    },
                    colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = Palette.Accent),
                )
            }
        }

        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AiButton("Providers ($configuredCount)", Modifier.weight(1f)) { onNavigate(AiRoute.Providers) }
                AiButton("Usage", Modifier.weight(0.8f)) { onNavigate(AiRoute.Usage) }
                AiButton("Saved ($savedCount)", Modifier.weight(0.9f)) { onNavigate(AiRoute.Saved) }
            }
        }

        // Hero Local ONNX Card (always works offline)
        item {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(Palette.Accent.copy(alpha = 0.14f))
                    .border(1.dp, Palette.Accent.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                    .clickable { onNavigate(AiRoute.LocalOnnx) }
                    .padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier.size(40.dp).clip(RoundedCornerShape(10.dp)).background(Palette.Accent.copy(alpha = 0.2f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Glyph(LucideIcons.Sparkles, Palette.Accent, size = 20.dp)
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Local ONNX Engine", style = Type.BodyStrong)
                        AiBadge("OFFLINE", AiGreen)
                    }
                    Text("Custom .onnx import, cutout, enhance, upscale & RAM guard.", style = Type.Tiny)
                }
                Glyph(LucideIcons.ChevronRight, Palette.Accent, size = 18.dp)
            }
        }

        item {
            Text(
                "AI Creator Tools (12)",
                style = Type.Small.copy(color = Palette.TextSecondary, fontWeight = FontWeight.SemiBold),
            )
        }

        // 2-column grid of all 12 tools
        val tools = AiTaskType.entries
        items(tools.chunked(2)) { pair ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                pair.forEach { task ->
                    AiToolTile(
                        task = task,
                        modifier = Modifier.weight(1f),
                        onClick = {
                            onNavigate(
                                when (task) {
                                    AiTaskType.CHAT -> AiRoute.Chat()
                                    AiTaskType.REFERENCE_IMAGE_ANALYSIS -> AiRoute.ImageAnalyzer
                                    AiTaskType.TEMPLATE_GENERATION -> AiRoute.TemplateGen()
                                    else -> AiRoute.Tool(task)
                                },
                            )
                        },
                    )
                }
                if (pair.size == 1) Spacer(Modifier.weight(1f))
            }
        }

        item {
            Text(
                "Free-tier BYOK: connect your own API keys for Gemini, Groq, NVIDIA NIM, or Cloudflare Workers AI. Video editing, templates, saved results, and ONNX models always work offline.",
                style = Type.Tiny,
                modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
            )
        }
    }
}

@Composable
private fun AiToolTile(
    task: AiTaskType,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val badge = when {
        task == AiTaskType.REFERENCE_IMAGE_ANALYSIS -> "VISION"
        task == AiTaskType.TEMPLATE_GENERATION -> "JSON"
        task == AiTaskType.CHAT -> "MULTI-TURN"
        else -> null
    }
    Column(
        modifier
            .clip(RoundedCornerShape(13.dp))
            .background(Palette.Panel)
            .border(1.dp, Palette.Divider, RoundedCornerShape(13.dp))
            .clickable(onClick = onClick)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                task.title,
                style = Type.Small.copy(color = Palette.Text, fontWeight = FontWeight.SemiBold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
        }
        if (badge != null) {
            AiBadge(badge, if (badge == "VISION") AiPurple else Palette.Accent)
        }
        Text(
            task.subtitle,
            style = Type.Tiny,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/**
 * ONNX AI Studio:
 * - Real protobuf metadata inspection, op validation, tensor shape/dtype inspection
 * - Import custom `.onnx` files with versioning, category, enable/disable, storage management
 * - Safe single-model execution with CPU default, XNNPACK option, optional NNAPI compatibility test
 * - Live Run-on-Photo inference (auto cutout / enhance / upscale) saved to Pictures/CapCraftPro
 * - Live inference benchmark & RAM/thermal monitoring with one-tap memory release
 */
@Composable
private fun LocalOnnxStudioContent(onBack: () -> Unit, onToast: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var models by remember { mutableStateOf<List<AiModelRecord>>(emptyList()) }
    var storage by remember { mutableStateOf<AiStorageSummary?>(null) }
    var profile by remember { mutableStateOf(DeviceCapabilities.liveSnapshot(context)) }
    var refresh by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf<String?>(null) }
    var inspectSheet by remember { mutableStateOf<Pair<String, OnnxInspectionView>?>(null) }
    var pendingImport by remember { mutableStateOf<Triple<File, String, OnnxInspectionView>?>(null) }
    var lastTest by remember { mutableStateOf<Pair<String, OnnxTestResultView>?>(null) }
    var runTargetModel by remember { mutableStateOf<AiModelRecord?>(null) }
    var lastRunResult by remember { mutableStateOf<Pair<String, CustomOnnxRunResult>?>(null) }
    var downloadingId by remember { mutableStateOf<String?>(null) }
    var downloadProgress by remember { mutableStateOf(0f) }
    var showHfSheet by remember { mutableStateOf(false) }

    val openUrl: (String) -> Unit = { url ->
        runCatching {
            val intent = android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse(url))
            context.startActivity(intent)
        }.onFailure { onToast("Could not open link: $url") }
    }
    val copyUrl: (String) -> Unit = { url ->
        val cm = context.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        cm.setPrimaryClip(android.content.ClipData.newPlainText("Model URL", url))
        onToast("Link copied to clipboard")
    }

    val photoRunLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.PickVisualMedia(),
    ) { uri: Uri? ->
        val model = runTargetModel
        runTargetModel = null
        if (uri == null || model == null) return@rememberLauncherForActivityResult
        scope.launch {
            busy = "Running ${model.name} on photo..."
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val inFile = File(context.cacheDir, "onnx-in-${System.currentTimeMillis()}.jpg")
                    val outFile = File(context.cacheDir, "onnx-out-${System.currentTimeMillis()}.png")
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        inFile.outputStream().use { out -> input.copyTo(out) }
                    } ?: error("Could not read photo.")
                    val run = runCustomOnnxOnImage(
                        modelPath = model.path,
                        modelId = model.id,
                        imagePath = inFile.absolutePath,
                        outputPath = outFile.absolutePath,
                        provider = AppSettings.aiProvider,
                        mode = "auto",
                    )
                    inFile.delete()
                    val saved = savePngToGallery(context, outFile, "CapCraftPro_${System.currentTimeMillis()}.png")
                    run to saved
                }
            }
            busy = null
            profile = DeviceCapabilities.liveSnapshot(context)
            res.onSuccess { (run, saved) ->
                lastRunResult = model.name to run
                if (!saved) onToast("Processed OK, but could not copy image to Pictures/CapCraftPro")
                refresh++
            }.onFailure { onToast("Run failed: ${it.userMessage}") }
        }
    }

    LaunchedEffect(refresh) {
        profile = DeviceCapabilities.liveSnapshot(context)
        models = withContext(Threads.commands) { runCatching { listAiModels() }.getOrDefault(emptyList()) }
        storage = withContext(Threads.commands) { runCatching { aiStorageSummary() }.getOrNull() }
    }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            busy = "Inspecting .onnx model..."
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val fileName = queryFileName(context, uri) ?: "custom_model.onnx"
                    val staging = File(context.cacheDir, "onnx-stage-${System.currentTimeMillis()}.onnx")
                    context.contentResolver.openInputStream(uri)?.use { input ->
                        staging.outputStream().use { out -> input.copyTo(out) }
                    } ?: error("Could not read selected file.")
                    val report = inspectOnnxModel(staging.absolutePath)
                    Triple(staging, fileName.removeSuffix(".onnx"), report)
                }
            }
            busy = null
            res.onSuccess { pendingImport = it }
                .onFailure { onToast("Invalid ONNX file: ${it.userMessage}") }
        }
    }

    Box(Modifier.fillMaxSize().background(Palette.Black)) {
        Column(Modifier.fillMaxSize()) {
            AiTopBar(
                title = "ONNX AI Studio",
                subtitle = "Offline inference · Single-model RAM guard",
                onBack = onBack,
                trailing = {
                    AiButton("+ .onnx", accent = true) { importLauncher.launch(arrayOf("*/*")) }
                },
            )

            // Live RAM / Thermal / Storage strip
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                    .clip(RoundedCornerShape(12.dp)).background(Palette.Panel)
                    .border(1.dp, Palette.Divider, RoundedCornerShape(12.dp))
                    .padding(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "RAM Free: ${formatBytes(profile.availableRamBytes)} / ${formatBytes(profile.totalRamBytes)}",
                        style = Type.Small.copy(color = Palette.Text, fontWeight = FontWeight.Medium),
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "Thermal: ${profile.thermalLabel} · Models: ${formatBytes(storage?.totalBytes?.toLong() ?: 0L)} · EP: ${AppSettings.aiProvider.uppercase()}",
                        style = Type.Tiny,
                    )
                }
                Box(
                    Modifier.clip(RoundedCornerShape(8.dp)).background(Palette.Card)
                        .clickable {
                            scope.launch {
                                withContext(Threads.commands) { PerformanceMonitor.releaseHeavyMemory() }
                                profile = DeviceCapabilities.liveSnapshot(context)
                                onToast("Released AI sessions and caches")
                            }
                        }
                        .padding(horizontal = 10.dp, vertical = 7.dp),
                ) {
                    Text("Unload AI", style = Type.Tiny.copy(color = Palette.Accent, fontWeight = FontWeight.SemiBold))
                }
            }

            // Default execution provider bar
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Provider:", style = Type.Tiny)
                listOf("cpu" to "CPU (Safe)", "xnnpack" to "XNNPACK", "nnapi" to "NNAPI (Test)").forEach { (id, label) ->
                    val on = AppSettings.aiProvider == id
                    Box(
                        Modifier.clip(RoundedCornerShape(8.dp))
                            .background(if (on) Palette.Accent else Palette.Card)
                            .clickable {
                                if (id == "nnapi" && !AppSettings.experimentalNnapiTesting) {
                                    onToast("Enable NNAPI testing in Settings → Experimental first.")
                                } else {
                                    AppSettings.updateAiProvider(id)
                                    if (id == "nnapi") onToast("NNAPI is deprecated on Android 15; use for compatibility testing only.")
                                }
                            }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Text(label, style = Type.Tiny.copy(color = if (on) Palette.OnAccent else Palette.DockText, fontWeight = FontWeight.Medium))
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            // Verified Hugging Face Model Hub card (answers Download vs Import + direct HF links)
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(Palette.Accent.copy(alpha = 0.12f))
                    .border(1.dp, Palette.Accent.copy(alpha = 0.42f), RoundedCornerShape(12.dp))
                    .clickable { showHfSheet = true }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "Get Exact Models on Hugging Face",
                        style = Type.Small.copy(color = Palette.Text, fontWeight = FontWeight.SemiBold),
                    )
                    Text(
                        "One-tap Download below (SHA-256 checked) OR open verified HF links & tap + .onnx to import.",
                        style = Type.Tiny,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Text("HF Links →", style = Type.Tiny.copy(color = Palette.Accent, fontWeight = FontWeight.Bold))
            }

            Spacer(Modifier.height(8.dp))

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(models, key = { it.id }) { model ->
                    val link = ModelDownloadCatalog.linkFor(model.id)
                    val isDownloading = downloadingId == model.id
                    ModelCard(
                        model = model,
                        link = link,
                        isDownloading = isDownloading,
                        downloadProgress = if (isDownloading) downloadProgress else 0f,
                        onDownload = {
                            if (downloadingId != null) {
                                onToast("Finish or cancel the active download first.")
                                return@ModelCard
                            }
                            downloadingId = model.id
                            downloadProgress = 0f
                            val listener = object : ModelDownloadListener {
                                override fun onProgress(fraction: Float) {
                                    scope.launch(Dispatchers.Main) { downloadProgress = fraction }
                                }
                            }
                            scope.launch {
                                val res = withContext(Dispatchers.IO) {
                                    runCatching { downloadEngineModel(model.id, listener) }
                                }
                                downloadingId = null
                                downloadProgress = 0f
                                res.onSuccess {
                                    onToast("Downloaded & verified ${model.name}")
                                    refresh++
                                }.onFailure { onToast("Download failed: ${it.userMessage}") }
                            }
                        },
                        onCancelDownload = {
                            cancelEngineModelDownload()
                            onToast("Cancelling download (partial file kept to resume)…")
                        },
                        onOpenSource = { link?.let { openUrl(it.repoUrl) } },
                        onCopyLink = { link?.let { copyUrl(it.directUrl) } },
                        onToggle = { enabled ->
                            scope.launch {
                                withContext(Threads.commands) {
                                    runCatching { updateCustomModel(model.id, enabled, model.version, model.provider) }
                                }
                                refresh++
                            }
                        },
                        onInspect = {
                            if (model.path.isBlank()) {
                                onToast("Compiled-in or not yet downloaded locally.")
                                return@ModelCard
                            }
                            scope.launch {
                                busy = "Inspecting ${model.name}..."
                                val res = withContext(Dispatchers.IO) { runCatching { inspectOnnxModel(model.path) } }
                                busy = null
                                res.onSuccess { inspectSheet = model.name to it }
                                    .onFailure { onToast(it.userMessage) }
                            }
                        },
                        onTest = {
                            if (model.path.isBlank()) {
                                onToast("Download or import the .onnx file first to benchmark it.")
                                return@ModelCard
                            }
                            scope.launch {
                                busy = "Testing ${model.name} (${AppSettings.aiProvider.uppercase()})..."
                                val res = withContext(Dispatchers.IO) {
                                    runCatching { testOnnxModel(model.path, model.id, AppSettings.aiProvider) }
                                }
                                busy = null
                                profile = DeviceCapabilities.liveSnapshot(context)
                                res.onSuccess {
                                    lastTest = model.name to it
                                    refresh++
                                }.onFailure { onToast("Test failed: ${it.userMessage}") }
                            }
                        },
                        onRunPhoto = {
                            if (model.path.isBlank()) {
                                onToast("Download or import the .onnx file first.")
                                return@ModelCard
                            }
                            runTargetModel = model
                            photoRunLauncher.launch(
                                androidx.activity.result.PickVisualMediaRequest(
                                    ActivityResultContracts.PickVisualMedia.ImageOnly,
                                ),
                            )
                        },
                        onDelete = {
                            scope.launch {
                                val res = withContext(Threads.commands) {
                                    runCatching { unloadAiModels() }
                                    if (model.source == "downloadable") {
                                        runCatching { deleteEngineModel(model.id) }
                                    } else {
                                        runCatching { deleteCustomModel(model.id) }
                                    }
                                }
                                res.onSuccess {
                                    onToast("Removed ${model.name}")
                                    refresh++
                                }.onFailure { onToast(it.userMessage) }
                            }
                        },
                    )
                }
                item {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Supported categories: background removal, portrait segmentation, image enhancement, face enhancement, upscaling, and compatible image animation models. Every model is validated before use.",
                        style = Type.Tiny,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 10.dp),
                    )
                }
            }
        }

        if (showHfSheet) {
            HuggingFaceModelsSheet(
                onOpen = openUrl,
                onCopy = copyUrl,
                onImportClick = {
                    showHfSheet = false
                    importLauncher.launch(arrayOf("*/*"))
                },
                onDismiss = { showHfSheet = false },
            )
        }

        // Import preview + validation sheet
        pendingImport?.let { (file, defaultName, report) ->
            ImportModelSheet(
                defaultName = defaultName,
                report = report,
                onDismiss = {
                    file.delete()
                    pendingImport = null
                },
                onImport = { name, category, version, notes ->
                    pendingImport = null
                    scope.launch {
                        busy = "Validating & saving model..."
                        val res = withContext(Dispatchers.IO) {
                            runCatching {
                                val imported = importCustomOnnxModel(file.absolutePath, name, category, version, notes)
                                file.delete()
                                imported
                            }
                        }
                        busy = null
                        res.onSuccess {
                            onToast("Imported ${it.name} v${it.version}")
                            refresh++
                        }.onFailure {
                            file.delete()
                            onToast(it.userMessage)
                        }
                    }
                },
            )
        }

        inspectSheet?.let { (title, report) ->
            InspectSheet(title = title, report = report, onDismiss = { inspectSheet = null })
        }

        lastTest?.let { (name, res) ->
            TestResultDialog(name = name, result = res, onDismiss = { lastTest = null })
        }

        lastRunResult?.let { (name, res) ->
            PhotoRunResultDialog(name = name, result = res, onDismiss = { lastRunResult = null })
        }

        busy?.let { label ->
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
private fun ModelCard(
    model: AiModelRecord,
    link: EngineModelLink?,
    isDownloading: Boolean,
    downloadProgress: Float,
    onDownload: () -> Unit,
    onCancelDownload: () -> Unit,
    onOpenSource: () -> Unit,
    onCopyLink: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onInspect: () -> Unit,
    onTest: () -> Unit,
    onRunPhoto: () -> Unit,
    onDelete: () -> Unit,
) {
    val compatColor = when (model.compatibility) {
        "compatible" -> Color(0xFF4ADE80)
        "warnings" -> Color(0xFFFBBF24)
        "incompatible" -> Palette.Danger
        else -> Palette.TextSecondary
    }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Palette.Panel)
            .border(1.dp, Palette.Divider, RoundedCornerShape(14.dp))
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(36.dp).clip(RoundedCornerShape(9.dp)).background(Palette.Card),
                contentAlignment = Alignment.Center,
            ) {
                Glyph(LucideIcons.Sparkles, if (model.installed) Palette.Accent else Palette.TextSecondary, size = 18.dp)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(model.name, style = Type.BodyStrong, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    "${model.source.uppercase()} · v${model.version} · ${formatBytes(model.sizeBytes.toLong())} · ${model.category.replace('_', ' ')}",
                    style = Type.Tiny,
                )
            }
            if (model.source == "custom") {
                Switch(
                    checked = model.enabled,
                    onCheckedChange = onToggle,
                    colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = Palette.Accent),
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Badge(if (model.installed) "INSTALLED" else "ON DEMAND", if (model.installed) Palette.Accent else Palette.TextSecondary)
            Badge(model.compatibility.uppercase(), compatColor)
            if (link != null) {
                Badge(link.ramTier, Color(0xFF60A5FA))
            }
            if (model.lastInferenceMs > 0.0) {
                Badge("${"%.0f".format(model.lastInferenceMs)} ms", Color(0xFF60A5FA))
            }
        }
        if (model.notes.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(model.notes, style = Type.Small, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (link != null) {
            Spacer(Modifier.height(4.dp))
            Text(
                "Source: ${link.sourceLabel} · ${link.repoUrl}",
                style = Type.Tiny.copy(fontFamily = FontFamily.Monospace),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        if (isDownloading) {
            Spacer(Modifier.height(10.dp))
            androidx.compose.material3.LinearProgressIndicator(
                progress = { downloadProgress.coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                color = Palette.Accent,
                trackColor = Palette.Card,
            )
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Downloading & verifying SHA-256… ${(downloadProgress * 100).toInt()}%",
                    style = Type.Tiny.copy(color = Palette.Accent),
                    modifier = Modifier.weight(1f),
                )
                SmallBtn("Cancel", Modifier.width(74.dp), onCancelDownload, danger = true)
            }
        } else if (!model.installed && model.source == "downloadable" && link != null) {
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SmallBtn("Download", Modifier.weight(1.1f), onDownload, accent = true)
                SmallBtn(
                    if (link.sourceLabel.startsWith("Hugging")) "Open HF" else "Open GitHub",
                    Modifier.weight(1f),
                    onOpenSource,
                )
                SmallBtn("Copy URL", Modifier.weight(0.9f), onCopyLink)
            }
        } else if (model.path.isNotBlank() || model.source == "custom") {
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (model.path.isNotBlank()) {
                    SmallBtn("Inspect", Modifier.weight(1f), onInspect)
                    SmallBtn("Test", Modifier.weight(0.85f), onTest)
                    if (!model.id.startsWith("engine.slimsam-")) {
                        SmallBtn("Run Photo", Modifier.weight(1.15f), onRunPhoto, accent = true)
                    }
                }
                if (model.source == "custom" || (model.source == "downloadable" && model.installed)) {
                    SmallBtn("Delete", Modifier.width(64.dp), onDelete, danger = true)
                }
            }
        }
    }
}

@Composable
private fun HuggingFaceModelsSheet(
    onOpen: (String) -> Unit,
    onCopy: (String) -> Unit,
    onImportClick: () -> Unit,
    onDismiss: () -> Unit,
) {
    BackHandler(onBack = onDismiss)
    Box(
        Modifier.fillMaxSize().background(Color(0xB3000000)).clickable(onClick = onDismiss),
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                .background(Palette.Panel).clickable(enabled = false) {}
                .navigationBarsPadding().padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Hugging Face Model Links", style = Type.Title)
                    Text(
                        "Direct download in-app works for built-in models. For custom models, open a link below, save the .onnx file, then tap + .onnx to validate & import.",
                        style = Type.Tiny,
                    )
                }
                SmallBtn("Close", Modifier.width(64.dp), onDismiss)
            }

            Column(
                Modifier.fillMaxWidth().height(380.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ModelDownloadCatalog.HUGGING_FACE_HUB.forEach { entry ->
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Palette.Card)
                            .border(1.dp, Palette.Divider, RoundedCornerShape(10.dp)).padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                entry.name,
                                style = Type.Small.copy(color = Palette.Text, fontWeight = FontWeight.SemiBold),
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Badge(entry.sizeHint, Palette.Accent)
                        }
                        Text("${entry.category} · ${entry.ramTier} · ${entry.license}", style = Type.Tiny)
                        Text(entry.fileHint, style = Type.Tiny)
                        Text(
                            entry.url,
                            style = Type.Tiny.copy(fontFamily = FontFamily.Monospace, color = Color(0xFF93C5FD)),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SmallBtn("Open Hugging Face", Modifier.weight(1.2f), { onOpen(entry.url) }, accent = true)
                            SmallBtn("Copy Link", Modifier.weight(0.8f), { onCopy(entry.url) })
                        }
                    }
                }
            }

            SmallBtn("Import Downloaded .onnx File (+ .onnx)", Modifier.fillMaxWidth(), onImportClick, accent = true)
        }
    }
}

@Composable
private fun Badge(text: String, color: Color) {
    Box(
        Modifier.clip(RoundedCornerShape(5.dp)).background(color.copy(alpha = 0.16f))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(text, style = TextStyle(color = color, fontSize = 9.sp, fontWeight = FontWeight.Bold))
    }
}

@Composable
private fun SmallBtn(label: String, modifier: Modifier, onClick: () -> Unit, accent: Boolean = false, danger: Boolean = false) {
    Box(
        modifier.height(34.dp).clip(RoundedCornerShape(8.dp))
            .background(if (accent) Palette.Accent.copy(alpha = 0.18f) else Palette.Card)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = Type.Small.copy(
                color = when {
                    danger -> Palette.Danger
                    accent -> Palette.Accent
                    else -> Palette.Text
                },
                fontWeight = FontWeight.Medium,
            ),
        )
    }
}

@Composable
private fun ImportModelSheet(
    defaultName: String,
    report: OnnxInspectionView,
    onDismiss: () -> Unit,
    onImport: (name: String, category: String, version: String, notes: String) -> Unit,
) {
    BackHandler(onBack = onDismiss)
    var name by remember { mutableStateOf(defaultName) }
    var version by remember { mutableStateOf("1.0.0") }
    var category by remember { mutableStateOf("custom") }
    val categories = listOf("background_removal", "portrait", "enhancement", "face", "upscaling", "animation", "custom")
    val canImport = report.compatibility != "incompatible" && name.isNotBlank()

    Box(Modifier.fillMaxSize().background(Color(0xB3000000)).clickable(onClick = onDismiss), contentAlignment = Alignment.BottomCenter) {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                .background(Palette.Panel).clickable(enabled = false) {}
                .navigationBarsPadding().imePadding()
                .verticalScroll(rememberScrollState())
                .padding(20.dp),
        ) {
            Text("Import ONNX Model", style = Type.Title)
            Spacer(Modifier.height(10.dp))
            InspectionBody(report)
            Spacer(Modifier.height(12.dp))
            FieldBox("Model name", name) { name = it.take(60) }
            Spacer(Modifier.height(8.dp))
            FieldBox("Version tag", version) { version = it.take(20) }
            Spacer(Modifier.height(8.dp))
            Text("Category", style = Type.Tiny)
            Spacer(Modifier.height(4.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                categories.forEach { cat ->
                    val on = category == cat
                    Box(
                        Modifier.clip(RoundedCornerShape(8.dp)).background(if (on) Palette.Accent else Palette.Card)
                            .clickable { category = cat }.padding(horizontal = 10.dp, vertical = 6.dp),
                    ) {
                        Text(cat.replace('_', ' '), style = Type.Tiny.copy(color = if (on) Palette.OnAccent else Palette.DockText))
                    }
                }
            }
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SmallBtn("Cancel", Modifier.weight(1f), onDismiss)
                Box(
                    Modifier.weight(1f).height(40.dp).clip(RoundedCornerShape(8.dp))
                        .background(if (canImport) Palette.Accent else Palette.CardPressed)
                        .clickable(enabled = canImport) { onImport(name.trim(), category, version.trim(), "") },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        if (report.compatibility == "incompatible") "Incompatible" else "Validate & Import",
                        style = Type.Small.copy(color = if (canImport) Palette.OnAccent else Palette.TextSecondary, fontWeight = FontWeight.SemiBold),
                    )
                }
            }
        }
    }
}

@Composable
private fun InspectSheet(title: String, report: OnnxInspectionView, onDismiss: () -> Unit) {
    BackHandler(onBack = onDismiss)
    Box(Modifier.fillMaxSize().background(Color(0xB3000000)).clickable(onClick = onDismiss), contentAlignment = Alignment.BottomCenter) {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp))
                .background(Palette.Panel).clickable(enabled = false) {}
                .navigationBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, style = Type.Title, modifier = Modifier.weight(1f))
                Box(Modifier.size(34.dp).clickable(onClick = onDismiss), contentAlignment = Alignment.Center) {
                    Glyph(LucideIcons.X, Palette.TextSecondary, size = 20.dp)
                }
            }
            Spacer(Modifier.height(10.dp))
            InspectionBody(report)
        }
    }
}

@Composable
private fun InspectionBody(report: OnnxInspectionView) {
    val compatColor = when (report.compatibility) {
        "compatible" -> Color(0xFF4ADE80)
        "warnings" -> Color(0xFFFBBF24)
        else -> Palette.Danger
    }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Palette.Card).padding(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Badge(report.compatibility.uppercase(), compatColor)
            Badge("IR v${report.irVersion}", Palette.TextSecondary)
            Badge("${report.nodeCount} ops", Palette.Accent)
            Badge("Est. ${formatBytes(report.estimatedRamBytes.toLong())}", Color(0xFF60A5FA))
        }
        Spacer(Modifier.height(8.dp))
        Text("Size: ${formatBytes(report.fileBytes.toLong())} · Producer: ${report.producer.ifBlank { "unknown" }}", style = Type.Tiny)
        if (report.opsets.isNotEmpty()) Text("Opsets: ${report.opsets.joinToString(", ")}", style = Type.Tiny)
        Text("XNNPACK-friendly: ${if (report.xnnpackFriendly) "Yes" else "No"} · NNAPI-friendly: ${if (report.nnapiFriendly) "Likely" else "Fallback expected"}", style = Type.Tiny)

        Spacer(Modifier.height(8.dp))
        Text("Inputs (${report.inputs.size})", style = Type.Small.copy(color = Palette.Text, fontWeight = FontWeight.SemiBold))
        report.inputs.forEach { t ->
            Text("• ${t.name}: ${t.dtype} ${t.shape}${if (t.dynamicDims) " (dynamic)" else ""}", style = Type.Tiny.copy(fontFamily = FontFamily.Monospace))
        }
        Spacer(Modifier.height(6.dp))
        Text("Outputs (${report.outputs.size})", style = Type.Small.copy(color = Palette.Text, fontWeight = FontWeight.SemiBold))
        report.outputs.forEach { t ->
            Text("• ${t.name}: ${t.dtype} ${t.shape}", style = Type.Tiny.copy(fontFamily = FontFamily.Monospace))
        }
        if (report.topOps.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Text("Top operators", style = Type.Small.copy(color = Palette.Text, fontWeight = FontWeight.SemiBold))
            Text(report.topOps.joinToString(" · "), style = Type.Tiny)
        }
        if (report.errors.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            report.errors.forEach { Text("Error: $it", style = Type.Tiny.copy(color = Palette.Danger)) }
        }
        if (report.warnings.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            report.warnings.forEach { Text("Warning: $it", style = Type.Tiny.copy(color = Color(0xFFFBBF24))) }
        }
    }
}

@Composable
private fun TestResultDialog(name: String, result: OnnxTestResultView, onDismiss: () -> Unit) {
    Box(Modifier.fillMaxSize().background(Color(0xB3000000)).clickable(onClick = onDismiss), contentAlignment = Alignment.Center) {
        Column(
            Modifier.padding(24.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Palette.Panel).clickable(enabled = false) {}.padding(20.dp),
        ) {
            Text("Inference Test Passed", style = Type.Title.copy(color = Color(0xFF4ADE80)))
            Spacer(Modifier.height(4.dp))
            Text(name, style = Type.BodyStrong)
            Spacer(Modifier.height(10.dp))
            Text("Provider requested: ${result.providerRequested.uppercase()}", style = Type.Small)
            Text("Provider active: ${result.providerUsed.uppercase()}", style = Type.Small.copy(color = Palette.Accent))
            Text("Load time: ${"%.1f".format(result.loadMs)} ms", style = Type.Small.copy(color = Palette.Text))
            Text("Forward pass: ${"%.1f".format(result.inferenceMs)} ms", style = Type.Small.copy(color = Palette.Text))
            if (result.outputs.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                Text("Outputs: ${result.outputs.joinToString(", ")}", style = Type.Tiny.copy(fontFamily = FontFamily.Monospace))
            }
            if (result.note.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(result.note, style = Type.Tiny)
            }
            Spacer(Modifier.height(14.dp))
            SmallBtn("Close", Modifier.fillMaxWidth(), onDismiss, accent = true)
        }
    }
}

@Composable
private fun FieldBox(label: String, value: String, onChange: (String) -> Unit) {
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
private fun PhotoRunResultDialog(name: String, result: CustomOnnxRunResult, onDismiss: () -> Unit) {
    val preview = remember(result.outputPath) {
        runCatching { android.graphics.BitmapFactory.decodeFile(result.outputPath) }.getOrNull()
    }
    Box(Modifier.fillMaxSize().background(Color(0xB3000000)).clickable(onClick = onDismiss), contentAlignment = Alignment.Center) {
        Column(
            Modifier.padding(24.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Palette.Panel).clickable(enabled = false) {}.padding(20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("Saved to Pictures/CapCraftPro", style = Type.Title.copy(color = Color(0xFF4ADE80)))
            Spacer(Modifier.height(4.dp))
            Text("$name · ${result.modeUsed.uppercase()} · ${result.width}×${result.height}", style = Type.Small)
            Spacer(Modifier.height(10.dp))
            preview?.let {
                androidx.compose.foundation.Image(
                    bitmap = it.asImageBitmap(),
                    contentDescription = null,
                    modifier = Modifier.fillMaxWidth().height(180.dp).clip(RoundedCornerShape(10.dp)),
                    contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                )
                Spacer(Modifier.height(10.dp))
            }
            Text("Provider: ${result.providerUsed.uppercase()} · Load ${"%.0f".format(result.loadMs)} ms · Infer ${"%.0f".format(result.inferenceMs)} ms", style = Type.Tiny)
            Spacer(Modifier.height(14.dp))
            SmallBtn("Done", Modifier.fillMaxWidth(), onDismiss, accent = true)
        }
    }
}

private fun savePngToGallery(context: android.content.Context, file: File, displayName: String): Boolean =
    runCatching {
        val values = android.content.ContentValues().apply {
            put(android.provider.MediaStore.Images.Media.DISPLAY_NAME, displayName)
            put(android.provider.MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(android.provider.MediaStore.Images.Media.RELATIVE_PATH, "Pictures/CapCraftPro")
        }
        val uri = context.contentResolver.insert(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: return@runCatching false
        context.contentResolver.openOutputStream(uri)?.use { out ->
            file.inputStream().use { input -> input.copyTo(out) }
        } ?: return@runCatching false
        true
    }.getOrDefault(false)

private fun queryFileName(context: android.content.Context, uri: Uri): String? = runCatching {
    context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0) else null
    }
}.getOrNull()
