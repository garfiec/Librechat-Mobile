package com.garfiec.librechat.core.logging.redact

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LogRedactorTest {

    private val redactor = LogRedactor(salt = "test-salt")

    @Test
    fun bearer_token_is_redacted_and_not_present() {
        val input = "Authorization: Bearer eyJhbGciOiJIUzI1NibXVuY2hraW4 done"
        val out = redactor.redact(input)
        assertFalse(out.contains("eyJhbGciOiJIUzI1NibXVuY2hraW4"), "raw token leaked: $out")
        assertTrue(out.contains("Bearer:"), "expected redacted bearer marker: $out")
    }

    @Test
    fun raw_jwt_in_message_is_redacted() {
        val jwt = "eyJhbGc.eyJzdWIiOiIxMjM0NTY3ODkwIn0.SflKxwRJSMeKKF2QT4"
        val out = redactor.redact("token=$jwt end")
        assertFalse(out.contains(jwt), "raw jwt leaked: $out")
        assertTrue(out.contains("jwt:"), out)
    }

    @Test
    fun refresh_token_redacted_preserving_delimiters() {
        val out = redactor.redact("refreshToken=abc123secret; path=/")
        assertFalse(out.contains("abc123secret"), out)
        assertTrue(out.contains("path=/"), "surrounding content should remain: $out")
    }

    /**
     * The image cookie (see ImageCookiePlugin) puts the refresh token on an ordinary request header,
     * which Ktor's HEADERS-level logging prints verbatim. `sanitizeHeader` cannot cover it — that
     * predicate only matches the gateway header names the user configured — so this redactor is the
     * only thing between a debug build and a session credential in Logcat.
     */
    @Test
    fun image_cookie_header_line_is_redacted() {
        val jwt = "eyJhbGc.eyJzdWIiOiJ1LTEifQ.SflKxwRJSMeKKF2QT4"
        val out = redactor.redact("-> Cookie: cf_authorization=gw-value; refreshToken=$jwt")
        assertFalse(out.contains(jwt), "refresh token leaked: $out")
        assertTrue(out.contains("cf_authorization=gw-value"), "surrounding content should remain: $out")
    }

    @Test
    fun email_is_redacted_in_free_text() {
        val out = redactor.redact("login failed for alice@example.com after retry")
        assertFalse(out.contains("alice@example.com"), out)
        assertTrue(out.contains("email:"), out)
    }

    @Test
    fun server_url_host_is_redacted_but_path_kept() {
        val out = redactor.redact("GET https://chat.example.com/api/messages/123 failed")
        assertFalse(out.contains("chat.example.com"), "host leaked: $out")
        assertTrue(out.contains("/api/messages/123"), "path should be kept: $out")
    }

    @Test
    fun channel_attr_passes_through() {
        assertEquals("play", redactor.redactAttrs(mapOf("channel" to "play"))["channel"])
    }

    @Test
    fun content_attr_keys_are_dropped_by_length() {
        val out = redactor.redactAttrs(mapOf("message" to "hello secret world", "endpoint" to "/api/x"))
        assertEquals("<redacted len=18>", out["message"])
        assertEquals("/api/x", out["endpoint"], "benign keys pass through")
    }

    @Test
    fun id_attr_keys_are_hashed_not_dropped() {
        val out = redactor.redactAttrs(mapOf("conversationId" to "conv_abc"))
        assertFalse(out["conversationId"]!!.contains("conv_abc"), out.toString())
        assertTrue(out["conversationId"]!!.isNotBlank())
    }

    @Test
    fun secret_attr_keys_are_hashed() {
        val out = redactor.redactAttrs(mapOf("authorization" to "Bearer xyz", "x-api-key" to "k-12345"))
        assertFalse(out["authorization"]!!.contains("xyz"), out.toString())
        assertFalse(out["x-api-key"]!!.contains("12345"), out.toString())
    }

    @Test
    fun embedded_json_response_body_is_stripped() {
        // Serialization errors echo the offending payload, which can carry message/conversation
        // content. It must not reach disk.
        val out = redactor.redact(
            "Illegal input at path: \$[0]\nJSON input: [{\"text\":\"secret user message\"}]",
        )
        assertFalse(out.contains("secret user message"), "response body content leaked: $out")
        assertTrue(out.contains("JSON input: <redacted>"), out)
    }

    @Test
    fun benign_message_passes_through_unchanged() {
        val msg = "Loading config for tab 3 (count=12)"
        assertEquals(msg, redactor.redact(msg), "false positive on benign text")
    }

    @Test
    fun request_path_ids_are_hashed_but_route_kept() {
        // HTTP failure logs the request path under the "path" attr; id segments must not leak.
        val convId = "123e4567-e89b-12d3-a456-426614174000"
        val out = redactor.redactAttrs(mapOf("path" to "/api/messages/$convId"))
        assertFalse(out["path"]!!.contains(convId), "raw conversation id leaked in path: ${out["path"]}")
        assertTrue(out["path"]!!.startsWith("/api/messages/id:"), "route shape should survive: ${out["path"]}")
    }

    @Test
    fun mongo_object_id_in_free_text_is_hashed() {
        val out = redactor.redact("loaded conversation 6831ab9c2d4e5f0011223344 ok")
        assertFalse(out.contains("6831ab9c2d4e5f0011223344"), "raw object id leaked: $out")
        assertTrue(out.contains("id:"), out)
    }

    @Test
    fun unknown_attr_key_is_dropped_by_default() {
        // Safe-by-default: a key not on the allowlist may carry free-form PII (filename, name…).
        val out = redactor.redactAttrs(mapOf("fileName" to "JohnSmith_tax_2025.pdf"))
        assertFalse(out["fileName"]!!.contains("JohnSmith"), "unknown key leaked raw PII: ${out["fileName"]}")
        assertEquals("<redacted len=22>", out["fileName"])
    }

    @Test
    fun email_without_dotted_tld_is_redacted() {
        val out = redactor.redact("login failed for admin@localhost retry")
        assertFalse(out.contains("admin@localhost"), "single-label-host email leaked: $out")
        assertTrue(out.contains("email:"), out)
    }

    @Test
    fun embedded_json_object_without_marker_is_dropped() {
        // A serializer error phrased without "JSON input:" still echoes object literals with content.
        val out = redactor.redact("Field error near {\"text\":\"secret note\"} at offset 12")
        assertFalse(out.contains("secret note"), "json object content leaked: $out")
        assertTrue(out.contains("{<redacted>}"), out)
    }

    @Test
    fun hash_is_stable_for_same_value() {
        val a = redactor.redact("user alice@example.com")
        val b = redactor.redact("user alice@example.com")
        assertEquals(a, b, "same input must hash to same output for correlation")
    }

    @Test
    fun redaction_is_idempotent() {
        val once = redactor.redact("Authorization: Bearer eyJabc.def.ghi to https://h.example.com/p and a@b.co refreshToken=zzz")
        val twice = redactor.redact(once)
        assertEquals(once, twice, "double-redaction must be stable: '$once' vs '$twice'")
    }

    @Test
    fun multiple_secrets_in_one_line_all_redacted() {
        val out = redactor.redact("Authorization: Bearer eyJsecrettoken and email bob@corp.io")
        assertFalse(out.contains("eyJsecrettoken"), out)
        assertFalse(out.contains("bob@corp.io"), out)
    }

    @Test
    fun hosts_in_transport_error_text_are_hashed() {
        val cases = mapOf(
            "java.net.ConnectException: Failed to connect to /10.0.2.2:3080" to listOf("10.0.2.2", "3080"),
            "Failed to connect to chat.example.com/203.0.113.5:443" to listOf("chat.example.com", "203.0.113.5"),
            "failed to connect to chat.example.com/203.0.113.5 (port 443) from /10.0.2.16 (port 51234) after 10000ms"
                to listOf("chat.example.com", "203.0.113.5", "10.0.2.16"),
            "Unable to resolve host \"chat.example.com\": No address associated with hostname"
                to listOf("chat.example.com"),
            "Hostname chat.example.com not verified:" to listOf("chat.example.com"),
            "CLEARTEXT communication to chat.example.com not permitted by network security policy"
                to listOf("chat.example.com"),
            "connect to [::1]:3080 refused" to listOf("::1"),
        )
        for ((input, secrets) in cases) {
            val out = redactor.redact(input)
            for (secret in secrets) assertFalse(out.contains(secret), "\"$secret\" leaked: $out")
        }
    }

    @Test
    fun the_same_host_hashes_the_same_way_so_lines_still_correlate() {
        val a = redactor.redact("Failed to connect to chat.example.com/203.0.113.5:443")
        assertEquals(a, redactor.redact("Failed to connect to chat.example.com/203.0.113.5:443"))
        assertTrue(a.startsWith("Failed to connect to host:"), a)
    }

    @Test
    fun host_redaction_is_idempotent() {
        val inputs = listOf(
            "Failed to connect to /10.0.2.2:3080",
            "Unable to resolve host \"chat.example.com\": No address",
            "Hostname chat.example.com not verified",
            "CLEARTEXT communication to chat.example.com not permitted",
            "peer 192.168.1.20:8443 reset",
            "connect to [fe80::1]:3080",
        )
        for (input in inputs) {
            val once = redactor.redact(input)
            assertEquals(once, redactor.redact(once), "not idempotent for: $input")
        }
    }

    @Test
    fun text_that_only_looks_like_a_host_is_left_alone() {
        val untouched = listOf(
            "backend 0.8.8-rc4 detected",
            "versionName 2026.10.3-debug",
            "at okhttp3.internal.connection.ConnectPlan.connectSocket(ConnectPlan.kt:278)",
            "ts 2026-10-14T01:20:25.227153Z",
            "Could not connect to server",
            "A server with the specified hostname could not be found.",
            "TextFileSaver::class",
        )
        for (input in untouched) assertEquals(input, redactor.redact(input))
    }

    @Test
    fun share_link_ids_are_hashed_and_route_words_stay() {
        val artifact = "kT7mQ2xw_9-ZbLrN4vHc8sYpD1fGjUaE"
        val chat = "V1StGXR8_Z5jdHi6B-myT"
        val id = "id:[0-9a-f]{8}"
        val expected = mapOf(
            "/api/share/artifact/$artifact" to "/api/share/artifact/$id",
            "/api/share/artifact/$artifact/embeds" to "/api/share/artifact/$id/embeds",
            "GET https://chat.example.com/share/artifact/$artifact?a=b" to "GET url:[0-9a-f]{8}/share/artifact/$id\\?a=b",
            "https://chat.example.com/share/$chat" to "url:[0-9a-f]{8}/share/$id",
            "/api/share/$chat/artifacts/embeds" to "/api/share/$id/artifacts/embeds",
            "/api/share/link/$chat/artifacts" to "/api/share/link/$id/artifacts",
            "/api/share/link-$chat" to "/api/share/$id",
        )
        for ((input, pattern) in expected) {
            val out = redactor.redactAttrs(mapOf("path" to input)).getValue("path")
            assertTrue(Regex(pattern).matches(out), "$input -> $out")
            assertEquals(out, redactor.redact(out))
        }
        for (path in listOf("/api/share", "/api/share/link", "/share/artifact/")) assertEquals(path, redactor.redact(path))
    }

    @Test
    fun paths_of_artifact_files_are_hashed_and_route_words_stay() {
        val expected = mapOf(
            "/api/artifacts/a1/versions/3/files/plans/2027/merger.md" to "/api/artifacts/a1/versions/3/files/path:[0-9a-f]{8}",
            "Request timeout [url=https://chat.example.com/api/artifacts/a1/versions/3/files/a.md, request_timeout=1 ms]" to
                "Request timeout \\[url=url:[0-9a-f]{8}/api/artifacts/a1/versions/3/files/path:[0-9a-f]{8} request_timeout=1 ms\\]",
        )
        for ((input, pattern) in expected) {
            val out = redactor.redactAttrs(mapOf("path" to input)).getValue("path")
            assertTrue(Regex(pattern).matches(out), "$input -> $out")
            assertEquals(out, redactor.redact(out))
        }
        for (path in listOf("/api/artifacts/a1/versions/3", "/api/files/images")) assertEquals(path, redactor.redact(path))
    }

    @Test
    fun file_name_is_hashed_stably_and_keeps_a_short_extension() {
        val redacted = LogRedactor.redactFileName("Tax return 2025.pdf")
        assertEquals(redacted, LogRedactor.redactFileName("Tax return 2025.pdf"))
        assertTrue(Regex("file:[0-9a-f]{8}\\.pdf").matches(redacted), redacted)
        assertFalse(redacted.contains("Tax"))
        assertTrue(LogRedactor.redactFileName("Tax return 2024.pdf") != redacted)
        // The sink leaves an already-redacted name alone.
        assertEquals("read $redacted", LogRedactor().redact("read $redacted"))
    }

    @Test
    fun file_name_without_a_short_extension_is_hash_only() {
        assertTrue(Regex("file:[0-9a-f]{8}").matches(LogRedactor.redactFileName("README")))
        assertTrue(Regex("file:[0-9a-f]{8}").matches(LogRedactor.redactFileName(".bashrc")))
        assertTrue(Regex("file:[0-9a-f]{8}").matches(LogRedactor.redactFileName("notes.my secret plan")))
        assertTrue(Regex("file:[0-9a-f]{8}").matches(LogRedactor.redactFileName("trailing.")))
    }
}
