package com.garfiec.librechat.feature.chat.components.web

import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import com.garfiec.librechat.core.ui.theme.LibreChatTheme
import com.garfiec.librechat.feature.chat.components.LatexBlock
import com.garfiec.librechat.feature.chat.components.LatexInline
import com.garfiec.librechat.feature.chat.components.MermaidDiagram
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WebViewSafeDestroyTest {

    @get:Rule
    val composeRule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun displayMathIsSkippedWhenClippedOut() = assertWebViewClipsToItsBounds {
        LatexBlock("x^2", Modifier, useKatex = true)
    }

    @Test
    fun inlineMathIsSkippedWhenClippedOut() = assertWebViewClipsToItsBounds {
        LatexInline("x^2", Modifier, useKatex = true)
    }

    @Test
    fun mermaidDiagramIsSkippedWhenClippedOut() = assertWebViewClipsToItsBounds {
        MermaidDiagram("graph TD; A-->B", Modifier)
    }

    /** View clips a child's render node to its bounds only when the parent has `clipChildren` on. */
    private fun assertWebViewClipsToItsBounds(content: @Composable () -> Unit) {
        composeRule.setContent { LibreChatTheme { content() } }
        composeRule.waitForIdle()

        val webView = assertNotNull(composeRule.activity.window.decorView.findWebView())
        assertTrue((webView.parent as ViewGroup).clipChildren)
    }

    private fun View.findWebView(): WebView? = when (this) {
        is WebView -> this
        is ViewGroup -> (0 until childCount).firstNotNullOfOrNull { getChildAt(it).findWebView() }
        else -> null
    }
}
