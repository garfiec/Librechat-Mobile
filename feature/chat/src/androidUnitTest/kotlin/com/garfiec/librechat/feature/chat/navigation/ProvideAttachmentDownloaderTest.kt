package com.garfiec.librechat.feature.chat.navigation

import androidx.compose.foundation.clickable
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.garfiec.librechat.core.common.result.ApiException
import com.garfiec.librechat.core.common.result.Result
import com.garfiec.librechat.core.data.repository.FileRepository
import com.garfiec.librechat.core.data.repository.ShareRepository
import com.garfiec.librechat.core.data.repository.UserRepository
import com.garfiec.librechat.core.model.Attachment
import com.garfiec.librechat.core.model.User
import com.garfiec.librechat.core.ui.media.FileAction
import com.garfiec.librechat.core.ui.theme.LibreChatTheme
import com.garfiec.librechat.feature.chat.components.rememberAttachmentFileActions
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.compose.KoinIsolatedContext
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ProvideAttachmentDownloaderTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val refused = Result.Error(ApiException(statusCode = 403, message = "Forbidden"))
    private val fileRepository = mockk<FileRepository> { coEvery { downloadAttachment(any(), any()) } returns refused }
    private val shareRepository = mockk<ShareRepository> {
        coEvery { downloadSharedFile(any(), any(), any()) } returns refused
    }
    private val userRepository = mockk<UserRepository> {
        coEvery { getUser() } returns Result.Success(mockk<User> { every { id } returns "me" })
    }
    private val koin = koinApplication {
        modules(
            module {
                single { fileRepository }
                single { shareRepository }
                single { userRepository }
            },
        )
    }

    @Test
    fun `a file opened from a shared chat downloads through the share, and a refusal is said`() {
        saveFrom(SharedChat("s1", projectId = "p1"))

        coVerify(exactly = 1) { shareRepository.downloadSharedFile("s1", "f1", "p1") }
        coVerify(exactly = 0) { fileRepository.downloadAttachment(any(), any()) }
        assertRefusalShown()
    }

    @Test
    fun `a file in the user's own chat downloads as its owner, and a refusal is said`() {
        saveFrom(sharedChat = null)

        coVerify(exactly = 1) { fileRepository.downloadAttachment(any(), "me") }
        assertRefusalShown()
    }

    /** Saves a generated file from a viewer hosted as the chat hosts it. */
    private fun saveFrom(sharedChat: SharedChat?) {
        composeRule.setContent {
            KoinIsolatedContext(koin) {
                LibreChatTheme { ProvideFileNotice { ProvideAttachmentDownloader(sharedChat) { SaveButton() } } }
            }
        }
        composeRule.onNodeWithText("Save").performClick()
        composeRule.waitForIdle()
    }

    private fun assertRefusalShown() {
        composeRule.waitUntil(5_000) {
            composeRule.onAllNodesWithText("Couldn't download plan.csv").fetchSemanticsNodes().isNotEmpty()
        }
        composeRule.onNodeWithText("Couldn't download plan.csv").assertIsDisplayed()
    }

    @Composable
    private fun SaveButton() {
        val actions = rememberAttachmentFileActions()
        Text("Save", Modifier.clickable { actions.run(Attachment(fileId = "f1", filename = "plan.csv"), FileAction.SAVE) })
    }
}
