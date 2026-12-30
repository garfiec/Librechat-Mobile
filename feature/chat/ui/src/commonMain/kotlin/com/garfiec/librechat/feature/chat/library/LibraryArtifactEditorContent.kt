package com.garfiec.librechat.feature.chat.library

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Description
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.exhibits.isolated
import com.garfiec.librechat.core.model.exhibits.visible
import com.garfiec.librechat.core.ui.components.AdaptiveDivider
import com.garfiec.librechat.core.ui.components.AdaptiveScaffold
import com.garfiec.librechat.core.ui.components.AdaptiveTextButton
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
import com.garfiec.librechat.core.ui.platform.formatFileSize
import com.garfiec.librechat.feature.chat.components.CodeEditor
import com.garfiec.librechat.feature.chat.components.MAX_EDITED_BYTES
import com.garfiec.librechat.feature.chat.components.codeTextStyle
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.resources.cd_close
import com.garfiec.librechat.feature.chat.resources.edit
import com.garfiec.librechat.feature.chat.resources.library_code_load_failed
import com.garfiec.librechat.feature.chat.resources.library_code_not_text
import com.garfiec.librechat.feature.chat.resources.library_edit_arrived
import com.garfiec.librechat.feature.chat.resources.library_edit_arrived_other
import com.garfiec.librechat.feature.chat.resources.library_edit_blocked
import com.garfiec.librechat.feature.chat.resources.library_edit_build_failed
import com.garfiec.librechat.feature.chat.resources.library_edit_build_unavailable
import com.garfiec.librechat.feature.chat.resources.library_edit_changed
import com.garfiec.librechat.feature.chat.resources.library_edit_check_again
import com.garfiec.librechat.feature.chat.resources.library_edit_conflict_other
import com.garfiec.librechat.feature.chat.resources.library_edit_conflict_same
import com.garfiec.librechat.feature.chat.resources.library_edit_failed
import com.garfiec.librechat.feature.chat.resources.library_edit_file_too_large
import com.garfiec.librechat.feature.chat.resources.library_edit_file_too_large_limit
import com.garfiec.librechat.feature.chat.resources.library_edit_gone
import com.garfiec.librechat.feature.chat.resources.library_edit_may_not_edit
import com.garfiec.librechat.feature.chat.resources.library_edit_mixed
import com.garfiec.librechat.feature.chat.resources.library_edit_mixed_body
import com.garfiec.librechat.feature.chat.resources.library_edit_not_kept
import com.garfiec.librechat.feature.chat.resources.library_edit_not_made
import com.garfiec.librechat.feature.chat.resources.library_edit_not_yet
import com.garfiec.librechat.feature.chat.resources.library_edit_not_yet_undone
import com.garfiec.librechat.feature.chat.resources.library_edit_note_limit
import com.garfiec.librechat.feature.chat.resources.library_edit_offline
import com.garfiec.librechat.feature.chat.resources.library_edit_on_top
import com.garfiec.librechat.feature.chat.resources.library_edit_problem_at
import com.garfiec.librechat.feature.chat.resources.library_edit_publish
import com.garfiec.librechat.feature.chat.resources.library_edit_replace
import com.garfiec.librechat.feature.chat.resources.library_edit_request_too_large
import com.garfiec.librechat.feature.chat.resources.library_edit_see_version
import com.garfiec.librechat.feature.chat.resources.library_edit_signed_out
import com.garfiec.librechat.feature.chat.resources.library_edit_text_of
import com.garfiec.librechat.feature.chat.resources.library_edit_too_large
import com.garfiec.librechat.feature.chat.resources.library_edit_too_large_limit
import com.garfiec.librechat.feature.chat.resources.library_edit_too_often
import com.garfiec.librechat.feature.chat.resources.library_edit_unclear
import com.garfiec.librechat.feature.chat.resources.library_edit_version
import com.garfiec.librechat.feature.chat.resources.library_edit_version_too_large
import com.garfiec.librechat.feature.chat.resources.library_viewer_load_failed
import com.garfiec.librechat.feature.chat.resources.shared_artifact_gone
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

class LibraryArtifactEditorActions(
    val onBack: () -> Unit = {},
    val onRetry: () -> Unit = {},
    val onChoose: (LibraryCodeFile) -> Unit = {},
    /** Asks for a note first. */
    val onPublish: () -> Unit = {},
    val onPublishOnTop: () -> Unit = {},
    val onSeeVersion: (Int) -> Unit = {},
    /** Asks first. */
    val onReplace: () -> Unit = {},
    val onCheckAgain: () -> Unit = {},
    val onProblem: (LibraryBuildProblem) -> Unit = {},
    val question: LibraryEditorQuestionActions = LibraryEditorQuestionActions(),
)

/** Text files of an artifact being changed, one on screen at a time. */
@Composable
fun LibraryArtifactEditorContent(
    state: LibraryArtifactEditorUiState,
    actions: LibraryArtifactEditorActions,
    modifier: Modifier = Modifier,
    isKeyboardUp: Boolean = WindowInsets.ime.getBottom(LocalDensity.current) > 0,
) {
    PlatformBackHandler(enabled = state.changed.isNotEmpty() || state.publishing, onBack = actions.onBack)
    AdaptiveScaffold(
        modifier = modifier,
        topBar = {
            AdaptiveTopBar(
                spec = AdaptiveTopBarSpec(
                    navigation = BarNavigation(BarIcons.Close, stringResource(Res.string.cd_close), actions.onBack),
                    title = BarTitle(
                        text = state.file?.let { visible(it.path.substringAfterLast('/')) } ?: stringResource(Res.string.edit),
                        maxLines = 1,
                        subtitle = state.version?.let { stringResource(Res.string.library_edit_version, it) },
                    ),
                    actions = listOf(publishAction(state, actions.onPublish)),
                ),
            )
        },
    ) { padding ->
        BoxWithConstraints(Modifier.fillMaxSize().padding(padding).imePadding()) {
            // With the keyboard up on a small screen, a long notice leaves the text its half.
            val noticeHeight = maxHeight / 2
            // Where that would leave under three lines of text, only what must be seen stays: over the text
            // when a line and a half fit below, otherwise at its side.
            val line = with(LocalDensity.current) { codeTextStyle().lineHeight.toDp() }
            val isTight = isKeyboardUp && maxHeight < 96.dp + line * 6
            val isBeside = isTight && maxHeight < 8.dp + line * 2.5f && (state.notKept || state.notice != null)
            val isStacked = maxWidth < 600.dp && maxHeight >= line * 5
            val half = maxWidth / 2
            Column(Modifier.fillMaxSize()) {
                if (isTight) {
                    if (!isBeside) NoticeLines(state, isStacked)
                } else {
                    Column(Modifier.heightIn(max = noticeHeight).verticalScroll(rememberScrollState())) {
                        if (state.notKept) Notice(stringResource(Res.string.library_edit_not_kept), isError = true)
                        state.notice?.let { Notice(it, state, actions) }
                    }
                    state.file?.let { FileRow(it, state, actions.onChoose) }
                }
                AdaptiveDivider()
                Box(Modifier.weight(1f).fillMaxWidth()) {
                    Box(Modifier.padding(end = if (isBeside) half else 0.dp)) { EditorBody(state, actions.onRetry) }
                    if (isBeside) Box(Modifier.align(Alignment.TopEnd).width(half)) { NoticeLines(state, isStacked = false) }
                }
            }
        }
    }
    state.question?.let { LibraryEditorQuestions(it, actions.question) }
}

@Composable
private fun publishAction(state: LibraryArtifactEditorUiState, onPublish: () -> Unit): BarAction {
    val label = stringResource(Res.string.library_edit_publish)
    return if (state.publishing) {
        BarAction.Icon(PUBLISH, BarIcons.Confirm, label, busy = true, onClick = {})
    } else {
        BarAction.Text(PUBLISH, label, BarIcons.Confirm, enabled = state.changed.isNotEmpty(), onClick = onPublish)
    }
}

@Composable
private fun FileRow(file: LibraryCodeFile, state: LibraryArtifactEditorUiState, onChoose: (LibraryCodeFile) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(end = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        LibraryFileChooser(file, state.files, onChoose, Modifier.weight(1f), state.changed)
        val count = state.changed.size
        if (count > 0) {
            Text(
                text = pluralStringResource(Res.plurals.library_edit_changed, count, count),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
                modifier = Modifier.widthIn(max = 160.dp)
                    .clip(MaterialTheme.shapes.small)
                    .background(MaterialTheme.colorScheme.secondaryContainer)
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
    }
}

@Composable
private fun EditorBody(state: LibraryArtifactEditorUiState, onRetry: () -> Unit) {
    val file = state.file
    val name = file?.let { isolated(it.path.substringAfterLast('/')) }.orEmpty()
    when (val content = state.content) {
        LibraryEditorContent.Loading -> LoadingIndicator()
        LibraryEditorContent.Failed -> ErrorBanner(
            message = stringResource(if (file == null) Res.string.library_viewer_load_failed else Res.string.library_code_load_failed),
            onRetry = onRetry,
        )
        LibraryEditorContent.Gone -> ErrorBanner(message = stringResource(Res.string.shared_artifact_gone))
        LibraryEditorContent.NotText -> NotEditable(stringResource(Res.string.library_code_not_text, name))
        LibraryEditorContent.TooLarge -> NotEditable(
            title = stringResource(Res.string.library_edit_too_large, name),
            reason = stringResource(Res.string.library_edit_too_large_limit, formatFileSize(MAX_EDITED_BYTES.toLong())),
        )
        LibraryEditorContent.MixedLineEndings ->
            NotEditable(stringResource(Res.string.library_edit_mixed, name), stringResource(Res.string.library_edit_mixed_body))
        // Another file starts at its top, not where the last one was scrolled to.
        is LibraryEditorContent.Text -> key(content.field) {
            CodeEditor(
                field = content.field,
                label = stringResource(Res.string.library_edit_text_of, name),
                modifier = Modifier.fillMaxSize(),
                mark = state.mark?.takeIf { it.path == file?.path },
                readOnly = state.publishing,
            )
        }
    }
}

@Composable
private fun NotEditable(title: String, reason: String? = null) = BoxWithConstraints {
    EmptyState(
        title = title,
        modifier = Modifier.verticalScroll(rememberScrollState()).heightIn(min = maxHeight).padding(16.dp),
        description = reason,
        icon = Icons.Outlined.Description,
    )
}

/** A line of each notice, which closes the keyboard when tapped, to make room for all it says and offers. */
@Composable
private fun NoticeLines(state: LibraryArtifactEditorUiState, isStacked: Boolean) {
    val lines = listOfNotNull(
        if (state.notKept) stringResource(Res.string.library_edit_not_kept) to true else null,
        state.notice?.let { it.text(hasChanges = state.changed.isNotEmpty()) to it.isError },
    )
    if (isStacked) {
        Column { lines.forEach { (text, isError) -> NoticeLine(text, isError, Modifier.fillMaxWidth()) } }
    } else {
        Row { lines.forEach { (text, isError) -> NoticeLine(text, isError, Modifier.weight(1f)) } }
    }
}

@Composable
private fun NoticeLine(text: String, isError: Boolean, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val focus = LocalFocusManager.current
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = if (isError) colors.onErrorContainer else colors.onSurface,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier.background(if (isError) colors.errorContainer else colors.surfaceContainerHigh)
            .clickable(role = Role.Button) { focus.clearFocus() }
            .semantics { liveRegion = LiveRegionMode.Polite }
            .padding(horizontal = 16.dp, vertical = 4.dp),
    )
}

@Composable
private fun Notice(text: String, isError: Boolean, more: @Composable () -> Unit = {}) {
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxWidth()
            .background(if (isError) colors.errorContainer else colors.surfaceContainerHigh)
            .padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = if (isError) colors.onErrorContainer else colors.onSurface,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite }.padding(bottom = 8.dp),
        )
        more()
    }
}

@Composable
private fun Notice(notice: LibraryEditorNotice, state: LibraryArtifactEditorUiState, actions: LibraryArtifactEditorActions) {
    val enabled = !state.publishing
    Notice(notice.text(hasChanges = state.changed.isNotEmpty()), notice.isError) {
        if (notice is LibraryEditorNotice.BuildFailed) notice.problems.forEach { Problem(it, actions.onProblem) }
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            when (notice) {
                is LibraryEditorNotice.Conflict -> if (notice.paths.isEmpty()) {
                    NoticeButton(stringResource(Res.string.library_edit_on_top), enabled, actions.onPublishOnTop)
                } else {
                    NoticeButton(stringResource(Res.string.library_edit_see_version, notice.version), enabled) {
                        actions.onSeeVersion(notice.version)
                    }
                    NoticeButton(stringResource(Res.string.library_edit_replace), enabled, actions.onReplace)
                }
                LibraryEditorNotice.Unclear, is LibraryEditorNotice.NotYet ->
                    NoticeButton(stringResource(Res.string.library_edit_check_again), enabled, actions.onCheckAgain)
                else -> Unit
            }
        }
    }
}

@Composable
private fun NoticeButton(label: String, enabled: Boolean, onClick: () -> Unit) =
    AdaptiveTextButton(onClick = onClick, enabled = enabled) { Text(label) }

/** Where the build failed, which opens there when the build says so. */
@Composable
private fun Problem(problem: LibraryBuildProblem, onOpen: (LibraryBuildProblem) -> Unit) {
    val color = MaterialTheme.colorScheme.onErrorContainer
    val path = problem.path
    val line = problem.line
    val opens = if (path != null && line != null) Modifier.clickable(role = Role.Button) { onOpen(problem) } else Modifier
    Column(Modifier.fillMaxWidth().then(opens).heightIn(min = 48.dp).padding(vertical = 4.dp), Arrangement.Center) {
        if (path != null) {
            Text(
                text = if (line != null) stringResource(Res.string.library_edit_problem_at, visible(path), line) else visible(path),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = color,
            )
        }
        Text(visible(problem.message), style = MaterialTheme.typography.bodySmall, color = color)
    }
}

private val LibraryEditorNotice.isError: Boolean
    get() = when (this) {
        is LibraryEditorNotice.Conflict -> paths.isNotEmpty()
        is LibraryEditorNotice.Arrived, is LibraryEditorNotice.NotMade, is LibraryEditorNotice.NotYet, LibraryEditorNotice.Unclear -> false
        is LibraryEditorNotice.BuildFailed, is LibraryEditorNotice.FileTooLarge,
        is LibraryEditorNotice.Refused,
        -> true
    }

/** File names of an artifact as they stand in a sentence. */
internal fun List<String>.named(): String = joinToString(", ", transform = ::isolated)

@Composable
private fun LibraryEditorNotice.text(hasChanges: Boolean): String = when (this) {
    is LibraryEditorNotice.Conflict -> if (paths.isEmpty()) {
        stringResource(Res.string.library_edit_conflict_other, version)
    } else {
        stringResource(Res.string.library_edit_conflict_same, version, paths.named())
    }
    is LibraryEditorNotice.BuildFailed -> stringResource(Res.string.library_edit_build_failed)
    is LibraryEditorNotice.FileTooLarge -> limit?.let {
        stringResource(Res.string.library_edit_file_too_large_limit, isolated(path), formatFileSize(it))
    } ?: stringResource(Res.string.library_edit_file_too_large, isolated(path))
    LibraryEditorNotice.Unclear -> stringResource(Res.string.library_edit_unclear)
    is LibraryEditorNotice.NotYet ->
        stringResource(if (hasChanges) Res.string.library_edit_not_yet else Res.string.library_edit_not_yet_undone, version)
    is LibraryEditorNotice.NotMade -> stringResource(Res.string.library_edit_not_made, version)
    is LibraryEditorNotice.Arrived ->
        stringResource(if (hasChanges) Res.string.library_edit_arrived_other else Res.string.library_edit_arrived, version)
    is LibraryEditorNotice.Refused -> stringResource(reason.text)
}

private val LibraryEditorRefusal.text
    get() = when (this) {
        LibraryEditorRefusal.OFFLINE -> Res.string.library_edit_offline
        LibraryEditorRefusal.SIGNED_OUT -> Res.string.library_edit_signed_out
        LibraryEditorRefusal.GONE -> Res.string.library_edit_gone
        LibraryEditorRefusal.MAY_NOT_EDIT -> Res.string.library_edit_may_not_edit
        LibraryEditorRefusal.BUILD_UNAVAILABLE -> Res.string.library_edit_build_unavailable
        LibraryEditorRefusal.BLOCKED -> Res.string.library_edit_blocked
        LibraryEditorRefusal.VERSION_TOO_LARGE -> Res.string.library_edit_version_too_large
        LibraryEditorRefusal.REQUEST_TOO_LARGE -> Res.string.library_edit_request_too_large
        LibraryEditorRefusal.NOTE_LIMIT -> Res.string.library_edit_note_limit
        LibraryEditorRefusal.TOO_OFTEN -> Res.string.library_edit_too_often
        LibraryEditorRefusal.OTHER -> Res.string.library_edit_failed
    }

private const val PUBLISH = "publish"
