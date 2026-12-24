package io.github.artcraftandroid.capcraft.ecosystem

import io.github.artcraftandroid.capcraft.ai.JsonCodec
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EcosystemFoundationTest {
    private fun baseManifest(id: String = "creator.sample-wedding", version: String = "1.0.0") =
        PackageManifest(
            packageId = id,
            name = "Sample Wedding Pack",
            version = version,
            type = PackageType.TEMPLATE,
            creatorId = "creator_1",
            creatorName = "Demo Creator",
            description = "Romantic 9:16 template package",
            minAppVersion = "0.2.0",
            license = "CC-BY-4.0",
            attribution = "Demo Creator",
            categories = listOf("Wedding", "Couple"),
            tags = listOf("romantic", "9:16"),
        )

    @Test
    fun deterministicPackAndSafeExtractRoundTripWithChecksumVerification() {
        val dir = Files.createTempDirectory("ccpkg-ok").toFile()
        try {
            val files = mapOf(
                "template.json" to """{"schema_version":1,"name":"Wedding"}""".encodeToByteArray(),
                "LICENSE.txt" to "CC-BY-4.0".encodeToByteArray(),
            )
            val pkg1 = PackageArchive.pack(baseManifest(), files, dir.resolve("a.ccpkg"))
            val pkg2 = PackageArchive.pack(baseManifest(), files, dir.resolve("b.ccpkg"))
            assertEquals(PackageArchive.sha256Hex(pkg1), PackageArchive.sha256Hex(pkg2))

            val outDir = dir.resolve("extracted")
            val res = PackageArchive.inspectAndExtract(pkg1, extractTo = outDir)
            assertTrue("Expected valid package, got ${res.errors}", res.valid)
            assertEquals(SignatureStatus.UNSIGNED, res.signatureStatus)
            assertTrue(outDir.resolve("template.json").isFile)
            assertTrue(outDir.resolve("manifest.json").isFile)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun rejectsZipSlipPathTraversalAndBackslashes() {
        val dir = Files.createTempDirectory("ccpkg-slip").toFile()
        try {
            val evil = dir.resolve("evil.ccpkg")
            ZipOutputStream(FileOutputStream(evil)).use { zos ->
                zos.putNextEntry(ZipEntry("../escaped.txt"))
                zos.write("boom".encodeToByteArray())
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("sub\\win.json"))
                zos.write("{}".encodeToByteArray())
                zos.closeEntry()
            }
            val res = PackageArchive.inspectAndExtract(evil, extractTo = dir.resolve("out"))
            assertFalse(res.valid)
            assertTrue(res.errors.any { it.contains("traversal") || it.contains("unsafe") })
            assertFalse(dir.resolve("escaped.txt").exists())
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun rejectsExecutableExtensionAndDisguisedElfMagicBytes() {
        val dir = Files.createTempDirectory("ccpkg-exec").toFile()
        try {
            // 1. Disguised ELF bytes inside .png blocked even at pack time.
            val fakeElf = byteArrayOf(0x7F, 'E'.code.toByte(), 'L'.code.toByte(), 'F'.code.toByte(), 2, 1, 1, 0)
            assertTrue(PackageArchive.sniffExecutableBytes(fakeElf) != null)

            // 2. Crafted archive containing .dex and disguised .png rejected on inspect.
            val bad = dir.resolve("malware.ccpkg")
            val manifestJson = JsonCodec.stringify(PackageArchive.encodeManifest(baseManifest()))
            ZipOutputStream(FileOutputStream(bad)).use { zos ->
                zos.putNextEntry(ZipEntry("manifest.json"))
                zos.write(manifestJson.encodeToByteArray())
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("assets/classes.dex"))
                zos.write(byteArrayOf('d'.code.toByte(), 'e'.code.toByte(), 'x'.code.toByte(), '\n'.code.toByte()))
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("thumbnails/cover.png"))
                zos.write(fakeElf)
                zos.closeEntry()
            }
            val res = PackageArchive.inspectAndExtract(bad)
            assertFalse(res.valid)
            assertTrue(res.errors.any { it.contains("forbidden") || it.contains("executable") })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun rejectsDecompressionBombRatioLimit() {
        val dir = Files.createTempDirectory("ccpkg-bomb").toFile()
        try {
            val bomb = dir.resolve("bomb.ccpkg")
            val zeros = ByteArray(2 * 1024 * 1024) // compresses > 100:1
            ZipOutputStream(FileOutputStream(bomb)).use { zos ->
                zos.putNextEntry(ZipEntry("assets/pad.txt"))
                zos.write(zeros)
                zos.closeEntry()
            }
            val res = PackageArchive.inspectAndExtract(
                bomb,
                policy = PackageSecurityPolicy(maxCompressionRatio = 20.0),
            )
            assertFalse(res.valid)
            assertTrue(res.errors.any { it.contains("decompression bomb") })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun detectsTamperedChecksumUndeclaredFileAndDowngrade() {
        val dir = Files.createTempDirectory("ccpkg-tamper").toFile()
        try {
            val tampered = dir.resolve("tampered.ccpkg")
            val realBytes = """{"ok":true}""".encodeToByteArray()
            val goodManifest = baseManifest(version = "1.0.0").copy(
                files = listOf(
                    PackageFileEntry("template.json", PackageArchive.sha256Hex(realBytes), "application/json", realBytes.size.toLong()),
                ),
            )
            ZipOutputStream(FileOutputStream(tampered)).use { zos ->
                zos.putNextEntry(ZipEntry("manifest.json"))
                zos.write(JsonCodec.stringify(PackageArchive.encodeManifest(goodManifest)).encodeToByteArray())
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("template.json"))
                zos.write("""{"ok":false}""".encodeToByteArray()) // tampered!
                zos.closeEntry()
                zos.putNextEntry(ZipEntry("assets/sneaky.txt")) // undeclared!
                zos.write("hidden".encodeToByteArray())
                zos.closeEntry()
            }
            val res = PackageArchive.inspectAndExtract(
                tampered,
                installedVersions = mapOf("creator.sample-wedding" to "2.0.0"),
            )
            assertFalse(res.valid)
            assertTrue(res.errors.any { it.contains("SHA-256 mismatch") })
            assertTrue(res.errors.any { it.contains("undeclared") })
            assertTrue(res.errors.any { it.contains("downgrade") })
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun assetRegistryPersistsSearchesChecksDepsAndProtectsBuiltIns() {
        val dir = Files.createTempDirectory("ccpkg-reg").toFile()
        try {
            val file = dir.resolve("registry.json")
            val reg = AssetRegistry(file)
            assertTrue(reg.get("font.noto-sans-devanagari") != null)
            assertTrue(reg.remove("font.noto-sans-devanagari").isFailure)

            val custom = AssetEntry(
                assetId = "lut.jaipur-gold",
                kind = AssetKind.LUT,
                name = "Jaipur Gold LUT",
                version = "1.2.0",
                source = "local_package",
                license = "CC-BY-4.0",
                dependencies = listOf(PackageDependency("missing.shader", "1.0.0")),
                tags = listOf("hindi", "festival", "warm"),
            )
            assertTrue(reg.register(custom).isSuccess)
            assertEquals(1, reg.findMissingDependencies(custom).size)
            assertTrue(reg.register(custom.copy(version = "1.0.0")).isFailure) // downgrade blocked

            val reloaded = AssetRegistry(file)
            val hits = reloaded.list(kind = AssetKind.LUT, query = "jaipur")
            assertEquals(1, hits.size)
            assertTrue(reloaded.remove("lut.jaipur-gold").isSuccess)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun schemaMigrationUpgradesLegacyTransitionKeyAndCanonicalizes() {
        val legacy = """{"name":"Old","clips":[{"id":"c1","transition":{"id":"concat.dissolve"}}]}"""
        val mig = SchemaMigration.migrateTemplateDocument(legacy)
        assertEquals(0, mig.fromVersion)
        assertEquals(1, mig.toVersion)
        assertTrue(mig.migratedJson.contains("\"transitionIn\""))
        assertFalse(mig.migratedJson.contains("\"transition\":"))
        assertTrue(mig.stepsApplied.any { it.contains("transitionIn") })
    }

    @Test
    fun pluginValidatorAcceptsSampleDeclarativeAndBlocksExecutableOrUnsignedPrivileged() {
        val repoRoot = File(".").canonicalFile
        val weddingSample = repoRoot.resolve("../../../../docs/ecosystem/samples/sample-wedding-pack/plugin.json")
        if (weddingSample.isFile) {
            val report = PluginValidator.validateJson(
                weddingSample.readText(),
                installedAssets = mapOf("font.dm-serif-display" to "1.0.0"),
            )
            assertTrue("Sample wedding plugin invalid: ${report.errors}", report.valid)
            assertEquals(PluginState.AWAITING_CONSENT, report.state)
        }

        val badDex = """
            {
              "plugin_id": "bad.dex.plugin",
              "name": "Evil",
              "version": "1.0.0",
              "developer": "x",
              "plugin_api_version": 1,
              "entry_type": "dex",
              "permissions": ["read_project_metadata"],
              "content_files": ["assets/a.dex"],
              "checksums": {"assets/a.dex": "${"a".repeat(64)}"},
              "license": "MIT"
            }
        """.trimIndent()
        assertFalse(PluginValidator.validateJson(badDex).valid)

        val privUnsigned = """
            {
              "plugin_id": "community.net-plugin",
              "name": "Net",
              "version": "1.0.0",
              "developer": "x",
              "plugin_api_version": 1,
              "entry_type": "metadata_workflow",
              "permissions": ["network_access"],
              "content_files": ["assets/meta.json"],
              "checksums": {"assets/meta.json": "${"b".repeat(64)}"},
              "license": "MIT"
            }
        """.trimIndent()
        val privRes = PluginValidator.validateJson(privUnsigned, signatureStatus = SignatureStatus.UNSIGNED)
        assertFalse(privRes.valid)
        assertTrue(privRes.requiresTrustedSignature)
        assertEquals(PluginState.REJECTED, privRes.state)
    }

    @Test
    fun marketplaceFeaturedRuleRequiresApprovedModerationStatus() {
        val unreviewed = ContentListing(
            contentId = "c1", title = "Draft", version = "1.0.0", creatorId = "u1", creatorName = "A",
            category = "Wedding", description = "", previewPathOrUrl = "", fileSizeBytes = 100L,
            minAppVersion = "0.1.0", dependencies = emptyList(), license = "CC-BY-4.0",
            attribution = "", checksumSha256 = "0".repeat(64),
            moderationStatus = ModerationStatus.PENDING_REVIEW, isFeatured = true,
        )
        assertFalse(unreviewed.canAppearFeatured())
        assertTrue(unreviewed.copy(moderationStatus = ModerationStatus.APPROVED).canAppearFeatured())
        assertEquals(20, MarketplaceCategories.ALL.size)
    }
}
