package com.garfiec.librechat.feature.chat.components

import androidx.compose.ui.platform.UriHandler
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.buildAnnotatedString
import com.garfiec.librechat.core.model.Attachment
import com.garfiec.librechat.core.model.media.buildAttachmentsByName
import org.intellij.markdown.MarkdownElementTypes
import org.intellij.markdown.ast.ASTNode
import org.intellij.markdown.flavours.gfm.GFMFlavourDescriptor
import org.intellij.markdown.parser.MarkdownParser
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Links to files a code run wrote under `/mnt/data/`: opened as the file, or text when there is none. */
class SandboxFileLinksTest {

    private val report =
        Attachment(fileId = "f1", filename = "report.xlsx", filepath = "/api/files/code/download/report.xlsx")
    private val media = MarkdownMedia(
        byName = buildAttachmentsByName(listOf(report)),
        baseUrl = "https://chat.example.com",
        approvals = RemoteImageApprovals(),
        files = listOf(report),
    )

    private class RecordingUriHandler : UriHandler {
        val opened = mutableListOf<String>()
        override fun openUri(uri: String) {
            opened += uri
        }
    }

    @Test
    fun `a sandbox link opens the turn's file and any other link goes on as before`() {
        val outer = RecordingUriHandler()
        val files = mutableListOf<Attachment>()
        val handler = SandboxLinkUriHandler(outer, media) { files += it }

        handler.openUri("sandbox:/mnt/data/report.xlsx")
        handler.openUri("/mnt/data/missing.csv")
        handler.openUri("https://example.com/report.xlsx")

        assertEquals(listOf(report), files)
        assertEquals(listOf("https://example.com/report.xlsx"), outer.opened)
    }

    @Test
    fun `a sandbox link naming no file is its text, and one naming a file is left to the renderer`() {
        val markdown = "See [the data](/mnt/data/missing.csv) and [the report](sandbox:/mnt/data/report.xlsx)."
        val annotator = sandboxLinkAnnotator(NoOpMarkdownAnnotator, media)
        val claimed = mutableListOf<String>()
        val built: AnnotatedString = buildAnnotatedString {
            fun walk(node: ASTNode) {
                if (node.type == MarkdownElementTypes.INLINE_LINK) {
                    val start = length
                    if (annotator.annotate!!.invoke(this, markdown, node)) claimed += toAnnotatedString().text.substring(start)
                    return
                }
                node.children.forEach(::walk)
            }
            walk(MarkdownParser(GFMFlavourDescriptor()).buildMarkdownTreeFromString(markdown))
        }

        assertEquals(listOf("the data"), claimed)
        assertNull(built.getLinkAnnotations(0, built.length).firstOrNull())
    }
}
