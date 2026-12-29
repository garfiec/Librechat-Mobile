package com.garfiec.librechat.feature.chat.components.artifact

import android.util.Xml
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.xmlpull.v1.XmlPullParser

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class SvgTextEntitiesTest {

    /** The text AndroidSVG draws: it walks `nextToken()` and ignores the ENTITY_REF events. */
    private fun drawnText(svg: String): String {
        val parser = Xml.newPullParser().apply { setInput(svg.reader()) }
        return buildString {
            while (true) {
                when (parser.nextToken()) {
                    XmlPullParser.TEXT, XmlPullParser.CDSECT -> append(parser.text)
                    XmlPullParser.END_DOCUMENT -> return@buildString
                }
            }
        }
    }

    private fun svg(text: String) = """<svg xmlns="http://www.w3.org/2000/svg"><text>$text</text></svg>"""

    @Test
    fun `text references are drawn`() {
        val source = svg("R&amp;D costs &lt; 5, x &gt; 5? caf&#233; &#x1F600; &quot;a&apos;")
        assertThat(drawnText(source)).isEqualTo("RD costs  5, x  5? caf  a")
        assertThat(drawnText(writeOutSvgTextEntities(source)))
            .isEqualTo("R&D costs < 5, x > 5? caf\u00E9 \uD83D\uDE00 \"a'")
    }

    @Test
    fun `an escaped reference is not read twice`() {
        assertThat(drawnText(writeOutSvgTextEntities(svg("&amp;lt;")))).isEqualTo("&lt;")
    }

    @Test
    fun `tags, comments, CDATA and unreadable references are kept`() {
        val source = """<svg><!-- a &amp; b --><a href="?a>1&amp;b=2"><text><![CDATA[&amp;]]>&nbsp; &#0; & c</text></a></svg>"""
        assertThat(writeOutSvgTextEntities(source)).isEqualTo(source)
    }

    @Test
    fun `Mermaid's extra escaping is undone once, and stays text`() {
        val source = svg("a &amp;lt; b &amp;amp; c, Tom &amp; Jerry, &amp;lt;i&amp;gt; &amp;amp;lt; &lt;b&gt;")
        assertThat(drawnText(writeOutSvgTextEntities(source, escapedTwice = true)))
            .isEqualTo("a < b & c, Tom & Jerry, <i> &lt; <b>")
        assertThat(drawnText(writeOutSvgTextEntities(source))).startsWith("a &lt; b &amp; c, Tom & Jerry")
    }
}
