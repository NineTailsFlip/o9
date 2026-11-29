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
import dev.o9.vault.NaturalOrder
import dev.o9.vault.Vault
import dev.o9.vault.VaultStore
import life.furrer.nine.core.settings.openNineSettings
import life.furrer.nine.core.ui.Dimens
import life.furrer.nine.core.ui.HintBar
import life.furrer.nine.core.ui.LongPressKey
import life.furrer.nine.core.ui.MenuItem
import life.furrer.nine.core.ui.MenuSheet
import life.furrer.nine.core.ui.NineActivity
import life.furrer.nine.core.ui.Palette
import life.furrer.nine.core.ui.RowBinder
import life.furrer.nine.core.ui.RowListView
import life.furrer.nine.core.ui.dp

/** A list to pick from: a note's contents (headings), the notes linking to it, the notes with a
 *  tag, or tags. Picking a note or heading hands it back to whoever asked (the reader opens it);
 *  picking a tag lists its notes, passing the answer through. Opened from the vault browser,
 *  where there's no reader to hand back to, a picked note opens in a new one. */
class PickActivity : NineActivity() {

    private var rows: List<Row> = emptyList()
    private lateinit var mode: String
    private lateinit var title: TextView
    private lateinit var empty: TextView
    private lateinit var rowListView: RowListView
    private lateinit var hintBar: HintBar
    private lateinit var menuSheet: MenuSheet

    private val starKey = LongPressKey(::openMenu) { openNineSettings() }

    private val binder = object : RowBinder {
        override fun rowCount(): Int = rows.size
        override fun createRowView(context: Context): View = RowView(context)
        override fun bind(view: View, index: Int, selected: Boolean) = (view as RowView).bind(rows[index], selected)
        override fun rowHeight(index: Int): Int = ROW_HEIGHT_DP
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mode = intent.getStringExtra(EXTRA_MODE) ?: MODE_ALL_TAGS
        title = TextView(this).apply {
            textSize = 18f
            setTextColor(Palette.WHITE)
            maxLines = 2
            setPadding(dp(Dimens.SIDE_PADDING_DP), dp(10), dp(Dimens.SIDE_PADDING_DP), dp(6))
        }
        rowListView = RowListView(this).apply { setBinder(binder) }
        empty = TextView(this).apply {
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(Palette.GRAY_DIM)
            visibility = View.GONE
        }
        hintBar = HintBar(this)
        menuSheet = MenuSheet(this)
        val listArea = FrameLayout(this).apply {
            addView(rowListView, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(empty, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        setContentView(
            FrameLayout(this).apply {
                setBackgroundColor(Palette.BLACK)
                addView(
                    LinearLayout(this@PickActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        addView(title)
                        addView(listArea, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
                        addView(hintBar)
                    },
                    FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
                )
                addView(menuSheet, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            },
        )
        build()
        hintBar.setText("ok open · * menu · back")
    }

    override fun onPause() {
        super.onPause()
        starKey.reset()
    }

    private fun build() {
        val vault = VaultStore.vault
        when (mode) {
            MODE_HEADINGS -> {
                val levels = intent.getIntArrayExtra(EXTRA_LEVELS) ?: IntArray(0)
                val titles = intent.getStringArrayExtra(EXTRA_TITLES).orEmpty()
                val top = levels.minOrNull() ?: 1
                title.text = "Contents"
                rows = titles.mapIndexed { i, t ->
                    Row("  ".repeat((levels.getOrElse(i) { top } - top).coerceAtLeast(0)) + t, "", Row.Kind.HEADING, t, i)
                }
            }
            MODE_BACKLINKS -> {
                val path = intent.getStringExtra(EXTRA_VALUE).orEmpty()
                title.text = "Linked from · ${vault?.titleOf(path) ?: path}"
                rows = vault?.backlinks?.get(path).orEmpty().map { noteRow(vault!!, it) }
                empty.text = "No note links here"
            }
            MODE_TAG -> {
                val tag = intent.getStringExtra(EXTRA_VALUE).orEmpty()
                title.text = "#${vault?.tagNames?.get(tag.lowercase()) ?: tag}"
                rows = vault?.tagIndex?.get(tag.lowercase()).orEmpty().map { noteRow(vault!!, it) }
                empty.text = "No note has this tag"
            }
            MODE_NOTE_TAGS -> {
                title.text = "Tags of this note"
                rows = intent.getStringArrayExtra(EXTRA_TITLES).orEmpty().map { tagRow(vault, it) }
            }
            else -> {
                title.text = "Tags"
                val names = vault?.tagNames.orEmpty()
                rows = names.keys.sortedWith(NaturalOrder).map { tagRow(vault, names.getValue(it)) }
                empty.text = if (vault == null) "The vault is still loading…" else "No tags in this vault"
            }
        }
        empty.visibility = if (rows.isEmpty()) View.VISIBLE else View.GONE
        rowListView.notifyDataChanged()
    }

    private fun noteRow(vault: Vault, path: String): Row {
        val file = vault.byPath[path]
        return Row(file?.title ?: path, file?.folder.orEmpty(), Row.Kind.NOTE, path)
    }

    private fun tagRow(vault: Vault?, tag: String): Row =
        Row(tag, notesCount(vault?.tagIndex?.get(tag.lowercase())?.size ?: 0), Row.Kind.TAG, tag)

    private fun pick(row: Row?) {
        row ?: return
        when (row.kind) {
            Row.Kind.HEADING -> {
                setResult(RESULT_OK, Intent().putExtra(RESULT_HEADING, row.index))
                finish()
            }
            Row.Kind.NOTE -> if (callingActivity != null) {
                setResult(RESULT_OK, Intent().putExtra(RESULT_PATH, row.value))
                finish()
            } else {
                startActivity(ReaderActivity.intentFor(this, row.value))
            }
            Row.Kind.TAG -> {
                val next = tagIntent(this, row.value)
                if (callingActivity != null) {
                    startActivity(next.addFlags(Intent.FLAG_ACTIVITY_FORWARD_RESULT))
                    finish()
                } else {
                    startActivity(next)
                }
            }
            else -> {}
        }
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (menuSheet.handleKeyDown(keyCode, event)) return true
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> rowListView.moveSelection(-1)
            KeyEvent.KEYCODE_DPAD_DOWN -> rowListView.moveSelection(1)
            KeyEvent.KEYCODE_DPAD_LEFT -> repeat(PAGE_ROWS) { rowListView.moveSelection(-1) }
            KeyEvent.KEYCODE_DPAD_RIGHT -> repeat(PAGE_ROWS) { rowListView.moveSelection(1) }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> if (event.repeatCount == 0) pick(rows.getOrNull(rowListView.selectedIndex))
            KeyEvent.KEYCODE_STAR -> {
                starKey.onDown(event.repeatCount)
                return true
            }
            KeyEvent.KEYCODE_BACK -> finish()
            else -> return super.onKeyDown(keyCode, event)
        }
        return true
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_STAR) {
            starKey.onUp()
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    private fun openMenu() {
        val items = mutableListOf<MenuItem>()
        rows.getOrNull(rowListView.selectedIndex)?.let { row -> items += MenuItem("Open") { pick(row) } }
        if (rows.size > PAGE_ROWS) {
            items += MenuItem("First") { rowListView.selectFirstSelectable() }
            items += MenuItem("Last") { rowListView.selectLastSelectable() }
        }
        items += MenuItem("Settings") { openNineSettings() }
        menuSheet.show(items)
    }

    companion object {
        private const val EXTRA_MODE = "mode"
        private const val EXTRA_VALUE = "value"
        private const val EXTRA_LEVELS = "levels"
        private const val EXTRA_TITLES = "titles"
        private const val MODE_HEADINGS = "headings"
        private const val MODE_BACKLINKS = "backlinks"
        private const val MODE_TAG = "tag"
        private const val MODE_NOTE_TAGS = "note_tags"
        private const val MODE_ALL_TAGS = "all_tags"
        const val RESULT_PATH = "path"
        const val RESULT_HEADING = "heading"
        const val PAGE_ROWS = 8

        fun headingsIntent(context: Context, levels: List<Int>, titles: List<String>): Intent =
            Intent(context, PickActivity::class.java).putExtra(EXTRA_MODE, MODE_HEADINGS)
                .putExtra(EXTRA_LEVELS, levels.toIntArray()).putExtra(EXTRA_TITLES, titles.toTypedArray())

        fun backlinksIntent(context: Context, path: String): Intent =
            Intent(context, PickActivity::class.java).putExtra(EXTRA_MODE, MODE_BACKLINKS).putExtra(EXTRA_VALUE, path)

        fun tagIntent(context: Context, tag: String): Intent =
            Intent(context, PickActivity::class.java).putExtra(EXTRA_MODE, MODE_TAG).putExtra(EXTRA_VALUE, tag)

        fun noteTagsIntent(context: Context, tags: List<String>): Intent =
            Intent(context, PickActivity::class.java).putExtra(EXTRA_MODE, MODE_NOTE_TAGS).putExtra(EXTRA_TITLES, tags.toTypedArray())

        fun allTagsIntent(context: Context): Intent = Intent(context, PickActivity::class.java).putExtra(EXTRA_MODE, MODE_ALL_TAGS)
    }
}
