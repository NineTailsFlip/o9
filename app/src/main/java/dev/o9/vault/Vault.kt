package dev.o9.vault

import dev.o9.md.Block
import dev.o9.md.Document
import dev.o9.md.Frontmatter
import dev.o9.md.Inline
import dev.o9.md.LinkTarget
import dev.o9.md.Markdown

/** One file of the vault. [path] is relative to the vault's folder, '/'-separated, as Obsidian
 *  writes it ("Projects/Plan.md"); [docId] is the Storage Access Framework's id to read it by. */
class VaultFile(val path: String, val docId: String, val size: Long, val modified: Long) {
    val name: String get() = path.substringAfterLast('/')
    val folder: String get() = path.substringBeforeLast('/', "")
    val extension: String get() = name.substringAfterLast('.', "").lowercase()
    val isNote: Boolean get() = extension == "md"

    /** A note's name without ".md"; any other file's full name. */
    val title: String get() = if (isNote) name.dropLast(3) else name
}

/** What the vault needs to know of a note without opening it: where it links, its tags and
 *  aliases. [text] is kept for search while the whole vault's text fits (see [VaultBuilder]). */
class NoteData(val links: List<String>, val tags: List<String>, val aliases: List<String>, val text: String?)

object NoteMeta {
    fun of(text: String, keepText: Boolean): NoteData = of(Markdown.parse(text), if (keepText) text else null)

    fun of(document: Document, text: String?): NoteData {
        val links = LinkedHashSet<String>()
        val tags = LinkedHashSet<String>()
        fun walkInlines(inlines: List<Inline>) {
            for (inline in inlines) {
                when (inline) {
                    is Inline.Link -> {
                        (inline.target as? LinkTarget.Note)?.path?.takeIf { it.isNotEmpty() }?.let { links += it }
                        walkInlines(inline.children)
                    }
                    is Inline.Embed -> (inline.target as? LinkTarget.Note)?.path?.takeIf { it.isNotEmpty() }?.let { links += it }
                    is Inline.Tag -> tags += inline.name
                    is Inline.Styled -> walkInlines(inline.children)
                    else -> {}
                }
            }
        }
        fun walk(blocks: List<Block>) {
            for (block in blocks) {
                when (block) {
                    is Block.Heading -> walkInlines(block.inlines)
                    is Block.Paragraph -> walkInlines(block.inlines)
                    is Block.Quote -> walk(block.blocks)
                    is Block.Callout -> {
                        walkInlines(block.title)
                        walk(block.blocks)
                    }
                    is Block.ListBlock -> block.items.forEach { walk(it.blocks) }
                    is Block.Table -> (block.header + block.rows.flatten()).forEach { walkInlines(it) }
                    else -> {}
                }
            }
        }
        walk(document.blocks)
        tags += Frontmatter.tags(document.properties)
        return NoteData(links.toList(), tags.toList(), Frontmatter.aliases(document.properties), text)
    }
}

/** A folder as the browser lists it: its own path and how many notes are under it, at any depth. */
data class Folder(val path: String, val noteCount: Int) {
    val name: String get() = path.substringAfterLast('/')
}

/** A snapshot of the vault: its files, what each note links to and is tagged with, and what's
 *  derived from that — link resolution, backlinks and the tag index. Immutable; a rescan makes a
 *  new one. Only files outside dot-folders are here (`.obsidian`, `.trash`, `.git`). */
class Vault(val name: String, val files: List<VaultFile>, val notes: Map<String, NoteData>) {

    val byPath: Map<String, VaultFile> = files.associateBy { it.path }

    val resolver = LinkResolver(files.map { it.path }, notes.mapValues { it.value.aliases })

    val noteFiles: List<VaultFile> = files.filter { it.isNote }

    /** Every folder with at least one note in it or under it, by path ("" is the vault). */
    val folders: Map<String, Folder> by lazy {
        val counts = HashMap<String, Int>()
        for (note in noteFiles) {
            var folder = note.folder
            while (true) {
                counts[folder] = (counts[folder] ?: 0) + 1
                if (folder.isEmpty()) break
                folder = folder.substringBeforeLast('/', "")
            }
        }
        counts.mapValues { Folder(it.key, it.value) }
    }

    fun subfolders(folder: String): List<Folder> =
        folders.values.filter { it.path.isNotEmpty() && it.path.substringBeforeLast('/', "") == folder }
            .sortedWith(compareBy(NaturalOrder) { it.name })

    fun notesIn(folder: String): List<VaultFile> =
        noteFiles.filter { it.folder == folder }.sortedWith(compareBy(NaturalOrder) { it.title })

    /** Target path → the notes linking to it, each once, by title. */
    val backlinks: Map<String, List<String>> by lazy {
        val map = HashMap<String, MutableSet<String>>()
        for ((source, data) in notes) {
            for (link in data.links) {
                val target = resolver.resolve(link, source) ?: continue
                if (target != source) map.getOrPut(target) { LinkedHashSet() } += source
            }
        }
        map.mapValues { (_, sources) -> sources.sortedWith(byTitle) }
    }

    /** Lower-cased tag → the notes carrying it. A nested tag counts for its parents too, as in
     *  Obsidian's tag pane: a note tagged #project/active is listed under #project. */
    val tagIndex: Map<String, List<String>> by lazy {
        val map = HashMap<String, MutableSet<String>>()
        for ((path, data) in notes) {
            for (tag in data.tags) {
                for (name in tagAndParents(tag.lowercase())) map.getOrPut(name) { LinkedHashSet() } += path
            }
        }
        map.mapValues { (_, paths) -> paths.sortedWith(byTitle) }
    }

    /** Lower-cased tag → how the vault writes it, for display. */
    val tagNames: Map<String, String> by lazy {
        val map = HashMap<String, String>()
        for (data in notes.values) for (tag in data.tags) for (name in tagAndParents(tag)) map.putIfAbsent(name.lowercase(), name)
        map
    }

    private val byTitle: Comparator<String> = compareBy<String, String>(NaturalOrder) { titleOf(it) }.thenBy(NaturalOrder) { it }

    fun titleOf(path: String): String = byPath[path]?.title ?: path.substringAfterLast('/').removeSuffix(".md")

    companion object {
        fun tagAndParents(tag: String): List<String> {
            val parts = tag.split('/').filter { it.isNotEmpty() }
            return parts.indices.map { parts.subList(0, it + 1).joinToString("/") }
        }

        /** Hidden by the browser and the index, as in Obsidian: `.obsidian`, `.trash`, `.git`… */
        fun isHidden(name: String): Boolean = name.startsWith(".")
    }
}

/** Case-insensitive, with runs of digits compared as numbers: "2. Notes" before "10. Notes". */
object NaturalOrder : Comparator<String> {
    override fun compare(a: String, b: String): Int {
        var i = 0
        var j = 0
        while (i < a.length && j < b.length) {
            val ca = a[i]
            val cb = b[j]
            if (ca.isDigit() && cb.isDigit()) {
                var ei = i
                while (ei < a.length && a[ei].isDigit()) ei++
                var ej = j
                while (ej < b.length && b[ej].isDigit()) ej++
                val na = a.substring(i, ei).trimStart('0')
                val nb = b.substring(j, ej).trimStart('0')
                if (na.length != nb.length) return na.length - nb.length
                val c = na.compareTo(nb)
                if (c != 0) return c
                i = ei
                j = ej
            } else {
                val c = ca.lowercaseChar().compareTo(cb.lowercaseChar())
                if (c != 0) return c
                i++
                j++
            }
        }
        return (a.length - i) - (b.length - j)
    }
}
