package io.github.artcraftandroid.capcraft.ecosystem

/**
 * Platform-independent data models for CapCraft Pro's Creator Ecosystem (Android + future desktop).
 */
enum class PackageType(val id: String) {
    TEMPLATE("template"),
    ASSET_PACK("asset_pack"),
    PLUGIN("plugin"),
    LUT_PACK("lut_pack"),
    FONT_PACK("font_pack"),
    STICKER_PACK("sticker_pack"),
    AUDIO_PACK("audio_pack"),
    ;

    companion object {
        fun fromId(id: String?): PackageType? = entries.firstOrNull { it.id == id?.lowercase() }
    }
}

enum class AssetKind(val id: String, val label: String) {
    FONT("font", "Font"),
    STICKER("sticker", "Sticker"),
    GRAPHIC("graphic", "Graphic"),
    LUT("lut", "LUT"),
    TRANSITION("transition", "Transition"),
    EFFECT("effect", "Effect"),
    SOUND_EFFECT("sound_effect", "Sound Effect"),
    MUSIC_PLACEHOLDER("music_placeholder", "Music Placeholder"),
    OVERLAY("overlay", "Overlay"),
    TEMPLATE("template", "Template"),
    PLUGIN("plugin", "Plugin"),
    MODEL("model", "ONNX Model"),
    ;

    companion object {
        fun fromId(id: String?): AssetKind? = entries.firstOrNull { it.id == id?.lowercase() }
    }
}

enum class SignatureStatus(val label: String) {
    VERIFIED("Verified signature"),
    UNSIGNED("Unsigned package"),
    UNTRUSTED_KEY("Signed by unknown key"),
    INVALID("Invalid signature"),
    UNSUPPORTED("Signature algorithm unsupported on this runtime"),
}

data class PackageSignature(
    val algorithm: String,
    val keyId: String,
    val valueBase64: String,
)

data class PackageFileEntry(
    val path: String,
    val sha256: String,
    val mimeType: String,
    val sizeBytes: Long,
)

data class PackageDependency(
    val id: String,
    val minVersion: String = "1.0.0",
)

data class PackageManifest(
    val schemaVersion: Int = 1,
    val packageId: String,
    val name: String,
    val version: String,
    val type: PackageType,
    val creatorId: String,
    val creatorName: String = "",
    val description: String = "",
    val minAppVersion: String = "0.1.0",
    val license: String,
    val attribution: String = "",
    val commercialUseAllowed: Boolean = true,
    val categories: List<String> = emptyList(),
    val tags: List<String> = emptyList(),
    val includesUserMedia: Boolean = false,
    val dependencies: List<PackageDependency> = emptyList(),
    val permissions: List<String> = emptyList(),
    val files: List<PackageFileEntry> = emptyList(),
    val signature: PackageSignature? = null,
)

data class AssetEntry(
    val assetId: String,
    val kind: AssetKind,
    val name: String,
    val version: String,
    val source: String, // "built_in", "user_import", "local_package", "marketplace"
    val license: String,
    val attribution: String = "",
    val commercialUseAllowed: Boolean = true,
    val dependencies: List<PackageDependency> = emptyList(),
    val localPath: String = "",
    val installed: Boolean = true,
    val sizeBytes: Long = 0L,
    val sha256: String = "",
    val minAppVersion: String = "0.1.0",
    val tags: List<String> = emptyList(),
    val builtIn: Boolean = false,
)

enum class ModerationStatus(val id: String) {
    APPROVED("approved"),
    PENDING_REVIEW("pending_review"),
    REJECTED("rejected"),
    TAKEN_DOWN("taken_down"),
    LOCAL_DRAFT("local_draft"),
}

/** Marketplace listing model matching Section 6 requirements (local catalog first, backend ready). */
data class ContentListing(
    val contentId: String,
    val title: String,
    val version: String,
    val creatorId: String,
    val creatorName: String,
    val category: String,
    val description: String,
    val previewPathOrUrl: String,
    val fileSizeBytes: Long,
    val minAppVersion: String,
    val dependencies: List<PackageDependency>,
    val license: String,
    val attribution: String,
    val checksumSha256: String,
    val moderationStatus: ModerationStatus,
    val isFeatured: Boolean = false,
    val isInstalled: Boolean = false,
    val installedVersion: String? = null,
    val localOnly: Boolean = true,
) {
    /** Only reviewed & approved items may ever appear as publicly featured. */
    fun canAppearFeatured(): Boolean = isFeatured && moderationStatus == ModerationStatus.APPROVED
}

/** Initial safe declarative plugin types (no DEX/JAR/native execution). */
enum class PluginEntryType(val id: String) {
    ASSET_PACK("asset_pack"),
    TEMPLATE_HELPER("template_helper"),
    SUPPORTED_EFFECT("supported_effect"),
    IMPORTER_EXTENSION("importer_extension"),
    EXPORTER_EXTENSION("exporter_extension"),
    METADATA_WORKFLOW("metadata_workflow"),
    ;

    companion object {
        fun fromId(id: String?): PluginEntryType? = entries.firstOrNull { it.id == id?.lowercase() }
    }
}

enum class PluginPermission(val id: String, val privileged: Boolean, val description: String) {
    READ_PROJECT_METADATA("read_project_metadata", false, "Read non-media project dimensions, FPS, and clip timing."),
    READ_SELECTED_MEDIA("read_selected_media", false, "Inspect media files explicitly chosen by the user."),
    WRITE_TEMPLATE_DRAFT("write_template_draft", false, "Create new editable template drafts without modifying projects."),
    REGISTER_EFFECT("register_effect", false, "Register declarative filters/LUTs referencing verified engine ops."),
    REGISTER_IMPORTER("register_importer", true, "Add a declarative importer schema for external template formats."),
    REGISTER_EXPORTER("register_exporter", true, "Add a declarative exporter preset configuration."),
    NETWORK_ACCESS("network_access", true, "Request outbound HTTPS access (requires trusted signature and consent)."),
    ;

    companion object {
        fun fromId(id: String?): PluginPermission? = entries.firstOrNull { it.id == id?.lowercase() }
    }
}

enum class PluginState(val label: String) {
    DISCOVERED("Discovered"),
    VALIDATED("Validated"),
    AWAITING_CONSENT("Awaiting Permission Consent"),
    INSTALLED("Installed"),
    ENABLED("Enabled"),
    DISABLED("Disabled"),
    REJECTED("Rejected"),
}

data class PluginManifest(
    val pluginId: String,
    val name: String,
    val version: String,
    val developer: String,
    val description: String,
    val minimumAppVersion: String,
    val pluginApiVersion: Int,
    val entryType: PluginEntryType,
    val permissions: List<PluginPermission>,
    val dependencies: List<PackageDependency>,
    val contentFiles: List<String>,
    val checksums: Map<String, String>,
    val signature: PackageSignature? = null,
    val license: String,
)

/** Simple SemVer comparison (`major.minor.patch[-pre]`) for package/app compatibility checks. */
object SemVer {
    private val regex = Regex("""^(\d+)\.(\d+)\.(\d+)(?:-([0-9A-Za-z.-]+))?$""")

    fun isValid(v: String): Boolean = regex.matches(v.trim())

    fun compare(a: String, b: String): Int {
        val ma = regex.matchEntire(a.trim()) ?: return a.compareTo(b)
        val mb = regex.matchEntire(b.trim()) ?: return a.compareTo(b)
        for (i in 1..3) {
            val diff = ma.groupValues[i].toInt().compareTo(mb.groupValues[i].toInt())
            if (diff != 0) return diff
        }
        val pa = ma.groupValues[4]
        val pb = mb.groupValues[4]
        return when {
            pa.isEmpty() && pb.isEmpty() -> 0
            pa.isEmpty() -> 1
            pb.isEmpty() -> -1
            else -> pa.compareTo(pb)
        }
    }
}

/** Standard Marketplace taxonomy (20 categories incl. Regional & Hindi templates). */
object MarketplaceCategories {
    val ALL: List<String> = listOf(
        "Wedding",
        "Couple",
        "Birthday",
        "Anniversary",
        "Travel",
        "Cinematic",
        "Photo Dump",
        "Gaming",
        "Sports",
        "Business",
        "Product Ads",
        "Fashion",
        "Festivals",
        "Regional & Hindi",
        "Typography",
        "Transitions",
        "LUTs",
        "Stickers",
        "Audio Assets",
        "Plugins",
    )
}
