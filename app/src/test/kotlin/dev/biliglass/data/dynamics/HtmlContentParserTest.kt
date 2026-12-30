package dev.biliglass.data.dynamics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HtmlContentParserTest {
    @Test
    fun parsesHeadingsParagraphsInlineStylesImagesAndEntities() {
        val blocks = HtmlContentParser.parse(
            """<h2>标题 &amp; 简介</h2>
               <script>alert('ignored')</script>
               <p>普通 <strong>加粗</strong> 和 <em>斜体</em> 与 <a href="https://example.test/x">链接</a>，换行&nbsp;实体。</p>
               <img src="//i0.hdslb.com/a.jpg" alt="示意图" />
               <blockquote><p>引用内容</p></blockquote>
               <pre>val x = 1 &lt; 2</pre>""",
        )
        val heading = blocks.filterIsInstance<ArticleBlock.Heading>().single()
        assertEquals("标题 & 简介", heading.text)
        assertEquals(2, heading.level)
        val paragraph = blocks.filterIsInstance<ArticleBlock.Paragraph>().first()
        val text = paragraph.spans.joinToString("") { it.text }
        assertTrue(text.contains("普通 "))
        assertTrue(text.contains("加粗"))
        assertTrue(text.contains("斜体"))
        assertTrue(text.contains("链接"))
        assertTrue(text.contains("实体"))
        val bold = paragraph.spans.first { it.text.contains("加粗") }
        assertTrue(bold.bold)
        val link = paragraph.spans.first { it.text == "链接" }
        assertEquals("https://example.test/x", link.link)
        val image = blocks.filterIsInstance<ArticleBlock.Image>().single()
        assertEquals("https://i0.hdslb.com/a.jpg", image.url)
        assertEquals("示意图", image.alt)
        val quote = blocks.filterIsInstance<ArticleBlock.Quote>().single()
        assertTrue(quote.blocks.filterIsInstance<ArticleBlock.Paragraph>().any { it.spans.joinToString("") { s -> s.text } == "引用内容" })
        val code = blocks.filterIsInstance<ArticleBlock.Code>().single()
        assertEquals("val x = 1 < 2", code.text)
        assertEquals(listOf("https://i0.hdslb.com/a.jpg"), HtmlContentParser.imageUrls(blocks))
        assertTrue(HtmlContentParser.plainText(blocks).contains("标题 & 简介"))
    }

    @Test
    fun emptyInputAndUnknownTagsProduceReadableBlocks() {
        assertTrue(HtmlContentParser.parse("").isEmpty())
        val blocks = HtmlContentParser.parse("<p>一<br/>二</p><hr/><ul><li>项目</li></ul>")
        assertTrue(blocks.isNotEmpty())
        val text = HtmlContentParser.plainText(blocks)
        assertTrue(text.contains("一"))
        assertTrue(text.contains("项目"))
    }
}
