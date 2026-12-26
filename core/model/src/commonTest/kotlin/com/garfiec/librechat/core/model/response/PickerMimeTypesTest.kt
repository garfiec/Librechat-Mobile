package com.garfiec.librechat.core.model.response

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class PickerMimeTypesTest {

    private val docxMime =
        "application/vnd.openxmlformats-officedocument.wordprocessingml.document"

    private fun config(vararg patterns: String, endpoint: String? = null) =
        if (endpoint == null) {
            FileUploadConfig(supportedMimeTypes = patterns.toList())
        } else {
            FileUploadConfig(endpoints = mapOf(endpoint to EndpointFileConfig(supportedMimeTypes = patterns.toList())))
        }

    @Test
    fun noAllowlistIsUnrestricted() {
        assertEquals(emptyList(), FileUploadConfig().pickerMimeTypes())
    }

    @Test
    fun permissivePatternIsUnrestricted() {
        assertEquals(emptyList(), config(".*").pickerMimeTypes())
        assertEquals(emptyList(), config("^.*$").pickerMimeTypes())
    }

    @Test
    fun unrepresentablePatternIsUnrestricted() {
        // An admin allowing a type this build doesn't know about must not narrow the picker.
        assertEquals(emptyList(), config("^application/vnd\\.acme\\.widget$").pickerMimeTypes())
    }

    @Test
    fun oneUnrepresentablePatternDiscardsTheWholeAllowlist() {
        // Emitting only the pdf half would make the acme files unpickable.
        assertEquals(
            emptyList(),
            config("^application/pdf$", "^application/vnd\\.acme\\.widget$").pickerMimeTypes(),
        )
    }

    @Test
    fun exactPatternsTranslateToThoseTypes() {
        assertEquals(
            listOf("application/pdf", "image/png"),
            config("^application/pdf$", "^image/png$").pickerMimeTypes(),
        )
    }

    @Test
    fun familyWildcardExpandsToEveryKnownMemberOfThatFamily() {
        val types = config("^image/.*$").pickerMimeTypes()
        assertContains(types, "image/png")
        assertContains(types, "image/heic")
        assertTrue(types.all { it.startsWith("image/") })
    }

    @Test
    fun emlIsRepresentable() {
        assertEquals(listOf("message/rfc822"), config("^message/rfc822$").pickerMimeTypes())
    }

    @Test
    fun excelAliasesAreRepresentable() {
        // The server's default spreadsheet allowlist names aliases the picker must still resolve.
        assertEquals(listOf("application/xls"), config("^application/xls$").pickerMimeTypes())
        assertEquals(
            listOf("application/x-dos_ms_excel"),
            config("^application/x-dos_ms_excel$").pickerMimeTypes(),
        )
    }

    @Test
    fun macroEnabledWorkbooksAndSvgAreRepresentable() {
        assertEquals(
            listOf("application/vnd.ms-excel.sheet.macroEnabled.12"),
            config("^application/vnd\\.ms-excel\\.sheet\\.macroEnabled\\.12$").pickerMimeTypes(),
        )
        assertEquals(
            listOf("application/vnd.ms-excel.sheet.binary.macroenabled.12"),
            config("^application/vnd\\.ms-excel\\.sheet\\.binary\\.macro[Ee]nabled\\.12$").pickerMimeTypes(),
        )
        assertEquals(listOf("image/svg", "image/svg+xml"), config("^image/(svg|svg\\+xml)$").pickerMimeTypes())
    }

    @Test
    fun endpointOverrideWinsOverDefault() {
        val config = FileUploadConfig(
            endpoints = mapOf(
                "default" to EndpointFileConfig(supportedMimeTypes = listOf("^image/png$")),
                "agents" to EndpointFileConfig(supportedMimeTypes = listOf("^application/pdf$")),
            ),
        )
        assertEquals(listOf("application/pdf"), config.pickerMimeTypes("agents"))
        assertEquals(listOf("image/png"), config.pickerMimeTypes("openAI"))
    }

    @Test
    fun aNarrowedAllowlistStillAdmitsWhatTheTextRouteCanExtract() {
        // An upload routed to text is validated against `fileConfig.text`, not against this
        // allowlist. Without the union an admin who narrows the endpoint to images + PDF makes the
        // text route unreachable: the system picker never shows a .docx for the user to pick, so
        // no routing decision downstream can ever be made about one.
        val narrowed = config("^image/.*$", "^application/pdf$")
        assertFalse(docxMime in narrowed.pickerMimeTypes())
        assertContains(narrowed.pickerMimeTypes(includeTextRoute = true), docxMime)
        assertContains(narrowed.pickerMimeTypes(includeTextRoute = true), "text/plain")
        // Still narrowed, not blown open: a zip is extractable by nobody and stays out.
        assertFalse("application/zip" in narrowed.pickerMimeTypes(includeTextRoute = true))
    }

    @Test
    fun theTextRouteAdmitsPptxOnlyWhereTheServerParsesIt() {
        val pptx = "application/vnd.openxmlformats-officedocument.presentationml.presentation"
        val narrowed = config("^image/.*$", "^application/pdf$")
        assertContains(narrowed.pickerMimeTypes(includeTextRoute = true, pptxParsed = true), pptx)
        assertFalse(pptx in narrowed.pickerMimeTypes(includeTextRoute = true))
    }

    @Test
    fun anUnrestrictedAllowlistStaysUnrestrictedWithTheTextRoute() {
        // Empty means "no restriction" — appending to it would turn no filter into a narrow one.
        assertEquals(emptyList(), FileUploadConfig().pickerMimeTypes(includeTextRoute = true))
    }

    @Test
    fun malformedPatternIsUnrestricted() {
        assertEquals(emptyList(), config("^image/(png$").pickerMimeTypes())
    }

    // ---- .potx (v0.8.8-rc1, upstream 6c46fd12) ----

    private val potxMime = "application/vnd.openxmlformats-officedocument.presentationml.template"

    @Test
    fun potxIsOfferedOnAnRc1Server() {
        val types = config("presentationml").pickerMimeTypes(serverVersion = "0.8.8-rc1")
        assertContains(types, potxMime)
    }

    @Test
    fun potxIsWithheldOnPreRc1AndUnknownServers() {
        // A pre-rc1 default allowlist rejects the upload, so the translated filter must not
        // offer a file the server will bounce.
        assertFalse(potxMime in config("presentationml").pickerMimeTypes(serverVersion = "0.8.7"))
        assertFalse(potxMime in config("presentationml").pickerMimeTypes())
        // The sibling pptx type is untouched by the gate.
        assertContains(
            config("presentationml").pickerMimeTypes(serverVersion = "0.8.7"),
            "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        )
    }
}
