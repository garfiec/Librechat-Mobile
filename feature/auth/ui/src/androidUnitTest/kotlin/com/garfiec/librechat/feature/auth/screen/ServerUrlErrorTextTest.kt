package com.garfiec.librechat.feature.auth.screen

import androidx.compose.ui.test.junit4.createComposeRule
import com.garfiec.librechat.core.common.result.CertificateProblem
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
        ServerUrlError.Tls(CertificateProblem.Untrusted) to "This server's security certificate was issued by an " +
            "authority this device doesn't trust. If it's your server, review its certificate to trust it in this app.",
        ServerUrlError.Tls(CertificateProblem.Expired) to "This server's security certificate has expired. " +
            "The server's owner needs to renew it before you can connect.",
        ServerUrlError.Tls(CertificateProblem.NotYetValid) to "This server's security certificate isn't valid " +
            "yet. Check that this device's date and time are correct.",
        ServerUrlError.Tls(CertificateProblem.WrongHost) to "This server's security certificate was issued for " +
            "a different address. Check the address you entered.",
        ServerUrlError.Tls(CertificateProblem.AuthorityChanged) to "A different certificate authority now vouches " +
            "for this server. Workplace networks and security apps do this to inspect traffic. If you don't expect " +
            "that here, don't connect.",
        ServerUrlError.Tls(CertificateProblem.IdentityChanged) to "This server's certificate isn't the one you " +
            "trusted. If you didn't change it, someone may be intercepting this connection: don't sign in.",
        ServerUrlError.Tls(CertificateProblem.ClientCertificateRequired) to "This server requires a client " +
            "certificate to connect. Import a .p12 or .pfx certificate, or choose one installed on this device.",
        ServerUrlError.Tls(CertificateProblem.ClientCertificateRejected) to "This server rejected your client " +
            "certificate. Check that it's valid and issued by an authority the server trusts, or replace it.",
        ServerUrlError.Tls() to "This server's security certificate was rejected: it isn't trusted by this " +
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
