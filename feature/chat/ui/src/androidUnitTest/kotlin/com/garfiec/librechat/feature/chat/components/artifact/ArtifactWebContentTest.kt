package com.garfiec.librechat.feature.chat.components.artifact

import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The page an in-chat HTML or React artifact gets around it: as on the web, close to nothing. */
class ArtifactWebContentTest {

    private val fullPage = "<!DOCTYPE html><html lang=\"en\"><head><style>h1{font-size:3rem}</style></head><body><h1>Hi</h1></body></html>"

    private fun html(content: String) = ArtifactWebContent.buildHtml(content, "text/html", isDarkTheme = true)

    private fun react() = ArtifactWebContent.buildHtml("export default () => <div/>;", "application/vnd.react", isDarkTheme = true)

    private fun ownPages() = mapOf("full" to html(fullPage), "fragment" to html("<h1>Hi</h1>"), "react" to react())

    private fun csp(page: String): Map<String, String> =
        Regex("""content="(default-src[^"]*)"""").find(page)!!.groupValues[1]
            .split(";").map { it.trim() }.filter { it.isNotEmpty() }
            .associate { it.substringBefore(' ') to it.substringAfter(' ') }

    @Test
    fun `the app theme does not colour the page`() {
        ownPages().forEach { (name, page) ->
            assertFalse(page.contains("#E6E1E5"), "$name takes the dark theme's text colour")
            assertFalse(page.contains("background: var(--bg)"), "$name takes the dark theme's background")
        }
    }

    @Test
    fun `a diagram moves under the fingers in the viewer and stays still inline`() {
        fun diagram(inline: Boolean) =
            ArtifactWebContent.buildHtml("graph TD; A-->B", "application/vnd.mermaid", isDarkTheme = false, inline = inline)
        listOf("touch-action: none", "'pointermove'", "onclick=\"fitDiagram()\"").forEach {
            assertContains(diagram(inline = false), it)
            assertFalse(diagram(inline = true).contains(it), "inline has $it")
        }
    }

    @Test
    fun `only the viewer's diagram can be saved, and its title is no code`() {
        fun diagram(inline: Boolean) = MermaidWebContent.buildHtml("graph TD; A-->B", isDarkTheme = false, inline = inline)
        assertContains(diagram(inline = false), "function saveDiagram(")
        assertFalse(diagram(inline = true).contains("saveDiagram"))
        assertContains(diagram(inline = false), "diagramCode.replace(FORMATTING, '')")
        assertContains(diagram(inline = false), "replace(/&lt;/g, '<')")
        // A diagram's own `init` settings must not bring back labels that no file can show.
        assertContains(diagram(inline = false), "secure.concat('htmlLabels')")
        assertEquals("""saveDiagram("a\"); b\n.png", 'png')""", MermaidWebContent.saveCall(DiagramFormat.PNG, "a\"); b\n"))
    }

    @Test
    fun `wide content is not cut off`() {
        ownPages().forEach { (name, page) ->
            assertFalse(page.contains("overflow-x: hidden"), "$name clips what is wider than the screen")
            assertFalse(Regex("""svg[^{}]*\{[^}]*max-width""").containsMatchIn(page), "$name squeezes an svg")
        }
    }

    @Test
    fun `a full page without a viewport tag gets one its own would override`() {
        val page = html(fullPage.replace("<style>", "<meta name=\"viewport\" content=\"width=600\"><style>"))
        val ours = page.indexOf("content=\"width=device-width")
        assertTrue(ours in 0 until page.indexOf("content=\"width=600\""))
        assertContains(html(fullPage), "<meta name=\"viewport\" content=\"width=device-width")
    }

    @Test
    fun `tailwind's generated styles go before the page's own`() {
        val page = html(fullPage)
        val tailwind = page.indexOf("tailwind/tailwind.min.js")
        val order = page.indexOf("new MutationObserver(order)")
        assertTrue(tailwind in 0 until order, "no reordering after tailwind")
        assertTrue(order < page.indexOf("h1{font-size:3rem}"))
    }

    @Test
    fun `eval and embedded media run, and nothing new reaches the network`() {
        ownPages().forEach { (name, page) ->
            val csp = csp(page)
            assertEquals("'none'", csp["default-src"], name)
            assertContains(csp.getValue("script-src"), "'unsafe-eval'", message = name)
            assertEquals("data: blob:", csp["media-src"], name)
            assertEquals("blob:", csp["worker-src"], name)
            assertEquals("'none'", csp["form-action"], name)
            assertFalse("connect-src" in csp, name)
            assertEquals(setOf("img-src"), csp.filterValues { "http" in it || "*" in it }.keys, name)
        }
    }

    @Test
    fun `the policy comes before anything the page can run`() {
        listOf(
            "<!DOCTYPE html><script>go()</script><html><head></head></html>",
            "<!DOCTYPE html><!-- <head> --><html><head><script>go()</script></head></html>",
            "<html><head data-x=\">\"><script>go()</script></head></html>",
            "<!-- --!><script>go()</script> --><!DOCTYPE html><html></html>",
        ).forEach { source ->
            val page = html(source)
            val policy = page.indexOf("Content-Security-Policy")
            assertTrue(policy in 0 until page.indexOf("go()"), page)
            assertTrue(page.lastIndexOf("<!--", policy).let { it < 0 || page.indexOf("-->", it) < policy }, page)
        }
    }

    @Test
    fun `the page keeps its doctype first, or it renders in quirks mode`() {
        assertTrue(html(fullPage.replace("<head>", "").replace("</head>", "")).startsWith("<!DOCTYPE html>"))
        assertTrue(html("<!-- made by a model -->\n$fullPage").startsWith("<!-- made by a model -->\n<!DOCTYPE html>"))
    }

    @Test
    fun `an office preview keeps its theme and its narrower policy`() {
        val page = ArtifactWebContent.buildOfficePreviewHtml(fullPage, "html", isDarkTheme = true)
        assertContains(page, "--bg: #1C1B1F; --fg: #E6E1E5;")
        assertFalse(page.contains("unsafe-eval"))
        assertFalse(page.contains("media-src"))
        assertFalse(page.contains("MutationObserver(order)"))
    }

    @Test
    fun `an office preview's policy comes before its markup, whoever built it`() {
        val type = ArtifactType.DEFAULT_OFFICE_PREVIEW_MIME
        val built = listOf("html", "text").map {
            ArtifactWebContent.buildOfficePreviewHtml("<p>go()</p>", it, isDarkTheme = false)
        }
        (built + "<!DOCTYPE html><script>go()</script>").forEach { content ->
            val page = ArtifactWebContent.buildHtml(content, type, isDarkTheme = false)
            assertTrue(page.indexOf("Content-Security-Policy") in 0 until page.indexOf("go()"), page)
            assertEquals("default-src 'none'", page.substringAfter("content=\"").substringBefore(";"))
            assertTrue(page.endsWith(content.removePrefix("<!DOCTYPE html>")), page)
        }
    }

    @Test
    fun `the shell follows a doctype only where the parser still reads one`() {
        val source = "<!DOCTYPE html><html><body>x</body></html>"
        listOf("\u00A0", "\u000B", "\u2028", "\u0085", "\u3000", "<!-- a -->\n\u00A0").forEach { lead ->
            assertTrue(html(lead + source).startsWith("<head>"), "after ${lead.map { it.code }}")
        }
        listOf("", "\t\n\u000C\r ", "<!-- a -->\n").forEach { lead ->
            assertTrue(html(lead + source).startsWith("$lead<!DOCTYPE html><head>"), "after ${lead.map { it.code }}")
        }
    }

    @Test
    fun `a wide page may not go below its own size, or it grows on rotation`() {
        ownPages().forEach { (name, page) -> assertContains(page, "initial-scale=1.0, minimum-scale=1.0\"", message = name) }
        assertContains(html(fullPage), "', minimum-scale=1.0'")
    }

    @Test
    fun `a page that can run its own script hands its downloads to the app, set up ahead of that script`() {
        val html = ArtifactWebContent.buildHtml("<script>page()</script>", "text/html", isDarkTheme = false)
        assertTrue(html.indexOf(ARTIFACT_DOWNLOAD_SCRIPT) in 0..<html.indexOf("page()"))
        val react = ArtifactWebContent.buildHtml("export default () => null", "application/vnd.react", isDarkTheme = false)
        assertTrue(react.indexOf(ARTIFACT_DOWNLOAD_SCRIPT) in 0..<react.indexOf("babel.min.js"))
    }
}
