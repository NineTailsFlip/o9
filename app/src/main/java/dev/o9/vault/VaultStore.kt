package dev.o9.vault

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import dev.o9.Prefs
import java.io.File
import java.util.concurrent.Executors
import life.furrer.nine.core.util.mapRowsNotNull

/** The vault the user chose, read through the Storage Access Framework, and its index.
 *
 *  Opening the app shows the index saved last time at once; a rescan then lists the vault and
 *  reads only the notes that changed. Scanning runs on its own thread, not on core's shared
 *  Async one, so opening a note never waits behind a whole-vault scan. Listeners hear about
 *  every new snapshot and progress step, on the main thread. */
object VaultStore {

    sealed interface State {
        /** No folder chosen, or Android no longer grants access to it. */
        data object NoVault : State
        data class Scanning(val done: Int, val total: Int) : State
        data object Ready : State
        data class Failed(val message: String) : State
    }

    @Volatile
    var vault: Vault? = null
        private set

    var state: State = State.NoVault
        private set

    private var treeUri: Uri? = null
    private val listeners = mutableListOf<() -> Unit>()
    private val main = Handler(Looper.getMainLooper())
    private val scanner = Executors.newSingleThreadExecutor()
    private var loadedCache = false
    private var scanning = false
    private var scanAgain = false
    private var lastScanAt = 0L

    /** Rescans on returning to the app at most this often; "Reload" in the menu always does. */
    private const val RESCAN_INTERVAL_MS = 60_000L

    fun addListener(listener: () -> Unit) {
        listeners += listener
    }

    fun removeListener(listener: () -> Unit) {
        listeners -= listener
    }

    private fun publish() {
        listeners.toList().forEach { it() }
    }

    val uri: Uri? get() = treeUri

    /** Whether a folder is chosen and still readable. */
    fun hasAccess(context: Context): Boolean {
        val saved = Prefs.vaultUri(context) ?: return false
        val uri = Uri.parse(saved)
        return context.contentResolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }
    }

    /** From every screen's onResume: loads the saved index the first time, then rescans when the
     *  last scan is older than [RESCAN_INTERVAL_MS]. */
    fun ensureFresh(context: Context) {
        val app = context.applicationContext
        if (!hasAccess(app)) {
            treeUri = null
            vault = null
            state = State.NoVault
            return
        }
        val uri = Uri.parse(Prefs.vaultUri(app))
        if (uri != treeUri) {
            treeUri = uri
            vault = null
            loadedCache = false
        }
        if (!loadedCache) {
            loadedCache = true
            val cached = IndexCache.read(cacheFile(app))
            if (cached != null && cached.treeUri == uri.toString()) {
                vault = cached.vault
                state = State.Ready
            }
        }
        if (System.currentTimeMillis() - lastScanAt > RESCAN_INTERVAL_MS) rescan(app)
    }

    fun rescan(context: Context) {
        val app = context.applicationContext
        val uri = treeUri ?: return
        if (scanning) {
            scanAgain = true
            return
        }
        scanning = true
        lastScanAt = System.currentTimeMillis()
        if (vault == null) state = State.Scanning(0, 0)
        publish()
        val previous = vault
        scanner.execute {
            val result = runCatching { scan(app, uri, previous) }
            main.post {
                scanning = false
                if (uri == treeUri) {
                    result.onSuccess { v ->
                        vault = v
                        state = State.Ready
                    }.onFailure { e ->
                        if (vault == null) state = State.Failed(e.message ?: e.javaClass.simpleName)
                    }
                    publish()
                }
                if (scanAgain) {
                    scanAgain = false
                    rescan(app)
                }
            }
        }
    }

    val isScanning: Boolean get() = scanning

    /** Remembers [uri] from the folder picker and starts over with it. */
    fun choose(context: Context, uri: Uri) {
        val resolver = context.contentResolver
        resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        for (old in resolver.persistedUriPermissions) {
            if (old.uri != uri) resolver.releasePersistableUriPermission(old.uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        Prefs.setVaultUri(context, uri.toString())
        cacheFile(context).delete()
        lastScanAt = 0
        ensureFresh(context)
    }

    fun documentUri(file: VaultFile): Uri? = treeUri?.let { DocumentsContract.buildDocumentUriUsingTree(it, file.docId) }

    /** A note's text, read fresh from the vault. Off the main thread. */
    fun readText(context: Context, file: VaultFile): String? {
        val uri = documentUri(file) ?: return null
        return readText(context.contentResolver, uri)
    }

    private fun readText(resolver: ContentResolver, uri: Uri): String? =
        try {
            resolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
        } catch (_: Exception) {
            null
        }

    private fun cacheFile(context: Context) = File(context.filesDir, "index.bin")

    private class Entry(val docId: String, val name: String, val mime: String, val size: Long, val modified: Long)

    private fun scan(context: Context, tree: Uri, previous: Vault?): Vault {
        val resolver = context.contentResolver
        val rootId = DocumentsContract.getTreeDocumentId(tree)
        val rootName = query(resolver, DocumentsContract.buildDocumentUriUsingTree(tree, rootId)).firstOrNull()?.name
            ?: rootId.substringAfterLast(':').substringAfterLast('/').ifEmpty { "Vault" }
        val files = ArrayList<VaultFile>()
        val pending = ArrayDeque<Pair<String, String>>() // docId, path
        pending += rootId to ""
        while (pending.isNotEmpty()) {
            val (docId, path) = pending.removeFirst()
            for (child in query(resolver, DocumentsContract.buildChildDocumentsUriUsingTree(tree, docId))) {
                if (Vault.isHidden(child.name)) continue
                val childPath = if (path.isEmpty()) child.name else "$path/${child.name}"
                if (child.mime == Document.MIME_TYPE_DIR) {
                    pending += child.docId to childPath
                } else {
                    files += VaultFile(childPath, child.docId, child.size, child.modified)
                }
            }
        }
        val built = VaultBuilder().build(
            rootName,
            files,
            previous,
            read = { readText(resolver, DocumentsContract.buildDocumentUriUsingTree(tree, it.docId)) },
            progress = { done, total ->
                main.post {
                    if (vault == null && tree == treeUri) {
                        state = State.Scanning(done, total)
                        publish()
                    }
                }
            },
        )
        runCatching { IndexCache.write(cacheFile(context), tree.toString(), built) }
        return built
    }

    private fun query(resolver: ContentResolver, uri: Uri): List<Entry> =
        resolver.query(
            uri,
            arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE, Document.COLUMN_LAST_MODIFIED),
            null,
            null,
            null,
        ).mapRowsNotNull { c ->
            val id = c.getString(0) ?: return@mapRowsNotNull null
            Entry(id, c.getString(1) ?: id, c.getString(2).orEmpty(), if (c.isNull(3)) 0 else c.getLong(3), if (c.isNull(4)) 0 else c.getLong(4))
        }
}
