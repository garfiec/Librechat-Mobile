package com.garfiec.librechat.feature.chat.util

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class HtmlToMarkdownTest {

    @Test
    fun `inline styles become their markers with the spaces left outside`() {
        assertEquals("a **bold** and *slanted* word", htmlToMarkdown("a <b>bold </b>and <em>slanted</em> word"))
        assertEquals("~~gone~~ `x = 1` ***both***", htmlToMarkdown("<s>gone</s> <code>x = 1</code> <b><i>both</i></b>"))
        assertEquals("[the docs](https://example.com/a%28b%29)", htmlToMarkdown("""<a href="https://example.com/a(b)">the docs</a>"""))
    }

    @Test
    fun `neighbours that share a style share its markers`() {
        assertEquals("**`x`:** y", htmlToMarkdown("<b><code>x</code>:</b> y"))
        assertEquals("**one *two***", htmlToMarkdown("<b>one <i>two</i></b>"))
        assertEquals("**see [docs](https://a.b).**", htmlToMarkdown("""<b>see <a href="https://a.b">docs</a>.</b>"""))
        assertEquals("**a**\n**b**", htmlToMarkdown("<b>a<br>b</b>"))
    }

    @Test
    fun `css carries the style and overrides the tag it is on`() {
        val docs = """<meta charset='utf-8'><b style="font-weight:normal;" id="docs-internal-guid-1"><p dir="ltr">""" +
            """<span style="font-weight:400;">plain </span><span style="font-weight:700;">strong</span></p></b>"""
        assertEquals("plain **strong**", htmlToMarkdown(docs))
        assertEquals("*a*", htmlToMarkdown("""<span style="font-style: italic">a</span>"""))
        assertEquals("~~a~~", htmlToMarkdown("""<span style="text-decoration: line-through">a</span>"""))
    }

    @Test
    fun `a class from the clip's own style sheet counts as its style`() {
        val apple = "<html><head><style type=\"text/css\">p.p1 {margin: 0} span.s1 {font-weight: bold; font-size: 12pt}" +
            "</style></head><body><p class=\"p1\">a <span class=\"s1\">b</span></p></body></html>"
        assertEquals("a **b**", htmlToMarkdown(apple))
    }

    @Test
    fun `blocks are separated and a br is one newline`() {
        assertEquals("## Title\n\none\ntwo\n\n**three**", htmlToMarkdown("<h2><b>Title</b></h2><p>one<br>two</p>\n<p><b>three</b></p>"))
        assertEquals("> quoted\n> on\n\nafter", htmlToMarkdown("<blockquote>quoted<br>on</blockquote><p>after</p>"))
    }

    @Test
    fun `an unknown tag or an image does not split its paragraph`() {
        assertEquals("foobar **x**", htmlToMarkdown("<p>foo<wbr>bar <b>x</b></p>"))
        assertEquals("Hi there **x**", htmlToMarkdown("<p>Hi <img src=x> there <my-tag><b>x</b></my-tag></p>"))
    }

    @Test
    fun `lists nest whether the inner list is in the item or beside it`() {
        val nested = "- one\n  - inner\n- two"
        assertEquals(nested, htmlToMarkdown("<ul><li>one<ul><li>inner</li></ul></li><li>two</li></ul>"))
        assertEquals(nested, htmlToMarkdown("<ul><li><p>one</p></li><ul><li>inner</li></ul><li>two</li></ul>"))
        assertEquals("3. a\n4. b", htmlToMarkdown("""<ol start="3"><li>a<li>b</ol>"""))
        assertEquals("before\n\n- a\n- b\n\nafter", htmlToMarkdown("<p>before</p><ul><li>a</li><li>b</li></ul><p>after</p>"))
    }

    @Test
    fun `tables and code blocks keep their structure`() {
        assertEquals(
            "| a | b |\n| --- | --- |\n| 1 | x\\|y |",
            htmlToMarkdown("<table><tr><th>a</th><th>b</th></tr><tr><td>1</td><td>x|y</td></tr></table>"),
        )
        assertEquals("run\n\n```\na\n  b\n```", htmlToMarkdown("<p>run</p><pre><code>a\n  b\n</code></pre>"))
    }

    @Test
    fun `a layout table is only its content and a cell's paragraphs stay apart`() {
        val layout = "<table><tr><td><h2>T</h2><p>one</p><p>two</p></td></tr><tr><td>end</td></tr></table>"
        assertEquals("## T\n\none\n\ntwo\n\nend", htmlToMarkdown(layout))
        assertEquals("| a b | c |\n| --- | --- |", htmlToMarkdown("<table><tr><td><p>a</p><p>b</p></td><td>c</td></tr></table>"))
    }

    @Test
    fun `a clip with nothing to format is left to its plain text`() {
        assertNull(htmlToMarkdown("""<span style="color:red">hello</span> world"""))
        assertNull(htmlToMarkdown("<p>one</p><p>two</p>"))
        assertNull(htmlToMarkdown("""<a href="https://example.com/">https://example.com</a>"""))
        val editorCopy = """<html><body><pre style="color:red"><span style="font-weight:bold">val</span> x</pre></body></html>"""
        assertNull(htmlToMarkdown(editorCopy))
        val vsCode = """<meta charset='utf-8'><div style="white-space: pre;"><div>""" +
            """  <span style="font-style: italic;">// x</span></div></div>"""
        assertNull(htmlToMarkdown(vsCode))
        assertNull(htmlToMarkdown("""<a href="javascript:alert(1)">x</a>"""))
    }

    @Test
    fun `entities are decoded and broken markup still gives its text`() {
        assertEquals("**a & b < c 😀**", htmlToMarkdown("<b>a &amp; b &lt; c &#128512;</b>"))
        assertEquals("**open", htmlToMarkdown("<b>open")?.removeSuffix("**"))
        assertEquals("**x**y", htmlToMarkdown("<style>p > a {}</style><b title=\"1 > 0\">x</b><!-- c -->y</div>"))
    }
}
