package com.garfiec.librechat.feature.auth.screen

import com.google.common.truth.Truth.assertThat
import org.junit.Test

class GatePageCompletionTest {

    private companion object {
        const val SERVER = "https://chat.example.com"
        const val ACCESS_LOGIN =
            "https://team.cloudflareaccess.com/cdn-cgi/access/login/chat.example.com?kid=k&redirect_url=%2F&meta=m"
        const val IDP = "https://login.example.net/common/oauth2/v2.0/authorize?client_id=x"
        const val AUTHORIZED = "https://chat.example.com/cdn-cgi/access/authorized?token=t&redirect_url=%2F"
    }

    /** The whole Cloudflare Access round-trip, as either web view reports its main-frame navigations. */
    @Test
    fun `an Access sign-in ends on the navigation after the authorized page`() {
        val completion = GatePageCompletion(SERVER)

        assertThat(completion.endsSignIn("$SERVER/")).isFalse()
        assertThat(completion.endsSignIn(ACCESS_LOGIN)).isFalse()
        assertThat(completion.endsSignIn(IDP)).isFalse()
        assertThat(completion.endsSignIn("https://team.cloudflareaccess.com/cdn-cgi/access/callback")).isFalse()
        // The response that sets CF_Authorization on the server's host: it must load.
        assertThat(completion.endsSignIn(AUTHORIZED)).isFalse()
        assertThat(completion.endsSignIn("$SERVER/")).isTrue()
    }

    /** Access is signed in to by loading the server itself; that first load is not the way back. */
    @Test
    fun `the server page the sign-in starts on does not end it`() {
        val completion = GatePageCompletion(SERVER)

        assertThat(completion.endsSignIn("$SERVER/")).isFalse()
        assertThat(completion.endsSignIn("$SERVER/api/config")).isFalse()
    }

    /** A forward-auth gate starts on its own portal, so the first navigation back to the server ends it. */
    @Test
    fun `a forward-auth sign-in ends back at the server`() {
        val completion = GatePageCompletion(SERVER)

        assertThat(completion.endsSignIn("https://auth.example.com/?rd=https%3A%2F%2Fchat.example.com%2F")).isFalse()
        assertThat(completion.endsSignIn("https://chat.example.com/api/config")).isTrue()
    }

    @Test
    fun `another scheme, host or port is not the server`() {
        val completion = GatePageCompletion(SERVER)
        completion.endsSignIn(ACCESS_LOGIN)

        assertThat(completion.endsSignIn("http://chat.example.com/")).isFalse()
        assertThat(completion.endsSignIn("https://chat.example.com:8443/")).isFalse()
        assertThat(completion.endsSignIn("https://other.example.com/")).isFalse()
        assertThat(completion.endsSignIn("https://chat.example.com.evil.example/")).isFalse()
        assertThat(completion.endsSignIn("about:blank")).isFalse()
    }

    /** The web views report canonical URLs; the stored server keeps the case and port the user typed. */
    @Test
    fun `the server matches regardless of host case and an explicit default port`() {
        val completion = GatePageCompletion("https://Chat.Example.com:443/librechat")
        completion.endsSignIn(ACCESS_LOGIN)

        assertThat(completion.endsSignIn("https://chat.example.com/librechat/c/new")).isTrue()
    }

    /** `/cdn-cgi/access/` is at the host's root, whatever path LibreChat is deployed under. */
    @Test
    fun `Access paths on a subpath deployment's host still load`() {
        val completion = GatePageCompletion("https://chat.example.com/librechat")
        completion.endsSignIn(ACCESS_LOGIN)

        assertThat(completion.endsSignIn(AUTHORIZED)).isFalse()
        assertThat(completion.endsSignIn("https://chat.example.com/librechat")).isTrue()
    }
}
