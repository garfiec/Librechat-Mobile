package com.garfiec.librechat.feature.chat.components.artifact

import android.app.Activity
import android.app.AlertDialog
import android.webkit.JsPromptResult
import android.webkit.JsResult
import android.webkit.WebView
import android.widget.EditText
import android.widget.FrameLayout
import io.mockk.mockk
import io.mockk.verify
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowAlertDialog
import org.robolectric.shadows.ShadowLooper
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ArtifactScriptDialogsTest {
    private val dialogs = ArtifactScriptDialogs()
    private val view = WebView(Robolectric.buildActivity(Activity::class.java).setup().get())

    private fun press(button: Int) {
        (ShadowAlertDialog.getLatestDialog() as AlertDialog).getButton(button).performClick()
        ShadowLooper.idleMainLooper()
    }

    @Test
    fun `a dialog shows the message without the page's address`() {
        val result = mockk<JsResult>(relaxed = true)

        dialogs.onJsConfirm(view, "https://3f.invalid/", "Start over?", result)

        val shown = shadowOf(ShadowAlertDialog.getLatestDialog() as AlertDialog)
        assertEquals("Start over?", shown.message.toString())
        assertEquals("", shown.title?.toString().orEmpty())
        press(AlertDialog.BUTTON_NEGATIVE)
        verify(exactly = 1) { result.cancel() }
    }

    @Test
    fun `a prompt answers with what was typed`() {
        val result = mockk<JsPromptResult>(relaxed = true)

        dialogs.onJsPrompt(view, "https://3f.invalid/", "Name?", "Ann", result)

        val field = (shadowOf(ShadowAlertDialog.getLatestDialog() as AlertDialog).view as FrameLayout).getChildAt(0) as EditText
        assertEquals("Ann", field.text.toString())
        field.setText("Bo")
        press(AlertDialog.BUTTON_POSITIVE)
        verify { result.confirm("Bo") }
    }

    @Test
    fun `with no activity to show it the page still gets its answer`() {
        val result = mockk<JsResult>(relaxed = true)

        dialogs.onJsAlert(WebView(RuntimeEnvironment.getApplication()), "https://3f.invalid/", "Hi", result)

        verify { result.cancel() }
    }
}
