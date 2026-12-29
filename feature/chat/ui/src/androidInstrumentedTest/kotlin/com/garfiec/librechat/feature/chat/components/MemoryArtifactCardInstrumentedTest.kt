package com.garfiec.librechat.feature.chat.components

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.garfiec.librechat.core.ui.theme.LibreChatTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The memory row, driven through the real composable: one opened while the reply streams is still
 * open once the saved message replaces it (a different composition, as the two are different list
 * items).
 */
@RunWith(AndroidJUnit4::class)
class MemoryArtifactCardInstrumentedTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun artifact(body: String) = MemoryArtifact(title = "favourite_colour", content = body, key = "favourite_colour")

    private fun stateIs(state: String) = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, state)

    @Test
    fun aCardOpenedWhileStreamingStaysOpenWhenTheSavedMessageReplacesIt() {
        var live by mutableStateOf(true)
        composeRule.setContent {
            val store = remember { ExpansionStates() }
            LibreChatTheme {
                CompositionLocalProvider(
                    LocalExpansionStates provides store,
                    LocalExpansionScope provides ExpansionPane.PRIMARY,
                ) {
                    val stateKey = memoryCardStateKey("call_1", 0)
                    if (live) {
                        key("live") { MemoryArtifactCard(artifact(LONG_BODY), stateKey = stateKey, live = true) }
                    } else {
                        key("saved") { MemoryArtifactCard(artifact(LONG_BODY), stateKey = stateKey) }
                    }
                }
            }
        }
        val row = composeRule.onNode(hasText("favourite_colour", substring = true) and hasClickAction())
        row.assert(stateIs(COLLAPSED))
        row.performClick()
        row.assert(stateIs(EXPANDED))

        live = false
        composeRule.waitForIdle()
        composeRule.onNode(hasText("favourite_colour", substring = true) and hasClickAction()).assert(stateIs(EXPANDED))
        composeRule.onNode(hasText(LONG_BODY)).assertExists()
    }

    private companion object {
        val LONG_BODY = "The user prefers concise answers with code first and explanations after. ".repeat(8).trim()
        const val EXPANDED = "Expanded"
        const val COLLAPSED = "Collapsed"
    }
}
