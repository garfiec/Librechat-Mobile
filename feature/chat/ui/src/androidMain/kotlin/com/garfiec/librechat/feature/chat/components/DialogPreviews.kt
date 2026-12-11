package com.garfiec.librechat.feature.chat.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.ui.UiStyle
import com.garfiec.librechat.core.model.usage.UsageAmount
import com.garfiec.librechat.core.ui.preview.DialogPreviewHost
import com.garfiec.librechat.core.ui.preview.PreviewNarrowScreens
import com.garfiec.librechat.feature.chat.prompts.components.PromptShareDialog
import com.garfiec.librechat.feature.chat.prompts.components.VariableInputDialog
import com.garfiec.librechat.feature.chat.screen.ChatRenameDialog
import com.garfiec.librechat.feature.chat.viewmodel.ConversationInfo
import com.garfiec.librechat.feature.chat.viewmodel.TurnUsageView

@PreviewNarrowScreens
@Composable
private fun SiteIconsGlassPreview() = SiteIconsHost(UiStyle.LIQUID_GLASS)

@PreviewNarrowScreens
@Composable
private fun CompactConfirmGlassPreview() = CompactConfirmHost(UiStyle.LIQUID_GLASS)

@PreviewNarrowScreens
@Composable
private fun CompactConfirmMaterialPreview() = CompactConfirmHost(UiStyle.MATERIAL)

@PreviewNarrowScreens
@Composable
private fun SavePresetGlassKeyboardPreview() = SavePresetHost(UiStyle.LIQUID_GLASS, height = 400.dp)

@PreviewNarrowScreens
@Composable
private fun PromptShareGlassPreview() = PromptShareHost(UiStyle.LIQUID_GLASS)

@PreviewNarrowScreens
@Composable
private fun VariableInputGlassKeyboardPreview() = VariableInputHost(UiStyle.LIQUID_GLASS, height = 400.dp)

@PreviewNarrowScreens
@Composable
private fun ChatRenameGlassKeyboardPreview() = ChatRenameHost(UiStyle.LIQUID_GLASS, height = 400.dp)

@PreviewNarrowScreens
@Composable
private fun ConversationInfoMaterialPreview() = ConversationInfoHost(UiStyle.MATERIAL)

@PreviewNarrowScreens
@Composable
private fun ConversationInfoGlassPreview() = ConversationInfoHost(UiStyle.LIQUID_GLASS)

@PreviewNarrowScreens
@Composable
private fun TurnUsageMaterialPreview() = DialogPreviewHost(UiStyle.MATERIAL, height = 640.dp) {
    TurnUsageSheet(
        view = TurnUsageView("m1", UsageAmount(input = 1_820, output = 640, cacheRead = 12_000, cost = 0.0042), 0.0042, null),
        onDismiss = {},
    )
}

@Composable
private fun ConversationInfoHost(style: UiStyle) = DialogPreviewHost(style, height = 720.dp) {
    ConversationInfoSheet(
        info = ConversationInfo(
            conversationId = "6f2c1a8e-3b7d-4c55-9e01-8a7f2d4b1c90",
            title = "Billing service migration",
            createdAt = "2026-12-01T09:12:00Z",
            updatedAt = "2026-12-10T17:45:00Z",
            messages = 42,
            responses = 19,
            endpoint = "agents",
            model = null,
            agentId = "agent_7kQ2xV",
            spec = "research",
            contextLimit = 200_000,
            maxOutputTokens = 8_192,
            temperature = 0.7,
            topP = null,
            usage = UsageAmount(input = 48_200, output = 9_870, cacheRead = 120_400, cacheWrite = 3_100, cost = 0.612),
            cost = 0.612,
            subagentTokens = 4_300,
            currency = null,
        ),
        onDismiss = {},
    )
}

@Composable
private fun SiteIconsHost(style: UiStyle, height: Dp = 640.dp) = DialogPreviewHost(style, height = height) {
    SiteIconsPromptDialog(onChoice = {}, onDismiss = {})
}

@Composable
private fun CompactConfirmHost(style: UiStyle, height: Dp = 640.dp) = DialogPreviewHost(style, height = height) {
    // As the context ring opens it, with its way to the breakdown.
    CompactConfirmDialog(percent = 92, onDismiss = {}, onNotNow = {}, onCompact = {}, onSeeUsage = {})
}

@Composable
private fun SavePresetHost(style: UiStyle, height: Dp = 640.dp) = DialogPreviewHost(style, height = height) {
    SavePresetDialog(currentEndpoint = "openAI", currentModel = "gpt-4o-mini", onSave = {}, onDismiss = {})
}

/** Shared, so the permission radios and the copy-link button are part of the height. */
@Composable
private fun PromptShareHost(style: UiStyle, height: Dp = 640.dp) = DialogPreviewHost(style, height = height) {
    PromptShareDialog(promptName = "Weekly status summary", isCurrentlyShared = true, onShareToggle = { _, _ -> }, onDismiss = {})
}

@Composable
private fun VariableInputHost(style: UiStyle, height: Dp = 640.dp) = DialogPreviewHost(style, height = height) {
    VariableInputDialog(
        promptTemplate = "Summarize {{topic}} for {{audience}} in {{length}} words.",
        variables = listOf("topic", "audience", "length"),
        onInsert = {},
        onDismiss = {},
    )
}

@Composable
private fun ChatRenameHost(style: UiStyle, height: Dp = 640.dp) = DialogPreviewHost(style, height = height) {
    ChatRenameDialog(currentTitle = "Planning the spring garden layout", onDismiss = {}, onConfirm = {})
}
