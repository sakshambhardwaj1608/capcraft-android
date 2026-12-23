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
 * Native Google Gemini API (`v1beta`) adapter.
 *
 * Security & 2026 compatibility:
 * - Sends API key via `x-goog-api-key` header (never in URL query string).
 * - Dynamically lists models supporting `generateContent`.
 * - Flags deprecated (`2.5`, `3.5-flash`, `4-argon`) and paid-only (`4-carbon`, `imagen`, `veo`)
 *   models honestly so the router never silently routes free-tier users to paid models.
 * - Reports `"Usage unavailable"` honestly because Google does not expose remaining quota via REST.
 */
class GeminiProvider(
    private val credentialStore: CredentialStore,
    private val transport: HttpTransport,
    private val clock: Clock = Clock { System.currentTimeMillis() },
) : AIProvider {
    override val providerId: ProviderId = ProviderId.GEMINI

    @Volatile
    private var state: ProviderConnectionState = ProviderConnectionState.DISCONNECTED

    @Volatile
    private var cachedModels: List<ModelInfo> = emptyList()

    @Volatile
    private var selectedModelId: String? = null

    @Volatile
    private var lastError: String? = null

    @Volatile
    private var lastCheckedAtMs: Long = 0L

    override suspend fun connect(apiKey: String, accountId: String): ProviderStatus {
        val check = CredentialValidator.validateFormat(providerId, apiKey, accountId)
        if (!check.valid) {
            state = ProviderConnectionState.INVALID_KEY
            lastError = check.error
            throw AiException(AiErrorKind.INVALID_KEY, check.error ?: "Invalid API key.", providerId)
        }
        val cleanKey = apiKey.trim()
        val models = validateApiKey(cleanKey, "").getOrElse { err ->
            state = when ((err as? AiException)?.kind) {
                AiErrorKind.INVALID_KEY -> ProviderConnectionState.INVALID_KEY
                AiErrorKind.RATE_LIMITED -> ProviderConnectionState.RATE_LIMITED
                else -> ProviderConnectionState.ERROR
            }
            lastError = err.message
            lastCheckedAtMs = clock.nowMs()
            throw err
        }
        credentialStore.save(providerId, CredentialRecord(apiKey = cleanKey, updatedAtMs = clock.nowMs()))
        cachedModels = models
        if (selectedModelId == null || models.none { it.id == selectedModelId && it.isFreeTierEligible }) {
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
        lastError = null
        lastCheckedAtMs = 0L
    }

    override suspend fun validateApiKey(apiKey: String, accountId: String): Result<List<ModelInfo>> =
        runCatching {
            val response = transport.execute(
                AiHttpRequest(
                    method = "GET",
                    url = "${providerId.baseUrl}/models",
                    headers = mapOf(
                        "x-goog-api-key" to apiKey.trim(),
                        "Accept" to "application/json",
                    ),
                    connectTimeoutMs = 15_000,
                    readTimeoutMs = 25_000,
                ),
            )
            if (response.statusCode !in 200..299) {
                throw ProviderHelpers.mapHttpError(providerId, response)
            }
            val models = parseModelsResponse(response.body)
            if (models.isEmpty()) {
                throw AiException(
                    AiErrorKind.UNSUPPORTED_MODEL,
                    "No Gemini generateContent models were returned for this API key.",
                    providerId = providerId,
                )
            }
            models
        }

    override suspend fun getAvailableModels(forceRefresh: Boolean): List<ModelInfo> {
        if (!forceRefresh && cachedModels.isNotEmpty()) return cachedModels
        val cred = credentialStore.get(providerId)
            ?: throw AiException(AiErrorKind.INVALID_KEY, "No API key saved for Gemini.", providerId)
        val models = validateApiKey(cred.apiKey).getOrElse { err ->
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
        invokeGenerateContent(request, image = null, modelId = modelId)

    override suspend fun analyzeImage(
        request: AiRequest,
        image: AiImageAttachment,
        modelId: String,
    ): AiResponse = invokeGenerateContent(request, image = image, modelId = modelId)

    override suspend fun checkUsage(): QuotaInfo = QuotaInfo(
        source = QuotaSource.UNAVAILABLE,
        note = "Usage unavailable — Google Gemini API does not expose remaining quota via REST.",
    )

    override fun getProviderStatus(): ProviderStatus {
        val cred = credentialStore.get(providerId)
        return ProviderStatus(
            providerId = providerId,
            state = if (cred == null) ProviderConnectionState.DISCONNECTED else state,
            hasKey = cred != null,
            keyMasked = cred?.let { CredentialValidator.maskKey(it.apiKey) }.orEmpty(),
            selectedModelId = selectedModelId,
            availableModels = cachedModels,
            quota = QuotaInfo(
                source = QuotaSource.UNAVAILABLE,
                note = "Usage unavailable",
            ),
            lastError = lastError,
            lastCheckedAtMs = lastCheckedAtMs,
        )
    }

    override fun setSelectedModel(modelId: String?) {
        selectedModelId = modelId?.trim()?.takeIf { it.isNotEmpty() }
    }

    private suspend fun invokeGenerateContent(
        request: AiRequest,
        image: AiImageAttachment?,
        modelId: String,
    ): AiResponse {
        val cred = credentialStore.get(providerId)
            ?: throw AiException(AiErrorKind.INVALID_KEY, "No API key saved for Gemini.", providerId)
        val cleanModel = modelId.removePrefix("models/").trim()
        val url = "${providerId.baseUrl}/models/$cleanModel:generateContent"
        val response = transport.execute(
            AiHttpRequest(
                method = "POST",
                url = url,
                headers = mapOf(
                    "x-goog-api-key" to cred.apiKey,
                    "Content-Type" to "application/json",
                    "Accept" to "application/json",
                ),
                body = buildRequestBody(request, image),
                connectTimeoutMs = 15_000,
                readTimeoutMs = 45_000,
            ),
        )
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
        val root = runCatching { JsonCodec.parseObject(response.body) }.getOrElse {
            throw AiException(AiErrorKind.MALFORMED_RESPONSE, "Gemini returned invalid JSON.", providerId, cause = it)
        }
        val candidate = root.arr("candidates")?.objList()?.firstOrNull()
        val finishReason = candidate?.str("finishReason")
        val text = candidate?.obj("content")?.arr("parts")?.objList()
            ?.mapNotNull { it.str("text") }
            ?.joinToString("\n")
            .orEmpty()
            .trim()
        if (text.isEmpty()) {
            val blockReason = root.obj("promptFeedback")?.str("blockReason")
            val detail = when {
                !blockReason.isNullOrBlank() -> "Prompt blocked ($blockReason)."
                finishReason == "SAFETY" -> "Output stopped by safety filter."
                else -> "Gemini returned an empty response."
            }
            throw AiException(AiErrorKind.MALFORMED_RESPONSE, detail, providerId = providerId)
        }

        val usage = root.obj("usageMetadata")
        val inputTokens = usage?.int("promptTokenCount")
        val outputTokens = usage?.int("candidatesTokenCount")
        val estIn = ProviderHelpers.estimateTokens(request.systemPrompt + request.messages.joinToString("\n") { it.content })
        val estOut = ProviderHelpers.estimateTokens(text)
        val usageSource = if (inputTokens != null || outputTokens != null) {
            QuotaSource.PROVIDER_REPORTED
        } else {
            QuotaSource.LOCALLY_ESTIMATED
        }
        state = ProviderConnectionState.CONNECTED
        lastError = null
        lastCheckedAtMs = clock.nowMs()

        return AiResponse(
            text = text,
            providerId = providerId,
            modelId = cleanModel,
            latencyMs = 0L,
            usageSource = usageSource,
            inputTokens = inputTokens,
            outputTokens = outputTokens,
            estimatedTotalTokens = (inputTokens ?: estIn) + (outputTokens ?: estOut),
        )
    }

    internal fun buildRequestBody(request: AiRequest, image: AiImageAttachment?): String {
        val sysParts = buildList {
            if (request.systemPrompt.isNotBlank()) add(request.systemPrompt.trim())
            add(request.language.promptDirective)
        }
        val contents = request.messages.mapIndexed { idx, msg ->
            val role = if (msg.role == "assistant") "model" else "user"
            val parts = mutableListOf<JsonValue>(
                JsonCodec.objOf("text" to JsonCodec.str(ProviderHelpers.sanitizePromptHeader(msg.content))),
            )
            val attached = msg.image ?: if (idx == request.messages.lastIndex) image else null
            if (attached != null && role == "user") {
                parts += JsonCodec.objOf(
                    "inline_data" to JsonCodec.objOf(
                        "mime_type" to JsonCodec.str(attached.mimeType),
                        "data" to JsonCodec.str(attached.base64Data),
                    ),
                )
            }
            JsonCodec.objOf(
                "role" to JsonCodec.str(role),
                "parts" to JsonCodec.arrOf(parts),
            )
        }
        val genCfg = LinkedHashMap<String, JsonValue>().apply {
            put("temperature", JsonCodec.num(request.temperature.coerceIn(0.0, 1.5)))
            put("maxOutputTokens", JsonCodec.num(request.maxTokens.coerceIn(64, 4096)))
            if (request.requireJson) {
                put("responseMimeType", JsonCodec.str("application/json"))
            }
        }
        return JsonCodec.stringify(
            JsonCodec.objOf(
                "systemInstruction" to JsonCodec.objOf(
                    "parts" to JsonCodec.arrOf(listOf(JsonCodec.objOf("text" to JsonCodec.str(sysParts.joinToString("\n\n"))))),
                ),
                "contents" to JsonCodec.arrOf(contents),
                "generationConfig" to JsonValue.Obj(genCfg),
            ),
        )
    }

    internal fun parseModelsResponse(body: String): List<ModelInfo> {
        val root = runCatching { JsonCodec.parseObject(body) }.getOrElse {
            throw AiException(AiErrorKind.MALFORMED_RESPONSE, "Gemini models payload was not valid JSON.", providerId, cause = it)
        }
        val list = root.arr("models")?.objList().orEmpty()
        return list.mapNotNull { item ->
            val rawName = item.str("name")?.trim().orEmpty()
            val id = rawName.removePrefix("models/")
            if (id.isEmpty()) return@mapNotNull null
            val methods = item.arr("supportedGenerationMethods")?.strList().orEmpty()
            if ("generateContent" !in methods) return@mapNotNull null
            val lower = id.lowercase()
            if (lower.contains("embedding") || lower.contains("aqa") || lower.contains("tts") || lower.contains("imagen") || lower.contains("veo")) {
                return@mapNotNull null
            }
            val paidOnly = lower.contains("gemini-4-carbon") || lower.contains("image-generation") || lower.contains("-image")
            val deprecated = lower.startsWith("gemini-2.5") ||
                lower == "gemini-3.5-flash" ||
                lower.startsWith("gemini-4-argon") ||
                lower.startsWith("gemini-1.") ||
                lower.startsWith("gemini-2.0")
            val note = when {
                paidOnly -> "Paid tier model — excluded from automatic free-tier routing."
                deprecated -> "Deprecated by Google — newer Flash model preferred."
                else -> ""
            }
            ModelInfo(
                id = id,
                displayName = item.str("displayName")?.takeIf { it.isNotBlank() } ?: id,
                providerId = providerId,
                capabilities = setOf(AiCapability.TEXT, AiCapability.VISION, AiCapability.STRUCTURED_JSON),
                contextWindow = item.int("inputTokenLimit"),
                isFreeTierEligible = !paidOnly,
                isDeprecated = deprecated,
                note = note,
            )
        }.sortedWith(compareBy<ModelInfo> { !it.isFreeTierEligible }.thenBy { it.isDeprecated }.thenBy { it.id })
    }

    private fun pickPreferredDefault(models: List<ModelInfo>): ModelInfo? {
        val preferredOrder = listOf(
            "gemini-3.8-flash",
            "gemini-3.6-flash",
            "gemini-3.5-flash-lite",
            "gemini-3.1-flash-lite",
            "flash-lite",
            "flash",
        )
        val freeActive = models.filter { it.isFreeTierEligible && !it.isDeprecated }
        for (p in preferredOrder) {
            freeActive.firstOrNull { it.id.contains(p, ignoreCase = true) }?.let { return it }
        }
        return freeActive.firstOrNull() ?: models.firstOrNull { it.isFreeTierEligible }
    }
}
