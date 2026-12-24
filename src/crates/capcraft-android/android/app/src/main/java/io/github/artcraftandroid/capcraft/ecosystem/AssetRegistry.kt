package io.github.artcraftandroid.capcraft.ecosystem

import io.github.artcraftandroid.capcraft.ai.JsonCodec
import io.github.artcraftandroid.capcraft.ai.JsonValue
import java.io.File

/**
 * Unified local Asset Registry indexing fonts, stickers, graphics, LUTs, transitions, effects,
 * sound effects, music placeholders, overlays, templates, plugins, and ONNX models.
 *
 * Platform-independent pure Kotlin backed by [JsonCodec] for future Windows/Linux parity.
 */
class AssetRegistry(
    private val storageFile: File? = null,
    seedBuiltIns: Boolean = true,
) {
    private val lock = Any()
    private val entries = LinkedHashMap<String, AssetEntry>()

    init {
        if (seedBuiltIns) {
            builtInSeedAssets().forEach { entries[it.assetId] = it }
        }
        loadFromDisk()
    }

    fun list(
        kind: AssetKind? = null,
        query: String = "",
        installedOnly: Boolean = false,
        commercialOnly: Boolean = false,
    ): List<AssetEntry> = synchronized(lock) {
        val q = query.trim().lowercase()
        entries.values.filter { e ->
            (kind == null || e.kind == kind) &&
                (!installedOnly || e.installed) &&
                (!commercialOnly || e.commercialUseAllowed) &&
                (q.isEmpty() || e.name.lowercase().contains(q) || e.assetId.lowercase().contains(q) || e.tags.any { it.lowercase().contains(q) })
        }.sortedBy { it.name.lowercase() }
    }

    fun get(assetId: String): AssetEntry? = synchronized(lock) { entries[assetId] }

    /** Registers or updates an asset safely (rejects silent version downgrade unless [allowDowngrade]). */
    fun register(entry: AssetEntry, allowDowngrade: Boolean = false): Result<AssetEntry> = synchronized(lock) {
        if (entry.assetId.isBlank()) {
            return Result.failure(IllegalArgumentException("Asset ID cannot be empty."))
        }
        if (!SemVer.isValid(entry.version)) {
            return Result.failure(IllegalArgumentException("Invalid asset version '${entry.version}'."))
        }
        val existing = entries[entry.assetId]
        if (existing != null && existing.builtIn && !entry.builtIn) {
            return Result.failure(IllegalStateException("Cannot overwrite built-in asset '${entry.assetId}'."))
        }
        if (existing != null && !allowDowngrade && SemVer.compare(entry.version, existing.version) < 0) {
            return Result.failure(
                IllegalStateException("Refusing downgrade of '${entry.assetId}' from ${existing.version} to ${entry.version}."),
            )
        }
        entries[entry.assetId] = entry
        persist()
        Result.success(entry)
    }

    fun remove(assetId: String): Result<Unit> = synchronized(lock) {
        val existing = entries[assetId] ?: return Result.success(Unit)
        if (existing.builtIn) {
            return Result.failure(IllegalStateException("Built-in asset '${existing.name}' cannot be removed."))
        }
        entries.remove(assetId)
        persist()
        Result.success(Unit)
    }

    /** Returns missing or incompatible dependencies for [entry]. */
    fun findMissingDependencies(entry: AssetEntry): List<PackageDependency> = synchronized(lock) {
        entry.dependencies.filter { dep ->
            val found = entries[dep.id]
            found == null || !found.installed || SemVer.compare(found.version, dep.minVersion) < 0
        }
    }

    fun installedVersionMap(): Map<String, String> = synchronized(lock) {
        entries.values.filter { it.installed }.associate { it.assetId to it.version }
    }

    private fun loadFromDisk() {
        val file = storageFile ?: return
        if (!file.isFile) return
        runCatching {
            val root = JsonCodec.parseObject(file.readText())
            root.arr("assets")?.objList().orEmpty().forEach { o ->
                val kind = AssetKind.fromId(o.str("kind")) ?: return@forEach
                val id = o.str("assetId")?.takeIf { it.isNotBlank() } ?: return@forEach
                if (entries[id]?.builtIn == true) return@forEach
                val deps = o.arr("dependencies")?.objList().orEmpty().map { d ->
                    PackageDependency(d.str("id").orEmpty(), d.str("minVersion") ?: "1.0.0")
                }
                entries[id] = AssetEntry(
                    assetId = id,
                    kind = kind,
                    name = o.str("name").orEmpty(),
                    version = o.str("version") ?: "1.0.0",
                    source = o.str("source") ?: "local_package",
                    license = o.str("license") ?: "Unknown",
                    attribution = o.str("attribution").orEmpty(),
                    commercialUseAllowed = o.bool("commercialUseAllowed") ?: true,
                    dependencies = deps,
                    localPath = o.str("localPath").orEmpty(),
                    installed = o.bool("installed") ?: true,
                    sizeBytes = o.long("sizeBytes") ?: 0L,
                    sha256 = o.str("sha256").orEmpty(),
                    minAppVersion = o.str("minAppVersion") ?: "0.1.0",
                    tags = o.arr("tags")?.strList().orEmpty(),
                    builtIn = false,
                )
            }
        }
    }

    private fun persist() {
        val file = storageFile ?: return
        runCatching {
            file.parentFile?.mkdirs()
            val nonBuiltIn = entries.values.filter { !it.builtIn }.sortedBy { it.assetId }
            val json = JsonCodec.objOf(
                "schemaVersion" to JsonCodec.num(1),
                "assets" to JsonCodec.arrOf(
                    nonBuiltIn.map { e ->
                        JsonCodec.objOf(
                            "assetId" to JsonCodec.str(e.assetId),
                            "kind" to JsonCodec.str(e.kind.id),
                            "name" to JsonCodec.str(e.name),
                            "version" to JsonCodec.str(e.version),
                            "source" to JsonCodec.str(e.source),
                            "license" to JsonCodec.str(e.license),
                            "attribution" to JsonCodec.str(e.attribution),
                            "commercialUseAllowed" to JsonCodec.bool(e.commercialUseAllowed),
                            "dependencies" to JsonCodec.arrOf(
                                e.dependencies.map { JsonCodec.objOf("id" to JsonCodec.str(it.id), "minVersion" to JsonCodec.str(it.minVersion)) },
                            ),
                            "localPath" to JsonCodec.str(e.localPath),
                            "installed" to JsonCodec.bool(e.installed),
                            "sizeBytes" to JsonCodec.num(e.sizeBytes),
                            "sha256" to JsonCodec.str(e.sha256),
                            "minAppVersion" to JsonCodec.str(e.minAppVersion),
                            "tags" to JsonCodec.arrOf(e.tags.map(JsonCodec::str)),
                        )
                    },
                ),
            )
            file.writeText(SchemaMigration.stringifyCanonical(json))
        }
    }

    companion object {
        /** Verified built-in assets audited in ECOSYSTEM_AUDIT.md. */
        fun builtInSeedAssets(): List<AssetEntry> = listOf(
            AssetEntry(
                assetId = "tpl.december-2026-romantic",
                kind = AssetKind.TEMPLATE,
                name = "December 2026 Romantic Memories",
                version = "1.0.0",
                source = "built_in",
                license = "AGPL-3.0-or-later",
                attribution = "CapCraft Pro contributors",
                tags = listOf("wedding", "couple", "romantic", "9:16", "24-slots"),
                builtIn = true,
            ),
            AssetEntry(
                assetId = "tpl.cinematic-travel-reel",
                kind = AssetKind.TEMPLATE,
                name = "Cinematic Travel Reel",
                version = "1.0.0",
                source = "built_in",
                license = "AGPL-3.0-or-later",
                attribution = "CapCraft Pro contributors",
                tags = listOf("travel", "cinematic", "16:9", "20-slots"),
                builtIn = true,
            ),
            AssetEntry(
                assetId = "tpl.fast-beat-sync-montage",
                kind = AssetKind.TEMPLATE,
                name = "Fast Beat-Sync Montage",
                version = "1.0.0",
                source = "built_in",
                license = "AGPL-3.0-or-later",
                attribution = "CapCraft Pro contributors",
                tags = listOf("beat-sync", "reels", "9:16", "60fps", "30-slots"),
                builtIn = true,
            ),
            AssetEntry(
                assetId = "tpl.minimal-square-gallery",
                kind = AssetKind.TEMPLATE,
                name = "Minimal Square Gallery",
                version = "1.0.0",
                source = "built_in",
                license = "AGPL-3.0-or-later",
                attribution = "CapCraft Pro contributors",
                tags = listOf("minimal", "1:1", "gallery", "20-slots"),
                builtIn = true,
            ),
            AssetEntry(
                assetId = "font.noto-sans-devanagari",
                kind = AssetKind.FONT,
                name = "Noto Sans Devanagari",
                version = "2.007.0",
                source = "built_in",
                license = "OFL-1.1",
                attribution = "The Noto Project Authors (2022)",
                tags = listOf("hindi", "devanagari", "regional", "fallback"),
                builtIn = true,
            ),
            AssetEntry(
                assetId = "font.dm-serif-display",
                kind = AssetKind.FONT,
                name = "DM Serif Display",
                version = "1.0.0",
                source = "built_in",
                license = "OFL-1.1",
                attribution = "Adobe / Colophon Foundry",
                tags = listOf("serif", "titles", "wedding", "cinematic"),
                builtIn = true,
            ),
            AssetEntry(
                assetId = "model.selfie-segmentation",
                kind = AssetKind.MODEL,
                name = "MediaPipe Selfie Segmentation",
                version = "1.0.0",
                source = "built_in",
                license = "Apache-2.0",
                attribution = "Google / ONNX Community",
                sizeBytes = 462_352L,
                tags = listOf("cutout", "background-removal", "offline", "onnx"),
                builtIn = true,
            ),
            AssetEntry(
                assetId = "trans.blur-dissolve",
                kind = AssetKind.TRANSITION,
                name = "Blur Dissolve",
                version = "1.0.0",
                source = "built_in",
                license = "AGPL-3.0-or-later",
                attribution = "Concat & CapCraft contributors",
                tags = listOf("transition", "soft", "romantic"),
                builtIn = true,
            ),
            AssetEntry(
                assetId = "filter.concat-daydream",
                kind = AssetKind.LUT,
                name = "Daydream",
                version = "1.0.0",
                source = "built_in",
                license = "AGPL-3.0-or-later",
                attribution = "Concat & CapCraft contributors",
                tags = listOf("filter", "warm", "dreamy"),
                builtIn = true,
            ),
        )
    }
}
