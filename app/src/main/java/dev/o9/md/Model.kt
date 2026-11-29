package dev.o9.md

/** A parsed note: its YAML frontmatter, if it had one, and its blocks. Pure Kotlin, so the parser
 *  and everything built on it (the vault's links, tags and backlinks) is tested on the JVM. */
data class Document(val properties: List<Property>, val blocks: List<Block>)

/** One frontmatter entry. [values] has one element for a scalar and any number for a list. */
data class Property(val key: String, val values: List<String>, val isList: Boolean)

sealed interface Block {
    data class Heading(val level: Int, val inlines: List<Inline>) : Block {
        val text: String get() = inlines.plainText()
    }

    /** [blockId] is Obsidian's `^id` at the end of the block, for `[[Note#^id]]`; it isn't shown. */
    data class Paragraph(val inlines: List<Inline>, val blockId: String? = null) : Block

    data class Code(val language: String, val code: String) : Block

    data class Quote(val blocks: List<Block>) : Block

    /** `> [!kind]± title`. [fold] is '+' or '-' for a foldable callout; it is always shown open. */
    data class Callout(val kind: String, val title: List<Inline>, val fold: Char?, val blocks: List<Block>) : Block

    data class ListBlock(val ordered: Boolean, val items: List<ListItem>) : Block

    data class Table(val header: List<List<Inline>>, val rows: List<List<List<Inline>>>) : Block

    data object Rule : Block

    /** A `^id` on a line of its own, naming the block above it. */
    data class Anchor(val id: String) : Block
}

/** [marker] is what's drawn before the item ("•", "3."); [task] is the character between a task's
 *  brackets (' ' open, 'x' done, or any of Obsidian's custom statuses), null for a plain item. */
data class ListItem(val marker: String, val task: Char?, val blocks: List<Block>)

enum class Style { BOLD, ITALIC, STRIKE, HIGHLIGHT }

sealed interface Inline {
    data class Text(val text: String) : Inline
    data class Styled(val style: Style, val children: List<Inline>) : Inline
    data class Code(val text: String) : Inline
    data class Link(val target: LinkTarget, val children: List<Inline>) : Inline

    /** Without the '#'; may be nested ("project/active"). */
    data class Tag(val name: String) : Inline

    /** `![[file]]`, `![[Note#Heading]]` or `![alt](src)`. [size] is `|300` or `|300x200`. */
    data class Embed(val target: LinkTarget, val alt: String, val size: String?) : Inline

    data class FootnoteRef(val id: String) : Inline
    data object LineBreak : Inline
}

sealed interface LinkTarget {
    /** A file in the vault, written as in the note: "Note", "folder/Note.md", "image.png", or ""
     *  for this note itself (`[[#Heading]]`). [heading] and [block] are the part after '#'. */
    data class Note(val path: String, val heading: String? = null, val block: String? = null) : LinkTarget

    data class Url(val url: String) : LinkTarget
}

fun List<Inline>.plainText(): String = buildString { appendPlain(this@plainText) }

private fun StringBuilder.appendPlain(inlines: List<Inline>) {
    for (inline in inlines) {
        when (inline) {
            is Inline.Text -> append(inline.text)
            is Inline.Styled -> appendPlain(inline.children)
            is Inline.Code -> append(inline.text)
            is Inline.Link -> appendPlain(inline.children)
            is Inline.Tag -> append('#').append(inline.name)
            is Inline.Embed -> append(inline.alt)
            is Inline.FootnoteRef -> append("[").append(inline.id).append("]")
            Inline.LineBreak -> append(' ')
        }
    }
}

/** How Obsidian matches the heading of `[[Note#Heading]]`: case and the punctuation it drops
 *  from link text (`#`, `|`, `^`, `:`, `%%`, `[[`, `]]`) don't matter, nor do runs of spaces. */
fun headingKey(text: String): String =
    text.lowercase().replace(Regex("[#|^:\\[\\]%]"), " ").trim().replace(Regex("\\s+"), " ")
