package io.github.artcraftandroid.capcraft.ecosystem

import io.github.artcraftandroid.capcraft.ai.JsonCodec

data class PluginValidationReport(
    val valid: Boolean,
    val manifest: PluginManifest? = null,
    val state: PluginState = PluginState.REJECTED,
    val requiresUserConsent: Boolean = false,
    val requiresTrustedSignature: Boolean = false,
    val missingDependencies: List<PackageDependency> = emptyList(),
    val errors: List<String> = emptyList(),
    val warnings: List<String> = emptyList(),
)

/**
 * Strict validator for CapCraft Pro declarative plugins (API v1).
 *
 * Security invariants:
 * - Only declarative extensions are allowed (`asset_pack`, `template_helper`, `supported_effect`,
 *   `importer_extension`, `exporter_extension`, `metadata_workflow`).
 * - Rejects any executable entry type (`dex`, `jar`, `native`, `so`, `script`, `wasm`).
 * - Enforces explicit permission allowlisting and flags privileged permissions as requiring
 *   both a trusted signature and explicit user consent.
 */
object PluginValidator {
    const val SUPPORTED_PLUGIN_API_VERSION = 1

    fun validateJson(
        rawJson: String,
        currentAppVersion: String = "0.3.0-beta",
        installedAssets: Map<String, String> = emptyMap(),
        signatureStatus: SignatureStatus = SignatureStatus.UNSIGNED,
    ): PluginValidationReport {
        val errors = mutableListOf<String>()
        val warnings = mutableListOf<String>()

        val o = try {
            JsonCodec.parseObject(rawJson)
        } catch (e: Exception) {
            return PluginValidationReport(false, errors = listOf("Invalid plugin.json: ${e.message}"))
        }

        val pluginId = o.str("plugin_id")?.trim().orEmpty()
        if (!Regex("^[a-z0-9][a-z0-9._-]{2,63}$").matches(pluginId)) {
            errors += "Invalid plugin_id '$pluginId' (use lowercase alphanumeric, '.', '_', '-')."
        }
        val name = o.str("name")?.trim().orEmpty()
        if (name.isEmpty()) errors += "Plugin name is required."
        val version = o.str("version")?.trim().orEmpty()
        if (!SemVer.isValid(version)) errors += "Invalid plugin semver '$version'."
        val developer = o.str("developer")?.trim().orEmpty()
        if (developer.isEmpty()) errors += "Developer name is required."
        val license = o.str("license")?.trim().orEmpty()
        if (license.isEmpty()) errors += "Plugin license is required."
        val minApp = o.str("minimum_app_version")?.trim() ?: "0.1.0"
        if (!SemVer.isValid(minApp)) {
            errors += "Invalid minimum_app_version '$minApp'."
        } else if (SemVer.compare(currentAppVersion, minApp) < 0) {
            errors += "Plugin requires CapCraft Pro >= $minApp (current: $currentAppVersion)."
        }

        val apiVersion = o.int("plugin_api_version") ?: 0
        if (apiVersion != SUPPORTED_PLUGIN_API_VERSION) {
            errors += "Unsupported plugin_api_version '$apiVersion' (expected $SUPPORTED_PLUGIN_API_VERSION)."
        }

        val rawEntryType = o.str("entry_type")?.trim().orEmpty()
        val entryType = PluginEntryType.fromId(rawEntryType)
        if (entryType == null) {
            errors += "Rejected entry_type '$rawEntryType' — executable DEX/JAR/native/script plugins are forbidden in API v1."
        }

        val permissions = mutableListOf<PluginPermission>()
        for (rawPerm in o.arr("permissions")?.strList().orEmpty()) {
            val perm = PluginPermission.fromId(rawPerm)
            if (perm == null) {
                errors += "Unknown or forbidden permission '$rawPerm'."
            } else {
                permissions += perm
            }
        }

        val deps = o.arr("dependencies")?.objList().orEmpty().map { d ->
            PackageDependency(d.str("id").orEmpty(), d.str("min_version") ?: d.str("minVersion") ?: "1.0.0")
        }
        val missingDeps = deps.filter { dep ->
            val found = installedAssets[dep.id]
            found == null || SemVer.compare(found, dep.minVersion) < 0
        }
        if (missingDeps.isNotEmpty()) {
            warnings += "Missing dependencies: ${missingDeps.joinToString { "${it.id} >= ${it.minVersion}" }}."
        }

        val contentFiles = o.arr("content_files")?.strList().orEmpty()
        if (contentFiles.isEmpty()) {
            errors += "Declarative plugin must list at least one entry in 'content_files'."
        }
        val checksums = LinkedHashMap<String, String>()
        o.obj("checksums")?.entries?.forEach { (k, v) ->
            val hex = (v as? io.github.artcraftandroid.capcraft.ai.JsonValue.Str)?.value.orEmpty()
            checksums[k] = hex
        }
        for (file in contentFiles) {
            val clean = PackageArchive.validateRelativePath(file)
            if (clean == null) {
                errors += "Unsafe plugin content path '$file'."
                continue
            }
            val ext = clean.substringAfterLast('.', "").lowercase()
            if (ext in PackageArchive.BLOCKED_EXTENSIONS || ext !in PackageArchive.ALLOWED_EXTENSIONS) {
                errors += "Forbidden executable/unsupported file '$file' in plugin."
            }
            val cs = checksums[file]
            if (cs.isNullOrBlank() || !Regex("^[a-fA-F0-9]{64}$").matches(cs)) {
                errors += "Missing or invalid SHA-256 checksum for '$file'."
            }
        }

        val sig = o.obj("signature")?.let { s ->
            PackageSignature(
                algorithm = s.str("algorithm").orEmpty(),
                keyId = s.str("key_id") ?: s.str("keyId").orEmpty(),
                valueBase64 = s.str("value_base64") ?: s.str("valueBase64").orEmpty(),
            )
        }

        val privilegedPerms = permissions.filter { it.privileged }
        val requiresTrustedSig = privilegedPerms.isNotEmpty()
        val requiresConsent = permissions.isNotEmpty()
        if (requiresTrustedSig && signatureStatus != SignatureStatus.VERIFIED) {
            warnings += "Privileged permission(s) (${privilegedPerms.joinToString { it.id }}) require a verified trusted signature before activation."
        }

        if (errors.isNotEmpty() || entryType == null) {
            return PluginValidationReport(
                valid = false,
                state = PluginState.REJECTED,
                requiresUserConsent = requiresConsent,
                requiresTrustedSignature = requiresTrustedSig,
                missingDependencies = missingDeps,
                errors = errors.distinct(),
                warnings = warnings.distinct(),
            )
        }

        val manifest = PluginManifest(
            pluginId = pluginId,
            name = name,
            version = version,
            developer = developer,
            description = o.str("description").orEmpty(),
            minimumAppVersion = minApp,
            pluginApiVersion = apiVersion,
            entryType = entryType,
            permissions = permissions.distinct(),
            dependencies = deps,
            contentFiles = contentFiles,
            checksums = checksums,
            signature = sig,
            license = license,
        )

        val nextState = when {
            requiresTrustedSig && signatureStatus != SignatureStatus.VERIFIED -> PluginState.REJECTED
            requiresConsent -> PluginState.AWAITING_CONSENT
            else -> PluginState.VALIDATED
        }
        val finalErrors = if (requiresTrustedSig && signatureStatus != SignatureStatus.VERIFIED) {
            listOf("Unsigned/untrusted plugin cannot hold privileged permissions: ${privilegedPerms.joinToString { it.id }}.")
        } else {
            emptyList()
        }

        return PluginValidationReport(
            valid = finalErrors.isEmpty(),
            manifest = manifest,
            state = nextState,
            requiresUserConsent = requiresConsent,
            requiresTrustedSignature = requiresTrustedSig,
            missingDependencies = missingDeps,
            errors = finalErrors,
            warnings = warnings.distinct(),
        )
    }
}
