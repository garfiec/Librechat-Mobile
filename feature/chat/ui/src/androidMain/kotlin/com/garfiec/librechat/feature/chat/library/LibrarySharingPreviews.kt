package com.garfiec.librechat.feature.chat.library

import androidx.compose.runtime.Composable
import com.garfiec.librechat.core.model.AccessRole
import com.garfiec.librechat.core.model.Principal
import com.garfiec.librechat.core.model.PrincipalType
import com.garfiec.librechat.core.model.acl.AclEntry
import com.garfiec.librechat.core.model.acl.AclSearch
import com.garfiec.librechat.core.model.acl.AclState
import com.garfiec.librechat.core.model.exhibits.LibraryLinkEnd
import com.garfiec.librechat.core.model.ui.UiStyle
import com.garfiec.librechat.core.ui.components.AdaptiveSheetSurface
import com.garfiec.librechat.core.ui.preview.PreviewNarrowScreens
import com.garfiec.librechat.core.ui.theme.LibreChatTheme

private val roles = listOf("artifact_viewer", "artifact_editor", "artifact_owner").map { AccessRole(accessRoleId = it) }

private val people = AclState.Ready(
    entries = listOf(
        AclEntry(Principal(PrincipalType.USER, id = "me", name = "Garfie", accessRoleId = "artifact_owner"), locked = true),
        AclEntry(
            Principal(PrincipalType.USER, id = "u2", name = "Priya Nair", email = "priya@example.com", accessRoleId = "artifact_editor"),
            locked = false,
            roles = roles,
        ),
        AclEntry(
            Principal(PrincipalType.GROUP, id = "g1", name = "Design team", accessRoleId = "artifact_viewer"),
            locked = false,
            roles = roles,
        ),
    ),
    isPublic = false,
    canSharePublic = true,
    canSearch = true,
    roles = roles,
    grantRoleId = "artifact_viewer",
    changesRoles = true,
    search = AclSearch(
        query = "sam",
        results = listOf(Principal(PrincipalType.USER, id = "u3", name = "Sam Ortiz", email = "sam@example.com")),
    ),
)

private val on = LibraryLinkUi(
    phase = LibraryLinkPhase.ON,
    url = "https://chat.example.com/share/artifact/kT7mQ2xw",
    version = 4,
    endsAt = "2027-01-27T10:00:00.000Z",
    canPublish = true,
    shownVersion = 5,
    newestVersion = 5,
    ends = listOf(LibraryLinkEnd(7), LibraryLinkEnd(null)),
)

private val off = on.copy(
    phase = LibraryLinkPhase.OFF,
    url = null,
    version = null,
    endsAt = null,
    draftVersion = 4,
    shownVersion = 4,
    hidden = listOf(LibraryHiddenRow("Revenue chart", LibraryHiddenReason.NO_LINK)),
)

private val sharing = LibrarySharingUi(
    people = people,
    peopleSummary = LibraryPeopleSummary(everyone = false, includesSelf = true, names = listOf("Priya Nair", "Design team")),
    selfId = "me",
    link = on,
)

@Composable
private fun Page(page: LibrarySharingPage, link: LibraryLinkUi = on, style: UiStyle = UiStyle.MATERIAL) =
    LibreChatTheme(darkTheme = style == UiStyle.LIQUID_GLASS, uiStyle = style) {
        AdaptiveSheetSurface { LibrarySharingPageContent(page, sharing.copy(link = link), LibrarySharingActions()) }
    }

@PreviewNarrowScreens
@Composable
private fun SharingRootPreview() = Page(LibrarySharingPage.ROOT)

@PreviewNarrowScreens
@Composable
private fun SharingRootGlassPreview() = Page(LibrarySharingPage.ROOT, style = UiStyle.LIQUID_GLASS)

@PreviewNarrowScreens
@Composable
private fun SharingPeoplePreview() = Page(LibrarySharingPage.PEOPLE)

@PreviewNarrowScreens
@Composable
private fun SharingNewLinkPreview() = Page(LibrarySharingPage.LINK, off)

@PreviewNarrowScreens
@Composable
private fun SharingLinkOnPreview() = Page(LibrarySharingPage.LINK)

@PreviewNarrowScreens
@Composable
private fun SharingLinkEndedPreview() = Page(LibrarySharingPage.LINK, on.copy(phase = LibraryLinkPhase.ENDED, url = null))

@PreviewNarrowScreens
@Composable
private fun SharingLinkNoRolePreview() = Page(LibrarySharingPage.LINK, on.copy(canPublish = false))
