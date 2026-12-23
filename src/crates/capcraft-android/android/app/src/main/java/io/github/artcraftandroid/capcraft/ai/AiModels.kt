package io.github.artcraftandroid.capcraft.ai

/** Supported cloud AI API providers in CapCraft Pro AI Studio. */
enum class ProviderId(
    val id: String,
    val displayName: String,
    val shortName: String,
    val baseUrl: String,
    val docsUrl: String,
    val keyHint: String,
    val freeTierNote: String,
    val requiresAccountId: Boolean = false,
) {
    GEMINI(
        id = "gemini",
        displayName = "Google Gemini API",
        shortName = "Gemini",
        baseUrl = "https://generativelanguage.googleapis.com/v1beta",
        docsUrl = "https://aistudio.google.com/apikey",
        keyHint = "Gemini API key (from Google AI Studio)",
        freeTierNote = "Free tier covers selected Flash/Flash-Lite text & vision models with rate limits; paid-only models (e.g. image/video gen, Gemini 4 Carbon) are excluded from auto-routing.",
    ),
    GROQ(
        id = "groq",
        displayName = "Groq API",
        shortName = "Groq",
        baseUrl = "https://api.groq.com/openai/v1",
        docsUrl = "https://console.groq.com/keys",
        keyHint = "gsk_...",
        freeTierNote = "Free tier with per-minute & daily request/token limits reported via response headers. Fast inference for captions, scripts, and JSON templates.",
    ),
    NVIDIA(
        id = "nvidia",
        displayName = "NVIDIA NIM API Catalog",
        shortName = "NVIDIA NIM",
        baseUrl = "https://integrate.api.nvidia.com/v1",
        docsUrl = "https://build.nvidia.com/",
        keyHint = "nvapi-...",
        freeTierNote = "Free developer credits/rate-limited catalog endpoints where permitted by your key. Latency varies; fallback recommended.",
    ),
    CLOUDFLARE(
        id = "cloudflare",
        displayName = "Cloudflare Workers AI",
        shortName = "Cloudflare",
        baseUrl = "https://api.cloudflare.com/client/v4/accounts",
        docsUrl = "https://dash.cloudflare.com/",
        keyHint = "Workers AI API Token",
        freeTierNote = "Daily free neuron allowance per Cloudflare account. Requires both your Account ID and API token with Workers AI read/run permissions.",
        requiresAccountId = true,
    ),
    ;

    companion object {
        fun fromId(id: String?): ProviderId? = entries.firstOrNull { it.id == id }
    }
}

enum class AiCapability {
    TEXT,
    VISION,
    STRUCTURED_JSON,
}

enum class AiLanguage(val id: String, val label: String, val promptDirective: String) {
    ENGLISH("en", "English", "Respond in clear, natural English."),
    HINDI("hi", "Hindi (हिंदी)", "Respond in natural Hindi using Devanagari script."),
    HINGLISH(
        "hinglish",
        "Hinglish",
        "Respond in natural Hinglish (conversational Hindi written in Roman/English letters mixed with English editing terms).",
    ),
    AUTO("auto", "Auto-match", "Match the language of the user's message (supports English, Hindi, Hinglish, and other languages)."),
    ;

    companion object {
        fun fromId(id: String?): AiLanguage = entries.firstOrNull { it.id == id } ?: AUTO
    }
}

/** All 12 AI Studio tools plus internal connection probes. */
enum class AiTaskType(
    val id: String,
    val title: String,
    val subtitle: String,
    val requiredCapabilities: Set<AiCapability>,
    val defaultMaxTokens: Int,
    val defaultTemperature: Double,
    val expectsJson: Boolean = false,
) {
    CHAT(
        id = "chat",
        title = "AI Chat Assistant",
        subtitle = "Ask video editing, storytelling, or CapCraft questions.",
        requiredCapabilities = setOf(AiCapability.TEXT),
        defaultMaxTokens = 1024,
        defaultTemperature = 0.7,
    ),
    CAPTION(
        id = "caption",
        title = "Caption Generator",
        subtitle = "Hooks & engaging captions for Reels, Shorts, and YouTube.",
        requiredCapabilities = setOf(AiCapability.TEXT),
        defaultMaxTokens = 768,
        defaultTemperature = 0.8,
    ),
    HASHTAG(
        id = "hashtag",
        title = "Hashtag Generator",
        subtitle = "Niche, mid-size, and broad hashtag sets.",
        requiredCapabilities = setOf(AiCapability.TEXT),
        defaultMaxTokens = 512,
        defaultTemperature = 0.65,
    ),
    SCRIPT(
        id = "script",
        title = "Script Writer",
        subtitle = "Scene-by-scene hooks, voiceovers, shots, and CTAs.",
        requiredCapabilities = setOf(AiCapability.TEXT),
        defaultMaxTokens = 1400,
        defaultTemperature = 0.75,
    ),
    VIDEO_IDEA(
        id = "video_idea",
        title = "Video Idea Generator",
        subtitle = "Fresh reel, vlog, montage, and challenge concepts.",
        requiredCapabilities = setOf(AiCapability.TEXT),
        defaultMaxTokens = 900,
        defaultTemperature = 0.85,
    ),
    REFERENCE_IMAGE_ANALYSIS(
        id = "image_analysis",
        title = "Reference Image Analyzer",
        subtitle = "Analyze style, lighting, colors & build an editing plan.",
        requiredCapabilities = setOf(AiCapability.VISION),
        defaultMaxTokens = 1200,
        defaultTemperature = 0.4,
        expectsJson = true,
    ),
    TEMPLATE_GENERATION(
        id = "template_gen",
        title = "AI Template Generator",
        subtitle = "Generate validated CapCraft JSON templates with preview.",
        requiredCapabilities = setOf(AiCapability.STRUCTURED_JSON),
        defaultMaxTokens = 1800,
        defaultTemperature = 0.35,
        expectsJson = true,
    ),
    EDITING_SUGGESTIONS(
        id = "editing_suggestions",
        title = "AI Editing Suggestions",
        subtitle = "Cuts, pacing, color grade, and transition plans.",
        requiredCapabilities = setOf(AiCapability.TEXT),
        defaultMaxTokens = 950,
        defaultTemperature = 0.6,
    ),
    MUSIC_BEAT_SUGGESTIONS(
        id = "music_beat",
        title = "Music & Beat Suggestions",
        subtitle = "BPM, mood, drop timing, and Beat-Sync edit cues.",
        requiredCapabilities = setOf(AiCapability.TEXT),
        defaultMaxTokens = 800,
        defaultTemperature = 0.65,
    ),
    PROMPT_GENERATOR(
        id = "prompt_gen",
        title = "Prompt Generator",
        subtitle = "Write crisp prompts for creative assets and AI tools.",
        requiredCapabilities = setOf(AiCapability.TEXT),
        defaultMaxTokens = 700,
        defaultTemperature = 0.75,
    ),
    TRANSLATION(
        id = "translation",
        title = "Translation Assistant",
        subtitle = "Translate scripts & subtitles across Hindi, English, Hinglish.",
        requiredCapabilities = setOf(AiCapability.TEXT),
        defaultMaxTokens = 900,
        defaultTemperature = 0.25,
    ),
    SOCIAL_DESCRIPTION(
        id = "social_desc",
        title = "Social Description",
        subtitle = "SEO-friendly YouTube, Instagram & Shorts descriptions.",
        requiredCapabilities = setOf(AiCapability.TEXT),
        defaultMaxTokens = 850,
        defaultTemperature = 0.65,
    ),
    ;

    companion object {
        fun fromId(id: String?): AiTaskType = entries.firstOrNull { it.id == id } ?: CHAT
    }
}

data class ModelInfo(
    val id: String,
    val displayName: String,
    val providerId: ProviderId,
    val capabilities: Set<AiCapability>,
    val contextWindow: Int? = null,
    val isFreeTierEligible: Boolean = true,
    val isDeprecated: Boolean = false,
    val note: String = "",
)

enum class ProviderConnectionState(val label: String) {
    DISCONNECTED("Disconnected"),
    CONNECTED("Connected"),
    INVALID_KEY("Invalid Key"),
    RATE_LIMITED("Rate Limited"),
    ERROR("Error"),
}

/**
 * Clearly distinguishes real provider-reported metrics from local token estimates and unavailable data.
 */
enum class QuotaSource(val label: String) {
    PROVIDER_REPORTED("Provider-reported"),
    LOCALLY_ESTIMATED("Locally estimated"),
    UNAVAILABLE("Usage unavailable"),
}

data class QuotaInfo(
    val source: QuotaSource = QuotaSource.UNAVAILABLE,
    val remainingRequests: Int? = null,
    val limitRequests: Int? = null,
    val remainingTokens: Int? = null,
    val limitTokens: Int? = null,
    val resetLabel: String? = null,
    val note: String = "Usage unavailable",
)

data class ProviderStatus(
    val providerId: ProviderId,
    val state: ProviderConnectionState = ProviderConnectionState.DISCONNECTED,
    val hasKey: Boolean = false,
    val keyMasked: String = "",
    val accountId: String = "",
    val selectedModelId: String? = null,
    val availableModels: List<ModelInfo> = emptyList(),
    val quota: QuotaInfo = QuotaInfo(),
    val lastError: String? = null,
    val lastCheckedAtMs: Long = 0L,
)

data class AiImageAttachment(
    val mimeType: String,
    val base64Data: String,
    val width: Int,
    val height: Int,
    val sizeBytes: Long,
)

data class AiMessage(
    val role: String,
    val content: String,
    val image: AiImageAttachment? = null,
)

data class AiRequest(
    val task: AiTaskType,
    val messages: List<AiMessage>,
    val systemPrompt: String = "",
    val language: AiLanguage = AiLanguage.AUTO,
    val maxTokens: Int = task.defaultMaxTokens,
    val temperature: Double = task.defaultTemperature,
    val preferredProvider: ProviderId? = null,
    val preferredModel: String? = null,
    val requireJson: Boolean = task.expectsJson,
    val consentConfirmed: Boolean = false,
)

data class AiResponse(
    val text: String,
    val providerId: ProviderId,
    val modelId: String,
    val latencyMs: Long,
    val usageSource: QuotaSource,
    val inputTokens: Int? = null,
    val outputTokens: Int? = null,
    val estimatedTotalTokens: Int = 0,
    val quota: QuotaInfo? = null,
    val attempts: Int = 1,
    val fallbackUsedFrom: List<ProviderId> = emptyList(),
)

enum class AiErrorKind(val label: String, val defaultRetryable: Boolean = false) {
    INVALID_KEY("Invalid API key"),
    PERMISSION_DENIED("Permission denied"),
    OFFLINE("No internet connection"),
    TIMEOUT("Request timed out", defaultRetryable = true),
    RATE_LIMITED("Rate limit exceeded", defaultRetryable = true),
    QUOTA_EXHAUSTED("Quota exhausted"),
    UNSUPPORTED_MODEL("Unsupported model or capability"),
    BAD_IMAGE("Invalid image format or size"),
    MALFORMED_RESPONSE("Malformed provider response"),
    NO_PROVIDER_CONFIGURED("No provider configured"),
    CLOUD_DISABLED("Cloud AI is disabled"),
    CONSENT_REQUIRED("User consent required before image upload"),
    CANCELLED("Request cancelled"),
    SERVER_ERROR("Provider server error", defaultRetryable = true),
    UNKNOWN("Request failed"),
}

class AiException(
    val kind: AiErrorKind,
    override val message: String,
    val providerId: ProviderId? = null,
    val httpStatus: Int? = null,
    val retryAfterMs: Long? = null,
    val retryable: Boolean = kind.defaultRetryable,
    cause: Throwable? = null,
) : Exception(message, cause)

data class SavedAiResult(
    val id: String,
    val taskId: String,
    val title: String,
    val prompt: String,
    val content: String,
    val languageId: String,
    val providerId: String,
    val modelId: String,
    val createdAtMs: Long,
)

data class AiErrorEvent(
    val timestampMs: Long,
    val providerId: String?,
    val taskId: String,
    val kind: String,
    val message: String,
)

data class AiFallbackEvent(
    val timestampMs: Long,
    val fromProvider: String,
    val toProvider: String,
    val taskId: String,
    val reason: String,
)

data class ProviderUsageStats(
    val providerId: ProviderId,
    val requestCount: Int = 0,
    val successCount: Int = 0,
    val failureCount: Int = 0,
    val providerReportedTokens: Long = 0L,
    val locallyEstimatedTokens: Long = 0L,
    val lastRequestAtMs: Long = 0L,
    val lastStatus: String = "No requests yet",
    val lastModelId: String = "",
    val latestQuota: QuotaInfo = QuotaInfo(),
)

data class AiHttpRequest(
    val method: String,
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val body: String? = null,
    val connectTimeoutMs: Int = 15_000,
    val readTimeoutMs: Int = 45_000,
)

data class AiHttpResponse(
    val statusCode: Int,
    val body: String,
    val headers: Map<String, String> = emptyMap(),
)

/** Abstraction for HTTP transport so provider adapters and routers are unit-testable offline. */
interface HttpTransport {
    suspend fun execute(request: AiHttpRequest): AiHttpResponse
}

interface NetworkStatus {
    fun isOnline(): Boolean
}

fun interface Clock {
    fun nowMs(): Long
}

fun interface Delayer {
    suspend fun delayMs(ms: Long)
}
