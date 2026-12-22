package com.garfiec.librechat.core.common.identity

import kotlin.test.Test
import kotlin.test.assertEquals

class ServerUrlCleanerTest {

    /** The web UI's login redirect, copied out of a browser's address bar. */
    @Test
    fun pastedLoginRedirectReducesToTheDeployment() {
        assertEquals(
            "https://chat.example.com",
            cleanServerUrl("https://chat.example.com/login?redirect_to=%2Fc%2Fnew"),
        )
    }

    @Test
    fun webRoutesAreStripped() {
        assertEquals("https://h.example", cleanServerUrl("https://h.example/login"))
        assertEquals("https://h.example", cleanServerUrl("https://h.example/login/"))
        assertEquals("https://h.example", cleanServerUrl("https://h.example/register"))
        assertEquals("https://h.example", cleanServerUrl("https://h.example/c/new"))
        assertEquals("https://h.example", cleanServerUrl("https://h.example/c/4f0a-1234"))
        assertEquals("https://h.example", cleanServerUrl("https://h.example/share/abc123"))
        assertEquals("https://h.example", cleanServerUrl("https://h.example/forgot-password"))
        assertEquals("https://h.example", cleanServerUrl("https://h.example/reset-password"))
        assertEquals("https://h.example", cleanServerUrl("https://h.example/verify"))
    }

    @Test
    fun routesWithASegmentAfterTheirIdAreStripped() {
        assertEquals("https://h.example/lc", cleanServerUrl("https://h.example/lc/share/artifact/k1"))
        assertEquals("https://h.example/lc", cleanServerUrl("https://h.example/lc/workspace/marketplace/l/my-agent"))
        assertEquals("https://h.example/lc", cleanServerUrl("https://h.example/lc/workspace/marketplace/v2/l/my-agent"))
        assertEquals("https://h.example/lc", cleanServerUrl("https://h.example/lc/workspace/marketplace/v2/review"))
        assertEquals("https://h.example/lc", cleanServerUrl("https://h.example/lc/workspace/marketplace/v2"))
        assertEquals("https://h.example/lc", cleanServerUrl("https://h.example/lc/workspace/projects/p1/chats/c1"))
        assertEquals("https://h.example", cleanServerUrl("https://h.example/a/art1"))
        assertEquals("https://h.example", cleanServerUrl("https://h.example/channels/link/result"))
        assertEquals("https://h.example", cleanServerUrl("https://h.example/background-sign-in"))
        assertEquals("https://h.example", cleanServerUrl("https://h.example/settings/connections"))
        assertEquals("https://h.example", cleanServerUrl("https://h.example/workspace/artifacts"))
    }

    @Test
    fun queryFragmentAndTrailingSlashesAreDropped() {
        assertEquals("https://h.example", cleanServerUrl("https://h.example/?x=1"))
        assertEquals("https://h.example", cleanServerUrl("https://h.example?x=1"))
        assertEquals("https://h.example", cleanServerUrl("https://h.example#top"))
        assertEquals("https://h.example", cleanServerUrl("https://h.example///"))
        assertEquals("https://h.example", cleanServerUrl("  https://h.example/  \n"))
    }

    /**
     * Byte-preserving on what is kept: the joined image URLs are cache keys, so a clean base must
     * come back exactly as it went in. Case and the explicit port are [normalizeServerUrl]'s
     * business, not this function's.
     */
    @Test
    fun aCleanBaseIsReturnedUnchanged() {
        assertEquals("https://chat.example.com", cleanServerUrl("https://chat.example.com"))
        assertEquals("https://Chat.Example.com:8443", cleanServerUrl("https://Chat.Example.com:8443"))
        assertEquals("http://10.0.0.5:3080", cleanServerUrl("http://10.0.0.5:3080"))
        assertEquals("https://[::1]:3080/librechat", cleanServerUrl("https://[::1]:3080/librechat/"))
    }

    /** A subpath deployment is a different server; an unrecognised path is not this function's to drop. */
    @Test
    fun anUnrecognisedPathIsKept() {
        assertEquals("https://h.example/librechat", cleanServerUrl("https://h.example/librechat"))
        assertEquals("https://h.example/librechat", cleanServerUrl("https://h.example/librechat/"))
        // The route is stripped off the end of a subpath too; the subpath itself stays.
        assertEquals("https://h.example/librechat", cleanServerUrl("https://h.example/librechat/login"))
        assertEquals("https://h.example/librechat", cleanServerUrl("https://h.example/librechat/c/new"))
    }

    @Test
    fun routesAreMatchedCaseSensitivelyAndWhole() {
        assertEquals("https://h.example/Login", cleanServerUrl("https://h.example/Login"))
        assertEquals("https://h.example/loginx", cleanServerUrl("https://h.example/loginx"))
        // `/c/<id>/more` is not a conversation route.
        assertEquals("https://h.example/c/x/y", cleanServerUrl("https://h.example/c/x/y"))
        // The review route is `/responses/<id>/review` exactly.
        assertEquals("https://h.example/responses/r1", cleanServerUrl("https://h.example/responses/r1"))
        assertEquals("https://h.example/responses/a/b/review", cleanServerUrl("https://h.example/responses/a/b/review"))
    }

    @Test
    fun schemeIsNeitherAddedNorChanged() {
        assertEquals("chat.example.com", cleanServerUrl("chat.example.com/login?x=1"))
        assertEquals("http://h.example:3080", cleanServerUrl("http://h.example:3080/c/new"))
    }

    @Test
    fun blankStaysBlank() {
        assertEquals("", cleanServerUrl(""))
        assertEquals("", cleanServerUrl("   "))
    }

    /** Every page a browser can sit on, so a pasted one is never taken for a deployment path. */
    @Test
    fun theWebClientsOtherRoutesAreStripped() {
        listOf(
            "/login/2fa", "/search", "/c", "/prompts", "/prompts/new", "/prompts/p1", "/skills", "/skills/new",
            "/skills/s1", "/projects", "/projects/p1", "/agents", "/agents/promoted", "/oauth/success",
            "/oauth/error", "/login/2fa/setup", "/insights", "/code/setup/a1", "/channels/link",
            "/responses/r1/review", "/workspace/projects", "/workspace/projects/p1", "/workspace/marketplace",
            "/workspace/marketplace/promoted", "/workspace/automations/activity", "/workspace/memories",
            "/workspace/insights", "/automations", "/events", "/events/connect", "/events/connect/github",
            "/channels/discord/install", "/channels/discord/install/resume", "/channels/discord/result",
        ).forEach { route ->
            assertEquals("https://h.example", cleanServerUrl("https://h.example$route"), route)
            assertEquals("https://h.example/librechat", cleanServerUrl("https://h.example/librechat$route"), route)
        }
    }

    @Test
    fun aDeploymentUnderAWorkspacePathIsKept() {
        assertEquals("https://h.example/workspace/librechat", cleanServerUrl("https://h.example/workspace/librechat"))
        assertEquals("https://h.example/workspace/librechat", cleanServerUrl("https://h.example/workspace/librechat/c/new"))
        assertEquals("https://h.example", cleanServerUrl("https://h.example/workspace/skills"))
    }

    @Test
    fun originKeepsSchemeAndAuthorityOnly() {
        assertEquals("https://h.example", serverOrigin("https://h.example/librechat"))
        assertEquals("https://h.example:8443", serverOrigin("https://h.example:8443/a/b?x=1#f"))
        assertEquals("https://Chat.Example.com", serverOrigin("https://Chat.Example.com"))
        assertEquals("http://192.168.1.5:3080", serverOrigin("http://192.168.1.5:3080/"))
        assertEquals("h.example", serverOrigin("h.example/librechat"))
    }

    @Test
    fun originOfAPathlessCleanUrlIsTheSameUrl() {
        val clean = cleanServerUrl("https://h.example/login?redirect_to=%2F")
        assertEquals(clean, serverOrigin(clean))
    }
}
