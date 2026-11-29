package dev.o9.md

/** The YAML that Obsidian's Properties write, and what people type by hand: `key: value`,
 *  `key: [a, b]`, a `key:` followed by `- item` lines, and `key: |` / `>` blocks. Anything more
 *  (nested maps) is kept as text under its key — enough to show it, and nothing here acts on it
 *  but `tags` and `aliases`. */
object Frontmatter {

    private val KEY = Regex("^([^\\s#:][^:]*):(?:\\s+(.*)|\\s*)$")

    fun parse(lines: List<String>): List<Property> {
        val out = mutableListOf<Property>()
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            val m = KEY.find(line)
            if (m == null || line.startsWith(" ")) {
                i++
                continue
            }
            val key = m.groupValues[1].trim()
            val value = m.groupValues[2].trim()
            i++
            when {
                value.isEmpty() -> {
                    val items = mutableListOf<String>()
                    var nested = false
                    while (i < lines.size && (lines[i].startsWith(" ") || lines[i].startsWith("-") || lines[i].isBlank())) {
                        val t = lines[i].trim()
                        if (t.startsWith("- ") || t == "-") {
                            unquote(t.removePrefix("-").trim()).takeIf { it.isNotEmpty() }?.let { items += it }
                        } else if (t.isNotEmpty()) {
                            nested = true
                            items += t
                        }
                        i++
                    }
                    out += Property(key, items, isList = !nested || items.size != 1)
                }
                value == "|" || value == ">" || value.startsWith("|") || value.startsWith(">") -> {
                    val block = mutableListOf<String>()
                    while (i < lines.size && (lines[i].startsWith(" ") || lines[i].isBlank())) {
                        block += lines[i].trim()
                        i++
                    }
                    val joined = if (value.startsWith("|")) block.joinToString("\n") else block.joinToString(" ")
                    out += Property(key, listOf(joined.trim()), isList = false)
                }
                value.startsWith("[") && value.endsWith("]") -> {
                    val items = splitFlow(value.substring(1, value.length - 1))
                    out += Property(key, items, isList = true)
                }
                else -> out += Property(key, listOf(unquote(value)), isList = false)
            }
        }
        return out
    }

    /** "a, 'b, c', d" → [a, "b, c", d]. */
    private fun splitFlow(inner: String): List<String> {
        val items = mutableListOf<String>()
        val sb = StringBuilder()
        var quote: Char? = null
        for (c in inner) {
            when {
                quote != null -> if (c == quote) quote = null else sb.append(c)
                c == '"' || c == '\'' -> quote = c
                c == ',' -> {
                    items += sb.toString().trim()
                    sb.clear()
                }
                else -> sb.append(c)
            }
        }
        items += sb.toString().trim()
        return items.filter { it.isNotEmpty() }
    }

    private fun unquote(s: String): String {
        if (s.length >= 2 && (s[0] == '"' || s[0] == '\'') && s.last() == s[0]) return s.substring(1, s.length - 1)
        return s
    }

    /** The note's `tags` (or `tag`), without '#': a list, or one string of them separated by
     *  commas or spaces. */
    fun tags(properties: List<Property>): List<String> =
        properties.filter { it.key.equals("tags", true) || it.key.equals("tag", true) }
            .flatMap { p -> p.values.flatMap { it.split(',', ' ') } }
            .map { it.trim().removePrefix("#") }
            .filter { it.isNotEmpty() }

    fun aliases(properties: List<Property>): List<String> =
        properties.filter { it.key.equals("aliases", true) || it.key.equals("alias", true) }
            .flatMap { p -> if (p.isList) p.values else p.values.flatMap { it.split(',') } }
            .map { it.trim() }
            .filter { it.isNotEmpty() }
}
