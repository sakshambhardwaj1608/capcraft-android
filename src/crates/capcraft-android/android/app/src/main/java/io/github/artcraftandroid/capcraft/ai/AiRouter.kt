package io.github.artcraftandroid.capcraft.ai

import io.github.artcraftandroid.capcraft.ai.providers.AIProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

data class RouterConfig(
    val cloudAiEnabled: Boolean = true,
    val preferredProvider: ProviderId = ProviderId.GROQ,
    val fallbackOrder: List<ProviderId> = listOf(
        ProviderId.GEMINI,
        ProviderId.GROQ,
        ProviderId.NVIDIA,
        ProviderId.CLOUDFLARE,
    ),
    val manualProviderOverride: ProviderId? = null,
    val maxRetriesPerProvider: Int = 2,
    val baseBackoffMs: Long = 500L,
    val maxRetryAfterMs: Long = 5_000L,
)

interface UsageRecorder {
    fun recordSuccess(response: AiResponse, task: AiTaskType)
    fun recordFailure(providerId: ProviderId?, task: AiTaskType, error: AiException)
    fun recordFallback(from: ProviderId, to: ProviderId, task: AiTaskType, reason: String)
}

/**
 * Capability-aware AI request router with bounded exponential backoff, manual override,
 * user-configurable fallback chain, strict free-tier enforcement, and concurrency capping.
 */
class AiRouter(
    private val providers: Map<ProviderId, AIProvider>,
    private val networkStatus: NetworkStatus,
    private val configProvider: () -> RouterConfig,
    private val usageRecorder: UsageRecorder? = null,
    private val clock: Clock = Clock { System.currentTimeMillis() },
    private val delayer: Delayer = Delayer { ms -> kotlinx.coroutines.delay(ms) },
    maxConcurrentRequests: Int = 2,
) {
    private val semaphore = Semaphore(maxConcurrentRequests.coerceIn(1, 4))

    suspend fun route(request: AiRequest): AiResponse {
        val cfg = configProvider()
        if (!cfg.cloudAiEnabled) {
            throw AiException(
                AiErrorKind.CLOUD_DISABLED,
                "Cloud AI is disabled. Re-enable it in AI Studio or use Local ONNX tools offline.",
            )
        }
        val image = request.messages.firstNotNullOfOrNull { it.image }
        if (image != null && !request.consentConfirmed) {
            throw AiException(
                AiErrorKind.CONSENT_REQUIRED,
                "Please confirm privacy consent before uploading your reference image to an external provider.",
            )
        }
        if (!networkStatus.isOnline()) {
            val offlineErr = AiException(
                AiErrorKind.OFFLINE,
                "You are offline. Video editing, templates, saved AI results, and Local ONNX tools remain available.",
            )
            usageRecorder?.recordFailure(null, request.task, offlineErr)
            throw offlineErr
        }

        val requiredCaps = request.task.requiredCapabilities.toMutableSet().apply {
            if (image != null) add(AiCapability.VISION)
            if (request.requireJson) add(AiCapability.STRUCTURED_JSON)
        }
        val candidates = buildCandidateOrder(cfg, request.preferredProvider)
        val configured = candidates.filter { providers[it]?.getProviderStatus()?.hasKey == true }
        if (configured.isEmpty()) {
            val err = AiException(
                AiErrorKind.NO_PROVIDER_CONFIGURED,
                "No AI provider API key is configured. Open AI Studio → Providers to add your own free-tier key (BYOK).",
            )
            usageRecorder?.recordFailure(null, request.task, err)
            throw err
        }

        return semaphore.withPermit {
            val failedProviders = mutableListOf<ProviderId>()
            var lastError: AiException? = null
            var totalAttempts = 0

            for ((idx, providerId) in configured.withIndex()) {
                val adapter = providers[providerId] ?: continue
                if (idx > 0 && failedProviders.isNotEmpty()) {
                    usageRecorder?.recordFallback(
                        from = failedProviders.last(),
                        to = providerId,
                        task = request.task,
                        reason = lastError?.kind?.label ?: "Fallback",
                    )
                }
                val model = try {
                    selectEligibleModel(adapter, requiredCaps, request.preferredModel, providerId)
                } catch (ce: CancellationException) {
                    throw ce
                } catch (e: Exception) {
                    val aiErr = (e as? AiException) ?: AiException(
                        AiErrorKind.UNKNOWN,
                        e.message ?: "Model discovery failed for ${providerId.shortName}.",
                        providerId = providerId,
                        cause = e,
                    )
                    usageRecorder?.recordFailure(providerId, request.task, aiErr)
                    failedProviders += providerId
                    lastError = aiErr
                    continue
                }
                if (model == null) {
                    val unsupported = AiException(
                        AiErrorKind.UNSUPPORTED_MODEL,
                        "${providerId.shortName} has no free-tier model supporting ${requiredCaps.joinToString("+")}.",
                        providerId = providerId,
                    )
                    usageRecorder?.recordFailure(providerId, request.task, unsupported)
                    failedProviders += providerId
                    lastError = unsupported
                    continue
                }

                var providerAttempts = 0
                var retryDone = false
                while (providerAttempts <= cfg.maxRetriesPerProvider) {
                    providerAttempts++
                    totalAttempts++
                    val started = clock.nowMs()
                    try {
                        val rawResp = if (image != null) {
                            adapter.analyzeImage(request, image, model.id)
                        } else {
                            adapter.generateText(request, model.id)
                        }
                        val latency = (clock.nowMs() - started).coerceAtLeast(0L)
                        val enriched = rawResp.copy(
                            latencyMs = latency,
                            attempts = totalAttempts,
                            fallbackUsedFrom = failedProviders.toList(),
                        )
                        usageRecorder?.recordSuccess(enriched, request.task)
                        return@withPermit enriched
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (e: Exception) {
                        val aiErr = (e as? AiException) ?: AiException(
                            AiErrorKind.UNKNOWN,
                            e.message ?: "Unexpected provider error.",
                            providerId = providerId,
                            cause = e,
                        )
                        lastError = aiErr
                        val canRetry = aiErr.retryable && providerAttempts <= cfg.maxRetriesPerProvider
                        if (canRetry) {
                            val expBackoff = cfg.baseBackoffMs * (1L shl (providerAttempts - 1))
                            val waitMs = (aiErr.retryAfterMs ?: expBackoff).coerceIn(100L, cfg.maxRetryAfterMs)
                            delayer.delayMs(waitMs)
                            retryDone = true
                            continue
                        } else {
                            usageRecorder?.recordFailure(providerId, request.task, aiErr)
                            failedProviders += providerId
                            break
                        }
                    }
                }
                if (retryDone && failedProviders.lastOrNull() != providerId) {
                    failedProviders += providerId
                }
            }

            throw lastError ?: AiException(
                AiErrorKind.UNKNOWN,
                "All configured providers failed for ${request.task.title}.",
            )
        }
    }

    private fun buildCandidateOrder(cfg: RouterConfig, requestPreferred: ProviderId?): List<ProviderId> {
        val manual = requestPreferred ?: cfg.manualProviderOverride
        val out = LinkedHashSet<ProviderId>()
        if (manual != null) {
            out += manual
            // Manual override still respects user fallback chain only when request didn't lock a single provider.
            if (requestPreferred == null) {
                cfg.fallbackOrder.forEach { out += it }
            }
            return out.toList()
        }
        out += cfg.preferredProvider
        cfg.fallbackOrder.forEach { out += it }
        return out.toList()
    }

    private suspend fun selectEligibleModel(
        adapter: AIProvider,
        requiredCaps: Set<AiCapability>,
        requestedModel: String?,
        providerId: ProviderId,
    ): ModelInfo? {
        val models = try {
            adapter.getAvailableModels(forceRefresh = false)
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            val aiErr = (e as? AiException) ?: AiException(
                AiErrorKind.UNKNOWN,
                e.message ?: "Failed to load models from ${providerId.shortName}.",
                providerId = providerId,
                cause = e,
            )
            throw aiErr
        }
        // Never silently pick paid-only models (`!isFreeTierEligible`).
        val eligible = models.filter { m ->
            m.isFreeTierEligible && requiredCaps.all { cap -> cap in m.capabilities }
        }
        if (eligible.isEmpty()) return null
        val active = eligible.filter { !it.isDeprecated }.ifEmpty { eligible }
        if (!requestedModel.isNullOrBlank()) {
            eligible.firstOrNull { it.id == requestedModel }?.let { return it }
        }
        val selected = adapter.getProviderStatus().selectedModelId
        if (!selected.isNullOrBlank()) {
            active.firstOrNull { it.id == selected }?.let { return it }
        }
        // Prefer explicitly non-deprecated model for JSON / Vision tasks.
        if (AiCapability.VISION in requiredCaps) {
            active.firstOrNull { AiCapability.VISION in it.capabilities }?.let { return it }
        }
        if (providerId == ProviderId.GEMINI) {
            val prefs = listOf("gemini-3.8-flash", "gemini-3.6-flash", "gemini-3.5-flash-lite", "gemini-3.1-flash-lite")
            prefs.forEach { p -> active.firstOrNull { it.id.contains(p, ignoreCase = true) }?.let { return it } }
        }
        return active.firstOrNull()
    }
}
