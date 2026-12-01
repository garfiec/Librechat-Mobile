package com.garfiec.librechat.feature.auth.screen

import androidx.compose.ui.test.junit4.createComposeRule
import com.garfiec.librechat.feature.auth.viewmodel.ServerUrlError
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ServerUrlErrorTextTest {

    @get:Rule
    val composeRule = createComposeRule()

    private val english = mapOf(
        ServerUrlError.EmptyUrl to "Please enter a server URL",
        ServerUrlError.Unreachable to "Could not reach the server. Check the URL and your connection.",
        ServerUrlError.Timeout to "Connection timed out. Check the URL and try again.",
        ServerUrlError.Tls to "This server's security certificate was rejected: it isn't trusted by this " +
            "device, has expired, or was issued for a different address. If the server uses a " +
            "private certificate authority, install that authority's certificate on this device.",
        ServerUrlError.Cleartext to "iOS requires https:// for this address. " +
            "Use https, or the server's local IP or .local name.",
        ServerUrlError.AccessGateway to "Your server's access gateway rejected this request. " +
            "Check the gateway headers under Advanced.",
        ServerUrlError.NotLibreChat to "This doesn't appear to be a LibreChat server",
        ServerUrlError.ServerError to "Server error. Please try again later.",
        ServerUrlError.RedirectLoop to "This address redirects too many times.",
        ServerUrlError.AddAccountFailed to "Could not start adding an account. Try again.",
        ServerUrlError.Generic to "Could not connect to server",
        ServerUrlError.Unlocalized("Request failed (HTTP 401)") to "Request failed (HTTP 401)",
    )

    private fun render(errors: List<ServerUrlError>): List<String> {
        var texts = emptyList<String>()
        composeRule.setContent { texts = errors.map { serverUrlErrorText(it) } }
        composeRule.waitForIdle()
        return texts
    }

    @Test
    fun `each error renders its English sentence`() {
        val texts = render(english.keys.toList())

        english.values.zip(texts).forEach { (expected, actual) ->
            assertWithMessage(expected).that(actual).isEqualTo(expected)
        }
    }

    @Test
    @Config(qualifiers = "de")
    fun `an error renders in the app language`() {
        val text = render(listOf(ServerUrlError.Unreachable)).single()

        assertThat(text).isEqualTo("Der Server ist nicht erreichbar. Prüfe die URL und deine Verbindung.")
    }
}
