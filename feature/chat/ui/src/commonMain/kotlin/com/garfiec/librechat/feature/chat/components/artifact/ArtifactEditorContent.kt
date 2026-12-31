package com.garfiec.librechat.feature.chat.components.artifact

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.exhibits.isolated
import com.garfiec.librechat.core.model.exhibits.visible
import com.garfiec.librechat.core.ui.components.AdaptiveModalBottomSheet
import com.garfiec.librechat.core.ui.components.AdaptiveScaffold
import com.garfiec.librechat.core.ui.components.DiscardChangesDialog
import com.garfiec.librechat.core.ui.components.EmptyState
import com.garfiec.librechat.core.ui.components.ErrorBanner
import com.garfiec.librechat.core.ui.components.LoadingIndicator
import com.garfiec.librechat.core.ui.components.PlatformBackHandler
import com.garfiec.librechat.core.ui.components.topbar.AdaptiveTopBar
import com.garfiec.librechat.core.ui.components.topbar.AdaptiveTopBarSpec
import com.garfiec.librechat.core.ui.components.topbar.BarAction
import com.garfiec.librechat.core.ui.components.topbar.BarIcons
import com.garfiec.librechat.core.ui.components.topbar.BarNavigation
import com.garfiec.librechat.core.ui.components.topbar.BarTitle
import com.garfiec.librechat.feature.chat.components.CodeEditor
import com.garfiec.librechat.feature.chat.components.DiffView
import com.garfiec.librechat.feature.chat.components.EditorLayout
import com.garfiec.librechat.feature.chat.components.EditorNotice
import com.garfiec.librechat.feature.chat.components.EditorNoticeButton
import com.garfiec.librechat.feature.chat.components.EditorNoticeButtons
import com.garfiec.librechat.feature.chat.components.lineChange
import com.garfiec.librechat.feature.chat.library.LibraryEditorRefusal
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.resources.artifact_edit_blocked
import com.garfiec.librechat.feature.chat.resources.artifact_edit_change_title
import com.garfiec.librechat.feature.chat.resources.artifact_edit_conflict
import com.garfiec.librechat.feature.chat.resources.artifact_edit_ends_early
import com.garfiec.librechat.feature.chat.resources.artifact_edit_failed
import com.garfiec.librechat.feature.chat.resources.artifact_edit_formula
import com.garfiec.librechat.feature.chat.resources.artifact_edit_gone
import com.garfiec.librechat.feature.chat.resources.artifact_edit_gone_text
import com.garfiec.librechat.feature.chat.resources.artifact_edit_lost
import com.garfiec.librechat.feature.chat.resources.artifact_edit_may_not
import com.garfiec.librechat.feature.chat.resources.artifact_edit_not_now
import com.garfiec.librechat.feature.chat.resources.artifact_edit_offline
import com.garfiec.librechat.feature.chat.resources.artifact_edit_restored
import com.garfiec.librechat.feature.chat.resources.artifact_edit_save_mine
import com.garfiec.librechat.feature.chat.resources.artifact_edit_see_change
import com.garfiec.librechat.feature.chat.resources.artifact_edit_signed_out
import com.garfiec.librechat.feature.chat.resources.artifact_edit_too_large
import com.garfiec.librechat.feature.chat.resources.artifact_edit_too_often
import com.garfiec.librechat.feature.chat.resources.artifact_edit_unclear
import com.garfiec.librechat.feature.chat.resources.artifact_edit_writing
import com.garfiec.librechat.feature.chat.resources.artifact_editing
import com.garfiec.librechat.feature.chat.resources.cd_close
import com.garfiec.librechat.feature.chat.resources.library_edit_mixed
import com.garfiec.librechat.feature.chat.resources.library_edit_not_kept
import com.garfiec.librechat.feature.chat.resources.library_edit_text_of
import com.garfiec.librechat.feature.chat.resources.library_viewer_load_failed
import com.garfiec.librechat.feature.chat.resources.save
import org.jetbrains.compose.resources.stringResource

class ArtifactEditorActions(
    val onBack: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onSave: () -> Unit = {},
    /** Saves over the change the conflict is about. */
    val onSaveMine: () -> Unit = {},
    val onShowChange: (Boolean) -> Unit = {},
    val onDiscard: () -> Unit = {},
    val onKeepEditing: () -> Unit = {},
)

/** The code of the artifact [title] in a chat message, saved into that message. */
@Composable
fun ArtifactEditorContent(
    title: String,
    state: ArtifactEditorUiState,
    actions: ArtifactEditorActions,
    modifier: Modifier = Modifier,
    isKeyboardUp: Boolean = WindowInsets.ime.getBottom(LocalDensity.current) > 0,
) {
    PlatformBackHandler(enabled = state.isChanged || state.saving, onBack = actions.onBack)
    AdaptiveScaffold(
        modifier = modifier,
        topBar = {
            val label = stringResource(Res.string.save)
            val save = if (state.saving) {
                BarAction.Icon(SAVE, BarIcons.Confirm, label, busy = true, onClick = {})
            } else {
                BarAction.Text(SAVE, label, BarIcons.Confirm, enabled = state.canSave, onClick = actions.onSave)
            }
            AdaptiveTopBar(
                spec = AdaptiveTopBarSpec(
                    navigation = BarNavigation(BarIcons.Close, stringResource(Res.string.cd_close), actions.onBack),
                    title = BarTitle(visible(title), maxLines = 1, subtitle = stringResource(Res.string.artifact_editing)),
                    actions = listOf(save),
                ),
            )
        },
    ) { padding ->
        val notices = listOfNotNull(
            if (state.notKept) EditorNotice(stringResource(Res.string.library_edit_not_kept), isError = true) else null,
            state.notice?.let { notice ->
                EditorNotice(notice.text(), notice.isError) {
                    if (notice is ArtifactEditorNotice.Conflict) {
                        EditorNoticeButtons {
                            EditorNoticeButton(stringResource(Res.string.artifact_edit_see_change), !state.saving) {
                                actions.onShowChange(true)
                            }
                            EditorNoticeButton(stringResource(Res.string.artifact_edit_save_mine), state.canSave, actions.onSaveMine)
                        }
                    }
                }
            },
        )
        EditorLayout(notices, isKeyboardUp, Modifier.padding(padding)) { EditorBody(title, state, actions.onRetry) }
    }
    if (state.asksDiscard) DiscardChangesDialog(onDiscard = actions.onDiscard, onDismiss = actions.onKeepEditing)
    val conflict = state.notice as? ArtifactEditorNotice.Conflict
    if (state.showsChange && conflict != null) ChangeSheet(conflict) { actions.onShowChange(false) }
}

@Composable
private fun EditorBody(title: String, state: ArtifactEditorUiState, onRetry: () -> Unit) {
    when (val content = state.content) {
        ArtifactEditorText.Loading -> LoadingIndicator()
        ArtifactEditorText.Failed -> ErrorBanner(message = stringResource(Res.string.library_viewer_load_failed), onRetry = onRetry)
        ArtifactEditorText.Writing -> ErrorBanner(message = stringResource(Res.string.artifact_edit_writing), onRetry = onRetry)
        ArtifactEditorText.Gone -> ErrorBanner(message = stringResource(Res.string.artifact_edit_gone))
        ArtifactEditorText.NotEditable -> BoxWithConstraints {
            EmptyState(
                title = stringResource(Res.string.library_edit_mixed, isolated(title)),
                modifier = Modifier.verticalScroll(rememberScrollState()).heightIn(min = maxHeight).padding(16.dp),
                icon = Icons.Outlined.Description,
            )
        }
        is ArtifactEditorText.Text -> CodeEditor(
            field = content.field,
            label = stringResource(Res.string.library_edit_text_of, isolated(title)),
            modifier = Modifier.fillMaxSize(),
            readOnly = state.saving,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChangeSheet(conflict: ArtifactEditorNotice.Conflict, onDismiss: () -> Unit) {
    AdaptiveModalBottomSheet(onDismiss) { ArtifactChange(conflict) }
}

/** What the sheet holds, apart so that a preview can draw it without one. */
@Composable
internal fun ArtifactChange(conflict: ArtifactEditorNotice.Conflict) {
    Column(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 24.dp)) {
        Text(
            stringResource(Res.string.artifact_edit_change_title),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(bottom = 16.dp),
        )
        DiffView(remember(conflict) { lineChange(conflict.before, conflict.theirs) })
    }
}

private val ArtifactEditorNotice.isError: Boolean get() = this != ArtifactEditorNotice.Restored && this != ArtifactEditorNotice.Unclear

@Composable
private fun ArtifactEditorNotice.text(): String = stringResource(
    when (this) {
        is ArtifactEditorNotice.Conflict -> Res.string.artifact_edit_conflict
        ArtifactEditorNotice.Unclear -> Res.string.artifact_edit_unclear
        ArtifactEditorNotice.Writing -> Res.string.artifact_edit_not_now
        ArtifactEditorNotice.EndsEarly -> Res.string.artifact_edit_ends_early
        ArtifactEditorNotice.Restored -> Res.string.artifact_edit_restored
        ArtifactEditorNotice.Lost -> Res.string.artifact_edit_lost
        ArtifactEditorNotice.FormulaRewritten -> Res.string.artifact_edit_formula
        is ArtifactEditorNotice.Refused -> when (reason) {
            LibraryEditorRefusal.OFFLINE -> Res.string.artifact_edit_offline
            LibraryEditorRefusal.SIGNED_OUT -> Res.string.artifact_edit_signed_out
            LibraryEditorRefusal.GONE -> Res.string.artifact_edit_gone_text
            LibraryEditorRefusal.MAY_NOT_EDIT -> Res.string.artifact_edit_may_not
            LibraryEditorRefusal.BLOCKED -> Res.string.artifact_edit_blocked
            LibraryEditorRefusal.REQUEST_TOO_LARGE -> Res.string.artifact_edit_too_large
            LibraryEditorRefusal.TOO_OFTEN -> Res.string.artifact_edit_too_often
            else -> Res.string.artifact_edit_failed
        }
    },
    isolated(REWRITTEN_FORMULA),
)

private const val SAVE = "save"
