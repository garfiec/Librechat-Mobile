package com.garfiec.librechat.feature.chat.library

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import com.garfiec.librechat.core.model.acl.AclState
import com.garfiec.librechat.core.ui.theme.LibreChatTheme
import com.garfiec.librechat.feature.chat.resources.Res
import com.garfiec.librechat.feature.chat.resources.library_share_everyone_editor
import com.garfiec.librechat.feature.chat.resources.library_share_everyone_info
import com.garfiec.librechat.feature.chat.resources.library_share_everyone_owner
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LibrarySharingSheetTest {

    @get:Rule
    val composeRule = createComposeRule()

    private var closed = 0

    private fun show(sharing: LibrarySharingUi) {
        composeRule.setContent {
            LibreChatTheme { LibrarySharingSheet(sharing, LibrarySharingActions(onClose = { closed++ })) }
        }
        composeRule.waitForIdle()
    }

    @Test
    fun aTapAboveTheSheetClosesIt() {
        show(LibrarySharingUi(link = LibraryLinkUi(LibraryLinkPhase.OFF, canPublish = true)))

        composeRule.onNode(isDialog()).performTouchInput { click(Offset(width / 2f, 5f)) }
        composeRule.waitForIdle()

        assertThat(closed).isEqualTo(1)
    }

    @Test
    fun aTapInTheSheetLeavesTheSearchFieldAndKeepsTheSheet() {
        show(LibrarySharingUi(page = LibrarySharingPage.PEOPLE, people = READY))
        val search = composeRule.onNode(hasSetTextAction())
        search.performClick()
        search.assertIsFocused()

        composeRule.onAllNodesWithText("People with access")[1].performTouchInput { click() }
        composeRule.waitForIdle()

        search.assertIsNotFocused()
        assertThat(closed).isEqualTo(0)
    }

    @Test
    fun whatEveryoneMayDoFollowsTheirRole() {
        val off = READY.copy(isPublic = false, publicRoleId = "artifact_owner")
        assertThat(everyoneHint(off)).isEqualTo(Res.string.library_share_everyone_info)
        assertThat(everyoneHint(READY.copy(publicRoleId = "artifact_viewer"))).isEqualTo(Res.string.library_share_everyone_info)
        assertThat(everyoneHint(READY.copy(publicRoleId = "artifact_editor"))).isEqualTo(Res.string.library_share_everyone_editor)
        assertThat(everyoneHint(READY.copy(publicRoleId = "artifact_owner"))).isEqualTo(Res.string.library_share_everyone_owner)
    }

    private companion object {
        val READY = AclState.Ready(
            entries = emptyList(),
            isPublic = true,
            canSharePublic = true,
            canSearch = true,
            roles = emptyList(),
            grantRoleId = null,
        )
    }
}
