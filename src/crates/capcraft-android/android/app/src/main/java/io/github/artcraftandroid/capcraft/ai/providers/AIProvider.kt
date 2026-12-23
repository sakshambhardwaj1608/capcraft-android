package io.github.artcraftandroid.capcraft.ai.providers

import io.github.artcraftandroid.capcraft.ai.AiCapability
import io.github.artcraftandroid.capcraft.ai.AiErrorKind
import io.github.artcraftandroid.capcraft.ai.AiException
import io.github.artcraftandroid.capcraft.ai.AiHttpResponse
import io.github.artcraftandroid.capcraft.ai.AiImageAttachment
import io.github.artcraftandroid.capcraft.ai.AiRequest
import io.github.artcraftandroid.capcraft.ai.AiResponse
import io.github.artcraftandroid.capcraft.ai.JsonCodec
import io.github.artcraftandroid.capcraft.ai.ProviderId
import io.github.artcraftandroid.capcraft.ai.ProviderStatus
import io.github.artcraftandroid.capcraft.ai.QuotaInfo
import io.github.artcraftandroid.capcraft.ai.QuotaSource
import kotlin.math.ceil

/**
 * Common modular interface implemented by every cloud AI provider adapter.
 */
interface AIProvider {
    val providerId: ProviderId

    suspend fun connect(apiKey: String, accountId: String = ""): ProviderStatus
    suspend fun disconnect()
    suspend fun validateApiKey(apiKey: String, accountId: String = ""): Result<List<io.github.artcraftandroid.capcraft.ai.ModelInfo>>
    suspend fun getAvailableModels(forceRefresh: Boolean = false): List<io.github.artcraftandroid.capcraft.ai.ModelInfo>
    suspend fun generateText(request: AiRequest, modelId: String): AiResponse
    suspend fun analyzeImage(request: AiRequest, image: AiImageAttachment, modelId: String): AiResponse
    suspend fun checkUsage(): QuotaInfo
    fun getProviderStatus(): ProviderStatus
    fun setSelectedModel(modelId: String?)
}

internal object ProviderHelpers {
    /** Approximate token count used ONLY when a provider does not report token usage. */
    fun estimateTokens(text: String): Int = if (text.isEmpty()) 0 else ceil(text.length / 4.0).toInt()

    /** Parses standard rate-limit headers (Groq and OpenAI-compatible gateways) honestly. */
    fun parseRateLimitHeaders(headers: Map<String, String>): QuotaInfo {
        val remReq = headers["x-ratelimit-remaining-requests"]?.trim()?.toIntOrNull()
        val limReq = headers["x-ratelimit-limit-requests"]?.trim()?.toIntOrNull()
        val remTok = headers["x-ratelimit-remaining-tokens"]?.trim()?.toIntOrNull()
        val limTok = headers["x-ratelimit-limit-tokens"]?.trim()?.toIntOrNull()
        val reset = headers["x-ratelimit-reset-requests"]?.trim()
            ?: headers["x-ratelimit-reset-tokens"]?.trim()
        return if (remReq != null || limReq != null || remTok != null || limTok != null) {
            val parts = buildList {
                if (remReq != null && limReq != null) add("$remReq/$limReq req")
                else if (remReq != null) add("$remReq req left")
                if (remTok != null && limTok != null) add("$remTok/$limTok tok")
                else if (remTok != null) add("$remTok tok left")
                if (!reset.isNullOrBlank()) add("reset $reset")
            }
            QuotaInfo(
                source = QuotaSource.PROVIDER_REPORTED,
                remainingRequests = remReq,
                limitRequests = limReq,
                remainingTokens = remTok,
                limitTokens = limTok,
                resetLabel = reset,
                note = parts.joinToString(" · "),
            )
        } else {
            QuotaInfo(source = QuotaSource.UNAVAILABLE, note = "Usage unavailable")
        }
    }

    fun parseRetryAfterMs(headers: Map<String, String>): Long? {
        val raw = headers["retry-after"]?.trim() ?: return null
        val seconds = raw.toDoubleOrNull() ?: return null
        return (seconds * 1000.0).toLong().coerceIn(250L, 10_000L)
    }

    fun extractErrorMessage(body: String): String {
        if (body.isBlank()) return ""
        val parsed = runCatching { JsonCodec.parseObject(body) }.getOrNull() ?: return body.take(240)
        parsed.obj("error")?.str("message")?.takeIf { it.isNotBlank() }?.let { return it.take(280) }
        parsed.arr("errors")?.objList()?.firstOrNull()?.str("message")?.takeIf { it.isNotBlank() }?.let { return it.take(280) }
        parsed.str("message")?.takeIf { it.isNotBlank() }?.let { return it.take(280) }
        parsed.str("detail")?.takeIf { it.isNotBlank() }?.let { return it.take(280) }
        return body.take(240)
    }

    fun mapHttpError(providerId: ProviderId, response: AiHttpResponse): AiException {
        val status = response.statusCode
        val detail = extractErrorMessage(response.body)
        val lower = detail.lowercase()
        val retryAfter = parseRetryAfterMs(response.headers)
        return when (status) {
            401 -> AiException(
                AiErrorKind.INVALID_KEY,
                "${providerId.shortName} rejected your API key (401). ${detail.ifBlank { "Check that the key is valid and active." }}",
                providerId = providerId,
                httpStatus = status,
                retryable = false,
            )
            403 -> AiException(
                AiErrorKind.PERMISSION_DENIED,
                "${providerId.shortName} denied access (403). ${detail.ifBlank { "Verify key permissions / API endpoint access." }}",
                providerId = providerId,
                httpStatus = status,
                retryable = false,
            )
            404 -> AiException(
                AiErrorKind.UNSUPPORTED_MODEL,
                "${providerId.shortName} could not find the requested model/endpoint (404). ${detail.ifBlank { "Refresh available models." }}",
                providerId = providerId,
                httpStatus = status,
                retryable = false,
            )
            429 -> {
                val exhausted = lower.contains("insufficient_quota") ||
                    lower.contains("quota exceeded") ||
                    lower.contains("billing") ||
                    lower.contains("credits exhausted") ||
                    lower.contains("daily limit")
                AiException(
                    if (exhausted) AiErrorKind.QUOTA_EXHAUSTED else AiErrorKind.RATE_LIMITED,
                    "${providerId.shortName} ${if (exhausted) "quota exhausted" else "rate limit reached"} (429). ${detail.ifBlank { "Try again shortly or switch fallback provider." }}",
                    providerId = providerId,
                    httpStatus = status,
                    retryAfterMs = retryAfter,
                    retryable = !exhausted,
                )
            }
            408, 504 -> AiException(
                AiErrorKind.TIMEOUT,
                "${providerId.shortName} timed out ($status). ${detail.take(160)}",
                providerId = providerId,
                httpStatus = status,
                retryable = true,
            )
            in 500..599 -> AiException(
                AiErrorKind.SERVER_ERROR,
                "${providerId.shortName} temporary server error ($status). ${detail.take(160)}",
                providerId = providerId,
                httpStatus = status,
                retryAfterMs = retryAfter,
                retryable = true,
            )
            else -> AiException(
                AiErrorKind.UNKNOWN,
                "${providerId.shortName} returned HTTP $status. ${detail.ifBlank { "Unexpected error." }}",
                providerId = providerId,
                httpStatus = status,
                retryable = false,
            )
        }
    }

    /** Heuristic capability classifier for OpenAI-compatible model IDs. */
    fun inferVisionSupport(modelId: String, description: String = ""): Boolean {
        val id = modelId.lowercase()
        val desc = description.lowercase()
        val markers = listOf(
            "vision", "-vl", "_vl", "llava", "pixtral", "neva", "kosmos",
            "llama-4", "qwen3.8-27b", "qwen-3.8-27b", "qwen3-vl", "qwen2.5-vl", "qwen2-vl",
            "gemma-3", "mistral-small-3", "phi-3.5-vision", "phi-4-multimodal",
            "paligemma", "internvl", "minicpm-v", "multimodal", "image-to-text",
        )
        return markers.any { id.contains(it) || desc.contains(it) }
    }

    fun isNonChatUtilityModel(modelId: String): Boolean {
        val id = modelId.lowercase()
        val skip = listOf(
            "whisper", "distil-whisper", "embed", "embedding", "bge-", "rerank",
            "tts", "speech", "orpheus", "playai", "bark", "flux", "stable-diffusion",
            "sdxl", "imagen", "veo", "guard", "safeguard", "moderation", "audio-",
            "clip-", "resnet", "detr", "yolo",
        )
        return skip.any { id.contains(it) }
    }

    fun sanitizePromptHeader(text: String): String =
        text.replace("\r\n", "\n").trim()

    fun supportsJsonOutput(modelId: String): Boolean {
        val id = modelId.lowercase()
        if (id.contains("r1-distill") || id.contains("guard")) return false
        return true
    }

    fun buildTextCapabilities(modelId: String, description: String = ""): Set<AiCapability> = buildSet {
        add(AiCapability.TEXT)
        if (inferVisionSupport(modelId, description)) add(AiCapability.VISION)
        if (supportsJsonOutput(modelId)) add(AiCapability.STRUCTURED_JSON)
    }
}
