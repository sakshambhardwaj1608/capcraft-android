package io.github.artcraftandroid.capcraft.ui.settings

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.artcraftandroid.capcraft.engine.AppUpdater
import io.github.artcraftandroid.capcraft.engine.AvailableUpdate
import io.github.artcraftandroid.capcraft.engine.formatBytes
import io.github.artcraftandroid.capcraft.ui.Palette
import io.github.artcraftandroid.capcraft.ui.Type
import kotlinx.coroutines.launch

/** Play-Store-style banner shown above the Home BottomBar when a newer GitHub Release exists. */
@Composable
fun UpdateAvailableBanner(
    update: AvailableUpdate,
    onUpdateClick: () -> Unit,
    onDismiss: () -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(Palette.Accent.copy(alpha = 0.16f))
            .border(1.dp, Palette.Accent.copy(alpha = 0.55f), RoundedCornerShape(12.dp))
            .clickable(onClick = onUpdateClick)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                "Update Available: ${update.tagName}",
                style = Type.Small.copy(color = Palette.Text, fontWeight = FontWeight.Bold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "Tap to download & install in-app (${formatBytes(update.apkSizeBytes)})",
                style = Type.Tiny,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Box(
            Modifier.clip(RoundedCornerShape(8.dp)).background(Palette.Accent)
                .clickable(onClick = onUpdateClick)
                .padding(horizontal = 10.dp, vertical = 6.dp),
        ) {
            Text("Update", fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Palette.OnAccent)
        }
        Text(
            "✕",
            style = Type.Small.copy(color = Palette.TextSecondary),
            modifier = Modifier.clickable(onClick = onDismiss).padding(4.dp),
        )
    }
}

/** Modal Play-Store-style updater dialog handling download, SHA-256 verification, cert check, and install. */
@Composable
fun AppUpdateDialog(
    update: AvailableUpdate,
    onDismiss: () -> Unit,
    onToast: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val current = AppUpdater.installedVersion(context)
    val downloading = AppUpdater.downloading
    val progress = AppUpdater.downloadProgress
    val apk = AppUpdater.downloadedApk
    val shaVerified = AppUpdater.sha256Verified
    val mismatch = AppUpdater.signatureMismatch
    val err = AppUpdater.errorText

    Dialog(
        onDismissRequest = { if (!downloading) onDismiss() },
        properties = DialogProperties(
            dismissOnBackPress = !downloading,
            dismissOnClickOutside = !downloading,
            usePlatformDefaultWidth = false,
        ),
    ) {
        Column(
            Modifier
                .padding(20.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(Palette.Panel)
                .border(1.dp, Palette.Divider, RoundedCornerShape(16.dp))
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("CapCraft Pro Update", style = Type.Title)
            Text(
                "Installed: v$current  →  New: ${update.tagName} (${formatBytes(update.apkSizeBytes)})",
                style = Type.Small.copy(color = Palette.Accent, fontWeight = FontWeight.SemiBold),
            )
            if (update.releaseNotes.isNotBlank()) {
                Text(
                    update.releaseNotes,
                    style = Type.Tiny,
                    maxLines = 6,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (downloading) {
                LinearProgressIndicator(
                    progress = { progress.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)),
                    color = Palette.Accent,
                    trackColor = Palette.Card,
                )
                Text("Downloading update… ${(progress * 100).toInt()}%", style = Type.Tiny.copy(color = Palette.Accent))
            }
            if (apk != null && !downloading) {
                Text(
                    if (shaVerified) "✓ SHA-256 verified against SHA256SUMS.txt"
                    else "⚠ Downloaded (no SHA256SUMS.txt entry available to verify)",
                    style = Type.Tiny.copy(color = if (shaVerified) Color(0xFF4ADE80) else Color(0xFFFBBF24)),
                )
            }
            if (mismatch) {
                Text(
                    "⚠ Signing key mismatch: this GitHub build was signed with a different temporary key than your installed app. Set CAPCRAFT_KEYSTORE_BASE64 in GitHub Secrets for one-tap updates, or uninstall the old app once before installing.",
                    style = Type.Tiny.copy(color = Color(0xFFFBBF24)),
                )
            }
            if (!err.isNullOrBlank()) {
                Text("Error: $err", style = Type.Tiny.copy(color = Palette.Danger))
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (downloading) {
                    UpdateBtn("Cancel", Modifier.weight(1f), danger = true) { AppUpdater.cancelDownload() }
                } else {
                    UpdateBtn("Later", Modifier.weight(0.75f)) { onDismiss() }
                    if (apk != null) {
                        UpdateBtn("Install Now", Modifier.weight(1.25f), accent = true) {
                            AppUpdater.launchInstaller(context, apk)
                                .onFailure { onToast(it.message ?: "Could not start installer") }
                        }
                    } else {
                        UpdateBtn("Update Now", Modifier.weight(1.25f), accent = true) {
                            scope.launch {
                                val res = AppUpdater.downloadAndVerify(context, update)
                                res.onSuccess { file ->
                                    if (!AppUpdater.signatureMismatch) {
                                        AppUpdater.launchInstaller(context, file)
                                            .onFailure { onToast(it.message ?: "Could not start installer") }
                                    }
                                }.onFailure { onToast(it.message ?: "Download failed") }
                            }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                Text(
                    "Open Release on GitHub",
                    style = Type.Tiny.copy(color = Color(0xFF93C5FD)),
                    modifier = Modifier.clickable {
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(update.htmlUrl)))
                        }.onFailure { onToast("Could not open browser") }
                    }.padding(4.dp),
                )
            }
        }
    }
}

@Composable
private fun UpdateBtn(
    label: String,
    modifier: Modifier,
    accent: Boolean = false,
    danger: Boolean = false,
    onClick: () -> Unit,
) {
    Box(
        modifier
            .height(38.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(
                when {
                    danger -> Palette.Danger.copy(alpha = 0.16f)
                    accent -> Palette.Accent
                    else -> Palette.Card
                },
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            fontSize = 12.sp,
            fontWeight = FontWeight.Bold,
            color = when {
                danger -> Palette.Danger
                accent -> Palette.OnAccent
                else -> Palette.DockText
            },
        )
    }
}
