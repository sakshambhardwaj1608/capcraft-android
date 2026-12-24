package io.github.artcraftandroid.capcraft.engine

import io.github.artcraftandroid.capcraft.ai.JsonCodec
import io.github.artcraftandroid.capcraft.ai.JsonValue

/** Parsed semver supporting optional pre-release tag and numeric suffix (`0.9.1-beta`, `1.0.0-rc.2`, `1.0.0`). */
data class AppSemVer(
    val major: Int,
    val minor: Int,
    val patch: Int,
    val preRelease: String? = null,
    val preNumber: Int = 0,
) : Comparable<AppSemVer> {
    override fun compareTo(other: AppSemVer): Int {
        if (major != other.major) return major.compareTo(other.major)
        if (minor != other.minor) return minor.compareTo(other.minor)
        if (patch != other.patch) return patch.compareTo(other.patch)
        // Stable release (preRelease == null) is strictly newer than any pre-release of the same version.
        if (preRelease == null && other.preRelease != null) return 1
        if (preRelease != null && other.preRelease == null) return -1
        if (preRelease == null && other.preRelease == null) return 0
        val labelCmp = preRelease.orEmpty().compareTo(other.preRelease.orEmpty())
        return if (labelCmp != 0) labelCmp else preNumber.compareTo(other.preNumber)
    }

    companion object {
        private val REGEX = Regex("""^v?(\d+)\.(\d+)\.(\d+)(?:-([A-Za-z]+)(?:\.(\d+))?)?$""")

        fun parse(raw: String): AppSemVer? {
            val m = REGEX.matchEntire(raw.trim()) ?: return null
            val major = m.groupValues[1].toIntOrNull() ?: return null
            val minor = m.groupValues[2].toIntOrNull() ?: return null
            val patch = m.groupValues[3].toIntOrNull() ?: return null
            val pre = m.groupValues[4].lowercase().takeIf { it.isNotEmpty() }
            val preNum = if (pre == null) 0 else (m.groupValues[5].toIntOrNull() ?: 1)
            return AppSemVer(major, minor, patch, pre, preNum)
        }
    }
}

/** One downloadable Android release discovered on GitHub Releases. */
data class AvailableUpdate(
    val tagName: String,
    val versionName: String,
    val title: String,
    val releaseNotes: String,
    val htmlUrl: String,
    val apkName: String,
    val apkDownloadUrl: String,
    val apkSizeBytes: Long,
    val checksumsUrl: String?,
    val isPrerelease: Boolean,
)

/**
 * Pure-Kotlin GitHub Releases update checker & SHA-256 manifest parser.
 *
 * Uses `/releases?per_page=15` rather than `/releases/latest` because GitHub's
 * `/releases/latest` endpoint returns 404 when releases are tagged `--prerelease` (`-beta`).
 */
object AppUpdaterLogic {
    const val RELEASES_API_URL =
        "https://api.github.com/repos/sakshambhardwaj1608/capcraft-android/releases?per_page=15"
    const val RELEASES_PAGE_URL =
        "https://github.com/sakshambhardwaj1608/capcraft-android/releases"

    /** Finds the newest release strictly greater than [currentVersionName] that has an ARM64 release APK. */
    fun findNewerRelease(
        releasesJson: String,
        currentVersionName: String,
        abi: String = "arm64-v8a",
    ): AvailableUpdate? {
        val current = AppSemVer.parse(currentVersionName) ?: return null
        val arr = runCatching { JsonCodec.parse(releasesJson) as? JsonValue.Arr }.getOrNull() ?: return null

        var bestVer: AppSemVer? = null
        var bestUpdate: AvailableUpdate? = null

        for (item in arr.objList()) {
            if (item.bool("draft") == true) continue
            val tag = item.str("tag_name") ?: continue
            val ver = AppSemVer.parse(tag) ?: continue
            if (ver <= current) continue

            val assets = item.arr("assets")?.objList().orEmpty()
            val apkAsset = assets.firstOrNull { a ->
                val name = a.str("name").orEmpty()
                name.contains(abi) && name.endsWith("-release.apk")
            } ?: continue
            val apkUrl = apkAsset.str("browser_download_url")?.takeIf { it.startsWith("https://") } ?: continue
            val apkName = apkAsset.str("name") ?: continue
            val apkSize = (apkAsset.num("size") ?: 0.0).toLong().coerceAtLeast(0L)
            val checksumsUrl = assets.firstOrNull { it.str("name") == "SHA256SUMS.txt" }
                ?.str("browser_download_url")
                ?.takeIf { it.startsWith("https://") }

            if (bestVer == null || ver > bestVer) {
                bestVer = ver
                bestUpdate = AvailableUpdate(
                    tagName = tag,
                    versionName = tag.removePrefix("v"),
                    title = item.str("name")?.takeIf { it.isNotBlank() } ?: "CapCraft Pro $tag",
                    releaseNotes = item.str("body").orEmpty().trim().take(600),
                    htmlUrl = item.str("html_url")?.takeIf { it.startsWith("https://") } ?: RELEASES_PAGE_URL,
                    apkName = apkName,
                    apkDownloadUrl = apkUrl,
                    apkSizeBytes = apkSize,
                    checksumsUrl = checksumsUrl,
                    isPrerelease = item.bool("prerelease") == true,
                )
            }
        }
        return bestUpdate
    }

    /** Extracts the lowercase 64-hex SHA-256 digest for [targetFileName] from `SHA256SUMS.txt`. */
    fun parseExpectedSha256(checksumsText: String, targetFileName: String): String? {
        for (line in checksumsText.lineSequence()) {
            val trimmed = line.trim()
            if (trimmed.isEmpty()) continue
            val parts = trimmed.split(Regex("""\s+"""), limit = 2)
            if (parts.size == 2) {
                val hash = parts[0].lowercase()
                val name = parts[1].removePrefix("*").substringAfterLast('/')
                if (name == targetFileName && hash.matches(Regex("^[0-9a-f]{64}$"))) {
                    return hash
                }
            }
        }
        return null
    }
}
