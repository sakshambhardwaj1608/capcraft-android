package io.github.artcraftandroid.capcraft.ui.ai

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
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.artcraftandroid.capcraft.ai.AiCapability
import io.github.artcraftandroid.capcraft.ai.AiStudioManager
import io.github.artcraftandroid.capcraft.ai.AiTaskType
import io.github.artcraftandroid.capcraft.ai.CredentialValidator
import io.github.artcraftandroid.capcraft.ai.ProviderConnectionState
import io.github.artcraftandroid.capcraft.ai.ProviderId
import io.github.artcraftandroid.capcraft.ai.ProviderStatus
import io.github.artcraftandroid.capcraft.ai.QuotaSource
import io.github.artcraftandroid.capcraft.ai.SavedAiResult
import io.github.artcraftandroid.capcraft.ui.Palette
import io.github.artcraftandroid.capcraft.ui.Type
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch

@Composable
internal fun ProviderSettingsScreen(
    onBack: () -> Unit,
    onToast: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val usage = AiStudioManager.usageSnapshot
    val statuses = AiStudioManager.providerStatuses
    var busyLabel by remember { mutableStateOf<String?>(null) }

    Box(Modifier.fillMaxSize().background(Palette.Black)) {
        Column(Modifier.fillMaxSize()) {
            AiTopBar(
                title = "AI Providers (BYOK)",
                subtitle = "Bring your own free-tier API key · Keystore encrypted",
                onBack = onBack,
            )
            LazyColumn(
                Modifier.fillMaxSize().imePadding(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Palette.Panel)
                            .border(1.dp, AiAmber.copy(alpha = 0.4f), RoundedCornerShape(12.dp))
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text("Privacy & Key Security", style = Type.BodyStrong.copy(color = AiAmber))
                        Text(
                            "Keys are encrypted locally with Android Keystore AES-256-GCM and never written to Git, BuildConfig, or logs. Direct mobile API calls send your own key to the chosen provider (use a backend proxy if you ever deploy shared keys).",
                            style = Type.Tiny,
                        )
                    }
                }

                item {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Palette.Panel)
                            .border(1.dp, Palette.Divider, RoundedCornerShape(12.dp))
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text("Preferred Provider & Fallback Order", style = Type.BodyStrong)
                        val configured = statuses.values.filter { it.hasKey }.map { it.providerId }.toSet()
                        AiProviderChoiceRow(
                            selected = usage.preferredProvider,
                            configured = configured,
                            includeAuto = false,
                            onSelect = { pid ->
                                if (pid != null) AiStudioManager.setPreferredProvider(pid)
                            },
                        )
                        Text("Fallback order (used if preferred fails or hits rate limit):", style = Type.Tiny)
                        usage.fallbackOrder.forEachIndexed { idx, pid ->
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(Palette.Card)
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text("${idx + 1}. ${pid.shortName}", style = Type.Small.copy(color = Palette.Text), modifier = Modifier.weight(1f))
                                AiButton("↑", enabled = idx > 0) { AiStudioManager.moveFallbackProvider(pid, up = true) }
                                Spacer(Modifier.width(6.dp))
                                AiButton("↓", enabled = idx < usage.fallbackOrder.lastIndex) { AiStudioManager.moveFallbackProvider(pid, up = false) }
                            }
                        }
                    }
                }

                items(ProviderId.entries, key = { it.id }) { pid ->
                    val status = statuses[pid] ?: ProviderStatus(pid)
                    val pStats = usage.statsByProvider[pid]
                    ProviderConfigCard(
                        status = status,
                        requestsToday = pStats?.requestCount ?: 0,
                        onConnect = { key, accountId ->
                            val check = CredentialValidator.validateFormat(pid, key, accountId)
                            if (!check.valid) {
                                onToast(check.error ?: "Invalid key format.")
                                return@ProviderConfigCard
                            }
                            check.warning?.let { onToast(it) }
                            scope.launch {
                                busyLabel = "Testing ${pid.shortName} connection..."
                                val res = AiStudioManager.connectProvider(pid, key, accountId)
                                busyLabel = null
                                res.onSuccess {
                                    onToast("Connected ${pid.shortName} (${it.availableModels.size} models discovered)")
                                }.onFailure {
                                    onToast(it.message ?: "Connection failed.")
                                }
                            }
                        },
                        onRefreshModels = {
                            scope.launch {
                                busyLabel = "Refreshing ${pid.shortName} models..."
                                val res = AiStudioManager.refreshModels(pid)
                                busyLabel = null
                                res.onSuccess { onToast("Found ${it.size} models on ${pid.shortName}") }
                                    .onFailure { onToast(it.message ?: "Could not refresh models.") }
                            }
                        },
                        onSelectModel = { modelId -> AiStudioManager.selectModel(pid, modelId) },
                        onDisconnect = {
                            scope.launch {
                                AiStudioManager.disconnectProvider(pid)
                                onToast("Removed ${pid.shortName} credentials")
                            }
                        },
                    )
                }
            }
        }
        busyLabel?.let { AiBusyOverlay(it) }
    }
}

@Composable
private fun ProviderConfigCard(
    status: ProviderStatus,
    requestsToday: Int,
    onConnect: (apiKey: String, accountId: String) -> Unit,
    onRefreshModels: () -> Unit,
    onSelectModel: (String) -> Unit,
    onDisconnect: () -> Unit,
) {
    val pid = status.providerId
    var keyInput by remember(pid) { mutableStateOf("") }
    var accountInput by remember(pid, status.accountId) { mutableStateOf(status.accountId) }
    var showKey by remember(pid) { mutableStateOf(false) }
    var modelMenuOpen by remember { mutableStateOf(false) }

    val stateColor = when (status.state) {
        ProviderConnectionState.CONNECTED -> AiGreen
        ProviderConnectionState.RATE_LIMITED -> AiAmber
        ProviderConnectionState.INVALID_KEY, ProviderConnectionState.ERROR -> Palette.Danger
        ProviderConnectionState.DISCONNECTED -> if (status.hasKey) AiBlue else Palette.TextSecondary
    }

    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Palette.Panel)
            .border(1.dp, Palette.Divider, RoundedCornerShape(14.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(pid.displayName, style = Type.BodyStrong)
                Text(pid.docsUrl, style = Type.Tiny.copy(color = AiBlue))
            }
            AiBadge(
                if (status.hasKey && status.state == ProviderConnectionState.DISCONNECTED) "SAVED" else status.state.label.uppercase(),
                stateColor,
            )
        }
        Text(pid.freeTierNote, style = Type.Tiny)

        if (status.hasKey) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(Palette.Card)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "Key: ${status.keyMasked}",
                    style = Type.Small.copy(color = Palette.Text, fontFamily = FontFamily.Monospace),
                    modifier = Modifier.weight(1f),
                )
                AiBadge("$requestsToday req", Palette.Accent)
            }
        }

        if (pid.requiresAccountId) {
            AiTextInput(
                label = "Cloudflare Account ID (32-char hex)",
                value = accountInput,
                onValueChange = { accountInput = it },
                placeholder = "a1b2c3d4...",
                singleLine = true,
            )
        }

        AiTextInput(
            label = if (status.hasKey) "Replace API key (optional)" else "API Key",
            value = keyInput,
            onValueChange = { keyInput = it },
            placeholder = pid.keyHint,
            singleLine = true,
            masked = !showKey,
        )

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            AiButton(if (showKey) "Hide" else "Show", Modifier.width(66.dp)) { showKey = !showKey }
            AiButton(
                label = "Test & Connect",
                modifier = Modifier.weight(1f),
                accent = true,
                enabled = keyInput.isNotBlank() || status.hasKey,
            ) {
                if (keyInput.isNotBlank()) {
                    onConnect(keyInput, accountInput)
                    keyInput = ""
                } else {
                    onRefreshModels()
                }
            }
            if (status.hasKey) {
                AiButton("Disconnect", danger = true) { onDisconnect() }
            }
        }

        // Model selector.
        if (status.availableModels.isNotEmpty()) {
            Box(Modifier.fillMaxWidth()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(9.dp))
                        .background(Palette.Card)
                        .clickable { modelMenuOpen = true }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("Preferred Model", style = Type.Tiny)
                        Text(
                            status.selectedModelId ?: status.availableModels.first().id,
                            style = Type.Small.copy(color = Palette.Text, fontWeight = FontWeight.Medium),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text("▾", style = Type.Body)
                }
                DropdownMenu(
                    expanded = modelMenuOpen,
                    onDismissRequest = { modelMenuOpen = false },
                    modifier = Modifier.background(Palette.Panel),
                ) {
                    status.availableModels.take(40).forEach { m ->
                        val tags = buildList {
                            if (AiCapability.VISION in m.capabilities) add("VISION")
                            if (!m.isFreeTierEligible) add("PAID")
                            if (m.isDeprecated) add("OLD")
                        }.joinToString(" · ")
                        DropdownMenuItem(
                            text = {
                                Column {
                                    Text(
                                        m.id,
                                        style = Type.Small.copy(
                                            color = if (m.isFreeTierEligible) Palette.Text else AiAmber,
                                        ),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (tags.isNotEmpty()) {
                                        Text(tags, style = Type.Tiny.copy(color = Palette.Accent))
                                    }
                                }
                            },
                            onClick = {
                                modelMenuOpen = false
                                onSelectModel(m.id)
                            },
                        )
                    }
                }
            }
        }

        // Honest quota readout.
        Text(
            "Quota (${status.quota.source.label}): ${status.quota.note}",
            style = Type.Tiny.copy(
                color = if (status.quota.source == QuotaSource.PROVIDER_REPORTED) AiGreen else Palette.TextSecondary,
            ),
        )
        if (!status.lastError.isNullOrBlank()) {
            Text("Last error: ${status.lastError}", style = Type.Tiny.copy(color = Palette.Danger))
        }
    }
}

@Composable
internal fun AiUsageDashboardScreen(
    onBack: () -> Unit,
    onToast: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val snap = AiStudioManager.usageSnapshot
    val statuses = AiStudioManager.providerStatuses
    var confirmWipe by remember { mutableStateOf(false) }

    Box(Modifier.fillMaxSize().background(Palette.Black)) {
        Column(Modifier.fillMaxSize()) {
            AiTopBar(
                title = "AI Usage Dashboard",
                subtitle = "Transparent metrics — never fabricated",
                onBack = onBack,
            )
            LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Palette.Panel)
                            .border(1.dp, Palette.Divider, RoundedCornerShape(12.dp))
                            .padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("Enable Cloud AI", style = Type.BodyStrong)
                            Text(
                                if (snap.cloudAiEnabled) "Optional cloud APIs active. Editor & ONNX stay offline."
                                else "Cloud AI completely disabled. 100% offline mode.",
                                style = Type.Tiny,
                            )
                        }
                        Switch(
                            checked = snap.cloudAiEnabled,
                            onCheckedChange = { AiStudioManager.setCloudAiEnabled(it) },
                            colors = SwitchDefaults.colors(checkedThumbColor = Color.White, checkedTrackColor = Palette.Accent),
                        )
                    }
                }

                item {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(Palette.Card)
                            .padding(10.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        AiBadge("PROVIDER-REPORTED", AiGreen)
                        AiBadge("LOCALLY ESTIMATED", AiAmber)
                        AiBadge("UNAVAILABLE", Palette.TextSecondary)
                    }
                }

                items(ProviderId.entries, key = { it.id }) { pid ->
                    val stats = snap.statsByProvider[pid]
                    val st = statuses[pid]
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(Palette.Panel)
                            .border(1.dp, Palette.Divider, RoundedCornerShape(12.dp))
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(pid.displayName, style = Type.BodyStrong, modifier = Modifier.weight(1f))
                            AiBadge(if (st?.hasKey == true) "CONFIGURED" else "NO KEY", if (st?.hasKey == true) AiGreen else Palette.TextSecondary)
                        }
                        Text(
                            "Requests: ${stats?.requestCount ?: 0} (OK ${stats?.successCount ?: 0} / Fail ${stats?.failureCount ?: 0})",
                            style = Type.Small.copy(color = Palette.Text),
                        )
                        Text(
                            "Provider-reported tokens: ${stats?.providerReportedTokens ?: 0} · Locally estimated: ~${stats?.locallyEstimatedTokens ?: 0}",
                            style = Type.Tiny,
                        )
                        Text("Last model: ${stats?.lastModelId?.ifBlank { "—" } ?: "—"} · Status: ${stats?.lastStatus ?: "—"}", style = Type.Tiny)
                        Text(
                            "Remaining quota: ${st?.quota?.note ?: "Usage unavailable"} (${st?.quota?.source?.label ?: "Usage unavailable"})",
                            style = Type.Tiny.copy(color = if (st?.quota?.source == QuotaSource.PROVIDER_REPORTED) AiGreen else Palette.TextSecondary),
                        )
                    }
                }

                item {
                    Text("Fallback History (${snap.fallbackHistory.size})", style = Type.BodyStrong)
                }
                if (snap.fallbackHistory.isEmpty()) {
                    item { Text("No fallbacks recorded yet.", style = Type.Tiny) }
                } else {
                    items(snap.fallbackHistory.take(15)) { fb ->
                        Text(
                            "${fmtTime(fb.timestampMs)} · ${fb.fromProvider} → ${fb.toProvider} (${fb.taskId}): ${fb.reason}",
                            style = Type.Tiny.copy(color = AiAmber),
                        )
                    }
                }

                item {
                    Spacer(Modifier.height(4.dp))
                    Text("Error History (${snap.errorHistory.size})", style = Type.BodyStrong)
                }
                if (snap.errorHistory.isEmpty()) {
                    item { Text("No errors recorded.", style = Type.Tiny) }
                } else {
                    items(snap.errorHistory.take(20)) { err ->
                        Text(
                            "${fmtTime(err.timestampMs)} · ${err.providerId ?: "router"} [${err.kind}]: ${err.message}",
                            style = Type.Tiny.copy(color = Palette.Danger),
                        )
                    }
                }

                item {
                    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AiButton("Clear History", Modifier.weight(1f)) {
                            AiStudioManager.clearUsageHistory()
                            onToast("Cleared usage & error history")
                        }
                        AiButton("Wipe All AI Data", Modifier.weight(1f), danger = true) { confirmWipe = true }
                    }
                }
            }
        }
        if (confirmWipe) {
            AiConsentModal(
                title = "Delete All Cloud AI Data?",
                body = "This removes all stored API keys from Android Keystore, clears saved AI results, and wipes usage/error history. Your video projects and templates are not affected.",
                confirmLabel = "Delete Everything",
                onConfirm = {
                    confirmWipe = false
                    scope.launch {
                        AiStudioManager.clearAllCloudData()
                        onToast("Deleted all cloud AI keys and local records")
                    }
                },
                onDismiss = { confirmWipe = false },
            )
        }
    }
}

@Composable
internal fun SavedAiResultsScreen(
    onBack: () -> Unit,
    onReuseInTool: (AiTaskType, String) -> Unit,
    onReuseInTemplate: (String) -> Unit,
    onToast: (String) -> Unit,
) {
    val context = LocalContext.current
    var query by remember { mutableStateOf("") }
    var filterTaskId by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<SavedAiResult?>(null) }
    val all = AiStudioManager.savedResults
    val filtered = remember(all, query, filterTaskId) {
        val q = query.trim().lowercase()
        all.filter { item ->
            (filterTaskId == null || item.taskId == filterTaskId) &&
                (q.isEmpty() || item.title.lowercase().contains(q) || item.content.lowercase().contains(q))
        }
    }

    Box(Modifier.fillMaxSize().background(Palette.Black)) {
        Column(Modifier.fillMaxSize()) {
            AiTopBar(
                title = "Saved AI Results",
                subtitle = "${all.size} saved offline",
                onBack = onBack,
            )
            Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                AiTextInput("", query, { query = it }, placeholder = "Search saved scripts, captions, templates...", singleLine = true)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(null to "All", "caption" to "Captions", "script" to "Scripts", "template_gen" to "Templates", "image_analysis" to "Image Plan")
                        .forEach { (id, label) ->
                            val on = filterTaskId == id
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (on) Palette.Accent else Palette.Card)
                                    .clickable { filterTaskId = id }
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                            ) {
                                Text(label, style = Type.Tiny.copy(color = if (on) Palette.OnAccent else Palette.DockText))
                            }
                        }
                }
            }
            if (filtered.isEmpty()) {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text("No saved AI results yet.", style = Type.Small)
                }
            } else {
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(filtered, key = { it.id }) { item ->
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(Palette.Panel)
                                .border(1.dp, Palette.Divider, RoundedCornerShape(12.dp))
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(item.title, style = Type.BodyStrong, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                AiBadge(item.providerId.uppercase(), AiBlue)
                            }
                            Text(item.content, style = Type.Small.copy(color = Palette.DockText), maxLines = 5, overflow = TextOverflow.Ellipsis)
                            Text("${fmtTime(item.createdAtMs)} · ${item.modelId}", style = Type.Tiny)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                AiButton("Copy", Modifier.weight(1f)) {
                                    copyToClipboard(context, item.title, item.content)
                                    onToast("Copied")
                                }
                                AiButton("Edit", Modifier.weight(1f)) { editing = item }
                                AiButton("Reuse", Modifier.weight(1f), accent = true) {
                                    if (item.taskId == AiTaskType.TEMPLATE_GENERATION.id) {
                                        onReuseInTemplate(item.content)
                                    } else {
                                        onReuseInTool(AiTaskType.fromId(item.taskId), item.prompt.ifBlank { item.content })
                                    }
                                }
                                AiButton("Del", danger = true) {
                                    AiStudioManager.deleteSavedResult(item.id)
                                    onToast("Deleted")
                                }
                            }
                        }
                    }
                }
            }
        }

        editing?.let { target ->
            var tTitle by remember(target.id) { mutableStateOf(target.title) }
            var tBody by remember(target.id) { mutableStateOf(target.content) }
            Box(
                Modifier.fillMaxSize().background(Color(0xC0000000)).clickable { editing = null },
                contentAlignment = Alignment.Center,
            ) {
                Column(
                    Modifier
                        .padding(18.dp)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(Palette.Panel)
                        .clickable(enabled = false) {}
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("Edit Saved Result", style = Type.Title)
                    AiTextInput("Title", tTitle, { tTitle = it }, singleLine = true)
                    AiTextInput("Content", tBody, { tBody = it }, minHeightDp = 160, maxChars = 16_000)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AiButton("Cancel", Modifier.weight(1f)) { editing = null }
                        AiButton("Save", Modifier.weight(1f), accent = true) {
                            AiStudioManager.updateSavedResult(target.id, tTitle, tBody)
                            editing = null
                            onToast("Updated")
                        }
                    }
                }
            }
        }
    }
}

private fun fmtTime(ts: Long): String = if (ts <= 0L) "—" else {
    SimpleDateFormat("MMM d, HH:mm", Locale.US).format(Date(ts))
}
