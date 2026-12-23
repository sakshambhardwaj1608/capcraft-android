package io.github.artcraftandroid.capcraft.ai

import io.github.artcraftandroid.capcraft.ai.providers.AIProvider
import javax.crypto.AEADBadTagException
import javax.crypto.KeyGenerator
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

private class StubProvider(
    override val providerId: ProviderId,
    private val models: List<ModelInfo>,
    private val hasKey: Boolean = true,
    private val discoveryError: AiException? = null,
    private val onGenerate: (Int) -> AiResponse,
) : AIProvider {
    var calls = 0

    override suspend fun connect(apiKey: String, accountId: String) = getProviderStatus()
    override suspend fun disconnect() {}
    override suspend fun validateApiKey(apiKey: String, accountId: String) = Result.success(models)
    override suspend fun getAvailableModels(forceRefresh: Boolean): List<ModelInfo> {
        discoveryError?.let { throw it }
        return models
    }

    override suspend fun generateText(request: AiRequest, modelId: String): AiResponse {
        calls++
        return onGenerate(calls)
    }

    override suspend fun analyzeImage(request: AiRequest, image: AiImageAttachment, modelId: String): AiResponse {
        calls++
        return onGenerate(calls)
    }

    override suspend fun checkUsage() = QuotaInfo()
    override fun getProviderStatus() = ProviderStatus(
        providerId = providerId,
        state = if (hasKey) ProviderConnectionState.CONNECTED else ProviderConnectionState.DISCONNECTED,
        hasKey = hasKey,
        selectedModelId = models.firstOrNull()?.id,
        availableModels = models,
    )

    override fun setSelectedModel(modelId: String?) {}
}

class AiRouterAndSecurityTest {
    @Test
    fun offlineAndCloudDisabledRefuseImmediately() = runBlocking {
        val tracker = AiUsageTracker()
        val routerOffline = AiRouter(
            providers = emptyMap(),
            networkStatus = object : NetworkStatus { override fun isOnline() = false },
            configProvider = { tracker.toRouterConfig() },
            usageRecorder = tracker,
        )
        try {
            routerOffline.route(AiRequest(AiTaskType.CHAT, listOf(AiMessage("user", "hi"))))
            fail("Expected OFFLINE")
        } catch (e: AiException) {
            assertEquals(AiErrorKind.OFFLINE, e.kind)
        }

        tracker.setCloudAiEnabled(false)
        val routerDisabled = AiRouter(
            providers = emptyMap(),
            networkStatus = object : NetworkStatus { override fun isOnline() = true },
            configProvider = { tracker.toRouterConfig() },
            usageRecorder = tracker,
        )
        try {
            routerDisabled.route(AiRequest(AiTaskType.CHAT, listOf(AiMessage("user", "hi"))))
            fail("Expected CLOUD_DISABLED")
        } catch (e: AiException) {
            assertEquals(AiErrorKind.CLOUD_DISABLED, e.kind)
        }
    }

    @Test
    fun imageUploadRequiresExplicitConsent() = runBlocking {
        val router = AiRouter(
            providers = emptyMap(),
            networkStatus = object : NetworkStatus { override fun isOnline() = true },
            configProvider = { RouterConfig() },
        )
        try {
            router.route(
                AiRequest(
                    AiTaskType.REFERENCE_IMAGE_ANALYSIS,
                    listOf(AiMessage("user", "analyze", AiImageAttachment("image/jpeg", "AA==", 10, 10, 1))),
                    consentConfirmed = false,
                ),
            )
            fail("Expected CONSENT_REQUIRED")
        } catch (e: AiException) {
            assertEquals(AiErrorKind.CONSENT_REQUIRED, e.kind)
        }
    }

    @Test
    fun transientRateLimitRetriesWithExponentialBackoffThenFallsBack() = runBlocking {
        val delays = mutableListOf<Long>()
        val tracker = AiUsageTracker()
        val groq = StubProvider(
            ProviderId.GROQ,
            listOf(ModelInfo("m-groq", "Groq", ProviderId.GROQ, setOf(AiCapability.TEXT))),
        ) {
            throw AiException(AiErrorKind.RATE_LIMITED, "429 slow down", ProviderId.GROQ, httpStatus = 429, retryable = true)
        }
        val gemini = StubProvider(
            ProviderId.GEMINI,
            listOf(ModelInfo("gemini-3.8-flash", "Gemini", ProviderId.GEMINI, setOf(AiCapability.TEXT, AiCapability.VISION))),
        ) {
            AiResponse("Fallback worked", ProviderId.GEMINI, "gemini-3.8-flash", 0L, QuotaSource.LOCALLY_ESTIMATED)
        }
        val router = AiRouter(
            providers = mapOf(ProviderId.GROQ to groq, ProviderId.GEMINI to gemini),
            networkStatus = object : NetworkStatus { override fun isOnline() = true },
            configProvider = {
                RouterConfig(
                    preferredProvider = ProviderId.GROQ,
                    fallbackOrder = listOf(ProviderId.GEMINI),
                    maxRetriesPerProvider = 2,
                    baseBackoffMs = 500L,
                )
            },
            usageRecorder = tracker,
            delayer = Delayer { delays += it },
        )
        val resp = router.route(AiRequest(AiTaskType.CHAT, listOf(AiMessage("user", "hello"))))
        assertEquals(ProviderId.GEMINI, resp.providerId)
        assertEquals(listOf(ProviderId.GROQ), resp.fallbackUsedFrom)
        assertEquals(3, groq.calls) // initial + 2 retries
        assertEquals(listOf(500L, 1000L), delays)
        assertEquals(1, tracker.snapshot().fallbackHistory.size)
    }

    @Test
    fun discovery401RecordsRealErrorAndFallsBack() = runBlocking {
        val tracker = AiUsageTracker()
        val badKey = StubProvider(
            ProviderId.GROQ,
            emptyList(),
            discoveryError = AiException(AiErrorKind.INVALID_KEY, "bad key", ProviderId.GROQ, httpStatus = 401, retryable = false),
        ) { error("unreachable") }
        val ok = StubProvider(
            ProviderId.GEMINI,
            listOf(ModelInfo("gemini-3.8-flash", "Gemini", ProviderId.GEMINI, setOf(AiCapability.TEXT))),
        ) { AiResponse("OK", ProviderId.GEMINI, "gemini-3.8-flash", 0L, QuotaSource.LOCALLY_ESTIMATED) }
        val router = AiRouter(
            providers = mapOf(ProviderId.GROQ to badKey, ProviderId.GEMINI to ok),
            networkStatus = object : NetworkStatus { override fun isOnline() = true },
            configProvider = { RouterConfig(preferredProvider = ProviderId.GROQ, fallbackOrder = listOf(ProviderId.GEMINI)) },
            usageRecorder = tracker,
        )
        val resp = router.route(AiRequest(AiTaskType.CHAT, listOf(AiMessage("user", "hi"))))
        assertEquals(ProviderId.GEMINI, resp.providerId)
        assertEquals("Invalid API key", tracker.snapshot().errorHistory.first().kind)
    }

    @Test
    fun quotaExhaustedSkipsRetryAndFallsBackImmediately() = runBlocking {
        val delays = mutableListOf<Long>()
        val exhausted = StubProvider(
            ProviderId.GROQ,
            listOf(ModelInfo("m-groq", "Groq", ProviderId.GROQ, setOf(AiCapability.TEXT))),
        ) {
            throw AiException(AiErrorKind.QUOTA_EXHAUSTED, "insufficient_quota", ProviderId.GROQ, httpStatus = 429, retryable = false)
        }
        val ok = StubProvider(
            ProviderId.GEMINI,
            listOf(ModelInfo("gemini-3.8-flash", "Gemini", ProviderId.GEMINI, setOf(AiCapability.TEXT))),
        ) { AiResponse("OK", ProviderId.GEMINI, "gemini-3.8-flash", 0L, QuotaSource.LOCALLY_ESTIMATED) }
        val router = AiRouter(
            providers = mapOf(ProviderId.GROQ to exhausted, ProviderId.GEMINI to ok),
            networkStatus = object : NetworkStatus { override fun isOnline() = true },
            configProvider = { RouterConfig(preferredProvider = ProviderId.GROQ, fallbackOrder = listOf(ProviderId.GEMINI)) },
            delayer = Delayer { delays += it },
        )
        val resp = router.route(AiRequest(AiTaskType.CHAT, listOf(AiMessage("user", "hi"))))
        assertEquals(ProviderId.GEMINI, resp.providerId)
        assertEquals(1, exhausted.calls)
        assertTrue(delays.isEmpty())
    }

    @Test
    fun cancellationPropagatesImmediatelyWithoutFallback() = runBlocking {
        val cancelled = StubProvider(
            ProviderId.GROQ,
            listOf(ModelInfo("m-groq", "Groq", ProviderId.GROQ, setOf(AiCapability.TEXT))),
        ) { throw kotlinx.coroutines.CancellationException("user left screen") }
        val fallback = StubProvider(
            ProviderId.GEMINI,
            listOf(ModelInfo("gemini-3.8-flash", "Gemini", ProviderId.GEMINI, setOf(AiCapability.TEXT))),
        ) { error("Must not run fallback after cancellation") }
        val router = AiRouter(
            providers = mapOf(ProviderId.GROQ to cancelled, ProviderId.GEMINI to fallback),
            networkStatus = object : NetworkStatus { override fun isOnline() = true },
            configProvider = { RouterConfig(preferredProvider = ProviderId.GROQ, fallbackOrder = listOf(ProviderId.GEMINI)) },
        )
        try {
            router.route(AiRequest(AiTaskType.CHAT, listOf(AiMessage("user", "hi"))))
            fail("Expected CancellationException")
        } catch (_: kotlinx.coroutines.CancellationException) {
            assertEquals(0, fallback.calls)
        }
    }

    @Test
    fun routerNeverSilentlyRoutesToPaidOnlyModel() = runBlocking {
        val paidOnly = StubProvider(
            ProviderId.GEMINI,
            listOf(ModelInfo("gemini-4-carbon", "Carbon Paid", ProviderId.GEMINI, setOf(AiCapability.TEXT), isFreeTierEligible = false)),
        ) { error("Must never execute paid-only model") }
        val router = AiRouter(
            providers = mapOf(ProviderId.GEMINI to paidOnly),
            networkStatus = object : NetworkStatus { override fun isOnline() = true },
            configProvider = { RouterConfig(preferredProvider = ProviderId.GEMINI) },
        )
        try {
            router.route(AiRequest(AiTaskType.CHAT, listOf(AiMessage("user", "hi"))))
            fail("Expected UNSUPPORTED_MODEL")
        } catch (e: AiException) {
            assertEquals(AiErrorKind.UNSUPPORTED_MODEL, e.kind)
            assertEquals(0, paidOnly.calls)
        }
    }

    @Test
    fun routerRoutesVisionRequestOnlyToVisionCapableProvider() = runBlocking {
        val textOnly = StubProvider(
            ProviderId.GROQ,
            listOf(ModelInfo("llama-3.1-8b-instant", "Text", ProviderId.GROQ, setOf(AiCapability.TEXT))),
        ) { error("Should not send vision image to text-only model") }
        val vision = StubProvider(
            ProviderId.GEMINI,
            listOf(ModelInfo("gemini-3.6-flash", "Vision", ProviderId.GEMINI, setOf(AiCapability.TEXT, AiCapability.VISION, AiCapability.STRUCTURED_JSON))),
        ) { AiResponse("{\"mood\":\"warm\"}", ProviderId.GEMINI, "gemini-3.6-flash", 0L, QuotaSource.LOCALLY_ESTIMATED) }
        val router = AiRouter(
            providers = mapOf(ProviderId.GROQ to textOnly, ProviderId.GEMINI to vision),
            networkStatus = object : NetworkStatus { override fun isOnline() = true },
            configProvider = { RouterConfig(preferredProvider = ProviderId.GROQ, fallbackOrder = listOf(ProviderId.GEMINI)) },
        )
        val resp = router.route(
            AiRequest(
                AiTaskType.REFERENCE_IMAGE_ANALYSIS,
                listOf(AiMessage("user", "analyze", AiImageAttachment("image/jpeg", "AA==", 100, 100, 2))),
                consentConfirmed = true,
            ),
        )
        assertEquals(ProviderId.GEMINI, resp.providerId)
        assertEquals(0, textOnly.calls)
        assertEquals(1, vision.calls)
    }

    @Test
    fun credentialMaskingFormatChecksAndAesGcmEnvelopeWork() {
        assertEquals("gs••••90", CredentialValidator.maskKey("gsk_1234567890"))
        assertEquals("gsk_••••abcd", CredentialValidator.maskKey("gsk_1234567890abcd"))
        assertEquals("••••", CredentialValidator.maskKey("short"))
        assertFalse(CredentialValidator.validateFormat(ProviderId.GROQ, "bad key with space").valid)
        assertFalse(CredentialValidator.validateFormat(ProviderId.CLOUDFLARE, "validToken1234567890", "").valid)
        assertTrue(CredentialValidator.validateFormat(ProviderId.CLOUDFLARE, "validToken1234567890", "0123456789abcdef0123456789abcdef").valid)
        assertTrue(CredentialValidator.validateFormat(ProviderId.GEMINI, "AQ.GoogleAiStudioKey12345").valid)

        val gen = KeyGenerator.getInstance("AES").apply { init(256) }
        val key = gen.generateKey()
        val secret = "gsk_super_secret_key_value".encodeToByteArray()
        val encrypted = AesGcmEnvelope.encrypt(key, secret)
        assertFalse(encrypted.decodeToString().contains("super_secret"))
        assertEquals("gsk_super_secret_key_value", AesGcmEnvelope.decrypt(key, encrypted).decodeToString())

        // Tamper one ciphertext byte — GCM must reject.
        val tampered = encrypted.copyOf().also { it[it.lastIndex] = (it[it.lastIndex].toInt() xor 0xFF).toByte() }
        try {
            AesGcmEnvelope.decrypt(key, tampered)
            fail("Expected AEADBadTagException on tampered ciphertext")
        } catch (_: AEADBadTagException) {
            // expected
        }
    }

    @Test
    fun imageUploadPolicyRejectsUnsupportedFormatsAndSizes() {
        ImageUploadPolicy.validateMimeAndSize("image/jpeg", 50_000L)
        ImageUploadPolicy.validateMimeAndSize("image/png", 50_000L)
        ImageUploadPolicy.validateMimeAndSize("image/webp", 50_000L)
        assertEquals(4, ImageUploadPolicy.computeSampleSize(4096, 3072, 1024))
        try {
            ImageUploadPolicy.validateMimeAndSize("video/mp4", 1000L)
            fail("Expected BAD_IMAGE")
        } catch (e: AiException) {
            assertEquals(AiErrorKind.BAD_IMAGE, e.kind)
        }
        try {
            ImageUploadPolicy.validateMimeAndSize("image/jpeg", 25L * 1024 * 1024)
            fail("Expected BAD_IMAGE for >20MB")
        } catch (e: AiException) {
            assertEquals(AiErrorKind.BAD_IMAGE, e.kind)
        }
    }
}
