package com.garfiec.librechat.feature.settings.screen

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.preferences.ArtifactDisplayMode
import com.garfiec.librechat.core.ui.components.AdaptiveSectionHeader
import com.garfiec.librechat.core.ui.components.adaptiveSection
import com.garfiec.librechat.feature.settings.navigation.AdvancedSection
import com.garfiec.librechat.feature.settings.resources.*
import com.garfiec.librechat.feature.settings.resources.Res
import com.garfiec.librechat.feature.settings.viewmodel.ChatSettingsGates
import com.garfiec.librechat.feature.settings.viewmodel.ChatSettingsUiState
import com.garfiec.librechat.feature.settings.viewmodel.ContextUsageSettingsUiState
import org.jetbrains.compose.resources.stringResource

@Immutable
class ChatsSettingsActions(
    val onThinkingOpenByDefault: (Boolean) -> Unit,
    val onActionsOpenByDefault: (Boolean) -> Unit,
    val onCollapseLongUserMessages: (Boolean) -> Unit,
    val onFollowResponse: (Boolean) -> Unit,
    val onShowImageDescriptions: (Boolean) -> Unit,
    val onDismissKeyboardOnSend: (Boolean) -> Unit,
    val onArtifactDisplayMode: (ArtifactDisplayMode) -> Unit,
)

/** Settings › Chats' page; [shortcutsSupported] shows the home-screen artifact shortcuts row. */
@Composable
fun ChatsSettingsContent(
    uiState: ChatSettingsUiState,
    gates: ChatSettingsGates,
    contextUsage: ContextUsageSettingsUiState,
    shortcutsSupported: Boolean,
    actions: ChatsSettingsActions,
    onNavigateToContextUsage: () -> Unit,
    onNavigateToArtifactShortcuts: () -> Unit,
    onOpenAdvancedSettings: (AdvancedSection) -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues(),
) {
    SettingsListPage(contentPadding = contentPadding, modifier = modifier) {
        item(key = "messages_header") {
            AdaptiveSectionHeader(stringResource(Res.string.section_messages))
        }
        adaptiveSection {
            row(key = "thinking_open_by_default") {
                SettingsSwitchRow(
                    title = stringResource(Res.string.thinking_open_by_default),
                    description = stringResource(Res.string.thinking_open_by_default_desc),
                    checked = uiState.thinkingOpenByDefault,
                    onCheckedChange = actions.onThinkingOpenByDefault,
                )
            }
            row(key = "actions_open_by_default") {
                SettingsSwitchRow(
                    title = stringResource(Res.string.actions_open_by_default),
                    description = stringResource(Res.string.actions_open_by_default_desc),
                    checked = uiState.actionsOpenByDefault,
                    onCheckedChange = actions.onActionsOpenByDefault,
                )
            }
            row(key = "collapse_long_user_messages") {
                SettingsSwitchRow(
                    title = stringResource(Res.string.collapse_long_user_messages),
                    description = stringResource(Res.string.collapse_long_user_messages_desc),
                    checked = uiState.collapseLongUserMessages,
                    onCheckedChange = actions.onCollapseLongUserMessages,
                )
            }
            row(key = "follow_response") {
                SettingsSwitchRow(
                    title = stringResource(Res.string.follow_response),
                    description = stringResource(Res.string.follow_response_desc),
                    checked = uiState.followResponse,
                    onCheckedChange = actions.onFollowResponse,
                )
            }
            row(key = "show_image_descriptions") {
                SettingsSwitchRow(
                    title = stringResource(Res.string.show_image_descriptions),
                    description = stringResource(Res.string.show_image_descriptions_desc),
                    checked = uiState.showImageDescriptions,
                    onCheckedChange = actions.onShowImageDescriptions,
                )
            }
            row(key = "dismiss_keyboard_on_send") {
                SettingsSwitchRow(
                    title = stringResource(Res.string.dismiss_keyboard_on_send),
                    description = stringResource(Res.string.dismiss_keyboard_on_send_desc),
                    checked = uiState.dismissKeyboardOnSend,
                    onCheckedChange = actions.onDismissKeyboardOnSend,
                )
            }
        }

        item(key = "artifacts_header") {
            AdaptiveSectionHeader(stringResource(Res.string.artifacts_open_in))
        }
        adaptiveSection {
            row(key = "artifact_viewer") {
                ArtifactViewerChoice(
                    selected = uiState.artifactDisplayMode,
                    onSelect = actions.onArtifactDisplayMode,
                )
            }
        }

        if (gates.contextUsage || shortcutsSupported) {
            item(key = "more_gap") { Spacer(modifier = Modifier.height(24.dp)) }
            adaptiveSection {
                if (gates.contextUsage) {
                    row(key = "context_usage") {
                        SettingsRow(
                            title = stringResource(Res.string.context_bar_title),
                            summary = contextUsageSummary(
                                contextUsage.placement,
                                contextUsage.preset,
                                contextUsage.advanced,
                            ),
                            onClick = onNavigateToContextUsage,
                        )
                    }
                }
                if (shortcutsSupported) {
                    row(key = "artifact_shortcuts") {
                        SettingsRow(
                            title = stringResource(Res.string.artifact_shortcuts_title),
                            onClick = onNavigateToArtifactShortcuts,
                        )
                    }
                }
            }
        }

        item(key = "advanced_link") {
            AdvancedSettingsLink(
                title = stringResource(Res.string.advanced_chat_settings),
                summary = stringResource(Res.string.advanced_chat_settings_summary),
                onClick = { onOpenAdvancedSettings(AdvancedSection.CHATS) },
            )
        }
    }
}
