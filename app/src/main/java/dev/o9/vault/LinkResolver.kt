package dev.o9.vault

/** Finds the file a link means, the way Obsidian does: case-insensitive, ".md" optional, and a
 *  bare name ("Plan") found in any folder. A link with folders ("Work/Plan") must match the end
 *  of the path. When several files share the name, the one in the linking note's own folder
 *  wins, then the shortest path — the file Obsidian's "shortest path when possible" links mean.
 *  Relative paths ("./a.md", "../b") are read from the linking note's folder, and a note's
 *  `aliases` are names for it too. */
class LinkResolver(paths: Collection<String>, aliases: Map<String, List<String>> = emptyMap()) {

    private val byPath = HashMap<String, String>()
    private val byName = HashMap<String, MutableList<String>>()
    private val byAlias = HashMap<String, String>()

    init {
        for (path in paths) {
            val lower = path.lowercase()
            byPath.putIfAbsent(lower, path)
            val name = lower.substringAfterLast('/')
            byName.getOrPut(name) { mutableListOf() } += path
            if (lower.endsWith(".md")) {
                byPath.putIfAbsent(lower.dropLast(3), path)
                byName.getOrPut(name.dropLast(3)) { mutableListOf() } += path
            }
        }
        for ((path, names) in aliases) for (alias in names) byAlias.putIfAbsent(alias.lowercase(), path)
    }

    /** The vault path [link] points to from the note at [from], or null when nothing matches. */
    fun resolve(link: String, from: String?): String? {
        var l = link.trim().replace('\\', '/')
        if (l.isEmpty()) return null
        val fromFolder = from?.substringBeforeLast('/', "").orEmpty()
        if (l.startsWith("./") || l.startsWith("../")) {
            return exact(normalize(join(fromFolder, l)) ?: return null)
        }
        l = l.trimStart('/')
        val lower = l.lowercase()
        exact(lower)?.let { return it }
        if (fromFolder.isNotEmpty()) exact(normalize(join(fromFolder, lower)) ?: "")?.let { return it }
        val name = lower.substringAfterLast('/')
        val candidates = byName[name].orEmpty().filter { path ->
            val p = path.lowercase()
            val suffix = if (p.endsWith(".md") && !lower.endsWith(".md")) p.dropLast(3) else p
            suffix == lower || suffix.endsWith("/$lower")
        }
        if (candidates.isNotEmpty()) {
            return candidates.minWith(
                compareBy<String> { if (it.substringBeforeLast('/', "").equals(fromFolder, ignoreCase = true)) 0 else 1 }
                    .thenBy { it.length }
                    .thenBy(NaturalOrder) { it },
            )
        }
        return byAlias[lower]
    }

    private fun exact(lowerPath: String): String? = byPath[lowerPath.lowercase()]

    private fun join(folder: String, rel: String): String = if (folder.isEmpty()) rel else "$folder/$rel"

    /** Resolves "." and ".." segments; null when ".." climbs out of the vault. */
    private fun normalize(path: String): String? {
        val parts = ArrayDeque<String>()
        for (segment in path.split('/')) {
            when (segment) {
                "", "." -> {}
                ".." -> if (parts.isEmpty()) return null else parts.removeLast()
                else -> parts.addLast(segment)
            }
        }
        return parts.joinToString("/")
    }
}
