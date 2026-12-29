package com.garfiec.librechat.feature.chat.library

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Group
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.garfiec.librechat.core.model.acl.AclState
import com.garfiec.librechat.core.model.exhibits.LibraryLinkEnd
import com.garfiec.librechat.core.ui.components.AdaptiveFilledTonalButton
import com.garfiec.librechat.core.ui.components.AdaptiveIconButton
import com.garfiec.librechat.core.ui.components.AdaptiveModalBottomSheet
import com.garfiec.librechat.core.ui.components.LowProfileDragHandle
import com.garfiec.librechat.core.ui.components.PlatformBackHandler
import com.garfiec.librechat.core.ui.components.acl.AclSharingActions
import com.garfiec.librechat.core.ui.components.acl.AclSharingSection
import com.garfiec.librechat.core.ui.components.acl.aclPublicLabel
import com.garfiec.librechat.core.ui.components.clearFocusOnTap
import com.garfiec.librechat.core.ui.datetime.rememberAbsoluteDate
import com.garfiec.librechat.feature.chat.resources.*
import com.garfiec.librechat.feature.chat.resources.Res
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

private const val PAGE_SWAP_MS = 250

@Immutable
class LibrarySharingActions(
    val onOpen: () -> Unit = {},
    val onClose: () -> Unit = {},
    val onPage: (LibrarySharingPage) -> Unit = {},
    val onCopy: (String) -> Unit = {},
    val onRetryLink: () -> Unit = {},
    val onDraftVersionChange: (Int?) -> Unit = {},
    val onDraftEndChange: (LibraryLinkEnd?) -> Unit = {},
    val onCreateLink: () -> Unit = {},
    val onVersionChange: (Int?) -> Unit = {},
    val onEndChange: (LibraryLinkEnd) -> Unit = {},
    val onReplaceAddress: () -> Unit = {},
    val onTurnOffLink: () -> Unit = {},
    val people: AclSharingActions = AclSharingActions.None,
)

/**
 * Sharing one library artifact: who can open it and its public link, each on a page of its own
 * inside the sheet. Results and refusals show in the sheet, which covers the screen's snackbar.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun LibrarySharingSheet(sharing: LibrarySharingUi, actions: LibrarySharingActions) {
    AdaptiveModalBottomSheet(
        onDismissRequest = actions.onClose,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        dragHandle = { LowProfileDragHandle() },
    ) {
        val toRoot = { actions.onPage(LibrarySharingPage.ROOT) }
        // Inside the sheet: on Android its content is its own window, so an outer handler never sees back.
        PlatformBackHandler(enabled = sharing.page != LibrarySharingPage.ROOT, onBack = toRoot)
        AnimatedContent(
            targetState = sharing.page,
            // Not on the sheet: its modifier also covers the scrim above it, and would swallow the taps that close it.
            modifier = Modifier.clearFocusOnTap(),
            transitionSpec = {
                val direction = if (targetState != LibrarySharingPage.ROOT) 1 else -1
                val fade = tween<Float>(PAGE_SWAP_MS)
                (slideInHorizontally(tween(PAGE_SWAP_MS)) { width -> direction * width } + fadeIn(fade))
                    .togetherWith(slideOutHorizontally(tween(PAGE_SWAP_MS)) { width -> -direction * width } + fadeOut(fade))
                    .using(SizeTransform { _, _ -> tween(PAGE_SWAP_MS) })
            },
            label = "librarySharingPage",
        ) { page ->
            LibrarySharingPageContent(page, sharing, actions)
        }
    }
}

@Composable
internal fun LibrarySharingPageContent(
    page: LibrarySharingPage,
    sharing: LibrarySharingUi,
    actions: LibrarySharingActions,
    modifier: Modifier = Modifier,
) {
    val scroll = rememberScrollState()
    // Both pages say what went wrong at their top, which a tap further down has out of view.
    val error = if (page == LibrarySharingPage.LINK) sharing.link?.error else (sharing.people as? AclState.Ready)?.error
    LaunchedEffect(error) { if (error != null) scroll.animateScrollTo(0) }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .imePadding()
            .verticalScroll(scroll)
            .padding(bottom = 16.dp),
    ) {
        when (page) {
            LibrarySharingPage.ROOT -> RootPage(sharing, actions)
            LibrarySharingPage.PEOPLE -> {
                PageHeader(stringResource(Res.string.library_share_people), onBack = { actions.onPage(LibrarySharingPage.ROOT) })
                AclSharingSection(
                    state = sharing.people ?: AclState.Closed,
                    publicLabel = stringResource(Res.string.library_share_everyone),
                    actions = actions.people,
                    modifier = Modifier.padding(horizontal = Gutter),
                    selfId = sharing.selfId,
                    publicHint = stringResource(everyoneHint(sharing.people)),
                )
            }
            LibrarySharingPage.LINK -> {
                PageHeader(stringResource(Res.string.library_viewer_public_link), onBack = { actions.onPage(LibrarySharingPage.ROOT) })
                sharing.link?.let { LinkPage(it, actions) }
            }
        }
    }
}

/** What anyone who is signed in may do with the artifact, or could once they are let in. */
internal fun everyoneHint(people: AclState?): StringResource {
    val role = (people as? AclState.Ready)?.takeIf { it.isPublic }?.publicRoleId.orEmpty()
    return when {
        role.endsWith("_editor") -> Res.string.library_share_everyone_editor
        role.endsWith("_owner") -> Res.string.library_share_everyone_owner
        else -> Res.string.library_share_everyone_info
    }
}

@Composable
private fun ColumnScope.RootPage(sharing: LibrarySharingUi, actions: LibrarySharingActions) {
    Text(
        text = stringResource(Res.string.library_share_title),
        style = MaterialTheme.typography.titleLarge,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(horizontal = Gutter, vertical = 8.dp).semantics { heading() },
    )
    if (sharing.people != null) {
        SheetRow(
            icon = Icons.Outlined.Group,
            title = stringResource(Res.string.library_share_people),
            subtitle = sharing.peopleSummary?.text(),
            onClick = { actions.onPage(LibrarySharingPage.PEOPLE) },
            trailing = { Chevron() },
        )
    }
    val link = sharing.link
    if (link != null) {
        // Nothing to do on its page for someone who can neither create a link nor turn one off.
        val opens = link.canPublish || link.phase != LibraryLinkPhase.OFF
        SheetRow(
            icon = Icons.Outlined.Public,
            title = stringResource(Res.string.library_viewer_public_link),
            subtitle = link.summary(),
            onClick = { actions.onPage(LibrarySharingPage.LINK) }.takeIf { opens },
            trailing = { if (opens) Chevron() },
        )
        link.url?.let { url ->
            var copied by remember(url) { mutableStateOf(false) }
            AdaptiveFilledTonalButton(
                onClick = {
                    actions.onCopy(url)
                    copied = true
                },
                modifier = Modifier.fillMaxWidth().padding(horizontal = Gutter, vertical = 8.dp),
            ) {
                Text(stringResource(if (copied) Res.string.library_viewer_link_copied else Res.string.library_share_copy))
            }
        }
    }
    Note(stringResource(Res.string.library_share_copies_note), Modifier.padding(top = 8.dp))
}

@Composable
private fun PageHeader(title: String, onBack: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 12.dp, end = Gutter),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        AdaptiveIconButton(onClick = onBack) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(Res.string.cd_back))
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.semantics { heading() },
        )
    }
}

@Composable
private fun Chevron() = Icon(
    Icons.AutoMirrored.Filled.KeyboardArrowRight,
    contentDescription = null,
    tint = MaterialTheme.colorScheme.onSurfaceVariant,
)

@Composable
private fun LibraryPeopleSummary.text(): String? {
    if (everyone) return aclPublicLabel(stringResource(Res.string.library_share_everyone), everyoneRoleId)
    val people = listOfNotNull(stringResource(Res.string.library_share_you).takeIf { includesSelf }) + names
    return when (people.size) {
        0 -> null
        1 -> if (includesSelf) stringResource(Res.string.library_share_only_you) else people[0]
        2 -> stringResource(Res.string.library_share_two, people[0], people[1])
        3 -> stringResource(Res.string.library_share_three, people[0], people[1], people[2])
        else -> pluralStringResource(Res.plurals.library_share_more, people.size - 2, people[0], people[1], people.size - 2)
    }
}

@Composable
private fun LibraryLinkUi.summary(): String? {
    val end = endsAt?.let { rememberAbsoluteDate(it) }
    val version = version
    return when (phase) {
        LibraryLinkPhase.LOADING -> null
        LibraryLinkPhase.FAILED -> stringResource(Res.string.library_link_load_failed)
        LibraryLinkPhase.OFF -> stringResource(if (canPublish) Res.string.library_share_link_off else Res.string.library_link_no_role_off)
        LibraryLinkPhase.ENDED -> stringResource(Res.string.library_share_link_ended, end.orEmpty())
        LibraryLinkPhase.ON -> when {
            version != null && end != null -> stringResource(Res.string.library_share_link_on_version_until, version, end)
            version != null -> stringResource(Res.string.library_share_link_on_version, version)
            end != null -> stringResource(Res.string.library_share_link_on_newest_until, end)
            else -> stringResource(Res.string.library_share_link_on_newest)
        }
    }
}
