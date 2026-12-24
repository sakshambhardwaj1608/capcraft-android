package io.github.artcraftandroid.capcraft.ecosystem

import io.github.artcraftandroid.capcraft.ai.JsonCodec
import io.github.artcraftandroid.capcraft.ai.JsonValue
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.KeyFactory
import java.security.MessageDigest
import java.security.PublicKey
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.TreeMap
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class PackageSecurityPolicy(
    val maxArchiveBytes: Long = 50L * 1024 * 1024,
    val maxEntries: Int = 256,
    val maxSingleFileBytes: Long = 20L * 1024 * 1024,
    val maxTotalUncompressedBytes: Long = 100L * 1024 * 1024,
    val maxCompressionRatio: Double = 20.0,
    val currentAppVersion: String = "0.3.0-beta",
    val allowUnsigned: Boolean = true,
)

data class PackageInspectionResult(
    val valid: Boolean,
    val manifest: PackageManifest? = null,
    val archiveSha256: String = "",
    val signatureStatus: SignatureStatus = SignatureStatus.UNSIGNED,
    val errors: List<String> = emptyList(),
    val warnings: List<String> = emptyList(),
    val extractedDir: File? = null,
)

/**
 * Deterministic packer and hardened validator/extractor for CapCraft Pro `.ccpkg` archives.
 *
 * Defends against:
 * - Path traversal / Zip Slip (`..`, leading `/`, `\`, drive letters, null bytes, canonical escape)
 * - Decompression bombs (never trusts `ZipEntry.size`; enforces byte limits and actual ratio cap)
 * - Executable & script smuggling (extension allowlist + denylist + binary magic-byte sniffing)
 * - Tampered or undeclared files (per-file SHA-256 verification against `manifest.json`)
 * - Silent package downgrades & duplicate ID conflicts
 * - Dishonest signatures (reports real `VERIFIED` / `UNSIGNED` / `UNTRUSTED_KEY` / `INVALID` / `UNSUPPORTED`)
 */
object PackageArchive {
    const val MANIFEST_NAME = "manifest.json"
    private const val FIXED_ZIP_TIME_MS = 1_767_225_600_000L // 2026-01-01T00:00:00Z for deterministic archives

    val ALLOWED_EXTENSIONS: Set<String> = setOf(
        "json", "txt", "md", "png", "jpg", "jpeg", "webp", "ttf", "otf", "cube", "mp3", "wav", "ogg", "m4a",
    )

    val BLOCKED_EXTENSIONS: Set<String> = setOf(
        "dex", "jar", "apk", "aab", "so", "dll", "exe", "dylib", "sh", "bat", "cmd", "ps1", "py", "js", "mjs", "wasm", "php", "pl", "rb", "svg", "html", "htm",
    )

    fun mimeForExtension(ext: String): String = when (ext.lowercase()) {
        "json" -> "application/json"
        "txt", "md" -> "text/plain"
        "png" -> "image/png"
        "jpg", "jpeg" -> "image/jpeg"
        "webp" -> "image/webp"
        "ttf" -> "font/ttf"
        "otf" -> "font/otf"
        "cube" -> "text/plain"
        "mp3" -> "audio/mpeg"
        "wav" -> "audio/wav"
        "ogg" -> "audio/ogg"
        "m4a" -> "audio/mp4"
        else -> "application/octet-stream"
    }

    /** Packs a deterministic `.ccpkg` archive with auto-computed SHA-256 checksums for every file. */
    fun pack(
        metadata: PackageManifest,
        filesByRelativePath: Map<String, ByteArray>,
        outputFile: File,
        userConfirmedIncludeMedia: Boolean = false,
    ): File {
        require(!metadata.includesUserMedia || userConfirmedIncludeMedia) {
            "Refusing to pack user media without explicit user consent."
        }
        val sorted = TreeMap<String, ByteArray>()
        val entries = mutableListOf<PackageFileEntry>()

        for ((rawPath, bytes) in filesByRelativePath) {
            val cleanPath = validateRelativePath(rawPath)
                ?: throw IllegalArgumentException("Invalid archive path: '$rawPath'.")
            require(cleanPath != MANIFEST_NAME) { "'$MANIFEST_NAME' is generated automatically." }
            val ext = cleanPath.substringAfterLast('.', "").lowercase()
            require(ext in ALLOWED_EXTENSIONS && ext !in BLOCKED_EXTENSIONS) {
                "Extension '.$ext' is not permitted in .ccpkg archives ($cleanPath)."
            }
            sniffExecutableBytes(bytes)?.let { reason ->
                throw IllegalArgumentException("Blocked executable/script payload in '$cleanPath': $reason.")
            }
            sorted[cleanPath] = bytes
            entries += PackageFileEntry(
                path = cleanPath,
                sha256 = sha256Hex(bytes),
                mimeType = mimeForExtension(ext),
                sizeBytes = bytes.size.toLong(),
            )
        }

        val finalManifest = metadata.copy(
            schemaVersion = 1,
            files = entries.sortedBy { it.path },
        )
        val manifestBytes = SchemaMigration.stringifyCanonical(encodeManifest(finalManifest)).encodeToByteArray()

        outputFile.parentFile?.mkdirs()
        ZipOutputStream(FileOutputStream(outputFile)).use { zos ->
            writeZipEntry(zos, MANIFEST_NAME, manifestBytes)
            for ((path, bytes) in sorted) {
                writeZipEntry(zos, path, bytes)
            }
        }
        return outputFile
    }

    /**
     * Inspects, validates, and (if [extractTo] is provided and validation succeeds) atomically
     * extracts a `.ccpkg` archive into a fresh directory.
     */
    fun inspectAndExtract(
        archiveFile: File,
        extractTo: File? = null,
        policy: PackageSecurityPolicy = PackageSecurityPolicy(),
        installedVersions: Map<String, String> = emptyMap(),
        trustedPublicKeys: Map<String, ByteArray> = emptyMap(),
    ): PackageInspectionResult {
        val errors = mutableListOf<String>()
        val warnings = mutableListOf<String>()

        if (!archiveFile.isFile) {
            return PackageInspectionResult(false, errors = listOf("Package file does not exist."))
        }
        val archiveBytesLen = archiveFile.length()
        if (archiveBytesLen <= 0L) {
            return PackageInspectionResult(false, errors = listOf("Package archive is empty."))
        }
        if (archiveBytesLen > policy.maxArchiveBytes) {
            return PackageInspectionResult(
                false,
                errors = listOf("Archive exceeds max allowed size (${policy.maxArchiveBytes / (1024 * 1024)} MB)."),
            )
        }

        val archiveHash = sha256Hex(archiveFile)
        val stagingDir = File(
            extractTo?.parentFile ?: archiveFile.parentFile ?: File("."),
            ".ccpkg-stage-${System.nanoTime()}",
        )
        val actualHashes = TreeMap<String, String>()
        val actualSizes = TreeMap<String, Long>()
        var manifestRaw: String? = null
        var entryCount = 0
        var totalUncompressed = 0L

        try {
            stagingDir.mkdirs()
            val stagingCanonical = stagingDir.canonicalPath + File.separator

            ZipInputStream(BufferedInputStream(FileInputStream(archiveFile))).use { zis ->
                val buffer = ByteArray(16 * 1024)
                while (true) {
                    val entry = zis.nextEntry ?: break
                    entryCount++
                    if (entryCount > policy.maxEntries) {
                        errors += "Archive has too many entries (max ${policy.maxEntries})."
                        break
                    }
                    val rawName = entry.name
                    if (entry.isDirectory) {
                        if (validateRelativePath(rawName.trimEnd('/')) == null && rawName != "/") {
                            errors += "Invalid directory path '$rawName' (path traversal rejected)."
                        }
                        zis.closeEntry()
                        continue
                    }

                    val cleanPath = validateRelativePath(rawName)
                    if (cleanPath == null) {
                        errors += "Rejected unsafe path '$rawName' (possible Zip Slip / traversal)."
                        zis.closeEntry()
                        continue
                    }
                    if (actualHashes.containsKey(cleanPath) || (cleanPath == MANIFEST_NAME && manifestRaw != null)) {
                        errors += "Duplicate archive entry '$cleanPath'."
                        zis.closeEntry()
                        continue
                    }
                    val ext = cleanPath.substringAfterLast('.', "").lowercase()
                    if (ext in BLOCKED_EXTENSIONS || ext !in ALLOWED_EXTENSIONS) {
                        errors += "Rejected forbidden file extension in '$cleanPath'."
                        zis.closeEntry()
                        continue
                    }

                    val target = File(stagingDir, cleanPath)
                    if (!target.canonicalPath.startsWith(stagingCanonical)) {
                        errors += "Canonical path escape detected for '$cleanPath'."
                        zis.closeEntry()
                        continue
                    }
                    target.parentFile?.mkdirs()

                    val digest = MessageDigest.getInstance("SHA-256")
                    var fileBytes = 0L
                    val head = ByteArray(16)
                    var headLen = 0

                    FileOutputStream(target).use { fos ->
                        while (true) {
                            val n = zis.read(buffer)
                            if (n <= 0) break
                            if (headLen < head.size) {
                                val copy = minOf(n, head.size - headLen)
                                System.arraycopy(buffer, 0, head, headLen, copy)
                                headLen += copy
                            }
                            fileBytes += n
                            totalUncompressed += n
                            if (fileBytes > policy.maxSingleFileBytes) {
                                errors += "File '$cleanPath' exceeds single-file cap (${policy.maxSingleFileBytes / (1024 * 1024)} MB)."
                                break
                            }
                            if (totalUncompressed > policy.maxTotalUncompressedBytes) {
                                errors += "Archive exceeded max uncompressed size (${policy.maxTotalUncompressedBytes / (1024 * 1024)} MB)."
                                break
                            }
                            val ratio = totalUncompressed.toDouble() / archiveBytesLen.coerceAtLeast(1L).toDouble()
                            if (totalUncompressed > 1024 * 1024 && ratio > policy.maxCompressionRatio) {
                                errors += "Archive rejected as potential decompression bomb (ratio ${"%.1f".format(ratio)}:1 > ${policy.maxCompressionRatio}:1)."
                                break
                            }
                            digest.update(buffer, 0, n)
                            fos.write(buffer, 0, n)
                        }
                    }
                    zis.closeEntry()
                    if (errors.isNotEmpty() && totalUncompressed > policy.maxTotalUncompressedBytes) break

                    sniffExecutableBytes(head.copyOf(headLen))?.let { reason ->
                        errors += "Blocked executable content inside '$cleanPath' ($reason)."
                        target.delete()
                        continue
                    }

                    val hashHex = digest.digest().toHex()
                    if (cleanPath == MANIFEST_NAME) {
                        if (fileBytes > 256 * 1024) {
                            errors += "manifest.json is unreasonably large."
                        } else {
                            manifestRaw = target.readText()
                        }
                    } else {
                        actualHashes[cleanPath] = hashHex
                        actualSizes[cleanPath] = fileBytes
                    }
                }
            }

            val manifestText = manifestRaw ?: run {
                errors += "Archive is missing required '$MANIFEST_NAME'."
                return cleanupAndFail(stagingDir, archiveHash, errors, warnings)
            }

            val manifest = runCatching { decodeManifest(manifestText) }.getOrElse {
                errors += "Invalid manifest.json: ${it.message}"
                return cleanupAndFail(stagingDir, archiveHash, errors, warnings)
            }

            if (manifest.schemaVersion != 1) {
                errors += "Unsupported manifest schemaVersion '${manifest.schemaVersion}' (expected 1)."
            }
            if (!Regex("^[a-z0-9][a-z0-9._-]{2,63}$").matches(manifest.packageId)) {
                errors += "Invalid packageId '${manifest.packageId}'."
            }
            if (!SemVer.isValid(manifest.version)) {
                errors += "Invalid package semver '${manifest.version}'."
            }
            if (manifest.license.isBlank()) {
                errors += "Manifest must declare a license."
            }
            if (SemVer.compare(policy.currentAppVersion, manifest.minAppVersion) < 0) {
                errors += "Package requires CapCraft Pro >= ${manifest.minAppVersion} (current: ${policy.currentAppVersion})."
            }

            // Duplicate / downgrade conflict check.
            installedVersions[manifest.packageId]?.let { existingVer ->
                val cmp = SemVer.compare(manifest.version, existingVer)
                when {
                    cmp == 0 -> warnings += "Package '${manifest.packageId}' v$existingVer is already installed."
                    cmp < 0 -> errors += "Refusing downgrade of '${manifest.packageId}' from $existingVer to ${manifest.version}."
                }
            }

            // Per-file checksum & undeclared file check.
            val declaredPaths = manifest.files.map { it.path }.toSet()
            for (entry in manifest.files) {
                val actualHash = actualHashes[entry.path]
                if (actualHash == null) {
                    errors += "Declared file missing from archive: '${entry.path}'."
                } else if (!actualHash.equals(entry.sha256, ignoreCase = true)) {
                    errors += "SHA-256 mismatch for '${entry.path}' (tampered or corrupted file)."
                }
                val actualSize = actualSizes[entry.path]
                if (actualSize != null && entry.sizeBytes >= 0L && actualSize != entry.sizeBytes) {
                    errors += "Size mismatch for '${entry.path}' (declared ${entry.sizeBytes}, actual $actualSize)."
                }
            }
            for (actualPath in actualHashes.keys) {
                if (actualPath !in declaredPaths) {
                    errors += "Archive contains undeclared file '$actualPath'."
                }
            }

            // Honest signature verification.
            val sigStatus = verifyManifestSignature(manifest, trustedPublicKeys)
            when (sigStatus) {
                SignatureStatus.INVALID -> errors += "Package signature verification failed."
                SignatureStatus.UNSIGNED -> {
                    if (!policy.allowUnsigned) {
                        errors += "Unsigned packages are not permitted by policy."
                    } else {
                        warnings += "Package is unsigned — verify creator source before trusting."
                    }
                }
                SignatureStatus.UNTRUSTED_KEY -> warnings += "Signed with key '${manifest.signature?.keyId}' not in trusted keystore."
                SignatureStatus.UNSUPPORTED -> warnings += "Signature algorithm '${manifest.signature?.algorithm}' unsupported on this runtime."
                SignatureStatus.VERIFIED -> Unit
            }

            if (errors.isNotEmpty()) {
                return cleanupAndFail(stagingDir, archiveHash, errors, warnings, manifest, sigStatus)
            }

            val finalDir = if (extractTo != null) {
                extractTo.deleteRecursively()
                if (!stagingDir.renameTo(extractTo)) {
                    stagingDir.copyRecursively(extractTo, overwrite = true)
                    stagingDir.deleteRecursively()
                }
                extractTo
            } else {
                stagingDir.deleteRecursively()
                null
            }

            return PackageInspectionResult(
                valid = true,
                manifest = manifest,
                archiveSha256 = archiveHash,
                signatureStatus = sigStatus,
                warnings = warnings.distinct(),
                extractedDir = finalDir,
            )
        } catch (e: Exception) {
            errors += "Malformed or unreadable archive: ${e.message}"
            return cleanupAndFail(stagingDir, archiveHash, errors, warnings)
        }
    }

    /** Computes canonical payload bytes signed for `manifest.json` (excludes the signature field). */
    fun canonicalSigningPayload(manifest: PackageManifest): ByteArray =
        SchemaMigration.stringifyCanonical(encodeManifest(manifest.copy(signature = null))).encodeToByteArray()

    fun verifyManifestSignature(
        manifest: PackageManifest,
        trustedPublicKeys: Map<String, ByteArray>,
    ): SignatureStatus {
        val sig = manifest.signature ?: return SignatureStatus.UNSIGNED
        if (!sig.algorithm.equals("Ed25519", ignoreCase = true)) {
            return SignatureStatus.UNSUPPORTED
        }
        val pubBytes = trustedPublicKeys[sig.keyId] ?: return SignatureStatus.UNTRUSTED_KEY
        return runCatching {
            val kf = KeyFactory.getInstance("Ed25519")
            val pubKey: PublicKey = kf.generatePublic(X509EncodedKeySpec(pubBytes))
            val verifier = Signature.getInstance("Ed25519")
            verifier.initVerify(pubKey)
            verifier.update(canonicalSigningPayload(manifest))
            val rawSig = Base64.getDecoder().decode(sig.valueBase64)
            if (verifier.verify(rawSig)) SignatureStatus.VERIFIED else SignatureStatus.INVALID
        }.getOrElse { e ->
            if (e is java.security.NoSuchAlgorithmException) SignatureStatus.UNSUPPORTED else SignatureStatus.INVALID
        }
    }

    fun validateRelativePath(raw: String): String? {
        if (raw.isBlank() || raw.contains('\u0000') || raw.contains('\\')) return null
        if (raw.startsWith('/') || Regex("^[A-Za-z]:").containsMatchIn(raw)) return null
        val segments = raw.split('/')
        if (segments.any { it.isEmpty() || it == "." || it == ".." }) return null
        return segments.joinToString("/")
    }

    /** Detects disguised native binaries, DEX bytecode, PE executables, or shell shebangs. */
    fun sniffExecutableBytes(head: ByteArray): String? {
        if (head.size >= 4 && head[0] == 0x7F.toByte() && head[1] == 'E'.code.toByte() && head[2] == 'L'.code.toByte() && head[3] == 'F'.code.toByte()) {
            return "ELF binary signature"
        }
        if (head.size >= 4 && head[0] == 'd'.code.toByte() && head[1] == 'e'.code.toByte() && head[2] == 'x'.code.toByte() && head[3] == '\n'.code.toByte()) {
            return "Android DEX bytecode signature"
        }
        if (head.size >= 2 && head[0] == 'M'.code.toByte() && head[1] == 'Z'.code.toByte()) {
            return "Windows PE executable signature"
        }
        if (head.size >= 4) {
            val magic = ((head[0].toInt() and 0xFF) shl 24) or
                ((head[1].toInt() and 0xFF) shl 16) or
                ((head[2].toInt() and 0xFF) shl 8) or
                (head[3].toInt() and 0xFF)
            if (magic == 0xFEEDFACE.toInt() || magic == 0xFEEDFACF.toInt() || magic == 0xCAFEBABE.toInt()) {
                return "Mach-O / Java class binary signature"
            }
        }
        if (head.size >= 2 && head[0] == '#'.code.toByte() && head[1] == '!'.code.toByte()) {
            return "Unix script shebang"
        }
        return null
    }

    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).toHex()

    fun sha256Hex(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { fis ->
            val buf = ByteArray(16 * 1024)
            while (true) {
                val n = fis.read(buf)
                if (n <= 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().toHex()
    }

    fun encodeManifest(m: PackageManifest): JsonValue.Obj = JsonCodec.objOf(
        "schemaVersion" to JsonCodec.num(m.schemaVersion),
        "packageId" to JsonCodec.str(m.packageId),
        "name" to JsonCodec.str(m.name),
        "version" to JsonCodec.str(m.version),
        "type" to JsonCodec.str(m.type.id),
        "creatorId" to JsonCodec.str(m.creatorId),
        "creatorName" to JsonCodec.str(m.creatorName),
        "description" to JsonCodec.str(m.description),
        "minAppVersion" to JsonCodec.str(m.minAppVersion),
        "license" to JsonCodec.str(m.license),
        "attribution" to JsonCodec.str(m.attribution),
        "commercialUseAllowed" to JsonCodec.bool(m.commercialUseAllowed),
        "categories" to JsonCodec.arrOf(m.categories.sorted().map(JsonCodec::str)),
        "tags" to JsonCodec.arrOf(m.tags.sorted().map(JsonCodec::str)),
        "includesUserMedia" to JsonCodec.bool(m.includesUserMedia),
        "dependencies" to JsonCodec.arrOf(
            m.dependencies.sortedBy { it.id }.map {
                JsonCodec.objOf("id" to JsonCodec.str(it.id), "minVersion" to JsonCodec.str(it.minVersion))
            },
        ),
        "permissions" to JsonCodec.arrOf(m.permissions.sorted().map(JsonCodec::str)),
        "files" to JsonCodec.arrOf(
            m.files.sortedBy { it.path }.map {
                JsonCodec.objOf(
                    "path" to JsonCodec.str(it.path),
                    "sha256" to JsonCodec.str(it.sha256),
                    "mimeType" to JsonCodec.str(it.mimeType),
                    "sizeBytes" to JsonCodec.num(it.sizeBytes),
                )
            },
        ),
        "signature" to m.signature?.let { s ->
            JsonCodec.objOf(
                "algorithm" to JsonCodec.str(s.algorithm),
                "keyId" to JsonCodec.str(s.keyId),
                "valueBase64" to JsonCodec.str(s.valueBase64),
            )
        },
    )

    fun decodeManifest(raw: String): PackageManifest {
        val o = JsonCodec.parseObject(raw)
        val type = PackageType.fromId(o.str("type"))
            ?: throw IllegalArgumentException("Unknown package type '${o.str("type")}'.")
        val files = o.arr("files")?.objList().orEmpty().map { f ->
            PackageFileEntry(
                path = f.str("path").orEmpty(),
                sha256 = f.str("sha256").orEmpty(),
                mimeType = f.str("mimeType").orEmpty(),
                sizeBytes = f.long("sizeBytes") ?: -1L,
            )
        }
        val deps = o.arr("dependencies")?.objList().orEmpty().map { d ->
            PackageDependency(
                id = d.str("id").orEmpty(),
                minVersion = d.str("minVersion") ?: "1.0.0",
            )
        }
        val sig = o.obj("signature")?.let { s ->
            PackageSignature(
                algorithm = s.str("algorithm").orEmpty(),
                keyId = s.str("keyId").orEmpty(),
                valueBase64 = s.str("valueBase64").orEmpty(),
            )
        }
        return PackageManifest(
            schemaVersion = o.int("schemaVersion") ?: 0,
            packageId = o.str("packageId").orEmpty(),
            name = o.str("name").orEmpty(),
            version = o.str("version").orEmpty(),
            type = type,
            creatorId = o.str("creatorId").orEmpty(),
            creatorName = o.str("creatorName").orEmpty(),
            description = o.str("description").orEmpty(),
            minAppVersion = o.str("minAppVersion") ?: "0.1.0",
            license = o.str("license").orEmpty(),
            attribution = o.str("attribution").orEmpty(),
            commercialUseAllowed = o.bool("commercialUseAllowed") ?: true,
            categories = o.arr("categories")?.strList().orEmpty(),
            tags = o.arr("tags")?.strList().orEmpty(),
            includesUserMedia = o.bool("includesUserMedia") ?: false,
            dependencies = deps,
            permissions = o.arr("permissions")?.strList().orEmpty(),
            files = files,
            signature = sig,
        )
    }

    private fun writeZipEntry(zos: ZipOutputStream, name: String, data: ByteArray) {
        val entry = ZipEntry(name).apply { time = FIXED_ZIP_TIME_MS }
        zos.putNextEntry(entry)
        zos.write(data)
        zos.closeEntry()
    }

    private fun cleanupAndFail(
        stagingDir: File,
        archiveHash: String,
        errors: List<String>,
        warnings: List<String>,
        manifest: PackageManifest? = null,
        sigStatus: SignatureStatus = SignatureStatus.UNSIGNED,
    ): PackageInspectionResult {
        runCatching { stagingDir.deleteRecursively() }
        return PackageInspectionResult(
            valid = false,
            manifest = manifest,
            archiveSha256 = archiveHash,
            signatureStatus = sigStatus,
            errors = errors.distinct(),
            warnings = warnings.distinct(),
        )
    }

    private fun ByteArray.toHex(): String = buildString(size * 2) {
        val hex = "0123456789abcdef"
        for (b in this@toHex) {
            val v = b.toInt() and 0xFF
            append(hex[v ushr 4])
            append(hex[v and 0x0F])
        }
    }
}
