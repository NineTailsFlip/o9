package dev.o9.md

/** Obsidian-flavoured Markdown, block by block: frontmatter, ATX and setext headings, fenced
 *  and indented code, `$$` math (shown as code), `%%` comments (hidden), quotes and callouts,
 *  bullet, numbered and task lists, GFM tables, rules, and paragraphs with Obsidian's `^block`
 *  ids. Inline syntax is [InlineParser]'s.
 *
 *  Tabs are four spaces, which is what Obsidian indents nested lists with. */
object Markdown {

    fun parse(text: String): Document {
        val lines = text.removePrefix(BOM).replace("\r\n", "\n").replace('\r', '\n')
            .split('\n').map { expandTabs(it) }
        var start = 0
        var properties = emptyList<Property>()
        if (lines.firstOrNull()?.trimEnd() == "---") {
            val end = (1 until lines.size).firstOrNull { lines[it].trimEnd() == "---" || lines[it].trimEnd() == "..." }
            if (end != null) {
                properties = Frontmatter.parse(lines.subList(1, end))
                start = end + 1
            }
        }
        return Document(properties, Parser(lines.subList(start, lines.size), topLevel = true).parse())
    }

    private const val BOM = "\uFEFF"

    private fun expandTabs(line: String): String {
        if ('\t' !in line) return line
        val sb = StringBuilder()
        for (c in line) {
            if (c == '\t') {
                do sb.append(' ') while (sb.length % 4 != 0)
            } else {
                sb.append(c)
            }
        }
        return sb.toString()
    }

    private val HEADING = Regex("^(#{1,6})(?:[ ]+(.*?))?[ ]*$")
    private val CLOSING_HASHES = Regex("(^|[ ]+)#+[ ]*$")
    private val RULE = Regex("^(?:(?:\\*[ ]*){3,}|(?:-[ ]*){3,}|(?:_[ ]*){3,})$")
    private val FENCE = Regex("^(`{3,}|~{3,})(.*)$")
    private val LIST_MARKER = Regex("^( *)([-+*]|\\d{1,9}[.)])( +|$)")
    private val TASK = Regex("^\\[(.)\\](?: +|$)")
    private val CALLOUT = Regex("^\\[!([^\\]]+)\\]([+-]?) *(.*)$")
    private val TABLE_DELIMITER = Regex("^\\|? *:?-+:? *(\\| *:?-+:? *)*\\|? *$")
    private val BLOCK_ID = Regex("(^|\\s)\\^([A-Za-z0-9\\-]+)\\s*$")

    private class ListMarker(val indent: Int, val marker: String, val contentIndent: Int) {
        val ordered: Boolean get() = marker[0].isDigit()
    }

    private fun listMarker(line: String): ListMarker? {
        val m = LIST_MARKER.find(line) ?: return null
        val indent = m.groupValues[1].length
        val marker = m.groupValues[2]
        val spaces = m.groupValues[3].length
        // A marker followed by more than four spaces starts its content after one.
        val gap = if (spaces in 1..4) spaces else 1
        return ListMarker(indent, marker, indent + marker.length + gap)
    }

    private class Parser(private val lines: List<String>, private val topLevel: Boolean) {
        private var i = 0
        private val out = mutableListOf<Block>()
        private val paragraph = mutableListOf<String>()

        fun parse(): List<Block> {
            while (i < lines.size) step()
            flushParagraph()
            return out
        }

        /** Inside a list item or a quote indentation is whatever survived stripping the
         *  container's own, so only the top level reads four spaces as code. */
        private fun indentOf(line: String): Int = if (topLevel) line.length - line.trimStart().length else 0

        private fun step() {
            val line = lines[i]
            val trimmed = line.trim()
            val indent = indentOf(line)
            if (trimmed.isEmpty()) {
                flushParagraph()
                i++
                return
            }
            if (indent >= 4) {
                if (paragraph.isEmpty()) indentedCode() else addParagraphLine(line)
                return
            }
            val fence = FENCE.find(trimmed)
            if (fence != null && !(fence.groupValues[1][0] == '`' && '`' in fence.groupValues[2])) {
                flushParagraph()
                fencedCode(fence.groupValues[1], fence.groupValues[2].trim())
                return
            }
            if (trimmed.startsWith("$$")) {
                flushParagraph()
                mathBlock(trimmed)
                return
            }
            if (trimmed.startsWith("%%")) {
                flushParagraph()
                comment(trimmed)
                return
            }
            HEADING.find(trimmed)?.let { m ->
                flushParagraph()
                val content = (m.groupValues[2]).replace(CLOSING_HASHES, "").trim()
                out += Block.Heading(m.groupValues[1].length, InlineParser.parse(content))
                i++
                return
            }
            if (paragraph.isNotEmpty() && (trimmed.all { it == '=' } || (trimmed.all { it == '-' } && trimmed.length >= 2))) {
                val level = if (trimmed[0] == '=') 1 else 2
                val text = paragraph.joinToString("\n") { it.trim() }
                paragraph.clear()
                out += Block.Heading(level, InlineParser.parse(text))
                i++
                return
            }
            if (RULE.matches(trimmed)) {
                flushParagraph()
                out += Block.Rule
                i++
                return
            }
            if (trimmed.startsWith(">")) {
                flushParagraph()
                quote()
                return
            }
            val marker = listMarker(line)
            if (marker != null && (paragraph.isEmpty() || interruptsParagraph(line, marker))) {
                flushParagraph()
                list()
                return
            }
            if ('|' in trimmed && i + 1 < lines.size && TABLE_DELIMITER.matches(lines[i + 1].trim()) &&
                splitRow(trimmed).size == splitRow(lines[i + 1].trim()).size
            ) {
                flushParagraph()
                table()
                return
            }
            if (Regex("^\\^[A-Za-z0-9\\-]+$").matches(trimmed) && paragraph.isEmpty()) {
                out += Block.Anchor(trimmed.substring(1))
                i++
                return
            }
            addParagraphLine(line)
        }

        /** A list may interrupt a paragraph ("Steps:\n- one"), but not with an empty item, nor
         *  with a number other than 1 ("in\n2024. it rained" stays a paragraph). */
        private fun interruptsParagraph(line: String, marker: ListMarker): Boolean =
            line.trimEnd().length > marker.contentIndent && (!marker.ordered || marker.marker.dropLast(1) == "1")

        private fun addParagraphLine(line: String) {
            paragraph += line
            i++
        }

        private fun flushParagraph() {
            if (paragraph.isEmpty()) return
            var text = paragraph.joinToString("\n") { it.trim() }
            paragraph.clear()
            val id = BLOCK_ID.find(text)?.let { m ->
                text = text.substring(0, m.range.first).trimEnd()
                m.groupValues[2]
            }
            out += Block.Paragraph(InlineParser.parse(text), id)
        }

        private fun fencedCode(fence: String, info: String) {
            val indent = lines[i].length - lines[i].trimStart().length
            i++
            val code = mutableListOf<String>()
            while (i < lines.size) {
                val t = lines[i].trim()
                if (t.startsWith(fence[0].toString().repeat(fence.length)) && t.all { it == fence[0] }) {
                    i++
                    break
                }
                code += lines[i].let { l -> l.substring(minOf(indent, l.length - l.trimStart().length)) }
                i++
            }
            out += Block.Code(info.substringBefore(' '), code.joinToString("\n"))
        }

        private fun indentedCode() {
            val code = mutableListOf<String>()
            while (i < lines.size) {
                val l = lines[i]
                if (l.isBlank()) {
                    // A blank line belongs to the code only when more code follows it.
                    val next = (i until lines.size).firstOrNull { lines[it].isNotBlank() }
                    if (next == null || indentOf(lines[next]) < 4) break
                    code += ""
                } else {
                    if (indentOf(l) < 4) break
                    code += l.substring(4)
                }
                i++
            }
            out += Block.Code("", code.joinToString("\n"))
        }

        private fun mathBlock(first: String) {
            val rest = first.removePrefix("$$")
            if (rest.trimEnd().endsWith("$$") && rest.isNotBlank()) {
                out += Block.Code("math", rest.trimEnd().removeSuffix("$$").trim())
                i++
                return
            }
            val code = mutableListOf<String>()
            if (rest.isNotBlank()) code += rest.trim()
            i++
            while (i < lines.size) {
                val t = lines[i].trim()
                if (t.endsWith("$$")) {
                    t.removeSuffix("$$").takeIf { it.isNotBlank() }?.let { code += it }
                    i++
                    break
                }
                code += lines[i]
                i++
            }
            out += Block.Code("math", code.joinToString("\n"))
        }

        private fun comment(first: String) {
            val rest = first.removePrefix("%%")
            i++
            if (rest.contains("%%")) {
                // "%% hidden %% shown": what follows the comment on its line is still text.
                val after = rest.substringAfter("%%").trim()
                if (after.isNotEmpty()) paragraph += after
                return
            }
            while (i < lines.size) {
                val l = lines[i]
                i++
                if (l.contains("%%")) {
                    val after = l.substringAfter("%%").trim()
                    if (after.isNotEmpty()) paragraph += after
                    return
                }
            }
        }

        private fun quote() {
            val inner = mutableListOf<String>()
            while (i < lines.size) {
                val t = lines[i].trimStart()
                if (!t.startsWith(">") || indentOf(lines[i]) >= 4) break
                var content = t.substring(1)
                if (content.startsWith(" ")) content = content.substring(1)
                inner += content
                i++
            }
            val first = inner.firstOrNull()?.trim().orEmpty()
            val callout = CALLOUT.find(first)
            if (callout != null) {
                val body = Parser(inner.drop(1), topLevel = false).parse()
                val kind = callout.groupValues[1].trim().lowercase()
                val titleText = callout.groupValues[3].trim()
                val title = if (titleText.isEmpty()) listOf(Inline.Text(kind.replaceFirstChar { it.uppercase() })) else InlineParser.parse(titleText)
                out += Block.Callout(kind, title, callout.groupValues[2].firstOrNull(), body)
            } else {
                out += Block.Quote(Parser(inner, topLevel = false).parse())
            }
        }

        private fun list() {
            val first = listMarker(lines[i])!!
            val ordered = first.ordered
            val items = mutableListOf<ListItem>()
            var number = if (ordered) first.marker.dropLast(1).toIntOrNull() ?: 1 else 0
            while (i < lines.size) {
                val line = lines[i]
                val marker = listMarker(line) ?: break
                if (marker.ordered != ordered) break
                val itemLines = mutableListOf(line.substring(minOf(marker.contentIndent, line.length)))
                i++
                // The item's continuation: anything indented to its content, lazy paragraph lines,
                // and blank lines followed by more of either.
                var blankRun = 0
                while (i < lines.size) {
                    val l = lines[i]
                    if (l.isBlank()) {
                        blankRun++
                        i++
                        continue
                    }
                    val lIndent = l.length - l.trimStart().length
                    if (lIndent >= marker.contentIndent) {
                        repeat(blankRun) { itemLines += "" }
                        blankRun = 0
                        itemLines += l.substring(marker.contentIndent)
                        i++
                        continue
                    }
                    val isMarker = listMarker(l) != null
                    if (blankRun == 0 && !isMarker && !startsBlock(l.trim())) {
                        itemLines += l.trim()
                        i++
                        continue
                    }
                    break
                }
                if (blankRun > 0) {
                    // Blank lines end the list unless another item follows them.
                    val next = lines.getOrNull(i)
                    val nextIsItem = next != null && listMarker(next)?.ordered == ordered
                    if (!nextIsItem) {
                        items += item(marker, ordered, number, itemLines)
                        return finishList(ordered, items)
                    }
                }
                items += item(marker, ordered, number, itemLines)
                number++
            }
            finishList(ordered, items)
        }

        private fun finishList(ordered: Boolean, items: List<ListItem>) {
            out += Block.ListBlock(ordered, items)
        }

        private fun item(marker: ListMarker, ordered: Boolean, number: Int, itemLines: MutableList<String>): ListItem {
            var task: Char? = null
            val firstLine = itemLines.firstOrNull().orEmpty()
            TASK.find(firstLine)?.let { m ->
                task = m.groupValues[1][0]
                itemLines[0] = firstLine.substring(m.value.length)
            }
            val label = if (ordered) "$number${marker.marker.last()}" else "•"
            return ListItem(label, task, Parser(itemLines, topLevel = false).parse())
        }

        private fun startsBlock(t: String): Boolean =
            t.startsWith(">") || t.startsWith("```") || t.startsWith("~~~") || HEADING.matches(t) || RULE.matches(t)

        private fun table() {
            val header = splitRow(lines[i].trim())
            i += 2
            val rows = mutableListOf<List<List<Inline>>>()
            while (i < lines.size) {
                val t = lines[i].trim()
                if (t.isEmpty() || '|' !in t) break
                val cells = splitRow(t)
                rows += (0 until header.size).map { InlineParser.parse(cells.getOrElse(it) { "" }) }
                i++
            }
            out += Block.Table(header.map { InlineParser.parse(it) }, rows)
        }
    }

    /** "| a | b |" → ["a", "b"]; a bar inside a code span or a wikilink, or written "\|",
     *  doesn't split. */
    fun splitRow(row: String): List<String> {
        var s = row
        if (s.startsWith("|")) s = s.substring(1)
        if (s.endsWith("|") && !s.endsWith("\\|")) s = s.substring(0, s.length - 1)
        val cells = mutableListOf<String>()
        val cell = StringBuilder()
        var inCode = false
        var inWiki = false
        var k = 0
        while (k < s.length) {
            val c = s[k]
            when {
                c == '\\' && k + 1 < s.length && s[k + 1] == '|' -> {
                    cell.append(if (inWiki) "\\|" else "|")
                    k += 2
                    continue
                }
                c == '`' -> inCode = !inCode
                !inCode && s.startsWith("[[", k) -> inWiki = true
                !inCode && s.startsWith("]]", k) -> inWiki = false
                c == '|' && !inCode && !inWiki -> {
                    cells += cell.toString().trim()
                    cell.clear()
                    k++
                    continue
                }
            }
            cell.append(c)
            k++
        }
        cells += cell.toString().trim()
        return cells
    }
}
