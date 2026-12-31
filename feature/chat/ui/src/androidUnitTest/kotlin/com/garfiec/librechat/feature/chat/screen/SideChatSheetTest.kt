package com.garfiec.librechat.feature.chat.screen

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performFirstLinkClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import com.garfiec.librechat.core.common.datetime.DateTimeFormatPrefs
import com.garfiec.librechat.core.model.ContentType
import com.garfiec.librechat.core.model.Message
import com.garfiec.librechat.core.model.content.AgentToolCall
import com.garfiec.librechat.core.model.content.MessageContentPart
import com.garfiec.librechat.core.model.preferences.SideChatStorage
import com.garfiec.librechat.core.ui.components.LocalServerUrl
import com.garfiec.librechat.core.ui.datetime.ProvideDateTimeFormat
import com.garfiec.librechat.core.ui.theme.LibreChatTheme
import com.garfiec.librechat.feature.chat.components.LocalOpenLibraryArtifact
import com.garfiec.librechat.feature.chat.components.LocalParsedMarkdownCache
import com.garfiec.librechat.feature.chat.components.ParsedMarkdownCache
import com.garfiec.librechat.feature.chat.components.artifact.LocalOpenArtifact
import com.garfiec.librechat.feature.chat.viewmodel.ChatActions
import com.garfiec.librechat.feature.chat.viewmodel.SideChatState
import com.google.common.truth.Truth.assertThat
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SideChatSheetTest {

    @get:Rule
    val composeRule = createComposeRule()

    /** The viewer opens in the chat's own window, which the sheet covers. */
    @Test
    fun openingAnArtifactPutsTheSideChatAway() {
        val events = mutableListOf<String>()
        val actions = mockk<ChatActions>(relaxed = true) {
            every { closeSideChat() } answers { events += "close" }
        }
        val reply = Message(
            messageId = "m1",
            conversationId = "c1",
            text = ":::artifact{identifier=\"a\" type=\"text/html\" title=\"Chart page\"}\n```html\n<p>x</p>\n```\n:::",
            isCreatedByUser = false,
        )

        composeRule.setContent {
            LibreChatTheme {
                CompositionLocalProvider(LocalOpenArtifact provides { artifact, _ -> events += artifact.title }) {
                    SideChatSheetHost(
                        stateFlow = MutableStateFlow(SideChatState(open = true, turns = listOf(reply))),
                        look = SideChatLook(senderName = "AI", avatar = null, baseUrl = ""),
                        actions = actions,
                    )
                }
            }
        }
        composeRule.onNodeWithText("Chart page").performClick()

        composeRule.runOnIdle { assertThat(events).containsExactly("close", "Chart page").inOrder() }
    }

    /** The text its viewer hands back to the chat would land under the sheet. */
    @Test
    fun openingALibraryArtifactPutsTheSideChatAway() {
        val events = mutableListOf<String>()
        val actions = mockk<ChatActions>(relaxed = true) {
            every { closeSideChat() } answers { events += "close" }
        }
        val links = object : UriHandler {
            override fun openUri(uri: String) {
                events += uri
            }
        }
        fun reply(id: String, text: String) = Message(messageId = id, conversationId = "c1", text = text, isCreatedByUser = false)
        val turns = listOf(
            reply("m1", "").copy(
                content = listOf(
                    MessageContentPart(
                        type = ContentType.TOOL_CALL,
                        toolCall = AgentToolCall(
                            id = "t1",
                            name = "create_artifact",
                            output = """{"artifact_id":"a1","version":1,"kind":"html","title":"Plan"}""",
                        ),
                    ),
                ),
            ),
            reply("m2", "[Mine](https://chat.example.com/a/a2)"),
            reply("m3", "[Other](https://example.com/)"),
        )

        composeRule.setContent {
            LibreChatTheme {
                CompositionLocalProvider(
                    LocalOpenLibraryArtifact provides { id, _ -> events += id },
                    LocalUriHandler provides links,
                    LocalServerUrl provides "https://chat.example.com",
                    LocalParsedMarkdownCache provides remember { ParsedMarkdownCache() },
                ) {
                    SideChatSheetHost(
                        stateFlow = MutableStateFlow(SideChatState(open = true, turns = turns)),
                        look = SideChatLook(senderName = "AI", avatar = null, baseUrl = ""),
                        actions = actions,
                    )
                }
            }
        }
        composeRule.onNodeWithText("Plan", substring = true).performSemanticsAction(SemanticsActions.OnClick)
        // Links are there only once their text has been parsed, which happens in the background.
        for (link in listOf("Mine", "Other")) {
            composeRule.waitUntil(timeoutMillis = 10_000) { composeRule.onAllNodesWithText(link).fetchSemanticsNodes().isNotEmpty() }
        }
        composeRule.onNodeWithText("Mine").performScrollTo().performFirstLinkClick()
        composeRule.onNodeWithText("Other").performScrollTo().performFirstLinkClick()

        composeRule.runOnIdle {
            assertThat(events)
                .containsExactly("close", "a1", "close", "https://chat.example.com/a/a2", "https://example.com/")
                .inOrder()
        }
    }

    @Test
    fun aDraftIsKeptForItsOwnSideChat() {
        val state = MutableStateFlow(SideChatState(open = true, currentId = 0))
        val actions = mockk<ChatActions>(relaxed = true) {
            every { closeSideChat() } answers { state.value = state.value.copy(open = false) }
        }
        composeRule.setContent {
            LibreChatTheme {
                CompositionLocalProvider(LocalOpenArtifact provides { _, _ -> }) {
                    SideChatSheetHost(state, SideChatLook(senderName = "AI", avatar = null, baseUrl = ""), actions)
                }
            }
        }
        val reply = Message(
            messageId = "m1",
            conversationId = "c1",
            text = ":::artifact{identifier=\"a\" type=\"text/html\" title=\"Chart page\"}\n```html\n<p>x</p>\n```\n:::",
            isCreatedByUser = false,
        )
        composeRule.runOnIdle { state.value = state.value.copy(turns = listOf(reply)) }
        composeRule.onNode(hasSetTextAction()).performTextInput("half a question")

        composeRule.onNodeWithText("Chart page").performClick()
        composeRule.onNodeWithText("half a question").assertDoesNotExist()
        composeRule.runOnIdle { state.value = state.value.copy(open = true) }
        composeRule.onNodeWithText("half a question").assertExists()

        // A switch made in the sheet carries it along, as it does the quotes.
        composeRule.runOnIdle { state.value = state.value.copy(currentId = 1) }
        composeRule.onNodeWithText("half a question").assertExists()

        composeRule.onNodeWithText("Chart page").performClick()
        composeRule.runOnIdle { state.value = state.value.copy(open = true, currentId = 2) }
        composeRule.onNodeWithText("half a question").assertDoesNotExist()
    }

    /** After process death the text is restored, but the side chat it was for is gone. */
    @Test
    fun aRestoredDraftIsNotGivenToAnotherSideChat() {
        val restoration = StateRestorationTester(composeRule)
        var state = MutableStateFlow(SideChatState(open = true, currentId = 7))
        restoration.setContent {
            LibreChatTheme {
                SideChatSheetHost(state, SideChatLook(senderName = "AI", avatar = null, baseUrl = ""), mockk(relaxed = true))
            }
        }
        composeRule.onNode(hasSetTextAction()).performTextInput("half a question")

        restoration.emulateSavedInstanceStateRestore()
        composeRule.onNodeWithText("half a question").assertExists()

        state = MutableStateFlow(SideChatState(open = true, currentId = 8))
        restoration.emulateSavedInstanceStateRestore()
        composeRule.onNodeWithText("half a question").assertDoesNotExist()
    }

    @Test
    fun theTypeOfSideChatIsChangedFromTheSwitcher() {
        val state = MutableStateFlow(SideChatState(open = true, storageChoice = SideChatStorage.TEMPORARY))
        val actions = mockk<ChatActions>(relaxed = true) {
            every { setSideChatStorage(any()) } answers { state.value = state.value.copy(storageChoice = firstArg()) }
        }
        composeRule.setContent {
            ProvideDateTimeFormat(DateTimeFormatPrefs()) {
                LibreChatTheme {
                    SideChatSheetHost(state, SideChatLook(senderName = "AI", avatar = null, baseUrl = ""), actions)
                }
            }
        }
        composeRule.onNodeWithText("Side chat").performClick()
        composeRule.onNodeWithText("Switchboard side chats").performClick()
        composeRule.onNodeWithText("LibreChat side chats").performClick()
        composeRule.runOnIdle { assertThat(state.value.storageChoice).isEqualTo(SideChatStorage.TEMPORARY) }
        composeRule.onNodeWithText("Save").performClick()
        composeRule.runOnIdle { assertThat(state.value.storageChoice).isEqualTo(SideChatStorage.SAVED) }

        // No choice to make here: an older server, or a temporary chat.
        composeRule.runOnIdle { state.value = state.value.copy(storageChoice = null) }
        composeRule.onNodeWithText("Side chat").performClick()
        composeRule.onNodeWithText("New side chat").assertExists()
        composeRule.onNodeWithText("Switchboard side chats").assertDoesNotExist()
    }
}
