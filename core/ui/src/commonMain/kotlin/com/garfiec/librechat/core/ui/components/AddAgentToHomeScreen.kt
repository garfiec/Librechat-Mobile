package com.garfiec.librechat.core.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.common.extensions.firstGrapheme
import com.garfiec.librechat.core.ui.resources.Res
import com.garfiec.librechat.core.ui.resources.agent_home_screen_confirm
import com.garfiec.librechat.core.ui.resources.agent_home_screen_dialog_title
import com.garfiec.librechat.core.ui.resources.agent_home_screen_emoji_label
import com.garfiec.librechat.core.ui.resources.agent_home_screen_icon_custom
import com.garfiec.librechat.core.ui.resources.agent_home_screen_icon_default
import com.garfiec.librechat.core.ui.resources.agent_home_screen_icon_label
import com.garfiec.librechat.core.ui.resources.agent_home_screen_name_label
import com.garfiec.librechat.core.ui.resources.share_sheet_cancel
import org.jetbrains.compose.resources.stringResource

/** Lightweight target passed when triggering "Add to Home screen" for an agent from any feature. */
@Immutable
data class AgentPinTarget(
    val agentId: String,
    val name: String,
    val avatarUrl: String? = null,
)

/**
 * Host-provided callback that opens the pre-pin dialog for an agent. Null on platforms that cannot
 * pin launcher shortcuts (iOS, web demo), so callers hide "Add to Home screen" automatically.
 */
val LocalAddAgentToHomeScreen = staticCompositionLocalOf<((AgentPinTarget) -> Unit)?> { null }

private val CURATED_AGENT_EMOJI = listOf(
    "🤖", "💻", "🔬", "🌐", "✍️", "📊", "🧠", "⚡",
    "🛠️", "📝", "🔍", "🎨", "⚖️", "📚", "🎯", "💡",
)

private sealed interface AgentIconChoice {
    data object Default : AgentIconChoice
    data class Curated(val emoji: String) : AgentIconChoice
    data class Custom(val emoji: String) : AgentIconChoice
}

/**
 * Provides [LocalAddAgentToHomeScreen] and hosts the pre-pin dialog at the shell root so any screen
 * (Drawer, Agent Detail, Chat top bar, Favorites) can trigger pinning without depending on Android
 * APIs or feature-to-feature imports.
 */
@Composable
fun ProvideAddAgentToHomeScreen(
    addAction: ((target: AgentPinTarget, label: String, emoji: String?) -> Unit)?,
    content: @Composable () -> Unit,
) {
    var pending by remember { mutableStateOf<AgentPinTarget?>(null) }
    val opener: ((AgentPinTarget) -> Unit)? = remember(addAction) {
        addAction?.let { { target: AgentPinTarget -> pending = target } }
    }

    CompositionLocalProvider(LocalAddAgentToHomeScreen provides opener) {
        content()
    }

    val action = addAction
    val target = pending
    if (action != null && target != null) {
        AddAgentToHomeScreenDialog(
            target = target,
            onConfirm = { label, emoji ->
                action(target, label, emoji)
                pending = null
            },
            onDismiss = { pending = null },
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AddAgentToHomeScreenDialog(
    target: AgentPinTarget,
    onConfirm: (label: String, emoji: String?) -> Unit,
    onDismiss: () -> Unit,
) {
    var label by remember(target.agentId) { mutableStateOf(target.name) }
    var choice by remember(target.agentId) { mutableStateOf<AgentIconChoice>(AgentIconChoice.Default) }

    val chosenEmoji: String? = when (val c = choice) {
        AgentIconChoice.Default -> null
        is AgentIconChoice.Curated -> c.emoji
        is AgentIconChoice.Custom -> c.emoji.trim().ifBlank { null }
    }
    val customPending = (choice as? AgentIconChoice.Custom)?.emoji?.isBlank() == true

    AdaptiveAlertDialog(
        modifier = Modifier.clearFocusOnTap(),
        onDismissRequest = onDismiss,
        scrollableText = false,
        title = { Text(stringResource(Res.string.agent_home_screen_dialog_title)) },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .imePadding()
                    .verticalScroll(rememberScrollState()),
            ) {
                AgentPinIconPreview(
                    target = target,
                    label = label.ifBlank { target.name },
                    emoji = chosenEmoji,
                    modifier = Modifier.align(Alignment.CenterHorizontally),
                )
                Spacer(Modifier.height(16.dp))

                AdaptiveOutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    singleLine = true,
                    label = { Text(stringResource(Res.string.agent_home_screen_name_label)) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(16.dp))

                Text(
                    text = stringResource(Res.string.agent_home_screen_icon_label),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(8.dp))
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val letter = label.trim().ifBlank { target.name }.firstGrapheme().uppercase()
                    AgentIconChip(
                        glyph = letter.ifBlank { "A" },
                        selected = choice is AgentIconChoice.Default,
                        contentDescription = stringResource(Res.string.agent_home_screen_icon_default),
                        onClick = { choice = AgentIconChoice.Default },
                    )
                    CURATED_AGENT_EMOJI.forEach { emoji ->
                        AgentIconChip(
                            glyph = emoji,
                            selected = (choice as? AgentIconChoice.Curated)?.emoji == emoji,
                            onClick = { choice = AgentIconChoice.Curated(emoji) },
                        )
                    }
                    AgentIconChip(
                        glyph = (choice as? AgentIconChoice.Custom)?.emoji?.ifBlank { null } ?: "+",
                        selected = choice is AgentIconChoice.Custom,
                        contentDescription = stringResource(Res.string.agent_home_screen_icon_custom),
                        onClick = { choice = AgentIconChoice.Custom((choice as? AgentIconChoice.Custom)?.emoji.orEmpty()) },
                    )
                }

                (choice as? AgentIconChoice.Custom)?.let { custom ->
                    Spacer(Modifier.height(12.dp))
                    AdaptiveOutlinedTextField(
                        value = custom.emoji,
                        onValueChange = { choice = AgentIconChoice.Custom(it.firstGrapheme()) },
                        singleLine = true,
                        label = { Text(stringResource(Res.string.agent_home_screen_emoji_label)) },
                        modifier = Modifier.widthIn(min = 120.dp),
                    )
                }
            }
        },
        confirmButton = {
            AdaptiveTextButton(
                enabled = label.isNotBlank() && !customPending,
                onClick = { onConfirm(label.trim(), chosenEmoji) },
            ) { Text(stringResource(Res.string.agent_home_screen_confirm)) }
        },
        dismissButton = {
            AdaptiveTextButton(onClick = onDismiss) { Text(stringResource(Res.string.share_sheet_cancel)) }
        },
    )
}

@Composable
private fun AgentPinIconPreview(
    target: AgentPinTarget,
    label: String,
    emoji: String?,
    modifier: Modifier = Modifier,
) {
    if (emoji == null) {
        InitialTile(
            seed = target.agentId,
            label = label,
            imageUrl = target.avatarUrl,
            size = 64.dp,
            modifier = modifier.clip(CircleShape),
        )
    } else {
        val bg = avatarColorForSeed(target.agentId)
        Box(
            modifier = modifier
                .size(64.dp)
                .background(bg, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = emoji,
                style = agentGlyphStyle(MaterialTheme.typography.headlineMedium, PREVIEW_GLYPH_SIZE),
                color = readableOn(bg),
            )
        }
    }
}

@Composable
private fun AgentIconChip(
    glyph: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
) {
    val semanticsModifier = if (contentDescription != null) {
        Modifier.semantics { this.contentDescription = contentDescription }
    } else {
        Modifier
    }
    Box(
        modifier = modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(MaterialTheme.colorScheme.surfaceVariant)
            .border(
                width = if (selected) 3.dp else 1.dp,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                shape = CircleShape,
            )
            .clickable(onClick = onClick)
            .then(semanticsModifier),
        contentAlignment = Alignment.Center,
    ) {
        Text(text = glyph, style = agentGlyphStyle(MaterialTheme.typography.titleLarge, CHIP_GLYPH_SIZE))
    }
}

@Composable
private fun agentGlyphStyle(base: TextStyle, size: Dp): TextStyle {
    val fontSize = with(LocalDensity.current) { size.toSp() }
    return base.copy(fontSize = fontSize, lineHeight = TextUnit.Unspecified)
}

private val CHIP_GLYPH_SIZE = 22.dp
private val PREVIEW_GLYPH_SIZE = 24.dp
