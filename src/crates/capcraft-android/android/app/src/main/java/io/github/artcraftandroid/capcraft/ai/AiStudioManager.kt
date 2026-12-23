package io.github.artcraftandroid.capcraft.ai

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import io.github.artcraftandroid.capcraft.ai.providers.AIProvider
import io.github.artcraftandroid.capcraft.ai.providers.GeminiProvider
import io.github.artcraftandroid.capcraft.ai.providers.OpenAiCompatibleAdapter
import io.github.artcraftandroid.capcraft.core.TemplateCard
import io.github.artcraftandroid.capcraft.core.importTemplateBundle
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Process-wide coordinator for CapCraft Pro AI Studio.
 *
 * Strictly lazy and offline-safe: [init] performs zero network requests and never blocks video
 * editing or app startup.
 */
object AiStudioManager {
    private var initialized = false
    private lateinit var appContext: Context
    private lateinit var credentialStore: KeystoreCredentialStore
    private lateinit var transport: UrlConnectionTransport
    private lateinit var networkMonitor: AndroidNetworkMonitor
    private lateinit var usageTracker: AiUsageTracker
    private lateinit var resultStore: AiResultStore
    private lateinit var providers: Map<ProviderId, AIProvider>
    private lateinit var router: AiRouter

    var online by mutableStateOf(false)
        private set
    var usageSnapshot by mutableStateOf(AiUsageSnapshot())
        private set
    var providerStatuses by mutableStateOf<Map<ProviderId, ProviderStatus>>(
        ProviderId.entries.associateWith { ProviderStatus(it) },
    )
        private set
    var savedResults by mutableStateOf<List<SavedAiResult>>(emptyList())
        private set

    @Synchronized
    fun init(context: Context) {
        if (initialized) return
        appContext = context.applicationContext
        val dir = File(appContext.filesDir, "ai_studio").apply { mkdirs() }
        credentialStore = KeystoreCredentialStore(appContext)
        transport = UrlConnectionTransport()
        networkMonitor = AndroidNetworkMonitor(appContext)
        usageTracker = AiUsageTracker(File(dir, "usage.json"))
        resultStore = AiResultStore(File(dir, "saved_results.json"))
        providers = mapOf(
            ProviderId.GEMINI to GeminiProvider(credentialStore, transport),
            ProviderId.GROQ to OpenAiCompatibleAdapter(ProviderId.GROQ, credentialStore, transport),
            ProviderId.NVIDIA to OpenAiCompatibleAdapter(ProviderId.NVIDIA, credentialStore, transport),
            ProviderId.CLOUDFLARE to OpenAiCompatibleAdapter(ProviderId.CLOUDFLARE, credentialStore, transport),
        )
        router = AiRouter(
            providers = providers,
            networkStatus = networkMonitor,
            configProvider = { usageTracker.toRouterConfig() },
            usageRecorder = usageTracker,
        )
        initialized = true
        refreshLocalState()
    }

    fun ensureInitialized(context: Context) {
        if (!initialized) init(context)
    }

    fun refreshLocalState() {
        if (!initialized) return
        online = networkMonitor.isOnline()
        usageSnapshot = usageTracker.snapshot()
        providerStatuses = providers.mapValues { it.value.getProviderStatus() }
        savedResults = resultStore.list()
    }

    suspend fun connectProvider(
        providerId: ProviderId,
        apiKey: String,
        accountId: String = "",
    ): Result<ProviderStatus> = runCatching {
        check(initialized) { "AI Studio is not initialized." }
        online = networkMonitor.isOnline()
        if (!online) {
            throw AiException(AiErrorKind.OFFLINE, "No internet connection. Connect to validate your API key.", providerId)
        }
        val status = providers.getValue(providerId).connect(apiKey, accountId)
        refreshLocalState()
        status
    }.also { refreshLocalState() }

    suspend fun disconnectProvider(providerId: ProviderId) {
        if (!initialized) return
        providers.getValue(providerId).disconnect()
        refreshLocalState()
    }

    suspend fun refreshModels(providerId: ProviderId): Result<List<ModelInfo>> = runCatching {
        check(initialized)
        val models = providers.getValue(providerId).getAvailableModels(forceRefresh = true)
        refreshLocalState()
        models
    }.also { refreshLocalState() }

    fun selectModel(providerId: ProviderId, modelId: String?) {
        if (!initialized) return
        providers.getValue(providerId).setSelectedModel(modelId)
        refreshLocalState()
    }

    suspend fun checkQuota(providerId: ProviderId): QuotaInfo {
        if (!initialized) return QuotaInfo()
        return providers.getValue(providerId).checkUsage()
    }

    fun setCloudAiEnabled(enabled: Boolean) {
        if (!initialized) return
        usageTracker.setCloudAiEnabled(enabled)
        refreshLocalState()
    }

    fun setPreferredProvider(providerId: ProviderId) {
        if (!initialized) return
        usageTracker.setPreferredProvider(providerId)
        refreshLocalState()
    }

    fun setManualOverride(providerId: ProviderId?) {
        if (!initialized) return
        usageTracker.setManualOverride(providerId)
        refreshLocalState()
    }

    fun moveFallbackProvider(providerId: ProviderId, up: Boolean) {
        if (!initialized) return
        val list = usageTracker.snapshot().fallbackOrder.toMutableList()
        val idx = list.indexOf(providerId)
        if (idx < 0) return
        val target = if (up) idx - 1 else idx + 1
        if (target !in list.indices) return
        list[idx] = list[target].also { list[target] = list[idx] }
        usageTracker.setFallbackOrder(list)
        refreshLocalState()
    }

    suspend fun sendRequest(request: AiRequest): Result<AiResponse> = runCatching {
        check(initialized) { "AI Studio is not initialized." }
        online = networkMonitor.isOnline()
        router.route(request)
    }.also { refreshLocalState() }

    suspend fun prepareImage(uri: Uri): Result<AiImageAttachment> = withContext(Dispatchers.IO) {
        runCatching {
            check(initialized) { "AI Studio is not initialized." }
            ImagePreparer.prepareFromUri(appContext, uri)
        }
    }

    fun saveResult(
        task: AiTaskType,
        title: String,
        prompt: String,
        content: String,
        language: AiLanguage,
        providerId: ProviderId?,
        modelId: String,
    ): SavedAiResult {
        check(initialized)
        val saved = resultStore.save(
            taskId = task.id,
            title = title,
            prompt = prompt,
            content = content,
            languageId = language.id,
            providerId = providerId?.id ?: "manual",
            modelId = modelId,
        )
        savedResults = resultStore.list()
        return saved
    }

    fun updateSavedResult(id: String, title: String, content: String) {
        if (!initialized) return
        resultStore.updateContent(id, title, content)
        savedResults = resultStore.list()
    }

    fun deleteSavedResult(id: String) {
        if (!initialized) return
        resultStore.delete(id)
        savedResults = resultStore.list()
    }

    fun clearUsageHistory() {
        if (!initialized) return
        usageTracker.clearHistoryAndStats()
        refreshLocalState()
    }

    suspend fun clearAllCloudData() {
        if (!initialized) return
        ProviderId.entries.forEach { providers[it]?.disconnect() }
        credentialStore.clearAll()
        usageTracker.clearHistoryAndStats()
        resultStore.clearAll()
        refreshLocalState()
    }

    /**
     * Persists a validated `capcraft-template` JSON bundle to a temp file and hands it to the
     * Rust engine (`importTemplateBundle`) which re-validates via `concat_project::from_document`.
     * Existing user projects are never modified.
     */
    suspend fun approveAndImportTemplate(validation: TemplateValidationResult): Result<TemplateCard> =
        withContext(Dispatchers.IO) {
            runCatching {
                check(initialized) { "AI Studio is not initialized." }
                val json = validation.capcraftPortableJson
                    ?: error("Cannot import an invalid template draft.")
                require(validation.valid) { validation.errors.firstOrNull() ?: "Validation failed." }
                val temp = File(appContext.cacheDir, "ai-tpl-${System.currentTimeMillis()}.json")
                try {
                    temp.writeText(json)
                    importTemplateBundle(temp.absolutePath)
                } finally {
                    runCatching { temp.delete() }
                }
            }
        }
}
