package com.garfiec.librechat.core.ui.components

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.compose.ui.test.withKeysDown
import kotlin.test.Test
import kotlin.test.assertFailsWith

@OptIn(ExperimentalTestApi::class)
class CharacterPaletteShortcutIosTest {

    /** When this stops throwing, CMP-11234 is fixed and [blockCharacterPaletteShortcut] can go. */
    @Test
    fun theChordCrashesAnUnguardedField() = runComposeUiTest {
        setContent { Field() }
        focusField()
        assertFailsWith<NotImplementedError> { pressChord() }
    }

    @Test
    fun theGuardSwallowsTheChordAndLeavesTypingAlone() = runComposeUiTest {
        setContent { Box(Modifier.blockCharacterPaletteShortcut()) { Field() } }
        focusField()
        pressChord()
        onNodeWithTag(FIELD).performTextInput("a")
        onNodeWithTag(FIELD).assertTextEquals("a")
    }

    @Test
    fun aFieldInADialogIsGuarded() = runComposeUiTest {
        setContent { AdaptiveDialog(onDismissRequest = {}) { Field() } }
        focusField()
        pressChord()
    }

    @Composable
    private fun Field() {
        var text by remember { mutableStateOf("") }
        TextField(value = text, onValueChange = { text = it }, modifier = Modifier.testTag(FIELD))
    }

    private fun ComposeUiTest.focusField() {
        onNodeWithTag(FIELD).performClick()
        onNodeWithTag(FIELD).assertIsFocused()
    }

    private fun ComposeUiTest.pressChord() {
        onNodeWithTag(FIELD).performKeyInput {
            withKeysDown(listOf(Key.CtrlLeft, Key.MetaLeft)) { pressKey(Key.Spacebar) }
        }
        waitForIdle()
    }

    private companion object {
        const val FIELD = "field"
    }
}
