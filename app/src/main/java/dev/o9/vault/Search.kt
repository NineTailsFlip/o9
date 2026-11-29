package dev.o9.vault

import java.text.Normalizer

/** The browser's search: notes by name (and alias) first, then — from three letters on — notes
 *  whose text has every word of the query. Case and accents don't matter. */
object Search {

    data class Hit(val path: String, val inText: Boolean, val snippet: String)

    private const val MIN_TEXT_QUERY = 3
    private const val SNIPPET_BEFORE = 24
    private const val SNIPPET_LENGTH = 90

    fun run(vault: Vault, query: String, limit: Int = 300): List<Hit> {
        val q = normalize(query).trim()
        if (q.isEmpty()) return emptyList()
        val words = q.split(Regex("\\s+"))
        val named = ArrayList<Pair<Int, VaultFile>>()
        for (file in vault.noteFiles) {
            val rank = nameRank(normalize(file.title), q, words)
                ?: vault.notes[file.path]?.aliases?.mapNotNull { nameRank(normalize(it), q, words) }?.minOrNull()?.plus(3)
                ?: continue
            named += rank to file
        }
        named.sortWith(compareBy<Pair<Int, VaultFile>> { it.first }.thenBy(NaturalOrder) { it.second.title })
        val hits = named.take(limit).mapTo(ArrayList()) { Hit(it.second.path, inText = false, snippet = it.second.folder) }
        if (q.length < MIN_TEXT_QUERY || hits.size >= limit) return hits
        val seen = hits.mapTo(HashSet()) { it.path }
        val rawWords = query.trim().split(Regex("\\s+"))
        for (file in vault.noteFiles.sortedWith(compareBy(NaturalOrder) { it.title })) {
            if (file.path in seen) continue
            val text = vault.notes[file.path]?.text ?: continue
            if (!rawWords.all { text.contains(it, ignoreCase = true) }) continue
            hits += Hit(file.path, inText = true, snippet = snippet(text, rawWords.first()))
            if (hits.size >= limit) break
        }
        return hits
    }

    /** 0: the name starts with the query; 1: every word starts a word of the name; 2: the name
     *  contains the query; null: no match. */
    private fun nameRank(name: String, q: String, words: List<String>): Int? {
        if (name.startsWith(q)) return 0
        val nameWords = name.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
        if (words.all { w -> nameWords.any { it.startsWith(w) } }) return 1
        if (name.contains(q)) return 2
        return null
    }

    /** One line around the first match, without Markdown's line structure. */
    fun snippet(text: String, word: String): String {
        val at = text.indexOf(word, ignoreCase = true).coerceAtLeast(0)
        val start = (at - SNIPPET_BEFORE).coerceAtLeast(0)
        val end = (start + SNIPPET_LENGTH).coerceAtMost(text.length)
        val body = text.substring(start, end).replace(Regex("\\s+"), " ").trim()
        return (if (start > 0) "…" else "") + body + (if (end < text.length) "…" else "")
    }

    fun normalize(s: String): String =
        Normalizer.normalize(s, Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "").lowercase()
}
