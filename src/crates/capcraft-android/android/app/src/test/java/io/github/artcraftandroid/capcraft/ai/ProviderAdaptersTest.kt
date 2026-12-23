package io.github.artcraftandroid.capcraft.ai

import io.github.artcraftandroid.capcraft.ai.providers.GeminiProvider
import io.github.artcraftandroid.capcraft.ai.providers.OpenAiCompatibleAdapter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

private class FakeTransport(private val handler: (AiHttpRequest) -> AiHttpResponse) : HttpTransport {
    val requests = mutableListOf<AiHttpRequest>()
    override suspend fun execute(request: AiHttpRequest): AiHttpResponse {
        requests += request
        return handler(request)
    }
}

class ProviderAdaptersTest {
    @Test
    fun geminiUsesHeaderAuthFiltersPaidAndDeprecatedAndReturnsHonestUnavailableQuota() = runBlocking {
        val modelsJson = """
            {
              "models": [
                {
                  "name": "models/gemini-3.8-flash",
                  "displayName": "Gemini 3.8 Flash",
                  "supportedGenerationMethods": ["generateContent"],
                  "inputTokenLimit": 1000000
                },
                {
                  "name": "models/gemini-2.5-flash",
                  "displayName": "Gemini 2.5 Flash",
                  "supportedGenerationMethods": ["generateContent"]
                },
                {
                  "name": "models/gemini-4-carbon",
                  "displayName": "Gemini 4 Carbon",
                  "supportedGenerationMethods": ["generateContent"]
                },
                {
                  "name": "models/text-embedding-004",
                  "displayName": "Embedding",
                  "supportedGenerationMethods": ["embedContent"]
                }
              ]
            }
        """.trimIndent()
        val genJson = """
            {
              "candidates": [{"content": {"parts": [{"text": "Hook: Dec 2026 magic!"}]}}],
              "usageMetadata": {"promptTokenCount": 42, "candidatesTokenCount": 18}
            }
        """.trimIndent()
        val transport = FakeTransport { req ->
            when {
                req.method == "GET" && req.url.endsWith("/models") -> AiHttpResponse(200, modelsJson)
                req.method == "POST" && req.url.contains(":generateContent") -> AiHttpResponse(200, genJson)
                else -> AiHttpResponse(404, """{"error":{"message":"not found"}}""")
            }
        }
        val store = InMemoryCredentialStore()
        val gemini = GeminiProvider(store, transport)
        val status = gemini.connect("AQ.TestGeminiKey1234567890")
        assertEquals(ProviderConnectionState.CONNECTED, status.state)
        assertEquals("gemini-3.8-flash", status.selectedModelId)

        // Ensure API key is sent in header, NEVER in URL query string.
        val getReq = transport.requests.first()
        assertFalse(getReq.url.contains("key="))
        assertEquals("AQ.TestGeminiKey1234567890", getReq.headers["x-goog-api-key"])

        val models = gemini.getAvailableModels()
        assertEquals(3, models.size)
        assertTrue(models.first { it.id == "gemini-2.5-flash" }.isDeprecated)
        assertFalse(models.first { it.id == "gemini-4-carbon" }.isFreeTierEligible)

        val resp = gemini.generateText(
            AiRequest(AiTaskType.CAPTION, listOf(AiMessage("user", "romantic reel"))),
            modelId = "gemini-3.8-flash",
        )
        assertEquals("Hook: Dec 2026 magic!", resp.text)
        assertEquals(QuotaSource.PROVIDER_REPORTED, resp.usageSource)
        assertEquals(42, resp.inputTokens)
        assertEquals(18, resp.outputTokens)

        val quota = gemini.checkUsage()
        assertEquals(QuotaSource.UNAVAILABLE, quota.source)
        assertTrue(quota.note.contains("Usage unavailable"))
    }

    @Test
    fun geminiVisionSendsInlineDataAndRejectsMalformedResponse() = runBlocking {
        val transport = FakeTransport { req ->
            if (req.method == "POST") AiHttpResponse(200, "not-json{{{") else AiHttpResponse(
                200,
                """{"models":[{"name":"models/gemini-3.6-flash","supportedGenerationMethods":["generateContent"]}]}""",
            )
        }
        val store = InMemoryCredentialStore()
        val gemini = GeminiProvider(store, transport)
        gemini.connect("AIzaTestKey1234567890123")
        try {
            gemini.analyzeImage(
                AiRequest(AiTaskType.REFERENCE_IMAGE_ANALYSIS, listOf(AiMessage("user", "analyze")), consentConfirmed = true),
                AiImageAttachment("image/jpeg", "YWJj", 100, 100, 3),
                "gemini-3.6-flash",
            )
            fail("Expected MALFORMED_RESPONSE")
        } catch (e: AiException) {
            assertEquals(AiErrorKind.MALFORMED_RESPONSE, e.kind)
        }
        val body = transport.requests.last().body.orEmpty()
        assertTrue(body.contains("\"inline_data\""))
        assertTrue(body.contains("\"mime_type\":\"image/jpeg\""))
    }

    @Test
    fun groqParsesRateLimitHeadersAndRetriesWithoutResponseFormatOn400() = runBlocking {
        var postCalls = 0
        val transport = FakeTransport { req ->
            when {
                req.method == "GET" -> AiHttpResponse(
                    200,
                    """{"data":[{"id":"llama-3.3-70b-versatile","context_window":131072},{"id":"whisper-large-v3"}]}""",
                    headers = mapOf("x-ratelimit-remaining-requests" to "28", "x-ratelimit-limit-requests" to "30"),
                )
                req.method == "POST" -> {
                    postCalls++
                    if (postCalls == 1) {
                        AiHttpResponse(400, """{"error":{"message":"response_format is not supported"}}""")
                    } else {
                        AiHttpResponse(
                            200,
                            """{"model":"llama-3.3-70b-versatile","choices":[{"message":{"content":"{\"ok\":true}"}}],"usage":{"prompt_tokens":10,"completion_tokens":5}}""",
                            headers = mapOf("x-ratelimit-remaining-requests" to "27", "x-ratelimit-limit-requests" to "30"),
                        )
                    }
                }
                else -> AiHttpResponse(500, "")
            }
        }
        val groq = OpenAiCompatibleAdapter(ProviderId.GROQ, InMemoryCredentialStore(), transport)
        val status = groq.connect("gsk_TestGroqKey1234567890")
        assertEquals(1, status.availableModels.size) // whisper audio model excluded
        assertEquals(QuotaSource.PROVIDER_REPORTED, status.quota.source)
        assertEquals(28, status.quota.remainingRequests)

        val resp = groq.generateText(
            AiRequest(AiTaskType.TEMPLATE_GENERATION, listOf(AiMessage("user", "make template")), requireJson = true),
            "llama-3.3-70b-versatile",
        )
        assertEquals(2, postCalls)
        assertEquals("{\"ok\":true}", resp.text)
        assertEquals(27, resp.quota?.remainingRequests)
    }

    @Test
    fun groqRejectsVisionOnTextOnlyModel() = runBlocking {
        val transport = FakeTransport {
            AiHttpResponse(200, """{"data":[{"id":"llama-3.1-8b-instant"}]}""")
        }
        val groq = OpenAiCompatibleAdapter(ProviderId.GROQ, InMemoryCredentialStore(), transport)
        groq.connect("gsk_TestGroqKey1234567890")
        try {
            groq.analyzeImage(
                AiRequest(AiTaskType.REFERENCE_IMAGE_ANALYSIS, listOf(AiMessage("user", "look")), consentConfirmed = true),
                AiImageAttachment("image/jpeg", "YWJj", 100, 100, 3),
                "llama-3.1-8b-instant",
            )
            fail("Expected UNSUPPORTED_MODEL")
        } catch (e: AiException) {
            assertEquals(AiErrorKind.UNSUPPORTED_MODEL, e.kind)
        }
    }

    @Test
    fun nvidiaMaps403PermissionDeniedClearly() = runBlocking {
        val transport = FakeTransport {
            AiHttpResponse(403, """{"detail":"Missing Public API Endpoints permission"}""")
        }
        val nvidia = OpenAiCompatibleAdapter(ProviderId.NVIDIA, InMemoryCredentialStore(), transport)
        try {
            nvidia.connect("nvapi-TestNvidiaKey1234567890")
            fail("Expected PERMISSION_DENIED")
        } catch (e: AiException) {
            assertEquals(AiErrorKind.PERMISSION_DENIED, e.kind)
            assertTrue(e.message.contains("Public API Endpoints"))
        }
    }

    @Test
    fun cloudflareUsesAccountIdInSearchAndChatEndpoints() = runBlocking {
        val acct = "0123456789abcdef0123456789abcdef"
        val transport = FakeTransport { req ->
            when {
                req.method == "GET" -> AiHttpResponse(
                    200,
                    """{"result":[{"name":"@cf/meta/llama-3.3-70b-instruct-fp8-fast","task":{"name":"Text Generation"},"description":"Fast LLM"}]}""",
                )
                else -> AiHttpResponse(
                    200,
                    """{"model":"@cf/meta/llama-3.3-70b-instruct-fp8-fast","choices":[{"message":{"content":"Hi from CF"}}]}""",
                )
            }
        }
        val cf = OpenAiCompatibleAdapter(ProviderId.CLOUDFLARE, InMemoryCredentialStore(), transport)
        val status = cf.connect("cf_token_1234567890abcdef", acct)
        assertTrue(transport.requests.first().url.contains("/accounts/$acct/ai/models/search"))
        val resp = cf.generateText(AiRequest(AiTaskType.CHAT, listOf(AiMessage("user", "hi"))), status.selectedModelId!!)
        assertTrue(transport.requests.last().url.contains("/accounts/$acct/ai/v1/chat/completions"))
        assertEquals(QuotaSource.LOCALLY_ESTIMATED, resp.usageSource)
        assertNotNull(resp.estimatedTotalTokens)
    }
}
