package dev.o9.browse

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import dev.o9.read.ReaderActivity
import dev.o9.vault.Search
import dev.o9.vault.Vault
import dev.o9.vault.VaultPicker
import dev.o9.vault.VaultStore
import life.furrer.nine.core.settings.openNineSettings
import life.furrer.nine.core.ui.Dimens
import life.furrer.nine.core.ui.HintBar
import life.furrer.nine.core.ui.LongPressKey
import life.furrer.nine.core.ui.MenuItem
import life.furrer.nine.core.ui.MenuSheet
import life.furrer.nine.core.ui.NineActivity
import life.furrer.nine.core.ui.Palette
import life.furrer.nine.core.ui.PermissionScreen
import life.furrer.nine.core.ui.RowBinder
import life.furrer.nine.core.ui.RowListView
import life.furrer.nine.core.ui.SearchField
import life.furrer.nine.core.ui.dp
import life.furrer.nine.core.ui.relaunch
import life.furrer.nine.core.util.Async

/** Up/Down/Left/Right/OK move and open, `*` is the menu and `#` the tags: none of them may reach
 *  the search field, as on TG9's and M9's lists. */
private val RESERVED_KEYS = setOf(
    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN,
    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT,
    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
    KeyEvent.KEYCODE_STAR, KeyEvent.KEYCODE_POUND,
)

/** The launcher entry: the vault's folders and notes, one folder at a time, folders first.
 *  Typing searches the whole vault by note name and, from three letters, by text. The first time
 *  it asks for the vault's folder.
 *
 *  Key handling is TG9's chat list's, for the same live [SearchField] and K9's same constraints. */
class BrowseActivity : NineActivity() {

    private var folder = ""
    private var rows: List<Row> = emptyList()
    private var searchToken = 0
    private var shownVault: Vault? = null

    private lateinit var searchField: SearchField
    private lateinit var title: TextView
    private lateinit var status: TextView
    private lateinit var rowListView: RowListView
    private lateinit var hintBar: HintBar
    private lateinit var menuSheet: MenuSheet
    private lateinit var chooser: PermissionScreen

    private val starKey = LongPressKey(::openMenu) { openNineSettings() }
    private val vaultListener: () -> Unit = { onVaultChanged() }

    private val binder = object : RowBinder {
        override fun rowCount(): Int = rows.size
        override fun createRowView(context: Context): View = RowView(context)
        override fun bind(view: View, index: Int, selected: Boolean) = (view as RowView).bind(rows[index], selected)
        override fun rowHeight(index: Int): Int = ROW_HEIGHT_DP
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        folder = savedInstanceState?.getString(EXTRA_FOLDER) ?: intent.getStringExtra(EXTRA_FOLDER).orEmpty()

        searchField = SearchField(this).apply {
            onQueryChanged = { rebuild(resetSelection = true) }
            onDeactivated = { restartFresh() }
            editText.apply {
                hint = "Type to search"
                textSize = 16f
                setTextColor(Palette.WHITE)
                setHintTextColor(Palette.GRAY_FAINT)
                setPadding(dp(Dimens.SIDE_PADDING_DP), dp(10), dp(Dimens.SIDE_PADDING_DP), dp(2))
            }
        }
        title = TextView(this).apply {
            textSize = 12f
            setTextColor(Palette.GRAY_MUTED)
            maxLines = 1
            setPadding(dp(Dimens.SIDE_PADDING_DP), 0, dp(Dimens.SIDE_PADDING_DP), dp(6))
        }
        rowListView = RowListView(this).apply { setBinder(binder) }
        status = TextView(this).apply {
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(Palette.GRAY_DIM)
            setPadding(dp(24), 0, dp(24), 0)
            visibility = View.GONE
        }
        hintBar = HintBar(this)
        menuSheet = MenuSheet(this)
        chooser = PermissionScreen(this).apply {
            onGrant = { VaultPicker.request() }
            onLeave = { finish() }
        }
        val listArea = FrameLayout(this).apply {
            addView(rowListView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(status, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(searchField.editText)
            addView(title)
            addView(listArea, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            addView(hintBar)
        }
        setContentView(
            FrameLayout(this).apply {
                setBackgroundColor(Palette.BLACK)
                addView(column, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                addView(menuSheet, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                addView(chooser, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS
            },
        )
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        intent.getStringExtra(EXTRA_FOLDER)?.let {
            folder = it
            if (searchField.query.isEmpty()) rebuild(resetSelection = true) else searchField.clear()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(EXTRA_FOLDER, folder)
    }

    override fun onResume() {
        super.onResume()
        VaultStore.addListener(vaultListener)
        VaultStore.ensureFresh(this)
        onVaultChanged()
    }

    override fun onPause() {
        super.onPause()
        VaultStore.removeListener(vaultListener)
        searchField.onPause()
        starKey.reset()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) searchField.onWindowFocusGained()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (VaultPicker.handleResult(this, requestCode, resultCode, data)) {
            folder = ""
            onVaultChanged()
        }
    }

    private fun restartFresh() {
        relaunch(Intent(this, BrowseActivity::class.java).putExtra(EXTRA_FOLDER, folder))
    }

    private fun onVaultChanged() {
        if (!VaultStore.hasAccess(this)) {
            chooser.show(
                "Choose the folder of your Obsidian vault — the one with your notes in it.\n\n" +
                    "Notes reads it and never changes it. You can pick another folder later in Settings.",
            )
            return
        }
        chooser.hide()
        val vault = VaultStore.vault
        if (vault !== shownVault) {
            shownVault = vault
            if (vault != null && folder.isNotEmpty() && vault.folders[folder] == null) folder = ""
            rebuild(resetSelection = false)
        } else {
            updateStatus()
        }
    }

    /** Re-lists the folder, or re-runs the search, keeping the selection on the same row. */
    private fun rebuild(resetSelection: Boolean) {
        val vault = VaultStore.vault
        val previous = rows.getOrNull(rowListView.selectedIndex)
        val query = searchField.query.trim()
        if (vault == null) {
            apply(emptyList(), null, resetSelection)
            return
        }
        if (query.isEmpty()) {
            apply(folderRows(vault), previous, resetSelection)
            return
        }
        val token = ++searchToken
        Async.run({ Search.run(vault, query) }) { hits ->
            if (token != searchToken || isDestroyed) return@run
            apply(
                hits.map { hit ->
                    val file = vault.byPath[hit.path]
                    Row(file?.title ?: hit.path, if (hit.inText) hit.snippet else hit.snippet.ifEmpty { vault.name }, Row.Kind.NOTE, hit.path)
                },
                previous,
                resetSelection,
            )
        }
    }

    private fun folderRows(vault: Vault): List<Row> {
        val out = mutableListOf<Row>()
        for (sub in vault.subfolders(folder)) out += Row(sub.name, notesCount(sub.noteCount), Row.Kind.FOLDER, sub.path)
        for (note in vault.notesIn(folder)) out += Row(note.title, "", Row.Kind.NOTE, note.path)
        return out
    }

    private fun apply(newRows: List<Row>, keep: Row?, resetSelection: Boolean) {
        rows = newRows
        rowListView.notifyDataChanged()
        val index = if (resetSelection || keep == null) 0 else rows.indexOfFirst { it.kind == keep.kind && it.value == keep.value }.coerceAtLeast(0)
        rowListView.setSelectedIndex(index)
        updateStatus()
    }

    private fun updateStatus() {
        val vault = VaultStore.vault
        val query = searchField.query.trim()
        title.text = when {
            query.isNotEmpty() -> "Search · ${rows.size} found"
            vault == null -> ""
            folder.isEmpty() -> vault.name + scanSuffix()
            else -> "${vault.name}/$folder" + scanSuffix()
        }
        val message = when {
            vault == null -> when (val state = VaultStore.state) {
                is VaultStore.State.Scanning -> if (state.total > 0) "Reading the vault… ${state.done} of ${state.total} notes" else "Reading the vault…"
                is VaultStore.State.Failed -> "Couldn't read the vault: ${state.message}"
                else -> "Reading the vault…"
            }
            rows.isEmpty() && query.isNotEmpty() -> "No note matches"
            rows.isEmpty() -> "No notes here"
            else -> null
        }
        status.text = message
        status.visibility = if (message == null) View.GONE else View.VISIBLE
        hintBar.setText(
            when {
                query.isNotEmpty() -> "ok open · back clear"
                else -> "ok open · 2-9 search · # tags · * menu"
            },
        )
    }

    private fun scanSuffix(): String = if (VaultStore.isScanning) " · updating…" else ""

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        VaultPicker.onKeyEvent(this, event)
        if (chooser.interceptKeyEvent(event)) return true
        if (menuSheet.interceptKeyEvent(event)) return true
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (searchField.handleBack(event) { super.dispatchKeyEvent(it) }) return true
            when {
                searchField.query.isNotEmpty() -> searchField.clear()
                folder.isNotEmpty() -> goUp()
                else -> finish()
            }
            return true
        }
        if (event.keyCode == KeyEvent.KEYCODE_STAR) {
            when (event.action) {
                KeyEvent.ACTION_DOWN -> starKey.onDown(event.repeatCount)
                KeyEvent.ACTION_UP -> starKey.onUp()
            }
            return true
        }
        if (searchField.handleKeyEvent(event, RESERVED_KEYS)) {
            if (event.action == KeyEvent.ACTION_DOWN && event.keyCode in RESERVED_KEYS) handleReservedKeyDown(event.keyCode, event.repeatCount)
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    /** Back is this screen's own (dispatchKeyEvent, on the press). Left to Activity's default, its
     *  release finished the screen even when the press had only cleared the search — confirmed
     *  on the phone. Not handling the press is what tells [SearchField.handleBack] no one did. */
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean =
        if (keyCode == KeyEvent.KEYCODE_BACK) false else super.onKeyDown(keyCode, event)

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean =
        if (keyCode == KeyEvent.KEYCODE_BACK) true else super.onKeyUp(keyCode, event)

    private fun handleReservedKeyDown(keyCode: Int, repeatCount: Int) {
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> rowListView.moveSelection(-1)
            KeyEvent.KEYCODE_DPAD_DOWN -> rowListView.moveSelection(1)
            KeyEvent.KEYCODE_DPAD_LEFT -> repeat(PickActivity.PAGE_ROWS) { rowListView.moveSelection(-1) }
            KeyEvent.KEYCODE_DPAD_RIGHT -> repeat(PickActivity.PAGE_ROWS) { rowListView.moveSelection(1) }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> if (repeatCount == 0) open(rows.getOrNull(rowListView.selectedIndex))
            KeyEvent.KEYCODE_POUND -> if (repeatCount == 0) startActivity(PickActivity.allTagsIntent(this))
        }
    }

    private fun open(row: Row?) {
        when (row?.kind) {
            Row.Kind.FOLDER -> {
                folder = row.value
                rebuild(resetSelection = true)
            }
            Row.Kind.NOTE -> startActivity(ReaderActivity.intentFor(this, row.value))
            else -> {}
        }
    }

    private fun goUp() {
        val from = folder
        folder = folder.substringBeforeLast('/', "")
        rebuild(resetSelection = true)
        val index = rows.indexOfFirst { it.kind == Row.Kind.FOLDER && it.value == from }
        if (index >= 0) rowListView.setSelectedIndex(index)
    }

    private fun openMenu() {
        val items = mutableListOf<MenuItem>()
        rows.getOrNull(rowListView.selectedIndex)?.let { row -> items += MenuItem("Open") { open(row) } }
        if (folder.isNotEmpty()) items += MenuItem("Up to ${folder.substringBeforeLast('/', "").ifEmpty { VaultStore.vault?.name ?: "the vault" }}") { goUp() }
        items += MenuItem("Tags") { startActivity(PickActivity.allTagsIntent(this)) }
        items += MenuItem("Reload the vault") { VaultStore.rescan(this) }
        items += MenuItem("Settings") { openNineSettings() }
        menuSheet.show(items)
    }

    companion object {
        private const val EXTRA_FOLDER = "folder"

        fun intentFor(context: Context, folder: String): Intent =
            Intent(context, BrowseActivity::class.java).putExtra(EXTRA_FOLDER, folder)
    }
}
