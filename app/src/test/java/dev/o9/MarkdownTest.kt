package dev.o9

import dev.o9.md.Block
import dev.o9.md.Inline
import dev.o9.md.InlineParser
import dev.o9.md.LinkTarget
import dev.o9.md.Markdown
import dev.o9.md.Sections
import dev.o9.md.Style
import dev.o9.md.plainText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownTest {

    private fun blocks(text: String) = Markdown.parse(text).blocks

    @Test
    fun headingsAndParagraphs() {
        val b = blocks("# Title\n\nFirst line\nsecond line\n\n## Sub ##\n#tag is not a heading")
        assertEquals(Block.Heading(1, listOf(Inline.Text("Title"))), b[0])
        val p = b[1] as Block.Paragraph
        assertEquals(listOf(Inline.Text("First line"), Inline.LineBreak, Inline.Text("second line")), p.inlines)
        assertEquals("Sub", (b[2] as Block.Heading).text)
        val tagLine = b[3] as Block.Paragraph
        assertEquals(Inline.Tag("tag"), tagLine.inlines[0])
    }

    @Test
    fun setextHeading() {
        val b = blocks("Title\n=====\nSub\n---")
        assertEquals(1, (b[0] as Block.Heading).level)
        assertEquals(2, (b[1] as Block.Heading).level)
    }

    @Test
    fun emphasis() {
        val i = InlineParser.parse("a **bold** and *it* and _it2_ ~~gone~~ ==mark== ***both*** snake_case_word")
        assertTrue(Inline.Styled(Style.BOLD, listOf(Inline.Text("bold"))) in i)
        assertTrue(Inline.Styled(Style.ITALIC, listOf(Inline.Text("it"))) in i)
        assertTrue(Inline.Styled(Style.ITALIC, listOf(Inline.Text("it2"))) in i)
        assertTrue(Inline.Styled(Style.STRIKE, listOf(Inline.Text("gone"))) in i)
        assertTrue(Inline.Styled(Style.HIGHLIGHT, listOf(Inline.Text("mark"))) in i)
        assertTrue(Inline.Styled(Style.BOLD, listOf(Inline.Styled(Style.ITALIC, listOf(Inline.Text("both"))))) in i)
        assertTrue(i.plainText().endsWith("snake_case_word"))
    }

    @Test
    fun unmatchedDelimitersStayText() {
        assertEquals("2 * 3 = 6 and a ** b", InlineParser.parse("2 * 3 = 6 and a ** b").plainText())
        assertEquals("**open", InlineParser.parse("**open").plainText())
    }

    @Test
    fun codeSpansHideSyntax() {
        val i = InlineParser.parse("run `a **b** [[c]]` now")
        assertEquals(Inline.Code("a **b** [[c]]"), i[1])
    }

    @Test
    fun wikiLinks() {
        val i = InlineParser.parse("[[Note]] [[Folder/Note|alias]] [[Note#Part]] [[#Local]] [[Note#^abc]]")
            .filterIsInstance<Inline.Link>()
        assertEquals(LinkTarget.Note("Note"), i[0].target)
        assertEquals("Note", i[0].children.plainText())
        assertEquals(LinkTarget.Note("Folder/Note"), i[1].target)
        assertEquals("alias", i[1].children.plainText())
        assertEquals(LinkTarget.Note("Note", heading = "Part"), i[2].target)
        assertEquals("Note > Part", i[2].children.plainText())
        assertEquals(LinkTarget.Note("", heading = "Local"), i[3].target)
        assertEquals("Local", i[3].children.plainText())
        assertEquals(LinkTarget.Note("Note", block = "abc"), i[4].target)
    }

    @Test
    fun embeds() {
        val i = InlineParser.parse("![[pic.png|300]] ![[Other note#Sec]] ![alt](img/a%20b.jpg)").filterIsInstance<Inline.Embed>()
        assertEquals(LinkTarget.Note("pic.png"), i[0].target)
        assertEquals("300", i[0].size)
        assertEquals(LinkTarget.Note("Other note", heading = "Sec"), i[1].target)
        assertEquals(LinkTarget.Note("img/a b.jpg"), i[2].target)
        assertEquals("alt", i[2].alt)
    }

    @Test
    fun markdownLinksAndUrls() {
        val i = InlineParser.parse("[x](Other%20Note.md#Head) [w](https://example.com/a_(b)) see https://ex.org/p. <https://a.b/c>")
            .filterIsInstance<Inline.Link>()
        assertEquals(LinkTarget.Note("Other Note.md", heading = "Head"), i[0].target)
        assertEquals(LinkTarget.Url("https://example.com/a_(b)"), i[1].target)
        assertEquals(LinkTarget.Url("https://ex.org/p"), i[2].target)
        assertEquals(LinkTarget.Url("https://a.b/c"), i[3].target)
    }

    @Test
    fun obsidianUrlNamesANote() {
        assertEquals(LinkTarget.Note("Daily/2024-01-01"), InlineParser.destination("obsidian://open?vault=V&file=Daily%2F2024-01-01"))
    }

    @Test
    fun tags() {
        val tags = InlineParser.parse("#one and #two/nested, not C# or page#x or #123 but #y2024 (#paren)").filterIsInstance<Inline.Tag>()
        assertEquals(listOf("one", "two/nested", "y2024", "paren"), tags.map { it.name })
    }

    @Test
    fun commentsAreHidden() {
        assertEquals("a  b", InlineParser.parse("a %%secret%% b").plainText())
        val b = blocks("before\n\n%%\nhidden\nlines\n%%\n\nafter")
        assertEquals(listOf("before", "after"), b.map { (it as Block.Paragraph).inlines.plainText() })
    }

    @Test
    fun fencedCodeKeepsContent() {
        val b = blocks("```kotlin\nval a = **b**\n  indented\n```\ntext")
        assertEquals(Block.Code("kotlin", "val a = **b**\n  indented"), b[0])
        assertTrue(b[1] is Block.Paragraph)
    }

    @Test
    fun listsNestAndTasks() {
        val b = blocks("- one\n- [ ] todo\n- [x] done\n\t- nested\n\t\t1. deep\n2. not interrupting\n\nText:\n1. first\n2. second")
        val list = b[0] as Block.ListBlock
        assertEquals(3, list.items.size)
        assertNull(list.items[0].task)
        assertEquals(' ', list.items[1].task)
        assertEquals('x', list.items[2].task)
        val nested = list.items[2].blocks[1] as Block.ListBlock
        assertEquals("nested", (nested.items[0].blocks[0] as Block.Paragraph).inlines.plainText())
        val deep = nested.items[0].blocks[1] as Block.ListBlock
        assertTrue(deep.ordered)
        // "2." right after a bullet list starts a new, ordered list.
        assertTrue((b[1] as Block.ListBlock).ordered)
        assertEquals("Text:", (b[2] as Block.Paragraph).inlines.plainText())
        val ordered = b[3] as Block.ListBlock
        assertEquals(listOf("1.", "2."), ordered.items.map { it.marker })
    }

    @Test
    fun aNumberMidParagraphIsNotAList() {
        val b = blocks("It rained in\n2024. A lot.")
        assertEquals(1, b.size)
        assertTrue(b[0] is Block.Paragraph)
    }

    @Test
    fun quotesAndCallouts() {
        val b = blocks("> plain quote\n> more\n\n> [!warning]- Careful now\n> body **text**\n\n> [!tip]\n> x")
        val q = b[0] as Block.Quote
        assertEquals("plain quote more", (q.blocks[0] as Block.Paragraph).inlines.plainText())
        val c = b[1] as Block.Callout
        assertEquals("warning", c.kind)
        assertEquals('-', c.fold)
        assertEquals("Careful now", c.title.plainText())
        assertEquals("body text", (c.blocks[0] as Block.Paragraph).inlines.plainText())
        assertEquals("Tip", (b[2] as Block.Callout).title.plainText())
    }

    @Test
    fun tables() {
        val b = blocks("| Name | Link |\n|:-----|-----:|\n| a | [[x\\|y]] |\n| `p|q` | c |\n\nafter")
        val t = b[0] as Block.Table
        assertEquals(listOf("Name", "Link"), t.header.map { it.plainText() })
        assertEquals(2, t.rows.size)
        val link = t.rows[0][1].single() as Inline.Link
        assertEquals(LinkTarget.Note("x"), link.target)
        assertEquals("y", link.children.plainText())
        assertEquals("p|q", t.rows[1][0].plainText())
        assertTrue(b[1] is Block.Paragraph)
    }

    @Test
    fun rulesAndBlockIds() {
        val b = blocks("a\n\n---\n\nquoted text ^blk1\n\n| t |\n|---|\n| v |\n^tbl")
        assertEquals(Block.Rule, b[1])
        assertEquals("blk1", (b[2] as Block.Paragraph).blockId)
        assertEquals("quoted text", (b[2] as Block.Paragraph).inlines.plainText())
        assertEquals(Block.Anchor("tbl"), b[4])
    }

    @Test
    fun frontmatter() {
        val doc = Markdown.parse(
            "---\ntitle: \"Hello\"\ntags: [one, \"two\"]\naliases:\n  - Hi\n  - Hey there\nempty:\n---\n# Body",
        )
        val keys = doc.properties.map { it.key }
        assertEquals(listOf("title", "tags", "aliases", "empty"), keys)
        assertEquals(listOf("Hello"), doc.properties[0].values)
        assertEquals(listOf("one", "two"), doc.properties[1].values)
        assertEquals(listOf("Hi", "Hey there"), doc.properties[2].values)
        assertEquals("Body", (doc.blocks[0] as Block.Heading).text)
    }

    @Test
    fun sections() {
        val doc = Markdown.parse("# A\none\n## B\ntwo\n### C\nthree\n## D\nfour\n\nlast ^id9")
        val b = Sections.section(doc, "b")!!
        assertEquals(4, b.size)
        assertEquals("B", (b[0] as Block.Heading).text)
        assertEquals("C", (b[2] as Block.Heading).text)
        assertNull(Sections.section(doc, "missing"))
        assertEquals("last", (Sections.block(doc, "id9")!!.single() as Block.Paragraph).inlines.plainText())
    }

    @Test
    fun mathAndHtml() {
        val b = blocks("$$\nx^2\n$$\n\nline<br>next <span>kept</span>")
        assertEquals(Block.Code("math", "x^2"), b[0])
        val p = (b[1] as Block.Paragraph).inlines
        assertTrue(Inline.LineBreak in p)
        assertEquals("line next kept", p.plainText())
    }
}
