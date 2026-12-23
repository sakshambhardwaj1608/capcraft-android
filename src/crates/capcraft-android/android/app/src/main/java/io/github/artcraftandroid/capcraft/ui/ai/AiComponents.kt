package io.github.artcraftandroid.capcraft.ui.ai

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.artcraftandroid.capcraft.ai.AiLanguage
import io.github.artcraftandroid.capcraft.ai.AiResponse
import io.github.artcraftandroid.capcraft.ai.ProviderId
import io.github.artcraftandroid.capcraft.ui.Glyph
import io.github.artcraftandroid.capcraft.ui.LucideIcons
import io.github.artcraftandroid.capcraft.ui.Palette
import io.github.artcraftandroid.capcraft.ui.Type

internal val AiGreen = Color(0xFF4ADE80)
internal val AiAmber = Color(0xFFFBBF24)
internal val AiBlue = Color(0xFF60A5FA)
internal val AiPurple = Color(0xFFA78BFA)

@Composable
internal fun AiTopBar(
    title: String,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .background(Palette.Black)
            .statusBarsPadding()
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            Box(
                Modifier
                    .size(38.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(Palette.Card)
                    .clickable(onClick = onBack),
                contentAlignment = Alignment.Center,
            ) {
                Glyph(LucideIcons.ChevronLeft, Palette.Text, size = 20.dp, description = "Back")
            }
            Spacer(Modifier.width(10.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                title,
                style = TextStyle(color = Palette.Text, fontSize = 19.sp, fontWeight = FontWeight.Bold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!subtitle.isNullOrBlank()) {
                Text(subtitle, style = Type.Tiny, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (trailing != null) {
            Spacer(Modifier.width(8.dp))
            trailing()
        }
    }
}

@Composable
internal fun AiBadge(text: String, color: Color) {
    Box(
        Modifier
            .clip(RoundedCornerShape(5.dp))
            .background(color.copy(alpha = 0.16f))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(
            text,
            style = TextStyle(color = color, fontSize = 9.sp, fontWeight = FontWeight.Bold),
            maxLines = 1,
        )
    }
}

@Composable
internal fun AiButton(
    label: String,
    modifier: Modifier = Modifier,
    accent: Boolean = false,
    danger: Boolean = false,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    val bg = when {
        !enabled -> Palette.CardPressed
        accent -> Palette.Accent
        danger -> Palette.Danger.copy(alpha = 0.16f)
        else -> Palette.Card
    }
    val fg = when {
        !enabled -> Palette.TextSecondary
        accent -> Palette.OnAccent
        danger -> Palette.Danger
        else -> Palette.Text
    }
    Box(
        modifier
            .height(38.dp)
            .clip(RoundedCornerShape(9.dp))
            .background(bg)
            .clickable(enabled = enabled, onClick = onClick)
            .padding(horizontal = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            label,
            style = Type.Small.copy(color = fg, fontWeight = FontWeight.SemiBold),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
internal fun AiTextInput(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String = "",
    singleLine: Boolean = false,
    minHeightDp: Int = 44,
    masked: Boolean = false,
    maxChars: Int = 4000,
) {
    Column(Modifier.fillMaxWidth()) {
        if (label.isNotBlank()) {
            Text(label, style = Type.Tiny.copy(color = Palette.TextSecondary, fontWeight = FontWeight.Medium))
            Spacer(Modifier.height(4.dp))
        }
        Box(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(Palette.Card)
                .border(1.dp, Palette.Divider, RoundedCornerShape(10.dp))
                .padding(horizontal = 12.dp, vertical = 10.dp),
        ) {
            if (value.isEmpty() && placeholder.isNotEmpty()) {
                Text(placeholder, style = Type.Body.copy(color = Palette.TextTertiary))
            }
            BasicTextField(
                value = value,
                onValueChange = { onValueChange(it.take(maxChars)) },
                singleLine = singleLine,
                textStyle = Type.Body,
                cursorBrush = SolidColor(Palette.Accent),
                visualTransformation = if (masked) PasswordVisualTransformation() else VisualTransformation.None,
                modifier = Modifier
                    .fillMaxWidth()
                    .then(if (!singleLine) Modifier.height(minHeightDp.dp) else Modifier),
            )
        }
    }
}

@Composable
internal fun AiLanguageChips(selected: AiLanguage, onSelect: (AiLanguage) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        AiLanguage.entries.forEach { lang ->
            val on = lang == selected
            Box(
                Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (on) Palette.Accent else Palette.Card)
                    .clickable { onSelect(lang) }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Text(
                    lang.label,
                    style = Type.Tiny.copy(
                        color = if (on) Palette.OnAccent else Palette.DockText,
                        fontWeight = FontWeight.SemiBold,
                    ),
                )
            }
        }
    }
}

@Composable
internal fun AiProviderChoiceRow(
    selected: ProviderId?,
    configured: Set<ProviderId>,
    includeAuto: Boolean = true,
    onSelect: (ProviderId?) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (includeAuto) {
            val on = selected == null
            Box(
                Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (on) Palette.Accent else Palette.Card)
                    .clickable { onSelect(null) }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Text(
                    "Auto Router",
                    style = Type.Tiny.copy(
                        color = if (on) Palette.OnAccent else Palette.DockText,
                        fontWeight = FontWeight.SemiBold,
                    ),
                )
            }
        }
        ProviderId.entries.forEach { pid ->
            val on = selected == pid
            val hasKey = pid in configured
            Box(
                Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (on) Palette.Accent else Palette.Card)
                    .border(
                        1.dp,
                        if (hasKey && !on) AiGreen.copy(alpha = 0.45f) else Color.Transparent,
                        RoundedCornerShape(8.dp),
                    )
                    .clickable { onSelect(pid) }
                    .padding(horizontal = 10.dp, vertical = 6.dp),
            ) {
                Text(
                    if (hasKey) "● ${pid.shortName}" else pid.shortName,
                    style = Type.Tiny.copy(
                        color = if (on) Palette.OnAccent else if (hasKey) Palette.Text else Palette.TextTertiary,
                        fontWeight = FontWeight.Medium,
                    ),
                )
            }
        }
    }
}

@Composable
internal fun AiResponseMetaStrip(response: AiResponse) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(Palette.Card)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AiBadge(response.providerId.shortName, Palette.Accent)
            AiBadge("${response.latencyMs} ms", AiBlue)
            AiBadge(response.usageSource.label, if (response.usageSource.name == "PROVIDER_REPORTED") AiGreen else AiAmber)
        }
        Text(
            buildString {
                append("Model: ${response.modelId}")
                if (response.inputTokens != null || response.outputTokens != null) {
                    append(" · Tokens: ${response.inputTokens ?: 0} in / ${response.outputTokens ?: 0} out")
                } else {
                    append(" · ~${response.estimatedTotalTokens} est. tokens")
                }
                if (response.fallbackUsedFrom.isNotEmpty()) {
                    append(" · Fallback from ${response.fallbackUsedFrom.joinToString("→") { it.shortName }}")
                }
            },
            style = Type.Tiny,
        )
    }
}

@Composable
internal fun AiErrorCard(message: String, onRetry: (() -> Unit)? = null) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(Palette.Danger.copy(alpha = 0.12f))
            .border(1.dp, Palette.Danger.copy(alpha = 0.4f), RoundedCornerShape(10.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(message, style = Type.Small.copy(color = Palette.Text))
        if (onRetry != null) {
            AiButton("Retry", onClick = onRetry)
        }
    }
}

@Composable
internal fun AiConsentModal(
    title: String,
    body: String,
    confirmLabel: String = "I Consent & Upload",
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0xC0000000))
            .clickable(onClick = onDismiss),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .padding(22.dp)
                .fillMaxWidth()
                .clip(RoundedCornerShape(16.dp))
                .background(Palette.Panel)
                .border(1.dp, Palette.Divider, RoundedCornerShape(16.dp))
                .clickable(enabled = false) {}
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(title, style = Type.Title)
            Text(body, style = Type.Small.copy(color = Palette.DockText))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AiButton("Cancel", Modifier.weight(1f), onClick = onDismiss)
                AiButton(confirmLabel, Modifier.weight(1.3f), accent = true, onClick = onConfirm)
            }
        }
    }
}

@Composable
internal fun AiBusyOverlay(label: String) {
    Box(
        Modifier
            .fillMaxSize()
            .background(Color(0xAA000000))
            .clickable(enabled = false) {},
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier
                .clip(RoundedCornerShape(14.dp))
                .background(Palette.Panel)
                .border(1.dp, Palette.Divider, RoundedCornerShape(14.dp))
                .padding(22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            CircularProgressIndicator(color = Palette.Accent, modifier = Modifier.size(30.dp))
            Spacer(Modifier.height(10.dp))
            Text(label, style = Type.BodyStrong)
        }
    }
}

internal fun copyToClipboard(context: Context, label: String, text: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
}
