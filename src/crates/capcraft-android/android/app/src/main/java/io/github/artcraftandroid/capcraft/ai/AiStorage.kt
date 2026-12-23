package io.github.artcraftandroid.capcraft.ai

import java.io.File
import java.util.UUID

data class AiUsageSnapshot(
    val cloudAiEnabled: Boolean = true,
    val preferredProvider: ProviderId = ProviderId.GROQ,
    val manualProviderOverride: ProviderId? = null,
    val fallbackOrder: List<ProviderId> = listOf(
        ProviderId.GEMINI,
        ProviderId.GROQ,
        ProviderId.NVIDIA,
        ProviderId.CLOUDFLARE,
    ),
    val statsByProvider: Map<ProviderId, ProviderUsageStats> =
        ProviderId.entries.associateWith { ProviderUsageStats(it) },
    val errorHistory: List<AiErrorEvent> = emptyList(),
    val fallbackHistory: List<AiFallbackEvent> = emptyList(),
)

/**
 * Pure-Kotlin persistent tracker for AI usage metrics, error/fallback history, and Cloud AI routing
 * preferences. Uses [JsonCodec] so it works identically on Android and in JVM unit tests.
 */
class AiUsageTracker(
    private val storageFile: File? = null,
    private val clock: Clock = Clock { System.currentTimeMillis() },
) : UsageRecorder {
    private val lock = Any()
    private var state: AiUsageSnapshot = loadFromDisk()

    fun snapshot(): AiUsageSnapshot = synchronized(lock) { state }

    fun toRouterConfig(): RouterConfig = synchronized(lock) {
        RouterConfig(
            cloudAiEnabled = state.cloudAiEnabled,
            preferredProvider = state.preferredProvider,
            fallbackOrder = state.fallbackOrder,
            manualProviderOverride = state.manualProviderOverride,
        )
    }

    fun setCloudAiEnabled(enabled: Boolean) = synchronized(lock) {
        state = state.copy(cloudAiEnabled = enabled)
        persist()
    }

    fun setPreferredProvider(providerId: ProviderId) = synchronized(lock) {
        state = state.copy(preferredProvider = providerId)
        persist()
    }

    fun setManualOverride(providerId: ProviderId?) = synchronized(lock) {
        state = state.copy(manualProviderOverride = providerId)
        persist()
    }

    fun setFallbackOrder(order: List<ProviderId>) = synchronized(lock) {
        val normalized = LinkedHashSet(order)
        ProviderId.entries.forEach { normalized += it }
        state = state.copy(fallbackOrder = normalized.toList())
        persist()
    }

    override fun recordSuccess(response: AiResponse, task: AiTaskType) = synchronized(lock) {
        val prev = state.statsByProvider[response.providerId] ?: ProviderUsageStats(response.providerId)
        val reportedTok = if (response.usageSource == QuotaSource.PROVIDER_REPORTED) {
            ((response.inputTokens ?: 0) + (response.outputTokens ?: 0)).toLong()
        } else {
            0L
        }
        val estTok = if (response.usageSource == QuotaSource.LOCALLY_ESTIMATED) {
            response.estimatedTotalTokens.toLong()
        } else {
            0L
        }
        val updated = prev.copy(
            requestCount = prev.requestCount + 1,
            successCount = prev.successCount + 1,
            providerReportedTokens = prev.providerReportedTokens + reportedTok,
            locallyEstimatedTokens = prev.locallyEstimatedTokens + estTok,
            lastRequestAtMs = clock.nowMs(),
            lastStatus = "OK (${response.latencyMs} ms)",
            lastModelId = response.modelId,
            latestQuota = response.quota ?: prev.latestQuota,
        )
        state = state.copy(statsByProvider = state.statsByProvider + (response.providerId to updated))
        persist()
    }

    override fun recordFailure(providerId: ProviderId?, task: AiTaskType, error: AiException) = synchronized(lock) {
        val now = clock.nowMs()
        val updatedStats = if (providerId != null) {
            val prev = state.statsByProvider[providerId] ?: ProviderUsageStats(providerId)
            val next = prev.copy(
                requestCount = prev.requestCount + 1,
                failureCount = prev.failureCount + 1,
                lastRequestAtMs = now,
                lastStatus = "Error: ${error.kind.label}",
            )
            state.statsByProvider + (providerId to next)
        } else {
            state.statsByProvider
        }
        val event = AiErrorEvent(
            timestampMs = now,
            providerId = providerId?.id,
            taskId = task.id,
            kind = error.kind.label,
            message = error.message.take(220),
        )
        state = state.copy(
            statsByProvider = updatedStats,
            errorHistory = (listOf(event) + state.errorHistory).take(MAX_HISTORY),
        )
        persist()
    }

    override fun recordFallback(from: ProviderId, to: ProviderId, task: AiTaskType, reason: String) = synchronized(lock) {
        val event = AiFallbackEvent(
            timestampMs = clock.nowMs(),
            fromProvider = from.shortName,
            toProvider = to.shortName,
            taskId = task.id,
            reason = reason.take(120),
        )
        state = state.copy(
            fallbackHistory = (listOf(event) + state.fallbackHistory).take(MAX_HISTORY),
        )
        persist()
    }

    fun clearHistoryAndStats() = synchronized(lock) {
        state = state.copy(
            statsByProvider = ProviderId.entries.associateWith { ProviderUsageStats(it) },
            errorHistory = emptyList(),
            fallbackHistory = emptyList(),
        )
        persist()
    }

    private fun loadFromDisk(): AiUsageSnapshot {
        val file = storageFile ?: return AiUsageSnapshot()
        if (!file.isFile) return AiUsageSnapshot()
        return runCatching {
            val root = JsonCodec.parseObject(file.readText())
            val enabled = root.bool("cloudAiEnabled") ?: true
            val pref = ProviderId.fromId(root.str("preferredProvider")) ?: ProviderId.GROQ
            val manual = ProviderId.fromId(root.str("manualProviderOverride"))
            val fb = root.arr("fallbackOrder")?.strList()?.mapNotNull(ProviderId::fromId).orEmpty()
                .let { list ->
                    val s = LinkedHashSet(list)
                    ProviderId.entries.forEach { s += it }
                    s.toList()
                }
            val statsObj = root.obj("stats")
            val stats = ProviderId.entries.associateWith { pid ->
                val o = statsObj?.obj(pid.id)
                if (o == null) {
                    ProviderUsageStats(pid)
                } else {
                    ProviderUsageStats(
                        providerId = pid,
                        requestCount = o.int("requestCount") ?: 0,
                        successCount = o.int("successCount") ?: 0,
                        failureCount = o.int("failureCount") ?: 0,
                        providerReportedTokens = o.long("providerReportedTokens") ?: 0L,
                        locallyEstimatedTokens = o.long("locallyEstimatedTokens") ?: 0L,
                        lastRequestAtMs = o.long("lastRequestAtMs") ?: 0L,
                        lastStatus = o.str("lastStatus") ?: "No requests yet",
                        lastModelId = o.str("lastModelId").orEmpty(),
                    )
                }
            }
            val errors = root.arr("errorHistory")?.objList().orEmpty().map { o ->
                AiErrorEvent(
                    timestampMs = o.long("ts") ?: 0L,
                    providerId = o.str("providerId"),
                    taskId = o.str("taskId").orEmpty(),
                    kind = o.str("kind").orEmpty(),
                    message = o.str("message").orEmpty(),
                )
            }
            val fallbacks = root.arr("fallbackHistory")?.objList().orEmpty().map { o ->
                AiFallbackEvent(
                    timestampMs = o.long("ts") ?: 0L,
                    fromProvider = o.str("from").orEmpty(),
                    toProvider = o.str("to").orEmpty(),
                    taskId = o.str("taskId").orEmpty(),
                    reason = o.str("reason").orEmpty(),
                )
            }
            AiUsageSnapshot(
                cloudAiEnabled = enabled,
                preferredProvider = pref,
                manualProviderOverride = manual,
                fallbackOrder = fb,
                statsByProvider = stats,
                errorHistory = errors.take(MAX_HISTORY),
                fallbackHistory = fallbacks.take(MAX_HISTORY),
            )
        }.getOrDefault(AiUsageSnapshot())
    }

    private fun persist() {
        val file = storageFile ?: return
        runCatching {
            file.parentFile?.mkdirs()
            val statsJson = LinkedHashMap<String, JsonValue>()
            state.statsByProvider.forEach { (pid, s) ->
                statsJson[pid.id] = JsonCodec.objOf(
                    "requestCount" to JsonCodec.num(s.requestCount),
                    "successCount" to JsonCodec.num(s.successCount),
                    "failureCount" to JsonCodec.num(s.failureCount),
                    "providerReportedTokens" to JsonCodec.num(s.providerReportedTokens),
                    "locallyEstimatedTokens" to JsonCodec.num(s.locallyEstimatedTokens),
                    "lastRequestAtMs" to JsonCodec.num(s.lastRequestAtMs),
                    "lastStatus" to JsonCodec.str(s.lastStatus),
                    "lastModelId" to JsonCodec.str(s.lastModelId),
                )
            }
            val errArr = state.errorHistory.map { e ->
                JsonCodec.objOf(
                    "ts" to JsonCodec.num(e.timestampMs),
                    "providerId" to e.providerId?.let(JsonCodec::str),
                    "taskId" to JsonCodec.str(e.taskId),
                    "kind" to JsonCodec.str(e.kind),
                    "message" to JsonCodec.str(e.message),
                )
            }
            val fbArr = state.fallbackHistory.map { f ->
                JsonCodec.objOf(
                    "ts" to JsonCodec.num(f.timestampMs),
                    "from" to JsonCodec.str(f.fromProvider),
                    "to" to JsonCodec.str(f.toProvider),
                    "taskId" to JsonCodec.str(f.taskId),
                    "reason" to JsonCodec.str(f.reason),
                )
            }
            val json = JsonCodec.stringify(
                JsonCodec.objOf(
                    "cloudAiEnabled" to JsonCodec.bool(state.cloudAiEnabled),
                    "preferredProvider" to JsonCodec.str(state.preferredProvider.id),
                    "manualProviderOverride" to state.manualProviderOverride?.id?.let(JsonCodec::str),
                    "fallbackOrder" to JsonCodec.arrOf(state.fallbackOrder.map { JsonCodec.str(it.id) }),
                    "stats" to JsonValue.Obj(statsJson),
                    "errorHistory" to JsonCodec.arrOf(errArr),
                    "fallbackHistory" to JsonCodec.arrOf(fbArr),
                ),
            )
            file.writeText(json)
        }
    }

    private companion object {
        const val MAX_HISTORY = 50
    }
}

/** Persistent store for Saved AI Results (offline browsing, editing, copying, reusing, deletion). */
class AiResultStore(
    private val storageFile: File? = null,
    private val clock: Clock = Clock { System.currentTimeMillis() },
) {
    private val lock = Any()
    private var results: MutableList<SavedAiResult> = loadFromDisk().toMutableList()

    fun list(taskFilter: String? = null, query: String = ""): List<SavedAiResult> = synchronized(lock) {
        val q = query.trim().lowercase()
        results.filter { item ->
            (taskFilter.isNullOrBlank() || item.taskId == taskFilter) &&
                (q.isEmpty() || item.title.lowercase().contains(q) || item.content.lowercase().contains(q) || item.prompt.lowercase().contains(q))
        }
    }

    fun save(
        taskId: String,
        title: String,
        prompt: String,
        content: String,
        languageId: String,
        providerId: String,
        modelId: String,
    ): SavedAiResult = synchronized(lock) {
        val item = SavedAiResult(
            id = UUID.randomUUID().toString(),
            taskId = taskId,
            title = title.trim().ifBlank { AiTaskType.fromId(taskId).title }.take(80),
            prompt = prompt.take(2000),
            content = content,
            languageId = languageId,
            providerId = providerId,
            modelId = modelId,
            createdAtMs = clock.nowMs(),
        )
        results.add(0, item)
        if (results.size > MAX_SAVED) results = results.take(MAX_SAVED).toMutableList()
        persist()
        item
    }

    fun updateContent(id: String, newTitle: String, newContent: String) = synchronized(lock) {
        val idx = results.indexOfFirst { it.id == id }
        if (idx >= 0) {
            val prev = results[idx]
            results[idx] = prev.copy(
                title = newTitle.trim().ifBlank { prev.title }.take(80),
                content = newContent,
            )
            persist()
        }
    }

    fun delete(id: String) = synchronized(lock) {
        if (results.removeAll { it.id == id }) persist()
    }

    fun clearAll() = synchronized(lock) {
        results.clear()
        persist()
    }

    private fun loadFromDisk(): List<SavedAiResult> {
        val file = storageFile ?: return emptyList()
        if (!file.isFile) return emptyList()
        return runCatching {
            val root = JsonCodec.parseObject(file.readText())
            root.arr("items")?.objList().orEmpty().map { o ->
                SavedAiResult(
                    id = o.str("id").orEmpty(),
                    taskId = o.str("taskId").orEmpty(),
                    title = o.str("title").orEmpty(),
                    prompt = o.str("prompt").orEmpty(),
                    content = o.str("content").orEmpty(),
                    languageId = o.str("languageId").orEmpty(),
                    providerId = o.str("providerId").orEmpty(),
                    modelId = o.str("modelId").orEmpty(),
                    createdAtMs = o.long("createdAtMs") ?: 0L,
                )
            }
        }.getOrDefault(emptyList())
    }

    private fun persist() {
        val file = storageFile ?: return
        runCatching {
            file.parentFile?.mkdirs()
            val arr = results.map { r ->
                JsonCodec.objOf(
                    "id" to JsonCodec.str(r.id),
                    "taskId" to JsonCodec.str(r.taskId),
                    "title" to JsonCodec.str(r.title),
                    "prompt" to JsonCodec.str(r.prompt),
                    "content" to JsonCodec.str(r.content),
                    "languageId" to JsonCodec.str(r.languageId),
                    "providerId" to JsonCodec.str(r.providerId),
                    "modelId" to JsonCodec.str(r.modelId),
                    "createdAtMs" to JsonCodec.num(r.createdAtMs),
                )
            }
            file.writeText(JsonCodec.stringify(JsonCodec.objOf("items" to JsonCodec.arrOf(arr))))
        }
    }

    private companion object {
        const val MAX_SAVED = 200
    }
}
