package io.github.artcraftandroid.capcraft.ai.providers

import io.github.artcraftandroid.capcraft.ai.AiCapability
import io.github.artcraftandroid.capcraft.ai.AiErrorKind
import io.github.artcraftandroid.capcraft.ai.AiException
import io.github.artcraftandroid.capcraft.ai.AiHttpRequest
import io.github.artcraftandroid.capcraft.ai.AiImageAttachment
import io.github.artcraftandroid.capcraft.ai.AiRequest
import io.github.artcraftandroid.capcraft.ai.AiResponse
import io.github.artcraftandroid.capcraft.ai.Clock
import io.github.artcraftandroid.capcraft.ai.CredentialRecord
import io.github.artcraftandroid.capcraft.ai.CredentialStore
import io.github.artcraftandroid.capcraft.ai.CredentialValidator
import io.github.artcraftandroid.capcraft.ai.HttpTransport
import io.github.artcraftandroid.capcraft.ai.JsonCodec
import io.github.artcraftandroid.capcraft.ai.JsonValue
import io.github.artcraftandroid.capcraft.ai.ModelInfo
import io.github.artcraftandroid.capcraft.ai.ProviderConnectionState
import io.github.artcraftandroid.capcraft.ai.ProviderId
import io.github.artcraftandroid.capcraft.ai.ProviderStatus
import io.github.artcraftandroid.capcraft.ai.QuotaInfo
import io.github.artcraftandroid.capcraft.ai.QuotaSource

/**
 * Reusable adapter for OpenAI-compatible inference gateways:
 * - **Groq API** (`https://api.groq.com/openai/v1`)
 * - **NVIDIA NIM API Catalog** (`https://integrate.api.nvidia.com/v1`)
 * - **Cloudflare Workers AI** (`https://api.cloudflare.com/client/v4/accounts/{accountId}/ai/v1`)
 *
 * Dynamically discovers available models instead of relying on fragile hardcoded model IDs.
 */
class OpenAiCompatibleAdapter(
    override val providerId: ProviderId,
    private val credentialStore: CredentialStore,
    private val transport: HttpTransport,
    private val clock: Clock = Clock { System.currentTimeMillis() },
) : AIProvider {
    @Volatile
    private var state: ProviderConnectionState = ProviderConnectionState.DISCONNECTED

    @Volatile
    private var cachedModels: List<ModelInfo> = emptyList()

    @Volatile
    private var selectedModelId: String? = null

    @Volatile
    private var latestQuota: QuotaInfo = QuotaInfo(source = QuotaSource.UNAVAILABLE, note = "Usage unavailable")

    @Volatile
    private var lastError: String? = null

    @Volatile
    private var lastCheckedAtMs: Long = 0L

    init {
        if (credentialStore.get(providerId) != null) {
            state = ProviderConnectionState.DISCONNECTED
        }
    }

    override suspend fun connect(apiKey: String, accountId: String): ProviderStatus {
        val check = CredentialValidator.validateFormat(providerId, apiKey, accountId)
        if (!check.valid) {
            state = ProviderConnectionState.INVALID_KEY
            lastError = check.error
            throw AiException(AiErrorKind.INVALID_KEY, check.error ?: "Invalid API key.", providerId)
        }
        val cleanKey = apiKey.trim()
        val cleanAcct = accountId.trim()
        val result = validateApiKey(cleanKey, cleanAcct)
        val models = result.getOrElse { err ->
            val aiErr = err as? AiException
            state = when (aiErr?.kind) {
                AiErrorKind.INVALID_KEY -> ProviderConnectionState.INVALID_KEY
                AiErrorKind.RATE_LIMITED -> ProviderConnectionState.RATE_LIMITED
                else -> ProviderConnectionState.ERROR
            }
            lastError = err.message
            lastCheckedAtMs = clock.nowMs()
            throw err
        }
        credentialStore.save(
            providerId,
            CredentialRecord(apiKey = cleanKey, accountId = cleanAcct, updatedAtMs = clock.nowMs()),
        )
        cachedModels = models
        if (selectedModelId == null || models.none { it.id == selectedModelId }) {
            selectedModelId = pickPreferredDefault(models)?.id
        }
        state = ProviderConnectionState.CONNECTED
        lastError = null
        lastCheckedAtMs = clock.nowMs()
        return getProviderStatus()
    }

    override suspend fun disconnect() {
        credentialStore.remove(providerId)
        cachedModels = emptyList()
        selectedModelId = null
        state = ProviderConnectionState.DISCONNECTED
        latestQuota = QuotaInfo(source = QuotaSource.UNAVAILABLE, note = "Usage unavailable")
        lastError = null
        lastCheckedAtMs = 0L
    }

    override suspend fun validateApiKey(apiKey: String, accountId: String): Result<List<ModelInfo>> =
        runCatching {
            val cleanKey = apiKey.trim()
            val cleanAcct = accountId.trim()
            val modelsUrl = buildModelsUrl(cleanAcct)
            val response = transport.execute(
                AiHttpRequest(
                    method = "GET",
                    url = modelsUrl,
                    headers = mapOf(
                        "Authorization" to "Bearer $cleanKey",
                        "Accept" to "application/json",
                    ),
                    connectTimeoutMs = 15_000,
                    readTimeoutMs = 25_000,
                ),
            )
            updateQuotaFromHeaders(response.headers)
            if (response.statusCode !in 200..299) {
                throw ProviderHelpers.mapHttpError(providerId, response)
            }
            val models = parseModelsResponse(response.body)
            if (models.isEmpty()) {
                throw AiException(
                    AiErrorKind.UNSUPPORTED_MODEL,
                    "${providerId.shortName} returned no usable text/vision models for this key.",
                    providerId = providerId,
                )
            }
            models
        }

    override suspend fun getAvailableModels(forceRefresh: Boolean): List<ModelInfo> {
        if (!forceRefresh && cachedModels.isNotEmpty()) return cachedModels
        val cred = credentialStore.get(providerId)
            ?: throw AiException(AiErrorKind.INVALID_KEY, "No API key saved for ${providerId.shortName}.", providerId)
        val res = validateApiKey(cred.apiKey, cred.accountId)
        val models = res.getOrElse { err ->
            state = when ((err as? AiException)?.kind) {
                AiErrorKind.INVALID_KEY -> ProviderConnectionState.INVALID_KEY
                AiErrorKind.RATE_LIMITED -> ProviderConnectionState.RATE_LIMITED
                else -> ProviderConnectionState.ERROR
            }
            lastError = err.message
            lastCheckedAtMs = clock.nowMs()
            throw err
        }
        cachedModels = models
        if (selectedModelId == null || models.none { it.id == selectedModelId }) {
            selectedModelId = pickPreferredDefault(models)?.id
        }
        state = ProviderConnectionState.CONNECTED
        lastError = null
        lastCheckedAtMs = clock.nowMs()
        return models
    }

    override suspend fun generateText(request: AiRequest, modelId: String): AiResponse =
        sendChatCompletion(request, image = null, modelId = modelId)

    override suspend fun analyzeImage(
        request: AiRequest,
        image: AiImageAttachment,
        modelId: String,
    ): AiResponse {
        val model = cachedModels.firstOrNull { it.id == modelId }
        val supportsVision = model?.capabilities?.contains(AiCapability.VISION)
            ?: ProviderHelpers.inferVisionSupport(modelId)
        if (!supportsVision) {
            throw AiException(
                AiErrorKind.UNSUPPORTED_MODEL,
                "Model '$modelId' on ${providerId.shortName} does not advertise image/vision support.",
                providerId = providerId,
            )
        }
        return sendChatCompletion(request, image = image, modelId = modelId)
    }

    override suspend fun checkUsage(): QuotaInfo {
        return latestQuota.takeIf { it.source == QuotaSource.PROVIDER_REPORTED }
            ?: QuotaInfo(
                source = QuotaSource.UNAVAILABLE,
                note = when (providerId) {
                    ProviderId.GROQ -> "Usage unavailable until a request returns x-ratelimit-* headers."
                    ProviderId.NVIDIA -> "Usage unavailable — NVIDIA NIM does not expose remaining quota via REST."
                    ProviderId.CLOUDFLARE -> "Usage unavailable — view daily neuron allowance in Cloudflare dashboard."
                    ProviderId.GEMINI -> "Usage unavailable"
                },
            )
    }

    override fun getProviderStatus(): ProviderStatus {
        val cred = credentialStore.get(providerId)
        return ProviderStatus(
            providerId = providerId,
            state = if (cred == null) ProviderConnectionState.DISCONNECTED else state,
            hasKey = cred != null,
            keyMasked = cred?.let { CredentialValidator.maskKey(it.apiKey) }.orEmpty(),
            accountId = cred?.accountId.orEmpty(),
            selectedModelId = selectedModelId,
            availableModels = cachedModels,
            quota = latestQuota,
            lastError = lastError,
            lastCheckedAtMs = lastCheckedAtMs,
        )
    }

    override fun setSelectedModel(modelId: String?) {
        selectedModelId = modelId?.trim()?.takeIf { it.isNotEmpty() }
    }

    private suspend fun sendChatCompletion(
        request: AiRequest,
        image: AiImageAttachment?,
        modelId: String,
    ): AiResponse {
        val cred = credentialStore.get(providerId)
            ?: throw AiException(AiErrorKind.INVALID_KEY, "No API key saved for ${providerId.shortName}.", providerId)
        val url = buildChatUrl(cred.accountId)
        val useJsonFormat = request.requireJson && ProviderHelpers.supportsJsonOutput(modelId)

        var response = executeChatPost(url, cred.apiKey, request, image, modelId, includeJsonFormat = useJsonFormat)
        // Some OpenAI-compatible models reject response_format: json_object with HTTP 400; retry once cleanly without it.
        if (response.statusCode == 400 && useJsonFormat && response.body.lowercase().contains("response_format")) {
            response = executeChatPost(url, cred.apiKey, request, image, modelId, includeJsonFormat = false)
        }
        updateQuotaFromHeaders(response.headers)
        if (response.statusCode !in 200..299) {
            val mapped = ProviderHelpers.mapHttpError(providerId, response)
            lastError = mapped.message
            lastCheckedAtMs = clock.nowMs()
            state = when (mapped.kind) {
                AiErrorKind.INVALID_KEY -> ProviderConnectionState.INVALID_KEY
                AiErrorKind.RATE_LIMITED, AiErrorKind.QUOTA_EXHAUSTED -> ProviderConnectionState.RATE_LIMITED
                else -> state
            }
            throw mapped
        }

        val parsed = runCatching { JsonCodec.parseObject(response.body) }.getOrElse {
            throw AiException(
                AiErrorKind.MALFORMED_RESPONSE,
                "${providerId.shortName} returned invalid JSON.",
                providerId = providerId,
                cause = it,
            )
        }
        val firstChoice = parsed.arr("choices")?.objList()?.firstOrNull()
        val content = extractAssistantText(firstChoice?.obj("message"))
        if (content.isBlank()) {
            throw AiException(
                AiErrorKind.MALFORMED_RESPONSE,
                "${providerId.shortName} returned an empty response.",
                providerId = providerId,
            )
        }
        val usageObj = parsed.obj("usage")
        val promptTokens = usageObj?.int("prompt_tokens")
        val completionTokens = usageObj?.int("completion_tokens")
        val estimatedPrompt = ProviderHelpers.estimateTokens(
            request.systemPrompt + request.messages.joinToString("\n") { it.content },
        )
        val estimatedOutput = ProviderHelpers.estimateTokens(content)
        val usageSource = if (promptTokens != null || completionTokens != null) {
            QuotaSource.PROVIDER_REPORTED
        } else {
            QuotaSource.LOCALLY_ESTIMATED
        }
        state = ProviderConnectionState.CONNECTED
        lastError = null
        lastCheckedAtMs = clock.nowMs()

        return AiResponse(
            text = content.trim(),
            providerId = providerId,
            modelId = parsed.str("model")?.takeIf { it.isNotBlank() } ?: modelId,
            latencyMs = 0L, // populated accurately by AiRouter
            usageSource = usageSource,
            inputTokens = promptTokens,
            outputTokens = completionTokens,
            estimatedTotalTokens = (promptTokens ?: estimatedPrompt) + (completionTokens ?: estimatedOutput),
            quota = latestQuota.takeIf { it.source == QuotaSource.PROVIDER_REPORTED },
        )
    }

    private suspend fun executeChatPost(
        url: String,
        apiKey: String,
        request: AiRequest,
        image: AiImageAttachment?,
        modelId: String,
        includeJsonFormat: Boolean,
    ) = transport.execute(
        AiHttpRequest(
            method = "POST",
            url = url,
            headers = mapOf(
                "Authorization" to "Bearer $apiKey",
                "Content-Type" to "application/json",
                "Accept" to "application/json",
            ),
            body = buildChatBody(request, image, modelId, includeJsonFormat),
            connectTimeoutMs = 15_000,
            readTimeoutMs = if (providerId == ProviderId.NVIDIA) 50_000 else 45_000,
        ),
    )

    internal fun buildChatBody(
        request: AiRequest,
        image: AiImageAttachment?,
        modelId: String,
        includeJsonFormat: Boolean,
    ): String {
        val msgs = mutableListOf<JsonValue>()
        val sysParts = buildList {
            if (request.systemPrompt.isNotBlank()) add(request.systemPrompt.trim())
            add(request.language.promptDirective)
        }
        msgs += JsonCodec.objOf(
            "role" to JsonCodec.str("system"),
            "content" to JsonCodec.str(sysParts.joinToString("\n\n")),
        )
        request.messages.forEachIndexed { idx, msg ->
            val attached = msg.image ?: if (idx == request.messages.lastIndex) image else null
            if (attached != null && msg.role == "user") {
                val parts = listOf(
                    JsonCodec.objOf(
                        "type" to JsonCodec.str("text"),
                        "text" to JsonCodec.str(msg.content.ifBlank { "Analyze this reference image." }),
                    ),
                    JsonCodec.objOf(
                        "type" to JsonCodec.str("image_url"),
                        "image_url" to JsonCodec.objOf(
                            "url" to JsonCodec.str("data:${attached.mimeType};base64,${attached.base64Data}"),
                        ),
                    ),
                )
                msgs += JsonCodec.objOf(
                    "role" to JsonCodec.str("user"),
                    "content" to JsonCodec.arrOf(parts),
                )
            } else {
                msgs += JsonCodec.objOf(
                    "role" to JsonCodec.str(msg.role),
                    "content" to JsonCodec.str(ProviderHelpers.sanitizePromptHeader(msg.content)),
                )
            }
        }
        val payload = LinkedHashMap<String, JsonValue>().apply {
            put("model", JsonCodec.str(modelId))
            put("messages", JsonCodec.arrOf(msgs))
            put("temperature", JsonCodec.num(request.temperature.coerceIn(0.0, 1.5)))
            put("max_tokens", JsonCodec.num(request.maxTokens.coerceIn(64, 4096)))
            if (includeJsonFormat) {
                put("response_format", JsonCodec.objOf("type" to JsonCodec.str("json_object")))
            }
        }
        return JsonCodec.stringify(JsonValue.Obj(payload))
    }

    internal fun parseModelsResponse(body: String): List<ModelInfo> {
        val root = runCatching { JsonCodec.parseObject(body) }.getOrElse {
            throw AiException(AiErrorKind.MALFORMED_RESPONSE, "${providerId.shortName} models response was not valid JSON.", providerId, cause = it)
        }
        return if (providerId == ProviderId.CLOUDFLARE) {
            val resultArr = root.arr("result")?.objList().orEmpty()
            resultArr.mapNotNull { item ->
                val name = item.str("name")?.trim().orEmpty()
                if (name.isEmpty()) return@mapNotNull null
                val taskName = item.obj("task")?.str("name")?.lowercase().orEmpty()
                val description = item.str("description").orEmpty()
                val isTextGen = taskName.isEmpty() || taskName.contains("text generation") || taskName.contains("image-to-text")
                if (!isTextGen || ProviderHelpers.isNonChatUtilityModel(name)) return@mapNotNull null
                val caps = ProviderHelpers.buildTextCapabilities(name, "$taskName $description").toMutableSet()
                if (taskName.contains("image-to-text")) caps += AiCapability.VISION
                ModelInfo(
                    id = name,
                    displayName = name.substringAfterLast('/'),
                    providerId = providerId,
                    capabilities = caps,
                    isFreeTierEligible = true,
                    note = if (description.length > 90) description.take(87) + "..." else description,
                )
            }.sortedBy { it.displayName }
        } else {
            val data = root.arr("data")?.objList().orEmpty()
            data.mapNotNull { item ->
                val id = item.str("id")?.trim().orEmpty()
                if (id.isEmpty() || ProviderHelpers.isNonChatUtilityModel(id)) return@mapNotNull null
                val active = item.bool("active") ?: true
                if (!active) return@mapNotNull null
                val ctx = item.int("context_window")
                ModelInfo(
                    id = id,
                    displayName = id.substringAfterLast('/'),
                    providerId = providerId,
                    capabilities = ProviderHelpers.buildTextCapabilities(id),
                    contextWindow = ctx,
                    isFreeTierEligible = true,
                )
            }.sortedBy { it.displayName }
        }
    }

    private fun extractAssistantText(message: JsonValue.Obj?): String {
        if (message == null) return ""
        val raw = message["content"]
        return when (raw) {
            is JsonValue.Str -> raw.value
            is JsonValue.Arr -> raw.objList().mapNotNull { it.str("text") }.joinToString("\n")
            else -> ""
        }
    }

    private fun buildModelsUrl(accountId: String): String = when (providerId) {
        ProviderId.CLOUDFLARE -> {
            if (accountId.isBlank()) throw AiException(AiErrorKind.INVALID_KEY, "Cloudflare Account ID is required.", providerId)
            "${providerId.baseUrl}/$accountId/ai/models/search?per_page=100"
        }
        else -> "${providerId.baseUrl}/models"
    }

    private fun buildChatUrl(accountId: String): String = when (providerId) {
        ProviderId.CLOUDFLARE -> {
            if (accountId.isBlank()) throw AiException(AiErrorKind.INVALID_KEY, "Cloudflare Account ID is required.", providerId)
            "${providerId.baseUrl}/$accountId/ai/v1/chat/completions"
        }
        else -> "${providerId.baseUrl}/chat/completions"
    }

    private fun updateQuotaFromHeaders(headers: Map<String, String>) {
        val parsed = ProviderHelpers.parseRateLimitHeaders(headers)
        if (parsed.source == QuotaSource.PROVIDER_REPORTED) {
            latestQuota = parsed
        }
    }

    private fun pickPreferredDefault(models: List<ModelInfo>): ModelInfo? {
        val preferences = when (providerId) {
            ProviderId.GROQ -> listOf("llama-3.3-70b-versatile", "openai/gpt-oss-120b", "llama-3.1-8b-instant")
            ProviderId.NVIDIA -> listOf("llama-3.3-70b", "llama-3.1-70b", "llama-3.1-8b", "mistral")
            ProviderId.CLOUDFLARE -> listOf("llama-3.3-70b-instruct-fp8-fast", "llama-3.1-8b-instruct", "gpt-oss-120b")
            ProviderId.GEMINI -> emptyList()
        }
        for (pref in preferences) {
            models.firstOrNull { it.id.contains(pref, ignoreCase = true) }?.let { return it }
        }
        return models.firstOrNull()
    }
}
