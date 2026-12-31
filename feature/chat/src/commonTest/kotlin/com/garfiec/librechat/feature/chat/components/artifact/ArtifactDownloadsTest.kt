package com.garfiec.librechat.feature.chat.components.artifact

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

class ArtifactDownloadsTest {

    private val clock = TestTimeSource()
    private val diagram = DiagramExport().apply { save = { _, _ -> } }
    private val saved = mutableListOf<String>()
    private val failed = mutableListOf<String>()

    private suspend fun runDownloads(block: ArtifactDownloads.() -> Unit) = coroutineScope {
        downloads(this).block()
    }

    private fun downloads(scope: CoroutineScope) =
        ArtifactDownloads(scope, save = { saved += it.name }, onFailed = { failed += it }, diagram = diagram, timeSource = clock)

    @Test
    fun `a page saves one file for each tap`() = runTest {
        runDownloads {
            onDownload("before.csv", CSV)
            onTap()
            onDownload("a.csv", CSV)
            onDownload("b.csv", CSV)
            onTap()
            clock += 6.seconds
            onDownload("late.csv", CSV)
            onDownload("later.csv", CSV)
        }
        assertEquals(listOf("a.csv"), saved)
        assertEquals(listOf("late.csv"), failed, "a file made too long after its tap is reported, once")
    }

    @Test
    fun `a diagram may take longer to draw than a tap lasts`() = runTest {
        runDownloads {
            onDiagramAsked()
            assertNull(diagram.save, "no second one while the first is drawn")
            clock += 10.seconds
            onTap()
            clock += 20.seconds
            onDownload("a.png", CSV)
            onDownload("b.png", CSV)
        }
        assertEquals(listOf("a.png"), saved)
        assertNotNull(diagram.save)
    }

    @Test
    fun `a diagram that never comes can be asked for again`() = runTest {
        runDownloads { onDiagramAsked() }
        assertNotNull(diagram.save)
    }

    @Test
    fun `a file that can't be read is reported only after a tap`() = runTest {
        runDownloads {
            onDownload("x.csv", "")
            onTap()
            onDownload("../y.csv", "")
        }
        assertEquals(listOf("_y.csv"), failed)
        assertEquals(emptyList(), saved)
    }

    @Test
    fun `only a data address is read`() {
        listOf("", "https://a.test/x.csv", "file:///data/x", "content://x/y", "blob:null/1", "javascript:1", "data:text/csv")
            .forEach { assertNull(readArtifactDownload("x", it), it) }
    }

    @Test
    fun `a data address gives its bytes and type`() {
        fun text(address: String) = readArtifactDownload("x", address)?.bytes?.decodeToString()
        assertEquals("a,b\nc é", text("data:text/csv;charset=utf-8,a,b%0Ac%20%C3%A9"))
        assertEquals("100% a", text("data:,100% a#rest"))
        assertEquals("hello", text("data:text/plain;base64,aGVsbG8="))
        assertEquals("hello", text("DATA:text/plain;charset=utf-8;base64,aGVsbG8%3D"))
        assertEquals("hello", text("data:text/plain;base64,aGVsbG8"))
        assertEquals("image/png", assertNotNull(readArtifactDownload("x", "data:image/png;base64,AAAA")).mime)
        assertNull(assertNotNull(readArtifactDownload("x", "data:,a")).mime)
    }

    @Test
    fun `a file over the limit is refused`() {
        assertNotNull(readArtifactDownload("x", "data:,%41%41%41%41", maxBytes = 4))
        assertNull(readArtifactDownload("x", "data:,AAAAA", maxBytes = 4))
        assertNull(readArtifactDownload("x", "data:;base64,aGVsbG8=", maxBytes = 4))
    }

    @Test
    fun `an address too long for the limit is refused before it is decoded`() {
        val limit = 3_000
        fun fits(address: String) = fitsArtifactDownload(address, maxBytes = limit)
        val full = "data:image/png;base64," + "A".repeat(4_000)
        assertTrue(fits(full))
        assertEquals(limit, assertNotNull(readArtifactDownload("x", full, maxBytes = limit)).bytes.size)
        assertFalse(fits("data:image/png;base64," + "A".repeat(4_300)))
        assertTrue(fits("data:text/csv," + "%41".repeat(limit)))
        assertFalse(fits("data:text/csv," + "%41".repeat(limit + 100)))
    }

    @Test
    fun `a name is one plain file name`() {
        fun name(raw: String, mime: String? = null) = artifactDownloadName(raw, mime)
        assertEquals("Sales report.csv", name("Sales report.csv"))
        assertEquals("_.._etc_passwd", name("../../etc/passwd"))
        assertEquals("C__x_y.txt", name("C:\\x\\y.txt"))
        assertEquals("bashrc", name(".bashrc"))
        assertEquals("a_b.csv", name("a\u0000b.csv"))
        assertEquals("invoice_fdp.exe", name("invoice\u202Efdp.exe"))
        assertEquals("a".repeat(116) + ".csv", name("a".repeat(500) + ".csv"))
        assertEquals("download.csv", name("", "text/csv"))
        assertEquals("download.txt", name("..", "text/plain"))
        assertEquals("download.svg", name(" ", "image/svg+xml"))
        assertEquals("download", name("", "application/octet-stream"))
        assertEquals("report.csv", name("report", "text/csv"))
        assertEquals("report.pdf", name("report.pdf", "text/csv"))
    }

    private companion object {
        const val CSV = "data:text/csv,a"
    }
}
