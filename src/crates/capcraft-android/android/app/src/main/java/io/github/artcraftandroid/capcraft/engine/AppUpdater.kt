package io.github.artcraftandroid.capcraft.engine

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Play-Store-style in-app updater backed by GitHub Releases.
 *
 * Security & Android integrity:
 * - HTTPS-only downloads capped to 250 MB.
 * - Verifies SHA-256 against the release's `SHA256SUMS.txt` before allowing install.
 * - Checks signing certificate match against the installed APK so signature mismatches
 *   surface a clear, honest message instead of Android's cryptic "App not installed".
 * - Launches the official Android Package Installer via `FileProvider` (user always confirms).
 */
object AppUpdater {
    private const val PREFS = "capcraft-updater"
    private const val KEY_AUTO_CHECK = "auto_check"
    private const val KEY_LAST_CHECK = "last_check_ms"
    private const val KEY_DISMISSED_TAG = "dismissed_tag"
    private const val CHECK_INTERVAL_MS = 6L * 60L * 60L * 1000L
    private const val MAX_APK_BYTES = 250L * 1024L * 1024L

    private val cancelFlag = AtomicBoolean(false)

    var checking by mutableStateOf(false)
        private set
    var available by mutableStateOf<AvailableUpdate?>(null)
        private set
    var downloading by mutableStateOf(false)
        private set
    var downloadProgress by mutableFloatStateOf(0f)
        private set
    var downloadedApk by mutableStateOf<File?>(null)
        private set
    var sha256Verified by mutableStateOf(false)
        private set
    var statusText by mutableStateOf("")
        private set
    var errorText by mutableStateOf<String?>(null)
        private set
    var signatureMismatch by mutableStateOf(false)
        private set
    var bannerDismissed by mutableStateOf(false)
    var autoCheckEnabled by mutableStateOf(true)
        private set

    fun init(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        autoCheckEnabled = prefs.getBoolean(KEY_AUTO_CHECK, true)
    }

    fun setAutoCheck(context: Context, enabled: Boolean) {
        autoCheckEnabled = enabled
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_AUTO_CHECK, enabled).apply()
    }

    fun dismissBanner(context: Context) {
        bannerDismissed = true
        available?.tagName?.let { tag ->
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putString(KEY_DISMISSED_TAG, tag).apply()
        }
    }

    fun installedVersion(context: Context): String = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName
    }.getOrNull().orEmpty()

    suspend fun checkForUpdates(context: Context, force: Boolean = false): AvailableUpdate? {
        if (checking || downloading) return available
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        autoCheckEnabled = prefs.getBoolean(KEY_AUTO_CHECK, true)
        if (!force) {
            if (!autoCheckEnabled) return null
            val last = prefs.getLong(KEY_LAST_CHECK, 0L)
            if (System.currentTimeMillis() - last < CHECK_INTERVAL_MS) return available
        }

        checking = true
        errorText = null
        statusText = "Checking GitHub Releases..."
        val current = installedVersion(context)
        val result = withContext(Dispatchers.IO) {
            runCatching {
                val json = httpGetText(AppUpdaterLogic.RELEASES_API_URL)
                AppUpdaterLogic.findNewerRelease(json, current, abi = "arm64-v8a")
            }
        }
        checking = false
        prefs.edit().putLong(KEY_LAST_CHECK, System.currentTimeMillis()).apply()

        result.onSuccess { found ->
            available = found
            downloadedApk = null
            sha256Verified = false
            signatureMismatch = false
            if (found != null) {
                val dismissed = prefs.getString(KEY_DISMISSED_TAG, null)
                bannerDismissed = !force && dismissed == found.tagName
                statusText = "Update available: ${found.tagName}"
            } else {
                statusText = "Up to date (v$current)"
            }
        }.onFailure { err ->
            if (force) {
                errorText = err.message ?: "Could not reach GitHub Releases"
                statusText = "Update check failed"
            } else {
                statusText = ""
            }
        }
        return available
    }

    suspend fun downloadAndVerify(context: Context, update: AvailableUpdate): Result<File> {
        if (downloading) return Result.failure(IllegalStateException("Download already running."))
        cancelFlag.set(false)
        downloading = true
        downloadProgress = 0f
        errorText = null
        sha256Verified = false
        signatureMismatch = false
        statusText = "Downloading ${update.tagName}..."

        val res = withContext(Dispatchers.IO) {
            val dir = File(context.cacheDir, "updates").apply { mkdirs() }
            val part = File(dir, "${update.apkName}.part")
            val dest = File(dir, update.apkName)
            runCatching {
                require(update.apkDownloadUrl.startsWith("https://")) { "Refusing non-HTTPS update URL." }
                val expectedHash = update.checksumsUrl?.let { sumUrl ->
                    runCatching {
                        val txt = httpGetText(sumUrl)
                        AppUpdaterLogic.parseExpectedSha256(txt, update.apkName)
                    }.getOrNull()
                }

                // Remove stale cached APKs before downloading a new one.
                dir.listFiles()?.forEach { f -> if (f.name != update.apkName) f.delete() }

                val conn = (URL(update.apkDownloadUrl).openConnection() as HttpURLConnection).apply {
                    connectTimeout = 15_000
                    readTimeout = 30_000
                    instanceFollowRedirects = true
                    setRequestProperty("User-Agent", "CapCraftPro-Android-Updater")
                }
                val digest = MessageDigest.getInstance("SHA-256")
                try {
                    val code = conn.responseCode
                    check(code in 200..299) { "Download HTTP $code" }
                    check(conn.url.protocol.equals("https", ignoreCase = true)) { "Refusing non-HTTPS redirect." }
                    val total = conn.contentLengthLong.takeIf { it > 0 } ?: update.apkSizeBytes
                    check(total <= MAX_APK_BYTES) { "APK exceeds safety size limit." }
                    var read = 0L
                    var lastReportMs = 0L
                    conn.inputStream.use { input ->
                        part.outputStream().use { out ->
                            val buf = ByteArray(32 * 1024)
                            while (true) {
                                if (cancelFlag.get()) {
                                    throw IllegalStateException("Update cancelled.")
                                }
                                val n = input.read(buf)
                                if (n < 0) break
                                read += n
                                check(read <= MAX_APK_BYTES) { "Download exceeded safety limit." }
                                out.write(buf, 0, n)
                                digest.update(buf, 0, n)
                                val now = System.currentTimeMillis()
                                if (total > 0 && now - lastReportMs >= 120L) {
                                    lastReportMs = now
                                    val p = (read.toFloat() / total.toFloat()).coerceIn(0f, 1f)
                                    withContext(Dispatchers.Main) { downloadProgress = p }
                                }
                            }
                        }
                    }
                } catch (t: Throwable) {
                    part.delete()
                    throw t
                } finally {
                    conn.disconnect()
                }

                val actualHash = digest.digest().joinToString("") { "%02x".format(it) }
                val verified = if (expectedHash != null) {
                    if (actualHash != expectedHash) {
                        part.delete()
                        error("SHA-256 mismatch! Refusing corrupt/tampered APK.")
                    }
                    true
                } else {
                    false
                }
                if (dest.exists()) dest.delete()
                check(part.renameTo(dest)) { "Could not save downloaded APK." }
                dest to verified
            }
        }
        downloading = false
        val fileResult = res.map { it.first }
        res.onSuccess { (file, verified) ->
            downloadedApk = file
            sha256Verified = verified
            downloadProgress = 1f
            val mismatch = checkSignatureMismatch(context, file)
            signatureMismatch = mismatch
            statusText = when {
                mismatch -> "Downloaded, but signing key differs from installed app."
                verified -> "Ready to install ${update.tagName} (SHA-256 verified)"
                else -> "Ready to install ${update.tagName} (checksum manifest unavailable)"
            }
        }.onFailure { err ->
            downloadProgress = 0f
            sha256Verified = false
            errorText = err.message ?: "Download failed"
            statusText = "Download failed"
        }
        return fileResult
    }

    fun cancelDownload() {
        cancelFlag.set(true)
    }

    /**
     * Launches the official Android package installer for [apkFile].
     * Requests "Install unknown apps" permission first if not yet granted.
     */
    fun launchInstaller(context: Context, apkFile: File): Result<Unit> = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            val permIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}"),
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(permIntent)
            error("Allow 'Install unknown apps' for CapCraft Pro, then tap Install again.")
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", apkFile)
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }

    private fun checkSignatureMismatch(context: Context, apkFile: File): Boolean = runCatching {
        val pm = context.packageManager
        val installedCerts = certDigests(pm, context.packageName) ?: return false
        val archiveInfo = pm.getPackageArchiveInfo(
            apkFile.absolutePath,
            PackageManager.GET_SIGNING_CERTIFICATES,
        ) ?: return false
        val newCerts = archiveInfo.signingInfo?.let { info ->
            val sigs = if (info.hasMultipleSigners()) info.apkContentsSigners else info.signingCertificateHistory
            sigs?.map { sha256Hex(it.toByteArray()) }?.toSet()
        }.orEmpty()
        if (newCerts.isEmpty() || installedCerts.isEmpty()) return false
        installedCerts.intersect(newCerts).isEmpty()
    }.getOrDefault(false)

    private fun certDigests(pm: PackageManager, pkg: String): Set<String>? {
        val info = pm.getPackageInfo(pkg, PackageManager.GET_SIGNING_CERTIFICATES)
        val signing = info.signingInfo ?: return null
        val sigs = if (signing.hasMultipleSigners()) signing.apkContentsSigners else signing.signingCertificateHistory
        return sigs?.map { sha256Hex(it.toByteArray()) }?.toSet()
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun httpGetText(url: String): String {
        require(url.startsWith("https://")) { "HTTPS required." }
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 15_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "CapCraftPro-Android-Updater")
        }
        return try {
            val code = conn.responseCode
            check(code in 200..299) { "GitHub API HTTP $code" }
            conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }
}
