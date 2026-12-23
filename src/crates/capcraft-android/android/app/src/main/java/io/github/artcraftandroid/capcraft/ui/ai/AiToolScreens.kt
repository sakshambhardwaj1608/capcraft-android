package io.github.artcraftandroid.capcraft.ui.ai

import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Base64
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.artcraftandroid.capcraft.ai.AiImageAttachment
import io.github.artcraftandroid.capcraft.ai.AiLanguage
import io.github.artcraftandroid.capcraft.ai.AiMessage
import io.github.artcraftandroid.capcraft.ai.AiPrompts
import io.github.artcraftandroid.capcraft.ai.AiRequest
import io.github.artcraftandroid.capcraft.ai.AiResponse
import io.github.artcraftandroid.capcraft.ai.AiStudioManager
import io.github.artcraftandroid.capcraft.ai.AiTaskType
import io.github.artcraftandroid.capcraft.ai.ProviderId
import io.github.artcraftandroid.capcraft.ai.TemplateSchemaEngine
import io.github.artcraftandroid.capcraft.ai.TemplateValidationResult
import io.github.artcraftandroid.capcraft.ui.Palette
import io.github.artcraftandroid.capcraft.ui.Type
import kotlinx.coroutines.launch

private data class ChatTurn(
    val id: String,
    val isUser: Boolean,
    val text: String,
    val response: AiResponse? = null,
)

@Composable
internal fun AiChatScreen(
    initialPrompt: String = "",
    onBack: () -> Unit,
    onToast: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var input by remember(initialPrompt) { mutableStateOf(initialPrompt) }
    var language by remember { mutableStateOf(AiLanguage.AUTO) }
    var preferredProvider by remember { mutableStateOf<ProviderId?>(null) }
    var turns by remember { mutableStateOf<List<ChatTurn>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var lastError by remember { mutableStateOf<String?>(null) }
    var lastPromptSent by remember { mutableStateOf("") }
    val configured = AiStudioManager.providerStatuses.values.filter { it.hasKey }.map { it.providerId }.toSet()

    fun send(promptText: String, replaceLastAssistant: Boolean = false) {
        val clean = promptText.trim()
        if (clean.isEmpty() || busy) return
        busy = true
        lastError = null
        lastPromptSent = clean
        val historyBase = if (replaceLastAssistant && turns.isNotEmpty() && !turns.last().isUser) {
            turns.dropLast(1)
        } else {
            turns + ChatTurn("u-${System.nanoTime()}", isUser = true, text = clean)
        }
        turns = historyBase
        if (!replaceLastAssistant) input = ""
        val messages = historyBase.takeLast(12).map {
            AiMessage(role = if (it.isUser) "user" else "assistant", content = it.text)
        }
        scope.launch {
            val res = AiStudioManager.sendRequest(
                AiRequest(
                    task = AiTaskType.CHAT,
                    messages = messages,
                    systemPrompt = AiPrompts.systemPromptFor(AiTaskType.CHAT),
                    language = language,
                    preferredProvider = preferredProvider,
                ),
            )
            busy = false
            res.onSuccess { resp ->
                turns = turns + ChatTurn("a-${System.nanoTime()}", isUser = false, text = resp.text, response = resp)
            }.onFailure { err ->
                lastError = err.message ?: "Request failed."
            }
        }
    }

    Box(Modifier.fillMaxSize().background(Palette.Black)) {
        Column(Modifier.fillMaxSize().imePadding()) {
            AiTopBar(
                title = "AI Chat Assistant",
                subtitle = "English · Hindi · Hinglish · Offline-safe",
                onBack = onBack,
                trailing = {
                    if (turns.isNotEmpty()) {
                        AiButton("Clear") { turns = emptyList(); lastError = null }
                    }
                },
            )
            Column(Modifier.padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                AiLanguageChips(language) { language = it }
                AiProviderChoiceRow(preferredProvider, configured) { preferredProvider = it }
            }
            Spacer(Modifier.height(6.dp))

            LazyColumn(
                Modifier.weight(1f).fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (turns.isEmpty()) {
                    item {
                        Column(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Palette.Panel).padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text("Ask anything about editing", style = Type.BodyStrong)
                            listOf(
                                "Make this 30s travel reel feel cinematic",
                                "Romantic December couple reel ka script Hinglish me do",
                                "Suggest beat-sync transitions for 24 photos",
                            ).forEach { sample ->
                                Box(
                                    Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Palette.Card)
                                        .clickable { send(sample) }.padding(10.dp),
                                ) {
                                    Text(sample, style = Type.Small.copy(color = Palette.Accent))
                                }
                            }
                        }
                    }
                }
                items(turns, key = { it.id }) { turn ->
                    Column(
                        Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (turn.isUser) Palette.Accent.copy(alpha = 0.16f) else Palette.Panel)
                            .border(1.dp, if (turn.isUser) Palette.Accent.copy(alpha = 0.4f) else Palette.Divider, RoundedCornerShape(12.dp))
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            if (turn.isUser) "You" else "CapCraft AI",
                            style = Type.Tiny.copy(color = if (turn.isUser) Palette.Accent else AiPurple, fontWeight = FontWeight.Bold),
                        )
                        Text(turn.text, style = Type.Body)
                        turn.response?.let { resp ->
                            AiResponseMetaStrip(resp)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                AiButton("Copy", Modifier.weight(1f)) {
                                    copyToClipboard(context, "AI Chat", turn.text)
                                    onToast("Copied")
                                }
                                AiButton("Save", Modifier.weight(1f)) {
                                    AiStudioManager.saveResult(
                                        AiTaskType.CHAT,
                                        turn.text.lineSequence().firstOrNull()?.take(48) ?: "AI Chat",
                                        lastPromptSent,
                                        turn.text,
                                        language,
                                        resp.providerId,
                                        resp.modelId,
                                    )
                                    onToast("Saved offline")
                                }
                                if (turn.id == turns.lastOrNull()?.id) {
                                    AiButton("Regen", Modifier.weight(1f)) {
                                        send(lastPromptSent, replaceLastAssistant = true)
                                    }
                                }
                            }
                        }
                    }
                }
                lastError?.let { msg ->
                    item {
                        AiErrorCard(msg) { send(lastPromptSent) }
                    }
                }
            }

            Row(
                Modifier.fillMaxWidth().background(Palette.Panel).padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.Bottom,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(Modifier.weight(1f)) {
                    AiTextInput("", input, { input = it }, placeholder = "Ask CapCraft AI...", singleLine = false, minHeightDp = 44)
                }
                AiButton("Send", accent = true, enabled = input.isNotBlank() && !busy) { send(input) }
            }
        }
        if (busy) AiBusyOverlay("Thinking...")
    }
}

@Composable
internal fun AiTextToolScreen(
    task: AiTaskType,
    initialPrompt: String = "",
    onBack: () -> Unit,
    onToast: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var prompt by remember(task, initialPrompt) { mutableStateOf(initialPrompt) }
    var language by remember { mutableStateOf(AiLanguage.AUTO) }
    var preferredProvider by remember { mutableStateOf<ProviderId?>(null) }
    var outputText by remember(task) { mutableStateOf("") }
    var lastResponse by remember(task) { mutableStateOf<AiResponse?>(null) }
    var lastError by remember(task) { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val configured = AiStudioManager.providerStatuses.values.filter { it.hasKey }.map { it.providerId }.toSet()

    val (hint, samples) = remember(task) { toolHints(task) }

    fun run() {
        val clean = prompt.trim()
        if (clean.isEmpty()) {
            onToast("Enter a topic or prompt first.")
            return
        }
        busy = true
        lastError = null
        scope.launch {
            val res = AiStudioManager.sendRequest(
                AiRequest(
                    task = task,
                    messages = listOf(AiMessage("user", clean)),
                    systemPrompt = AiPrompts.systemPromptFor(task),
                    language = language,
                    preferredProvider = preferredProvider,
                ),
            )
            busy = false
            res.onSuccess { resp ->
                outputText = resp.text
                lastResponse = resp
            }.onFailure { err ->
                lastError = err.message ?: "Request failed."
            }
        }
    }

    Box(Modifier.fillMaxSize().background(Palette.Black)) {
        Column(Modifier.fillMaxSize().imePadding()) {
            AiTopBar(title = task.title, subtitle = task.subtitle, onBack = onBack)
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                AiLanguageChips(language) { language = it }
                AiProviderChoiceRow(preferredProvider, configured) { preferredProvider = it }

                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    samples.forEach { sample ->
                        Box(
                            Modifier.clip(RoundedCornerShape(8.dp)).background(Palette.Card)
                                .clickable { prompt = sample }.padding(horizontal = 10.dp, vertical = 6.dp),
                        ) {
                            Text(sample.take(36) + if (sample.length > 36) "…" else "", style = Type.Tiny.copy(color = Palette.Accent))
                        }
                    }
                }

                AiTextInput(
                    label = "Your Request",
                    value = prompt,
                    onValueChange = { prompt = it },
                    placeholder = hint,
                    minHeightDp = 96,
                )

                AiButton("Generate ${task.title}", Modifier.fillMaxWidth(), accent = true, enabled = prompt.isNotBlank() && !busy) { run() }

                lastError?.let { AiErrorCard(it) { run() } }

                if (outputText.isNotEmpty() || lastResponse != null) {
                    lastResponse?.let { AiResponseMetaStrip(it) }
                    AiTextInput(
                        label = "Generated Result (editable)",
                        value = outputText,
                        onValueChange = { outputText = it },
                        minHeightDp = 220,
                        maxChars = 16_000,
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AiButton("Copy", Modifier.weight(1f)) {
                            copyToClipboard(context, task.title, outputText)
                            onToast("Copied")
                        }
                        AiButton("Regenerate", Modifier.weight(1f)) { run() }
                        AiButton("Save", Modifier.weight(1f), accent = true) {
                            val r = lastResponse
                            AiStudioManager.saveResult(
                                task = task,
                                title = prompt.take(48),
                                prompt = prompt,
                                content = outputText,
                                language = language,
                                providerId = r?.providerId,
                                modelId = r?.modelId ?: "edited",
                            )
                            onToast("Saved offline")
                        }
                    }
                }
            }
        }
        if (busy) AiBusyOverlay("Generating...")
    }
}

@Composable
internal fun ReferenceImageAnalyzerScreen(
    onBack: () -> Unit,
    onCreateTemplateFromAnalysis: (String) -> Unit,
    onToast: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var attachment by remember { mutableStateOf<AiImageAttachment?>(null) }
    var prompt by remember { mutableStateOf("Create a cinematic couple memories video inspired by this reference image.") }
    var language by remember { mutableStateOf(AiLanguage.AUTO) }
    var preferredProvider by remember { mutableStateOf<ProviderId?>(null) }
    var consentPending by remember { mutableStateOf(false) }
    var report by remember { mutableStateOf<AiPrompts.ImageAnalysisReport?>(null) }
    var lastResponse by remember { mutableStateOf<AiResponse?>(null) }
    var lastError by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    val configured = AiStudioManager.providerStatuses.values.filter { it.hasKey }.map { it.providerId }.toSet()

    val previewBitmap = remember(attachment?.base64Data) {
        attachment?.let { att ->
            runCatching {
                val bytes = Base64.decode(att.base64Data, Base64.NO_WRAP)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            }.getOrNull()
        }
    }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch {
            busy = "Resizing & checking image..."
            val res = AiStudioManager.prepareImage(uri)
            busy = null
            res.onSuccess {
                attachment = it
                report = null
                lastError = null
            }.onFailure { err ->
                onToast(err.message ?: "Unsupported image.")
            }
        }
    }

    fun runAnalysisWithConsent() {
        val img = attachment ?: return
        consentPending = false
        busy = "Analyzing reference image..."
        lastError = null
        scope.launch {
            val res = AiStudioManager.sendRequest(
                AiRequest(
                    task = AiTaskType.REFERENCE_IMAGE_ANALYSIS,
                    messages = listOf(AiMessage("user", prompt.trim().ifBlank { "Analyze this reference image." }, image = img)),
                    systemPrompt = AiPrompts.systemPromptFor(AiTaskType.REFERENCE_IMAGE_ANALYSIS),
                    language = language,
                    preferredProvider = preferredProvider,
                    requireJson = true,
                    consentConfirmed = true,
                ),
            )
            busy = null
            res.onSuccess { resp ->
                lastResponse = resp
                report = AiPrompts.parseImageAnalysis(resp.text)
            }.onFailure { err ->
                lastError = err.message ?: "Analysis failed."
            }
        }
    }

    Box(Modifier.fillMaxSize().background(Palette.Black)) {
        Column(Modifier.fillMaxSize().imePadding()) {
            AiTopBar(title = "Reference Image Analyzer", subtitle = "Vision AI → CapCraft editing plan", onBack = onBack)
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                AiButton("Pick JPEG / PNG / WebP Image", Modifier.fillMaxWidth()) {
                    picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }

                attachment?.let { att ->
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Palette.Panel).padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        previewBitmap?.let { bmp ->
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = "Selected reference image",
                                contentScale = ContentScale.Fit,
                                modifier = Modifier.fillMaxWidth().height(190.dp).clip(RoundedCornerShape(8.dp)).background(Palette.Black),
                            )
                        }
                        Text(
                            "Compressed for upload: ${att.width}×${att.height} JPEG · ${att.sizeBytes / 1024} KB (temp file deleted)",
                            style = Type.Tiny.copy(color = AiGreen),
                        )
                    }
                }

                AiLanguageChips(language) { language = it }
                AiProviderChoiceRow(preferredProvider, configured) { preferredProvider = it }
                AiTextInput("Creative Goal", prompt, { prompt = it }, minHeightDp = 76)

                AiButton(
                    "Analyze Image",
                    Modifier.fillMaxWidth(),
                    accent = true,
                    enabled = attachment != null && busy == null,
                ) { consentPending = true }

                lastError?.let { AiErrorCard(it) { consentPending = true } }

                report?.let { rep ->
                    lastResponse?.let { AiResponseMetaStrip(it) }
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Palette.Panel)
                            .border(1.dp, Palette.Divider, RoundedCornerShape(12.dp)).padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("Structured Editing Plan", style = Type.Title)
                        rep.fields.forEach { (label, value) ->
                            Column {
                                Text(label.uppercase(), style = Type.Tiny.copy(color = Palette.Accent, fontWeight = FontWeight.Bold))
                                Text(value, style = Type.Small.copy(color = Palette.Text))
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AiButton("Copy", Modifier.weight(1f)) {
                            val flat = rep.fields.joinToString("\n\n") { "${it.first}: ${it.second}" }
                            copyToClipboard(context, "Image Analysis", flat)
                            onToast("Copied")
                        }
                        AiButton("Save", Modifier.weight(1f)) {
                            val r = lastResponse
                            AiStudioManager.saveResult(
                                AiTaskType.REFERENCE_IMAGE_ANALYSIS,
                                "Image Plan: ${prompt.take(36)}",
                                prompt,
                                rep.fields.joinToString("\n") { "${it.first}: ${it.second}" },
                                language,
                                r?.providerId,
                                r?.modelId.orEmpty(),
                            )
                            onToast("Saved offline")
                        }
                    }
                    AiButton("Generate Template from Analysis →", Modifier.fillMaxWidth(), accent = true) {
                        onCreateTemplateFromAnalysis(rep.suggestedTemplatePrompt)
                    }
                }
            }
        }

        if (consentPending && attachment != null) {
            val att = attachment!!
            val targetName = preferredProvider?.displayName ?: "your configured vision-capable provider"
            AiConsentModal(
                title = "Upload Image for AI Analysis?",
                body = "This will upload a resized ${att.width}×${att.height} JPEG (${att.sizeBytes / 1024} KB) to $targetName. Only the compressed image is sent — never your full video or gallery. Continue?",
                confirmLabel = "Consent & Analyze",
                onConfirm = ::runAnalysisWithConsent,
                onDismiss = { consentPending = false },
            )
        }
        busy?.let { AiBusyOverlay(it) }
    }
}

@Composable
internal fun AiTemplateGeneratorScreen(
    initialPrompt: String = "",
    initialRawJson: String = "",
    onBack: () -> Unit,
    onOpenTemplates: () -> Unit,
    onToast: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var prompt by remember(initialPrompt) {
        mutableStateOf(
            initialPrompt.ifBlank { "Create a 9:16 romantic memories template with 12 photo slots, soft blur-dissolve and heart transitions, concat.daydream filter, opening & closing titles, and music placeholder." },
        )
    }
    var language by remember { mutableStateOf(AiLanguage.ENGLISH) }
    var preferredProvider by remember { mutableStateOf<ProviderId?>(null) }
    var rawJson by remember(initialRawJson) { mutableStateOf(initialRawJson) }
    var validation by remember(initialRawJson) {
        mutableStateOf(if (initialRawJson.isNotBlank()) TemplateSchemaEngine.validateAndConvert(initialRawJson) else null)
    }
    var showRaw by remember { mutableStateOf(false) }
    var lastResponse by remember { mutableStateOf<AiResponse?>(null) }
    var lastError by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var importedName by remember { mutableStateOf<String?>(null) }
    val configured = AiStudioManager.providerStatuses.values.filter { it.hasKey }.map { it.providerId }.toSet()

    fun generate() {
        val clean = prompt.trim()
        if (clean.isEmpty()) return
        busy = "Generating & validating template..."
        lastError = null
        importedName = null
        scope.launch {
            val res = AiStudioManager.sendRequest(
                AiRequest(
                    task = AiTaskType.TEMPLATE_GENERATION,
                    messages = listOf(AiMessage("user", clean)),
                    systemPrompt = AiPrompts.systemPromptFor(AiTaskType.TEMPLATE_GENERATION),
                    language = language,
                    preferredProvider = preferredProvider,
                    requireJson = true,
                ),
            )
            busy = null
            res.onSuccess { resp ->
                lastResponse = resp
                rawJson = resp.text
                validation = TemplateSchemaEngine.validateAndConvert(resp.text)
            }.onFailure { err ->
                lastError = err.message ?: "Generation failed."
            }
        }
    }

    Box(Modifier.fillMaxSize().background(Palette.Black)) {
        Column(Modifier.fillMaxSize().imePadding()) {
            AiTopBar(
                title = "AI Template Generator",
                subtitle = "Strict JSON v1 validation · Preview before import",
                onBack = onBack,
            )
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                AiLanguageChips(language) { language = it }
                AiProviderChoiceRow(preferredProvider, configured) { preferredProvider = it }

                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(
                        "Romantic 24-photo December 2026 vertical 9:16 template",
                        "Fast 16-shot Beat-Sync travel reel 9:16 at 60fps",
                        "Minimal 1:1 birthday gallery 10 photos with film grade",
                    ).forEach { ex ->
                        Box(
                            Modifier.clip(RoundedCornerShape(8.dp)).background(Palette.Card)
                                .clickable { prompt = ex }.padding(horizontal = 10.dp, vertical = 6.dp),
                        ) {
                            Text(ex.take(32) + "…", style = Type.Tiny.copy(color = Palette.Accent))
                        }
                    }
                }

                AiTextInput("Describe Your Template", prompt, { prompt = it }, minHeightDp = 90)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AiButton("Generate Template", Modifier.weight(1.3f), accent = true, enabled = prompt.isNotBlank() && busy == null) { generate() }
                    AiButton("Validate JSON", Modifier.weight(0.9f), enabled = rawJson.isNotBlank()) {
                        validation = TemplateSchemaEngine.validateAndConvert(rawJson)
                    }
                }

                lastError?.let { AiErrorCard(it) { generate() } }
                lastResponse?.let { AiResponseMetaStrip(it) }

                validation?.let { valRes ->
                    if (!valRes.valid) {
                        Column(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                .background(Palette.Danger.copy(alpha = 0.12f))
                                .border(1.dp, Palette.Danger.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text("Template Rejected (${valRes.errors.size} error(s))", style = Type.BodyStrong.copy(color = Palette.Danger))
                            valRes.errors.forEach { Text("• $it", style = Type.Tiny.copy(color = Palette.Text)) }
                            Text("Edit the JSON below or regenerate — unsafe templates are never imported.", style = Type.Tiny)
                        }
                    } else {
                        val d = valRes.draft!!
                        Column(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Palette.Panel)
                                .border(1.dp, AiGreen.copy(alpha = 0.45f), RoundedCornerShape(12.dp))
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(d.templateName, style = Type.Title, modifier = Modifier.weight(1f))
                                AiBadge("VALIDATED", AiGreen)
                            }
                            Text(d.description, style = Type.Small)
                            Text(
                                "${d.aspectRatio} (${d.width}×${d.height}) · ${d.fps} FPS · ${d.durationMs / 1000.0}s · ${d.clips.size} slots · ${d.textLayers.size} titles",
                                style = Type.Small.copy(color = Palette.Accent),
                            )
                            Text("Filter: ${d.filterId ?: "None"} · Music: ${if (d.includeMusicPlaceholder) d.musicMood else "None"}", style = Type.Tiny)
                            val transitions = d.clips.mapNotNull { it.transitionId }.distinct()
                            if (transitions.isNotEmpty()) {
                                Text("Transitions: ${transitions.joinToString(", ")}", style = Type.Tiny)
                            }
                            if (valRes.warnings.isNotEmpty()) {
                                valRes.warnings.forEach { Text("Note: $it", style = Type.Tiny.copy(color = AiAmber)) }
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "Approval required: importing creates a NEW reusable template. Your existing projects remain untouched.",
                                style = Type.Tiny.copy(color = Palette.TextSecondary),
                            )
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                AiButton("Save JSON", Modifier.weight(0.9f)) {
                                    val r = lastResponse
                                    AiStudioManager.saveResult(
                                        AiTaskType.TEMPLATE_GENERATION,
                                        d.templateName,
                                        prompt,
                                        rawJson,
                                        language,
                                        r?.providerId,
                                        r?.modelId ?: "manual",
                                    )
                                    onToast("Saved JSON offline")
                                }
                                AiButton("Approve & Import", Modifier.weight(1.3f), accent = true) {
                                    scope.launch {
                                        busy = "Validating in Rust engine..."
                                        val res = AiStudioManager.approveAndImportTemplate(valRes)
                                        busy = null
                                        res.onSuccess { card ->
                                            importedName = card.name
                                            onToast("Imported '${card.name}' into Template Studio")
                                        }.onFailure { err ->
                                            onToast("Import rejected: ${err.message}")
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                importedName?.let { name ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(AiGreen.copy(alpha = 0.14f)).padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Imported '$name' safely.", style = Type.Small.copy(color = AiGreen), modifier = Modifier.weight(1f))
                        AiButton("Open Templates", accent = true, onClick = onOpenTemplates)
                    }
                }

                if (rawJson.isNotBlank()) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { showRaw = !showRaw }) {
                        Text(if (showRaw) "▾ Hide Raw JSON" else "▸ Inspect / Edit Raw JSON", style = Type.Small.copy(color = AiBlue))
                        Spacer(Modifier.weight(1f))
                        Text("Copy JSON", style = Type.Tiny.copy(color = Palette.Accent), modifier = Modifier.clickable {
                            copyToClipboard(context, "Template JSON", rawJson)
                            onToast("Copied JSON")
                        })
                    }
                    if (showRaw) {
                        AiTextInput("", rawJson, { rawJson = it }, minHeightDp = 220, maxChars = 24_000)
                        Text("Tip: edits are re-validated against allowlisted CapCraft IDs before import.", style = Type.Tiny.copy(fontFamily = FontFamily.Monospace))
                    }
                }
            }
        }
        busy?.let { AiBusyOverlay(it) }
    }
}

private fun toolHints(task: AiTaskType): Pair<String, List<String>> = when (task) {
    AiTaskType.CAPTION -> "Describe your video clip, audience, and vibe..." to listOf(
        "December 2026 romantic couple sunset reel",
        "Goa beach travel vlog highlight",
        "Gym transformation 30-second Short",
    )
    AiTaskType.HASHTAG -> "Describe your niche, city/language, and topic..." to listOf(
        "Indian wedding highlight reel",
        "Mobile video editing tutorial",
        "Night street photography montage",
    )
    AiTaskType.SCRIPT -> "Topic, duration (e.g. 30s/60s), and tone..." to listOf(
        "30s Hinglish birthday surprise video script",
        "45s travel vlog intro for Manali trip",
        "20s product showcase Reel with CTA",
    )
    AiTaskType.VIDEO_IDEA -> "Niche, gear (phone only), and goal..." to listOf(
        "5 easy couple transition Reels ideas",
        "Weekend mini-vlog concepts on 1 phone",
        "Faceless cinematic B-roll story ideas",
    )
    AiTaskType.EDITING_SUGGESTIONS -> "Tell me your footage type, clip count, and desired mood..." to listOf(
        "Make 24 phone photos feel like a movie",
        "Suggest color grade & transitions for night clips",
        "Fix slow pacing in a 60s vlog",
    )
    AiTaskType.MUSIC_BEAT_SUGGESTIONS -> "Describe video mood, duration, and pacing..." to listOf(
        "Warm romantic piano/acoustic 60s montage",
        "High-energy 30s gym beat-sync edit",
        "Chill lo-fi travel diary",
    )
    AiTaskType.PROMPT_GENERATOR -> "Describe the visual scene or cover art you want..." to listOf(
        "Cinematic winter couple poster 9:16",
        "Neon cyberpunk Reel thumbnail",
        "Minimal warm travel vlog title background",
    )
    AiTaskType.TRANSLATION -> "Paste script or subtitle lines and target language..." to listOf(
        "Translate to Hinglish: 'Every moment with you feels like magic.'",
        "Translate to Hindi (Devanagari): 'Welcome back to my travel vlog!'",
        "Translate to English: 'Doston aaj hum ek crazy edit banane wale hain'",
    )
    AiTaskType.SOCIAL_DESCRIPTION -> "Paste your video title, summary, and platform..." to listOf(
        "YouTube Shorts: Top 5 CapCraft Pro tricks",
        "Instagram Reel: December 2026 Memories",
        "YouTube Vlog: 24 hours in Jaipur",
    )
    else -> "Enter your request..." to emptyList()
}
