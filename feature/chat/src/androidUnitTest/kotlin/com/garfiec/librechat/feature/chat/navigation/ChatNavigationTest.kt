package com.garfiec.librechat.feature.chat.navigation

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import com.garfiec.librechat.core.common.BackendBuildClass
import com.garfiec.librechat.core.common.DetectedBackend
import com.garfiec.librechat.core.ui.theme.LibreChatTheme
import com.garfiec.librechat.feature.chat.components.artifact.Artifact
import com.garfiec.librechat.feature.chat.components.artifact.ArtifactPlace
import com.garfiec.librechat.feature.chat.components.artifact.ArtifactViewerHandoff
import com.garfiec.librechat.feature.chat.screen.ArtifactFullscreenScreen
import com.google.common.truth.Truth.assertThat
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
class ChatNavigationTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun artifactsAreEditedOnlyOnAServerThatRefusesStaleEdits() {
        fun isOffered(version: String, kind: BackendBuildClass) = refusesStaleArtifactEdits(DetectedBackend(version, kind))
        assertThat(isOffered("0.9.0-rc1", BackendBuildClass.RC)).isTrue()
        assertThat(isOffered("0.8.9", BackendBuildClass.OFFICIAL)).isFalse()
        assertThat(isOffered("0.8.4", BackendBuildClass.OFFICIAL)).isFalse()
        assertThat(refusesStaleArtifactEdits(null)).isFalse()
    }

    @Test
    fun theFullScreenViewerIsBackOnTheVersionThatWasEdited() {
        val versions = listOf("first", "second", "third").mapIndexed { at, code ->
            Artifact("a", "code", "Pier", null, code, at + 1, place = ArtifactPlace("c1", "m$at", 0, listOf("a")))
        }
        val handoff = ArtifactViewerHandoff().apply { put(versions[2], versions) }
        val koin = koinApplication { modules(module { single { handoff } }) }
        var isEditing by mutableStateOf(false)
        var backs = 0
        composeRule.setContent {
            KoinIsolatedContext(koin) {
                LibreChatTheme { if (!isEditing) ArtifactFullscreenScreen("a", version = 3, onBack = { backs++ }) }
            }
        }
        composeRule.onNodeWithText("third").assertExists()

        handoff.turnTo(ArtifactViewerHandoff.Entry(versions[0], versions))
        isEditing = true
        composeRule.waitForIdle()
        isEditing = false
        composeRule.onNodeWithText("first").assertExists()
        // A save that ends only now is shown too.
        composeRule.runOnIdle { handoff.edited(versions[0].place!!, "edited") }
        composeRule.onNodeWithText("edited").assertExists()
        assertThat(backs).isEqualTo(0)
    }

    @Test
    fun aSaveThatFailedAfterItsEditorClosedIsToldOnceInItsChat() {
        val handoff = ArtifactViewerHandoff()
        val koin = koinApplication { modules(module { single { handoff } }) }
        var chat by mutableStateOf("c2")
        composeRule.setContent {
            KoinIsolatedContext(koin) { LibreChatTheme { ProvideFileNotice(chat) {} } }
        }
        composeRule.runOnIdle { handoff.unsaved = ArtifactViewerHandoff.Unsaved(ArtifactPlace("c1", "m1", 0, listOf("a")), isKept = true) }
        composeRule.waitForIdle()
        assertThat(handoff.unsaved).isNotNull()
        chat = "c1"
        composeRule.onNodeWithText("Your text is kept", substring = true).assertExists()
        assertThat(handoff.unsaved).isNull()
    }
}
