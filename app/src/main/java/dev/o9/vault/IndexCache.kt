package dev.o9.vault

import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException

/** The vault index on disk, so the app opens on the last known vault at once and a rescan only
 *  reads the notes that changed (by size and modification time). Rebuilt from the vault whenever
 *  it's missing, unreadable or of another version. */
object IndexCache {
    private const val MAGIC = 0x4F39_4958 // "O9IX"
    private const val VERSION = 1

    class Snapshot(val treeUri: String, val vault: Vault)

    fun write(file: File, treeUri: String, vault: Vault) {
        val tmp = File(file.path + ".tmp")
        DataOutputStream(BufferedOutputStream(tmp.outputStream(), 1 shl 16)).use { out ->
            out.writeInt(MAGIC)
            out.writeInt(VERSION)
            out.writeString(treeUri)
            out.writeString(vault.name)
            out.writeInt(vault.files.size)
            for (f in vault.files) {
                out.writeString(f.path)
                out.writeString(f.docId)
                out.writeLong(f.size)
                out.writeLong(f.modified)
                val note = vault.notes[f.path]
                out.writeBoolean(note != null)
                if (note != null) {
                    out.writeStrings(note.links)
                    out.writeStrings(note.tags)
                    out.writeStrings(note.aliases)
                    out.writeBoolean(note.text != null)
                    note.text?.let { out.writeString(it) }
                }
            }
        }
        if (!tmp.renameTo(file)) tmp.delete()
    }

    fun read(file: File): Snapshot? {
        if (!file.exists()) return null
        return try {
            DataInputStream(BufferedInputStream(file.inputStream(), 1 shl 16)).use { input ->
                if (input.readInt() != MAGIC || input.readInt() != VERSION) return null
                val treeUri = input.readString()
                val name = input.readString()
                val count = input.readInt()
                val files = ArrayList<VaultFile>(count)
                val notes = HashMap<String, NoteData>()
                repeat(count) {
                    val f = VaultFile(input.readString(), input.readString(), input.readLong(), input.readLong())
                    files += f
                    if (input.readBoolean()) {
                        val links = input.readStrings()
                        val tags = input.readStrings()
                        val aliases = input.readStrings()
                        val text = if (input.readBoolean()) input.readString() else null
                        notes[f.path] = NoteData(links, tags, aliases, text)
                    }
                }
                Snapshot(treeUri, Vault(name, files, notes))
            }
        } catch (_: IOException) {
            null
        }
    }

    // writeUTF stops at 64 KB; a note can be longer.
    private fun DataOutputStream.writeString(s: String) {
        val bytes = s.toByteArray(Charsets.UTF_8)
        writeInt(bytes.size)
        write(bytes)
    }

    private fun DataInputStream.readString(): String {
        val size = readInt()
        if (size < 0 || size > 64 shl 20) throw IOException("bad string length $size")
        val bytes = ByteArray(size)
        readFully(bytes)
        return String(bytes, Charsets.UTF_8)
    }

    private fun DataOutputStream.writeStrings(list: List<String>) {
        writeInt(list.size)
        list.forEach { writeString(it) }
    }

    private fun DataInputStream.readStrings(): List<String> {
        val n = readInt()
        if (n < 0 || n > 1_000_000) throw IOException("bad list length $n")
        return List(n) { readString() }
    }
}

/** Builds the next [Vault] from a fresh listing, reusing what [previous] knew of every note whose
 *  size and modification time are unchanged and reading the rest through [read].
 *
 *  Note text is kept for search only up to [textBudgetChars] in all (and never a single note over
 *  [maxNoteChars]), so a huge vault costs its links and tags in memory, not all of its text. */
class VaultBuilder(
    private val textBudgetChars: Long = 6_000_000,
    private val maxNoteChars: Int = 400_000,
) {
    fun build(
        name: String,
        files: List<VaultFile>,
        previous: Vault?,
        read: (VaultFile) -> String?,
        progress: (done: Int, total: Int) -> Unit = { _, _ -> },
    ): Vault {
        val notes = HashMap<String, NoteData>()
        var budget = textBudgetChars
        val noteFiles = files.filter { it.isNote }
        noteFiles.forEachIndexed { index, file ->
            val old = previous?.byPath?.get(file.path)
            val oldData = previous?.notes?.get(file.path)
            val unchanged = old != null && oldData != null && old.size == file.size && old.modified == file.modified
            // An unchanged note is read again only for text it couldn't keep last time but can now.
            val data = if (unchanged && (oldData!!.text != null || file.size > budget || file.size > maxNoteChars)) {
                oldData
            } else {
                val text = read(file)
                if (text == null) {
                    oldData ?: NoteData(emptyList(), emptyList(), emptyList(), null)
                } else {
                    NoteMeta.of(text, keepText = text.length <= maxNoteChars && text.length <= budget)
                }
            }
            val kept = data.text
            if (kept != null) {
                if (kept.length <= budget) {
                    budget -= kept.length
                    notes[file.path] = data
                } else {
                    notes[file.path] = NoteData(data.links, data.tags, data.aliases, null)
                }
            } else {
                notes[file.path] = data
            }
            if (index % 20 == 0) progress(index, noteFiles.size)
        }
        return Vault(name, files, notes)
    }
}
