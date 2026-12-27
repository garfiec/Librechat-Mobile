package com.garfiec.librechat.feature.settings.screen

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.ui.components.AdaptiveSectionHeader
import com.garfiec.librechat.core.ui.components.TrashFilesOption
import com.garfiec.librechat.core.ui.components.adaptiveSection
import com.garfiec.librechat.core.ui.platform.formatFileSize
import com.garfiec.librechat.feature.settings.navigation.AdvancedSection
import com.garfiec.librechat.feature.settings.resources.*
import com.garfiec.librechat.feature.settings.resources.Res
import com.garfiec.librechat.feature.settings.viewmodel.ChatSettingsUiState
import com.garfiec.librechat.feature.settings.viewmodel.ConversationImportUiState
import com.garfiec.librechat.feature.settings.viewmodel.DataSettingsUiState
import com.garfiec.librechat.feature.settings.viewmodel.PrefetchActivityUiState
import org.jetbrains.compose.resources.stringResource

/** Settings › Privacy & data's page; the destructive rows confirm in a dialog before calling back. */
@Composable
fun PrivacySettingsContent(
    uiState: DataSettingsUiState,
    prefetchState: PrefetchActivityUiState,
    chat: ChatSettingsUiState,
    onNavigateToArchive: () -> Unit,
    onNavigateToSharedLinks: () -> Unit,
    onNavigateToPrefetchSettings: () -> Unit,
    onOpenAdvancedSettings: (AdvancedSection) -> Unit,
    onShowSiteIconsChange: (Boolean) -> Unit,
    onArchiveAllChats: () -> Unit,
    onClearCache: () -> Unit,
    onClearAllChats: (trashFiles: Boolean) -> Unit,
    modifier: Modifier = Modifier,
    conversationImport: ConversationImportUiState = ConversationImportUiState(),
    importActions: ConversationImportRowActions? = null,
    contentPadding: PaddingValues = PaddingValues(),
) {
    var confirming by remember { mutableStateOf<PrivacyConfirm?>(null) }

    SettingsListPage(contentPadding = contentPadding, modifier = modifier) {
        item(key = "your_chats_header") {
            AdaptiveSectionHeader(stringResource(Res.string.section_your_chats))
        }
        adaptiveSection {
            row(key = "archived_chats") {
                SettingsRow(
                    title = stringResource(Res.string.archived_conversations),
                    onClick = onNavigateToArchive,
                )
            }
            // A summary row without a count: the list pages and never says how many links there are.
            row(key = "shared_chats") {
                SettingsRow(
                    title = stringResource(Res.string.shared_chats_title),
                    summary = stringResource(Res.string.shared_chats_summary),
                    onClick = onNavigateToSharedLinks,
                )
            }
            if (importActions != null) {
                row(key = "import_conversations") { ConversationImportRow(conversationImport, importActions) }
            }
            if (uiState.archiveAllSupported) {
                row(key = "archive_all") {
                    SettingsRow(
                        title = stringResource(Res.string.archive_all_conversations),
                        summary = if (uiState.isArchivingAll) stringResource(Res.string.archiving_all) else null,
                        onClick = { confirming = PrivacyConfirm.ARCHIVE_ALL },
                        enabled = !uiState.isArchivingAll,
                        showChevron = false,
                    )
                }
            }
        }

        item(key = "on_this_phone_header") {
            AdaptiveSectionHeader(stringResource(Res.string.section_on_this_phone))
        }
        adaptiveSection {
            row(key = "offline_reading") {
                SettingsRow(
                    title = stringResource(Res.string.offline_reading),
                    summary = prefetchState.status.label(),
                    onClick = onNavigateToPrefetchSettings,
                )
            }
            row(key = "clear_cache") {
                val size = uiState.cacheSizeBytes
                SettingsRow(
                    title = stringResource(Res.string.clear_cache),
                    // The size shows only once read and non-zero: "0 B" before it is measured
                    // reads as broken rather than empty.
                    summary = when {
                        uiState.isCacheClearing -> stringResource(Res.string.clearing)
                        size != null && size > 0 -> stringResource(Res.string.clear_cache_summary, formatBytes(size))
                        else -> null
                    },
                    onClick = { confirming = PrivacyConfirm.CLEAR_CACHE },
                    enabled = !uiState.isCacheClearing,
                    showChevron = false,
                )
            }
        }

        item(key = "privacy_header") {
            AdaptiveSectionHeader(stringResource(Res.string.section_privacy))
        }
        adaptiveSection {
            row(key = "show_site_icons") {
                SettingsSwitchRow(
                    title = stringResource(Res.string.show_site_icons),
                    description = stringResource(Res.string.show_site_icons_desc),
                    checked = chat.showSiteIcons,
                    onCheckedChange = onShowSiteIconsChange,
                )
            }
        }

        item(key = "danger_header") {
            AdaptiveSectionHeader(stringResource(Res.string.section_danger_zone))
        }
        adaptiveSection {
            row(key = "delete_all_chats") {
                SettingsRow(
                    title = stringResource(Res.string.clear_all_conversations),
                    summary = if (uiState.isClearing) stringResource(Res.string.clearing) else null,
                    onClick = { confirming = PrivacyConfirm.DELETE_ALL },
                    enabled = !uiState.isClearing,
                    destructive = true,
                )
            }
        }

        // Code environments are this category's only power setting, so the link follows their gate.
        if (uiState.codeExecutionEnabled) {
            item(key = "advanced_link") {
                AdvancedSettingsLink(
                    title = stringResource(Res.string.advanced_data_settings),
                    summary = stringResource(Res.string.code_environments),
                    onClick = { onOpenAdvancedSettings(AdvancedSection.CODE_ENVIRONMENTS) },
                )
            }
        }
    }

    when (confirming) {
        PrivacyConfirm.ARCHIVE_ALL -> ConfirmDialog(
            title = Res.string.dialog_title_archive_all,
            message = Res.string.dialog_archive_all_message,
            confirmLabel = Res.string.action_archive_all,
            destructive = false,
            onConfirm = onArchiveAllChats,
            onDismiss = { confirming = null },
        )
        PrivacyConfirm.CLEAR_CACHE -> ConfirmDialog(
            title = Res.string.dialog_title_clear_cache,
            message = Res.string.dialog_clear_cache_message,
            confirmLabel = Res.string.action_clear,
            destructive = false,
            onConfirm = onClearCache,
            onDismiss = { confirming = null },
        )
        PrivacyConfirm.DELETE_ALL -> {
            var trashFiles by remember { mutableStateOf(false) }
            ConfirmDialog(
                title = Res.string.dialog_title_clear_conversations,
                message = Res.string.dialog_clear_conversations_message,
                confirmLabel = Res.string.clear_all,
                destructive = true,
                onConfirm = { onClearAllChats(trashFiles && uiState.canTrashFiles) },
                onDismiss = { confirming = null },
            ) {
                if (uiState.canTrashFiles) {
                    TrashFilesOption(
                        checked = trashFiles,
                        onCheckedChange = { trashFiles = it },
                        modifier = Modifier.padding(top = 8.dp),
                        allChats = true,
                    )
                }
            }
        }
        null -> Unit
    }
}

/** The confirmations this page asks for, one at a time. */
private enum class PrivacyConfirm { ARCHIVE_ALL, CLEAR_CACHE, DELETE_ALL }

/** A byte size as the Files screen and the chat's file chips show it (e.g. `1.2 MB`). */
internal fun formatBytes(bytes: Long): String = formatFileSize(bytes)
