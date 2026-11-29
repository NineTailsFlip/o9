package dev.o9.md

import java.net.URLDecoder

/** Obsidian's inline syntax: emphasis (`**`, `*`, `_`, `~~`, `==`), code spans, wikilinks and
 *  embeds, Markdown links and images, autolinks and bare URLs, `#tags`, `%%comments%%`, footnote
 *  references and the few HTML tags notes really contain (`<br>`; others are dropped).
 *
 *  Not a CommonMark implementation: delimiter runs are matched left to right with the nearest
 *  closer, which reads every real note the same way and never fails — unmatched syntax is just
 *  text. */
object InlineParser {

    fun parse(text: String): List<Inline> = Run(text).parse(0, text.length)

    private val SCHEME = Regex("^[a-zA-Z][a-zA-Z0-9+.\\-]*:")
    private val HTML_TAG = Regex("^</?([a-zA-Z][a-zA-Z0-9\\-]*)(\\s[^<>]*)?/?>")
    private fun isTagChar(c: Char): Boolean = c.isLetterOrDigit() || c == '_' || c == '/' || c == '-'

    private const val ESCAPABLE = "\\`*_{}[]()#+-.!|~=<>\$%^\"'"

    private class Run(private val s: String) {

        fun parse(from: Int, to: Int): List<Inline> {
            val out = mutableListOf<Inline>()
            val text = StringBuilder()
            fun flush() {
                if (text.isNotEmpty()) {
                    out += Inline.Text(text.toString())
                    text.clear()
                }
            }
            fun emit(inline: Inline) {
                flush()
                out += inline
            }
            var i = from
            while (i < to) {
                val c = s[i]
                when {
                    c == '\\' && i + 1 < to && s[i + 1] in ESCAPABLE -> {
                        text.append(s[i + 1])
                        i += 2
                    }
                    c == '\\' && i + 1 < to && s[i + 1] == '\n' -> {
                        emit(Inline.LineBreak)
                        i += 2
                    }
                    c == '\n' -> {
                        // Obsidian keeps a note's line breaks (its "strict line breaks" is off by default).
                        while (text.isNotEmpty() && text.last() == ' ') text.setLength(text.length - 1)
                        emit(Inline.LineBreak)
                        i++
                    }
                    c == '`' -> {
                        val n = runLength(i, to, '`')
                        val close = findBacktickCloser(i + n, to, n)
                        if (close < 0) {
                            text.append(s, i, i + n)
                            i += n
                        } else {
                            var code = s.substring(i + n, close).replace('\n', ' ')
                            if (code.length >= 2 && code.startsWith(' ') && code.endsWith(' ') && code.isNotBlank()) {
                                code = code.substring(1, code.length - 1)
                            }
                            emit(Inline.Code(code))
                            i = close + n
                        }
                    }
                    c == '!' && s.startsWith("[[", i + 1) -> {
                        val close = s.indexOf("]]", i + 3).takeIf { it in 0 until to && '\n' !in s.substring(i, it) }
                        if (close == null) {
                            text.append(c)
                            i++
                        } else {
                            emit(wikiEmbed(s.substring(i + 3, close)))
                            i = close + 2
                        }
                    }
                    c == '[' && s.startsWith("[[", i) -> {
                        val close = s.indexOf("]]", i + 2).takeIf { it in 0 until to && '\n' !in s.substring(i, it) }
                        if (close == null) {
                            text.append(c)
                            i++
                        } else {
                            emit(wikiLink(s.substring(i + 2, close)))
                            i = close + 2
                        }
                    }
                    c == '[' && i + 1 < to && s[i + 1] == '^' -> {
                        val close = s.indexOf(']', i + 2)
                        val id = if (close in 0 until to) s.substring(i + 2, close) else ""
                        if (id.isNotEmpty() && id.none { it.isWhitespace() }) {
                            emit(Inline.FootnoteRef(id))
                            i = close + 1
                        } else {
                            text.append(c)
                            i++
                        }
                    }
                    (c == '[' || (c == '!' && i + 1 < to && s[i + 1] == '[')) -> {
                        val image = c == '!'
                        val open = if (image) i + 1 else i
                        val link = markdownLink(open, to)
                        if (link == null) {
                            text.append(c)
                            i++
                        } else {
                            val (label, dest, end) = link
                            val target = destination(dest)
                            if (image) {
                                emit(Inline.Embed(target, s.substring(label.first, label.last + 1), null))
                            } else {
                                emit(Inline.Link(target, parse(label.first, label.last + 1)))
                            }
                            i = end
                        }
                    }
                    c == '<' -> {
                        val auto = autolink(i, to)
                        val tag = HTML_TAG.find(s.substring(i, minOf(to, i + 200)))
                        when {
                            auto != null -> {
                                emit(Inline.Link(LinkTarget.Url(auto.first), listOf(Inline.Text(auto.first.removePrefix("mailto:")))))
                                i = auto.second
                            }
                            tag != null -> {
                                if (tag.groupValues[1].equals("br", ignoreCase = true)) emit(Inline.LineBreak)
                                i += tag.value.length
                            }
                            else -> {
                                text.append(c)
                                i++
                            }
                        }
                    }
                    (c == 'h' || c == 'H') && atWordStart(i) && bareUrlEnd(i, to) > i -> {
                        val end = bareUrlEnd(i, to)
                        val url = s.substring(i, end)
                        emit(Inline.Link(LinkTarget.Url(url), listOf(Inline.Text(url))))
                        i = end
                    }
                    c == '#' && tagStart(i) -> {
                        var end = i + 1
                        while (end < to && isTagChar(s[end])) end++
                        val name = s.substring(i + 1, end).trimEnd('/', '-')
                        if (name.isNotEmpty() && name.any { !it.isDigit() }) {
                            emit(Inline.Tag(name))
                            i += 1 + name.length
                        } else {
                            text.append(c)
                            i++
                        }
                    }
                    c == '%' && s.startsWith("%%", i) -> {
                        // A comment: hidden in reading view, as far as its closing %% (or the end).
                        val close = s.indexOf("%%", i + 2)
                        i = if (close in 0 until to) close + 2 else to
                    }
                    c == '*' || c == '_' -> {
                        val consumed = emphasis(i, to, c, out, text)
                        if (consumed == 0) {
                            // Not an opener: the whole run is text, so "**" never half-opens.
                            val n = runLength(i, to, c)
                            text.append(s, i, i + n)
                            i += n
                        } else {
                            i += consumed
                        }
                    }
                    (c == '~' || c == '=') && s.startsWith("$c$c", i) && i + 2 < to && !s[i + 2].isWhitespace() -> {
                        val close = findCloser(i + 2, to, c, 2)
                        if (close < 0) {
                            text.append(c).append(c)
                            i += 2
                        } else {
                            val style = if (c == '~') Style.STRIKE else Style.HIGHLIGHT
                            emit(Inline.Styled(style, parse(i + 2, close)))
                            i = close + 2
                        }
                    }
                    else -> {
                        text.append(c)
                        i++
                    }
                }
            }
            flush()
            return out
        }

        /** @return how many characters it consumed (0: not emphasis here). */
        private fun emphasis(i: Int, to: Int, c: Char, out: MutableList<Inline>, text: StringBuilder): Int {
            val n = runLength(i, to, c)
            val after = i + n
            if (after >= to || s[after].isWhitespace()) return 0
            // "snake_case_name" isn't italic: '_' only opens and closes at a word's edge.
            if (c == '_' && i > 0 && s[i - 1].isLetterOrDigit()) return 0
            for (len in listOf(minOf(n, 3), 2, 1).distinct().filter { it <= n }) {
                val close = findCloser(after, to, c, len)
                if (close < 0) continue
                var inner = parse(after, close)
                if (len == 3) inner = listOf(Inline.Styled(Style.ITALIC, inner))
                val style = if (len == 1) Style.ITALIC else Style.BOLD
                // A longer opening run than the closer ("***a**") leaves the extra as text.
                if (n > len) text.append(c.toString().repeat(n - len))
                if (text.isNotEmpty()) {
                    out += Inline.Text(text.toString())
                    text.clear()
                }
                out += Inline.Styled(style, inner)
                return close + len - i
            }
            return 0
        }

        /** The start of a run of exactly [n] [c]s after [from] that can close: not preceded by a
         *  space, and — for '_' — not followed by a letter. Skips code spans and escapes. */
        private fun findCloser(from: Int, to: Int, c: Char, n: Int): Int {
            var k = from
            while (k < to) {
                val ch = s[k]
                when {
                    ch == '\\' -> k += 2
                    ch == '`' -> {
                        val m = runLength(k, to, '`')
                        val close = findBacktickCloser(k + m, to, m)
                        k = if (close < 0) k + m else close + m
                    }
                    ch == '[' && s.startsWith("[[", k) -> {
                        val close = s.indexOf("]]", k + 2)
                        k = if (close in 0 until to) close + 2 else k + 2
                    }
                    ch == c -> {
                        val m = runLength(k, to, c)
                        val canClose = k > from && !s[k - 1].isWhitespace() &&
                            (c != '_' || k + m >= to || !s[k + m].isLetterOrDigit())
                        if (canClose && (m == n || (n == 1 && m == 3) || (n == 2 && m == 3))) {
                            // In "***", a single-'*' closer is its last character and a double its first two.
                            return if (n == 1 && m == 3) k + 2 else k
                        }
                        k += m
                    }
                    else -> k++
                }
            }
            return -1
        }

        private fun runLength(i: Int, to: Int, c: Char): Int {
            var k = i
            while (k < to && s[k] == c) k++
            return k - i
        }

        private fun findBacktickCloser(from: Int, to: Int, n: Int): Int {
            var k = from
            while (k < to) {
                if (s[k] == '`') {
                    val m = runLength(k, to, '`')
                    if (m == n) return k
                    k += m
                } else {
                    k++
                }
            }
            return -1
        }

        /** `[label](dest "title")` starting at [open] (the '['): the label's range, the
         *  destination, and where the link ends. */
        private fun markdownLink(open: Int, to: Int): Triple<IntRange, String, Int>? {
            var depth = 0
            var k = open
            var labelEnd = -1
            while (k < to) {
                when (s[k]) {
                    '\\' -> k++
                    '[' -> depth++
                    ']' -> {
                        depth--
                        if (depth == 0) {
                            labelEnd = k
                            break
                        }
                    }
                    '\n' -> if (k + 1 < to && s[k + 1] == '\n') return null
                }
                k++
            }
            if (labelEnd < 0 || labelEnd + 1 >= to || s[labelEnd + 1] != '(') return null
            var d = labelEnd + 2
            while (d < to && s[d] == ' ') d++
            val dest: String
            var end: Int
            if (d < to && s[d] == '<') {
                val close = s.indexOf('>', d + 1)
                if (close !in 0 until to) return null
                dest = s.substring(d + 1, close)
                end = close + 1
            } else {
                var parens = 0
                end = d
                while (end < to) {
                    val ch = s[end]
                    if (ch == '(') parens++
                    if (ch == ')') {
                        if (parens == 0) break
                        parens--
                    }
                    if (ch == ' ' || ch == '\n') break
                    end++
                }
                dest = s.substring(d, end)
            }
            // An optional "title", then the closing parenthesis.
            while (end < to && s[end] != ')') {
                if (s[end] == '\n' && end + 1 < to && s[end + 1] == '\n') return null
                end++
            }
            if (end >= to) return null
            return Triple(open + 1 until labelEnd, dest, end + 1)
        }

        private fun autolink(i: Int, to: Int): Pair<String, Int>? {
            val close = s.indexOf('>', i + 1)
            if (close !in 0 until to) return null
            val inner = s.substring(i + 1, close)
            if (inner.any { it.isWhitespace() || it == '<' }) return null
            val isUrl = SCHEME.containsMatchIn(inner) && inner.contains("//") || inner.startsWith("mailto:")
            val isMail = !isUrl && Regex("^[^@\\s]+@[^@\\s]+\\.[a-zA-Z]{2,}$").matches(inner)
            return when {
                isUrl -> inner to close + 1
                isMail -> "mailto:$inner" to close + 1
                else -> null
            }
        }

        private fun atWordStart(i: Int): Boolean = i == 0 || !s[i - 1].isLetterOrDigit()

        /** The end of a bare http(s) URL starting at [i], or [i] if there isn't one. Trailing
         *  punctuation belongs to the sentence, a closing parenthesis only when it's unbalanced. */
        fun bareUrlEnd(i: Int, to: Int): Int {
            val rest = s.regionMatches(i, "http://", 0, 7, ignoreCase = true) ||
                s.regionMatches(i, "https://", 0, 8, ignoreCase = true)
            if (!rest) return i
            var end = i
            while (end < to && !s[end].isWhitespace() && s[end] != '<' && s[end] != '>') end++
            while (end > i) {
                val last = s[end - 1]
                val unbalancedParen = last == ')' && s.substring(i, end).count { it == '(' } < s.substring(i, end).count { it == ')' }
                if (last in ".,:;!?\"'*_~" || unbalancedParen) end-- else break
            }
            val schemeEnd = s.indexOf("//", i) + 2
            return if (end > schemeEnd) end else i
        }

        /** '#' starts a tag after a space or the start of the text (not "C#", "&#38;" or
         *  "page#anchor"), and only when a tag character follows. */
        private fun tagStart(i: Int): Boolean {
            if (i + 1 >= s.length || !isTagChar(s[i + 1])) return false
            if (i == 0) return true
            val before = s[i - 1]
            return before.isWhitespace() || before in "([{,;\"'"
        }

        private fun wikiLink(inner: String): Inline {
            val (target, alias) = splitAlias(inner)
            val note = wikiTarget(target)
            val label = alias ?: wikiLabel(note)
            return Inline.Link(note, listOf(Inline.Text(label)))
        }

        private fun wikiEmbed(inner: String): Inline {
            val (target, alias) = splitAlias(inner)
            val note = wikiTarget(target)
            val size = alias?.takeIf { Regex("^\\d+(x\\d+)?$").matches(it.trim()) }?.trim()
            return Inline.Embed(note, if (size == null && alias != null) alias else wikiLabel(note), size)
        }
    }

    /** "target|alias", where a table cell writes the bar as "\|". */
    private fun splitAlias(inner: String): Pair<String, String?> {
        val unescaped = inner.replace("\\|", "|")
        val bar = unescaped.indexOf('|')
        return if (bar < 0) unescaped.trim() to null else unescaped.substring(0, bar).trim() to unescaped.substring(bar + 1).trim()
    }

    /** "Note#Heading#Sub" (the last heading counts), "Note#^block", "#Heading". */
    fun wikiTarget(target: String): LinkTarget.Note {
        val hash = target.indexOf('#')
        if (hash < 0) return LinkTarget.Note(target.trim())
        val path = target.substring(0, hash).trim()
        val fragment = target.substring(hash + 1)
        if (fragment.startsWith("^")) return LinkTarget.Note(path, block = fragment.substring(1).trim())
        val heading = fragment.split('#').lastOrNull { it.isNotBlank() }?.trim()
        return LinkTarget.Note(path, heading = heading)
    }

    /** What Obsidian shows for a wikilink without an alias: the path as written, "Note > Heading"
     *  for a section, just "Heading" within the note. */
    fun wikiLabel(note: LinkTarget.Note): String {
        val fragment = note.heading ?: note.block?.let { "^$it" }
        return when {
            fragment == null -> note.path
            note.path.isEmpty() -> fragment
            else -> "${note.path} > $fragment"
        }
    }

    /** A Markdown link's destination: a URL when it has a scheme (except obsidian://open, which
     *  names a note in this vault), else a vault path, percent-decoded, with any '#' fragment. */
    fun destination(raw: String): LinkTarget {
        val dest = raw.trim()
        if (dest.startsWith("obsidian://", ignoreCase = true)) {
            val file = Regex("[?&](file|path)=([^&]*)").find(dest)?.groupValues?.get(2)
            if (file != null) return wikiTarget(decode(file))
        }
        if (SCHEME.containsMatchIn(dest) && !Regex("^[a-zA-Z]:[\\\\/]").containsMatchIn(dest)) return LinkTarget.Url(dest)
        if (dest.startsWith("#")) return wikiTarget(decode(dest))
        val hash = dest.indexOf('#')
        val path = decode(if (hash < 0) dest else dest.substring(0, hash))
        val fragment = if (hash < 0) null else decode(dest.substring(hash + 1))
        return when {
            fragment == null -> LinkTarget.Note(path)
            fragment.startsWith("^") -> LinkTarget.Note(path, block = fragment.substring(1))
            else -> LinkTarget.Note(path, heading = fragment)
        }
    }

    private fun decode(s: String): String =
        try {
            URLDecoder.decode(s.replace("+", "%2B"), "UTF-8")
        } catch (_: IllegalArgumentException) {
            s
        }
}
