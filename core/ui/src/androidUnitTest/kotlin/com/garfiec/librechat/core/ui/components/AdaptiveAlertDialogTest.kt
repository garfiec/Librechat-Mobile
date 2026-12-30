package com.garfiec.librechat.core.ui.components

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.window.DialogProperties
import com.garfiec.librechat.core.model.ui.UiStyle
import com.garfiec.librechat.core.ui.glass.GlassSheetHost
import com.garfiec.librechat.core.ui.theme.LibreChatTheme
import com.google.common.truth.Truth.assertThat
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp")
class AdaptiveAlertDialogTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    private val backs = mutableListOf<String>()

    @Test
    fun backOnADialogThatRefusesItReachesNothingInMaterial() = backIsRefused(UiStyle.MATERIAL)

    @Test
    fun backOnADialogThatRefusesItReachesNothingInGlass() = backIsRefused(UiStyle.LIQUID_GLASS)

    @Test
    fun backDismissesOnlyTheDialogInMaterial() = backDismisses(UiStyle.MATERIAL)

    @Test
    fun backDismissesOnlyTheDialogInGlass() = backDismisses(UiStyle.LIQUID_GLASS)

    private fun backIsRefused(style: UiStyle) {
        show(style, DialogProperties(dismissOnBackPress = false))
        pressBack()
        assertThat(backs).isEmpty()
        composeRule.onNodeWithText("Codes").assertExists()
    }

    private fun backDismisses(style: UiStyle) {
        show(style, DialogProperties())
        pressBack()
        assertThat(backs).containsExactly("dialog")
    }

    private fun show(style: UiStyle, properties: DialogProperties) = composeRule.setContent {
        LibreChatTheme(uiStyle = style) {
            GlassSheetHost {
                PlatformBackHandler(enabled = true) { backs += "screen" }
                AdaptiveAlertDialog(
                    onDismissRequest = { backs += "dialog" },
                    confirmButton = {},
                    text = { Text("Codes") },
                    properties = properties,
                )
            }
        }
    }

    private fun pressBack() {
        composeRule.waitForIdle()
        composeRule.runOnUiThread {
            val window = ShadowDialog.getLatestDialog()?.takeIf { it.isShowing }
            @Suppress("DEPRECATION")
            window?.onBackPressed() ?: composeRule.activity.onBackPressedDispatcher.onBackPressed()
        }
        composeRule.waitForIdle()
    }
}
