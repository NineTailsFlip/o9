package dev.o9

import dev.o9.vault.IndexCache
import dev.o9.vault.LinkResolver
import dev.o9.vault.NaturalOrder
import dev.o9.vault.NoteMeta
import dev.o9.vault.Search
import dev.o9.vault.Vault
import dev.o9.vault.VaultBuilder
import dev.o9.vault.VaultFile
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VaultTest {

    private val paths = listOf(
        "Home.md",
        "Projects/Plan.md",
        "Archive/Plan.md",
        "Archive/Old/Plan.md",
        "Projects/Notes v1.2.md",
        "assets/pic.png",
        "Daily/2024-01-01.md",
    )

    @Test
    fun resolvesLikeObsidian() {
        val r = LinkResolver(paths, mapOf("Home.md" to listOf("Start page")))
        assertEquals("Home.md", r.resolve("home", "Daily/2024-01-01.md"))
        assertEquals("Home.md", r.resolve("Home.md", null))
        // The same folder first, then the shortest path.
        assertEquals("Archive/Plan.md", r.resolve("Plan", "Archive/x.md"))
        assertEquals("Projects/Plan.md", r.resolve("Plan", "Projects/y.md"))
        assertEquals("Archive/Plan.md", r.resolve("Plan", "Home.md"))
        assertEquals("Archive/Old/Plan.md", r.resolve("Old/Plan", "Home.md"))
        assertEquals("Projects/Plan.md", r.resolve("projects/plan", null))
        assertEquals("Projects/Notes v1.2.md", r.resolve("Notes v1.2", null))
        assertEquals("assets/pic.png", r.resolve("pic.png", "Home.md"))
        assertEquals("Projects/Plan.md", r.resolve("../Projects/Plan.md", "Archive/Plan.md"))
        assertEquals("Archive/Old/Plan.md", r.resolve("./Old/Plan", "Archive/Plan.md"))
        assertEquals("Home.md", r.resolve("start page", null))
        assertNull(r.resolve("Nowhere", null))
        assertNull(r.resolve("../../x", "Home.md"))
    }

    private fun vault(): Vault {
        val texts = mapOf(
            "Home.md" to "---\ntags: [start]\naliases: [Main]\n---\nSee [[Plan]] and [[Projects/Plan|the plan]], #topic/sub\n![[pic.png]]",
            "Projects/Plan.md" to "Back to [[Home]]. #topic",
            "Archive/Plan.md" to "Old plan, links [[Home#Part]] and [md](../Home.md)",
            "Daily/2024-01-01.md" to "Встреча с командой: обсудили [[Nowhere]] #Topic",
        )
        val files = paths.map { VaultFile(it, "id:$it", texts[it]?.length?.toLong() ?: 5, 1000) }
        return VaultBuilder().build("Vault", files, null, read = { texts[it.path] ?: "body" })
    }

    @Test
    fun backlinksAndTags() {
        val v = vault()
        assertEquals(listOf("Archive/Plan.md", "Projects/Plan.md"), v.backlinks["Home.md"])
        assertEquals(listOf("Home.md"), v.backlinks["Projects/Plan.md"])
        assertEquals(listOf("Home.md"), v.backlinks["Archive/Plan.md"])
        assertEquals(listOf("Home.md"), v.backlinks["assets/pic.png"])
        // Tags ignore case, and a nested tag counts for its parent.
        assertEquals(listOf("2024-01-01", "Home", "Plan"), v.tagIndex["topic"]!!.map { v.titleOf(it) })
        assertEquals(listOf("Home.md"), v.tagIndex["topic/sub"])
        assertEquals(listOf("Home.md"), v.tagIndex["start"])
        assertEquals("Home.md", v.resolver.resolve("main", null))
    }

    @Test
    fun foldersCountNotes() {
        val v = vault()
        assertEquals(6, v.folders[""]!!.noteCount)
        assertEquals(2, v.folders["Archive"]!!.noteCount)
        assertEquals(listOf("Archive", "Daily", "Projects"), v.subfolders("").map { it.name })
        assertEquals(listOf("Home"), v.notesIn("").map { it.title })
        // A folder with only pictures in it isn't listed.
        assertNull(v.folders["assets"])
    }

    @Test
    fun searchByNameThenText() {
        val v = vault()
        val hits = Search.run(v, "pla")
        assertEquals(listOf("Archive/Old/Plan.md", "Archive/Plan.md", "Projects/Plan.md"), hits.filter { !it.inText }.map { it.path }.sorted())
        // Names come first; then the notes that only mention it.
        assertEquals(listOf("Home.md"), hits.filter { it.inText }.map { it.path })
        assertTrue(hits.indexOfFirst { it.inText } == 3)
        val byText = Search.run(v, "команд")
        assertEquals(listOf("Daily/2024-01-01.md"), byText.map { it.path })
        assertTrue(byText.single().inText)
        assertTrue(byText.single().snippet.contains("командой"))
        assertEquals(listOf("Home.md"), Search.run(v, "main").map { it.path })
    }

    @Test
    fun rescanReusesUnchangedNotes() {
        val v1 = vault()
        var reads = 0
        val files = v1.files.map { if (it.path == "Home.md") VaultFile(it.path, it.docId, it.size + 1, 2000) else it }
        val v2 = VaultBuilder().build("Vault", files, v1, read = { reads++; "changed [[Plan]]" })
        assertEquals(1, reads)
        assertEquals(listOf("Plan"), v2.notes["Home.md"]!!.links)
        assertEquals(v1.notes["Projects/Plan.md"], v2.notes["Projects/Plan.md"])
    }

    @Test
    fun textBudgetKeepsLinksButNotText() {
        val files = listOf(VaultFile("a.md", "a", 5, 1), VaultFile("b.md", "b", 5, 1))
        val v = VaultBuilder(textBudgetChars = 12).build("V", files, null, read = { "[[b]] text" })
        assertEquals("[[b]] text", v.notes["a.md"]!!.text)
        assertNull(v.notes["b.md"]!!.text)
        assertEquals(listOf("b"), v.notes["b.md"]!!.links)
    }

    @Test
    fun cacheRoundTrip() {
        val v = vault()
        val file = File.createTempFile("index", ".bin")
        try {
            IndexCache.write(file, "content://tree", v)
            val read = IndexCache.read(file)!!
            assertEquals("content://tree", read.treeUri)
            assertEquals(v.files.map { it.path }, read.vault.files.map { it.path })
            assertEquals(v.notes["Home.md"]!!.text, read.vault.notes["Home.md"]!!.text)
            assertEquals(v.backlinks, read.vault.backlinks)
        } finally {
            file.delete()
        }
    }

    @Test
    fun metaSkipsCode() {
        val meta = NoteMeta.of("`#notatag [[nolink]]`\n```\n#also [[not]]\n```\n#yes [[Real]]", keepText = false)
        assertEquals(listOf("yes"), meta.tags)
        assertEquals(listOf("Real"), meta.links)
    }

    @Test
    fun naturalOrder() {
        assertEquals(listOf("2 b", "10 a", "Apple", "banana"), listOf("banana", "10 a", "Apple", "2 b").sortedWith(NaturalOrder))
    }

    @Test
    fun snippetsAreText() {
        val text = "| `mock` | [[08.2 Mockito|Mockito]] |\n> [!tip]- **Важно:** мок — это заменитель"
        assertEquals("mock Mockito Важно: мок — это заменитель", Search.snippet(text, "mock"))
    }
}
