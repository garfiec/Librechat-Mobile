package com.garfiec.librechat.feature.chat.components

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import com.garfiec.librechat.core.ui.theme.LibreChatTheme
import com.garfiec.librechat.feature.chat.model.PresetDisplayData
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PresetPickerTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val preset = PresetDisplayData(presetId = "p1", title = "Probe preset", endpointLabel = null, model = null)
    private val deleted = mutableListOf<String>()
    private val message = "Are you sure you want to delete \"Probe preset\"?"

    private fun showPickerAndTapTrash() {
        composeRule.setContent {
            LibreChatTheme {
                PresetPicker(
                    presets = listOf(preset),
                    onPresetSelect = {},
                    onDismiss = {},
                    onDeletePreset = { deleted += it.title },
                )
            }
        }
        composeRule.onNodeWithContentDescription("Delete Probe preset").performClick()
        composeRule.waitForIdle()
    }

    @Test
    fun trashAsksBeforeDeleting() {
        showPickerAndTapTrash()

        assertWithMessage("deleting from the picker should wait for confirmation").that(deleted).isEmpty()
        composeRule.onNode(hasText(message)).assertExists()
    }

    @Test
    fun confirmDeletesThatPreset() {
        showPickerAndTapTrash()

        composeRule.onNode(hasText(message)).assertExists()
        composeRule.onNode(hasText("Delete", substring = false) and hasClickAction()).performClick()
        composeRule.waitForIdle()

        assertWithMessage("confirming should delete the preset").that(deleted).containsExactly("Probe preset")
        composeRule.onNode(hasText(message)).assertDoesNotExist()
    }

    @Test
    fun cancelKeepsThePreset() {
        showPickerAndTapTrash()

        composeRule.onNode(hasText(message)).assertExists()
        composeRule.onNode(hasText("Cancel", substring = false) and hasClickAction()).performClick()
        composeRule.waitForIdle()

        assertWithMessage("cancelling should keep the preset").that(deleted).isEmpty()
        composeRule.onNode(hasText(message)).assertDoesNotExist()
    }
}
