package dev.o9.read

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.util.TypedValue
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import dev.o9.Prefs
import dev.o9.browse.BrowseActivity
import dev.o9.browse.PickActivity
import dev.o9.md.Block
import dev.o9.md.Document
import dev.o9.md.Inline
import dev.o9.md.LinkTarget
import dev.o9.md.Markdown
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
import life.furrer.nine.core.ui.dp
import life.furrer.nine.core.util.Async

/** Reads one note at a time, with a history: following a link replaces the note on screen and
 *  Back returns to the one before, scrolled where it was, until it leaves for the vault.
 *
 *  Up/Down scroll; Left/Right select the previous/next link, tag or picture on screen (or just
 *  beyond it), and OK follows it. */
class ReaderActivity : NineActivity() {

    /** One step of the history. [heading]/[block] are where it was opened at, for a link with
     *  a '#'; [scrollY] is where it was left. */
    private class Entry(val path: String, val heading: String?, val block: String?, var scrollY: Int = -1)

    private class Prepared(val path: String, val document: Document?, val embeds: Map<String, Document>)

    private val history = ArrayList<Entry>()
    private var rendered: RenderedNote? = null
    private var document: Document? = null
    private var selected = -1
    private var loadToken = 0
    private var textSize = Prefs.DEFAULT_TEXT_SIZE
    private var showProperties = true
    private var foldCallouts = true

    private lateinit var scrollView: ScrollView
    private lateinit var status: TextView
    private lateinit var hintBar: HintBar
    private lateinit var menuSheet: MenuSheet

    private val starKey = LongPressKey(::openMenu) { openNineSettings() }
    private val clearStatus = Runnable { status.visibility = View.GONE }

    private val current: Entry? get() = history.lastOrNull()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        textSize = Prefs.textSize(this)
        showProperties = Prefs.showProperties(this)
        foldCallouts = Prefs.foldCallouts(this)

        scrollView = ScrollView(this).apply {
            isFocusable = false
            isFocusableInTouchMode = false
            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            isVerticalScrollBarEnabled = true
            setBackgroundColor(Palette.BLACK)
        }
        status = TextView(this).apply {
            textSize = 13f
            setTextColor(Palette.WHITE)
            setBackgroundColor(0xFF1E1E1E.toInt())
            setPadding(dp(Dimens.SIDE_PADDING_DP), dp(8), dp(Dimens.SIDE_PADDING_DP), dp(8))
            visibility = View.GONE
        }
        hintBar = HintBar(this)
        menuSheet = MenuSheet(this)
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(scrollView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
            addView(status)
            addView(hintBar)
        }
        setContentView(
            FrameLayout(this).apply {
                setBackgroundColor(Palette.BLACK)
                addView(column, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
                addView(menuSheet, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            },
        )
        scrollView.viewTreeObserver.addOnScrollChangedListener { onScrolled() }

        val paths = savedInstanceState?.getStringArray(STATE_PATHS)
        if (paths != null && paths.isNotEmpty()) {
            val scrolls = savedInstanceState.getIntArray(STATE_SCROLLS) ?: IntArray(paths.size)
            paths.forEachIndexed { i, p -> history += Entry(p, null, null, scrolls.getOrElse(i) { -1 }) }
        } else {
            val path = intent.getStringExtra(EXTRA_PATH)
            if (path == null) {
                finish()
                return
            }
            history += Entry(path, intent.getStringExtra(EXTRA_HEADING), intent.getStringExtra(EXTRA_BLOCK))
        }
        load()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        current?.scrollY = scrollView.scrollY
        outState.putStringArray(STATE_PATHS, history.map { it.path }.toTypedArray())
        outState.putIntArray(STATE_SCROLLS, history.map { it.scrollY }.toIntArray())
    }

    override fun onResume() {
        super.onResume()
        VaultStore.ensureFresh(this)
        if (Prefs.textSize(this) != textSize || Prefs.showProperties(this) != showProperties || Prefs.foldCallouts(this) != foldCallouts) {
            textSize = Prefs.textSize(this)
            showProperties = Prefs.showProperties(this)
            foldCallouts = Prefs.foldCallouts(this)
            current?.scrollY = scrollView.scrollY
            load()
        }
        updateHint()
    }

    override fun onPause() {
        super.onPause()
        starKey.reset()
    }

    // --- Loading ---

    /** Reads, parses and shows [current], with the notes it embeds; restores its scroll position
     *  or jumps to its heading once laid out. */
    private fun load() {
        val entry = current ?: return
        val token = ++loadToken
        val app = applicationContext
        Async.run({ prepare(app, entry.path) }) { prepared ->
            if (token != loadToken || isDestroyed) return@run
            show(entry, prepared)
        }
    }

    private fun prepare(context: Context, path: String): Prepared {
        val vault = VaultStore.vault ?: return Prepared(path, null, emptyMap())
        val file = vault.byPath[path] ?: return Prepared(path, null, emptyMap())
        val text = VaultStore.readText(context, file) ?: vault.notes[path]?.text ?: return Prepared(path, null, emptyMap())
        val document = Markdown.parse(text)
        val embeds = HashMap<String, Document>()
        for (target in embeddedNotes(document.blocks)) {
            if (embeds.size >= MAX_EMBEDS) break
            val embedPath = vault.resolver.resolve(target.path, path) ?: continue
            if (!embedPath.endsWith(".md", true) || embedPath == path || embedPath in embeds) continue
            val embedFile = vault.byPath[embedPath] ?: continue
            val embedText = VaultStore.readText(context, embedFile) ?: vault.notes[embedPath]?.text ?: continue
            embeds[embedPath] = Markdown.parse(embedText)
        }
        return Prepared(path, document, embeds)
    }

    private fun embeddedNotes(blocks: List<Block>): List<LinkTarget.Note> {
        val out = mutableListOf<LinkTarget.Note>()
        fun inlines(list: List<Inline>) {
            for (i in list) if (i is Inline.Embed && i.target is LinkTarget.Note && i.target.path.isNotEmpty() && !isImagePath(i.target.path)) out += i.target
        }
        fun walk(list: List<Block>) {
            for (b in list) {
                when (b) {
                    is Block.Paragraph -> inlines(b.inlines)
                    is Block.Quote -> walk(b.blocks)
                    is Block.Callout -> walk(b.blocks)
                    is Block.ListBlock -> b.items.forEach { walk(it.blocks) }
                    else -> {}
                }
            }
        }
        walk(blocks)
        return out
    }

    private fun show(entry: Entry, prepared: Prepared) {
        val vault = VaultStore.vault
        val doc = prepared.document
        selected = -1
        if (vault == null || doc == null) {
            document = null
            rendered = null
            scrollView.removeAllViews()
            scrollView.addView(
                TextView(this).apply {
                    text = if (vault == null) "The vault is still loading…" else "This note isn't in the vault any more."
                    textSize = 15f
                    setTextColor(Palette.GRAY_DIM)
                    setPadding(dp(24), dp(24), dp(24), dp(24))
                },
            )
            updateHint()
            return
        }
        val file = vault.byPath[entry.path]
        val renderer = NoteRenderer(
            this,
            textSize,
            showProperties,
            foldCallouts,
            resolve = { target -> resolve(vault, target, entry.path) },
            embeds = prepared.embeds,
            titleOf = vault::titleOf,
            loadImage = { path, view, width -> Images.load(this, path, view, width) },
        )
        val note = renderer.render(file?.title ?: vault.titleOf(entry.path), file?.folder.orEmpty(), doc)
        document = doc
        rendered = note
        scrollView.removeAllViews()
        scrollView.addView(note.content)
        scrollView.post {
            when {
                entry.scrollY >= 0 -> scrollView.scrollTo(0, entry.scrollY)
                entry.heading != null -> if (!jumpToHeading(entry.heading)) flash("No heading “${entry.heading}” in this note")
                entry.block != null -> if (!jumpToBlock(entry.block)) flash("No block ^${entry.block} in this note")
                else -> scrollView.scrollTo(0, 0)
            }
            updateHint()
        }
    }

    private fun resolve(vault: Vault, target: LinkTarget.Note, from: String): String? =
        if (target.path.isEmpty()) from else vault.resolver.resolve(target.path, from)

    // --- Moving around ---

    private fun lineStep(): Int =
        (TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, textSize.toFloat(), resources.displayMetrics) * 1.3f * 3).toInt()

    private fun pageStep(): Int = (scrollView.height - dp(40)).coerceAtLeast(lineStep())

    private fun scrollBy(dy: Int, smooth: Boolean) {
        if (smooth) scrollView.smoothScrollBy(0, dy) else scrollView.scrollBy(0, dy)
    }

    private fun onScrolled() {
        val note = rendered ?: return
        val target = note.targets.getOrNull(selected) ?: return
        if (!target.isShown() || !isOnScreen(target)) select(-1)
    }

    private fun isOnScreen(target: Target): Boolean {
        val content = rendered?.content ?: return false
        val top = target.top(content)
        val bottom = target.bottom(content)
        val viewTop = scrollView.scrollY
        val viewBottom = viewTop + scrollView.height
        return bottom > viewTop && top < viewBottom
    }

    /** The next target in [direction]: the neighbour of the selected one, else the first one on
     *  screen from that side. One just off screen is scrolled to; anything further is left for
     *  Up/Down, so Left/Right never fly through a long note. */
    private fun moveTarget(direction: Int) {
        val note = rendered ?: return
        val all = note.targets
        // Indices of the targets not hidden in a folded callout, in document order.
        val shown = all.indices.filter { all[it].isShown() }
        if (shown.isEmpty()) return
        val content = note.content
        val viewTop = scrollView.scrollY
        val viewBottom = viewTop + scrollView.height
        val at = shown.indexOf(selected)
        val position = if (at >= 0 && isOnScreen(all[selected])) {
            at + direction
        } else if (direction > 0) {
            shown.indexOfFirst { all[it].bottom(content) > viewTop }
        } else {
            shown.indexOfLast { all[it].top(content) < viewBottom }
        }
        val candidate = shown.getOrNull(position) ?: return
        val target = all[candidate]
        val top = target.top(content)
        val bottom = target.bottom(content)
        val reach = scrollView.height / 2
        when {
            isOnScreen(target) && top >= viewTop && bottom <= viewBottom -> select(candidate)
            isOnScreen(target) -> {
                select(candidate)
                scrollIntoView(top, bottom)
            }
            direction > 0 && top < viewBottom + reach -> {
                select(candidate)
                scrollIntoView(top, bottom)
            }
            direction < 0 && bottom > viewTop - reach -> {
                select(candidate)
                scrollIntoView(top, bottom)
            }
        }
    }

    private fun scrollIntoView(top: Int, bottom: Int) {
        val viewTop = scrollView.scrollY
        val height = scrollView.height
        val margin = dp(24)
        val y = when {
            top < viewTop -> top - margin
            bottom > viewTop + height -> minOf(top - margin, bottom - height + margin)
            else -> return
        }
        // Selecting first, then scrolling: onScrolled sees the new selection on screen.
        scrollView.scrollTo(0, y.coerceAtLeast(0))
    }

    private fun select(index: Int) {
        val targets = rendered?.targets ?: return
        if (index == selected) return
        targets.getOrNull(selected)?.setSelected(false)
        selected = index
        targets.getOrNull(selected)?.setSelected(true)
        updateHint()
    }

    private fun jumpToHeading(heading: String): Boolean {
        val note = rendered ?: return false
        val view = note.headings.firstOrNull { NoteRenderer.headingMatches(it.text, heading) }?.view ?: return false
        scrollView.scrollTo(0, (offsetIn(view, note.content) - dp(6)).coerceAtLeast(0))
        return true
    }

    private fun jumpToBlock(id: String): Boolean {
        val note = rendered ?: return false
        val view = note.blockIds[id.lowercase()] ?: return false
        scrollView.scrollTo(0, (offsetIn(view, note.content) - dp(6)).coerceAtLeast(0))
        return true
    }

    // --- Following ---

    private fun activate() {
        val target = rendered?.targets?.getOrNull(selected) ?: return
        when (val action = target.action) {
            is Action.Follow -> follow(action.target)
            is Action.Tag -> openTag(action.name)
            is Action.OpenFile -> openFile(action.path)
            is Action.Toggle -> {
                action.fold.set(!action.fold.isOpen)
                updateHint()
            }
        }
    }

    private fun follow(target: LinkTarget) {
        when (target) {
            is LinkTarget.Url -> openUrl(target.url)
            is LinkTarget.Note -> {
                val vault = VaultStore.vault ?: return
                val from = current?.path ?: return
                val path = resolve(vault, target, from)
                if (path == null) {
                    flash("No note “${target.path}” in this vault")
                    return
                }
                if (!path.endsWith(".md", true)) {
                    openFile(path)
                    return
                }
                open(path, target.heading, target.block)
            }
        }
    }

    /** Pushes [path] on the history. Within the same note only the position changes. */
    private fun open(path: String, heading: String?, block: String?) {
        val here = current ?: return
        here.scrollY = scrollView.scrollY
        val entry = Entry(path, heading, block)
        history += entry
        if (path == here.path && rendered != null) {
            val found = when {
                heading != null -> jumpToHeading(heading)
                block != null -> jumpToBlock(block)
                else -> {
                    scrollView.scrollTo(0, 0)
                    true
                }
            }
            if (!found) {
                history.removeAt(history.size - 1)
                flash(if (heading != null) "No heading “$heading” in this note" else "No block ^$block in this note")
            }
            select(-1)
            return
        }
        load()
    }

    private fun back() {
        if (history.size <= 1) {
            finish()
            return
        }
        val leaving = history.removeAt(history.size - 1)
        val previous = current ?: return
        if (previous.path == leaving.path && rendered != null) {
            select(-1)
            scrollView.scrollTo(0, previous.scrollY.coerceAtLeast(0))
            updateHint()
        } else {
            load()
        }
    }

    private fun openUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE))
        } catch (_: ActivityNotFoundException) {
            flash("No app on this phone opens $url")
        }
    }

    private fun openFile(path: String) {
        val file = VaultStore.vault?.byPath?.get(path)
        val uri = file?.let { VaultStore.documentUri(it) }
        if (uri == null) {
            flash("“${path.substringAfterLast('/')}” isn't in the vault")
            return
        }
        val type = contentResolver.getType(uri)
        try {
            startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(uri, type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        } catch (_: ActivityNotFoundException) {
            flash("No app on this phone opens ${path.substringAfterLast('.')} files")
        }
    }

    private fun openTag(tag: String) {
        @Suppress("DEPRECATION")
        startActivityForResult(PickActivity.tagIntent(this, tag), REQUEST_PICK)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_PICK || resultCode != RESULT_OK || data == null) return
        val heading = data.getIntExtra(PickActivity.RESULT_HEADING, -1)
        if (heading >= 0) {
            val title = rendered?.headings?.getOrNull(heading)?.text ?: return
            open(current?.path ?: return, title, null)
            return
        }
        data.getStringExtra(PickActivity.RESULT_PATH)?.let { open(it, null, null) }
    }

    private fun flash(message: String) {
        status.text = message
        status.visibility = View.VISIBLE
        status.removeCallbacks(clearStatus)
        status.postDelayed(clearStatus, 2500)
    }

    // --- Keys ---

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (menuSheet.handleKeyDown(keyCode, event)) return true
        val repeat = event.repeatCount > 0
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> scrollBy(-lineStep(), !repeat)
            KeyEvent.KEYCODE_DPAD_DOWN -> scrollBy(lineStep(), !repeat)
            KeyEvent.KEYCODE_DPAD_LEFT -> moveTarget(-1)
            KeyEvent.KEYCODE_DPAD_RIGHT -> moveTarget(1)
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER -> if (!repeat) activate()
            KeyEvent.KEYCODE_2 -> scrollBy(-pageStep(), !repeat)
            KeyEvent.KEYCODE_8 -> scrollBy(pageStep(), !repeat)
            KeyEvent.KEYCODE_1 -> scrollView.scrollTo(0, 0)
            KeyEvent.KEYCODE_7 -> scrollView.scrollTo(0, scrollView.getChildAt(0)?.height ?: 0)
            KeyEvent.KEYCODE_POUND -> if (!repeat) openContents()
            KeyEvent.KEYCODE_0 -> if (!repeat) openVault()
            KeyEvent.KEYCODE_STAR -> {
                starKey.onDown(event.repeatCount)
                return true
            }
            KeyEvent.KEYCODE_BACK -> if (!repeat) back()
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

    private fun updateHint() {
        hintBar.setText(
            when {
                (rendered?.targets?.getOrNull(selected)?.action as? Action.Toggle)?.fold?.isOpen == true -> "ok fold · ‹ › links · * menu · back"
                rendered?.targets?.getOrNull(selected)?.action is Action.Toggle -> "ok show · ‹ › links · * menu · back"
                selected >= 0 -> "ok open · ‹ › links · * menu · back"
                rendered?.targets?.isNotEmpty() == true -> "‹ › links · # contents · * menu · back"
                else -> "# contents · * menu · back"
            },
        )
    }

    private fun openContents() {
        val note = rendered ?: return
        if (note.headings.isEmpty()) {
            flash("This note has no headings")
            return
        }
        @Suppress("DEPRECATION")
        startActivityForResult(PickActivity.headingsIntent(this, note.headings.map { it.level }, note.headings.map { it.text }), REQUEST_PICK)
    }

    private fun openVault() {
        val folder = current?.path?.substringBeforeLast('/', "").orEmpty()
        startActivity(BrowseActivity.intentFor(this, folder).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP))
        finish()
    }

    private fun openMenu() {
        val path = current?.path ?: return
        val vault = VaultStore.vault
        val items = mutableListOf<MenuItem>()
        rendered?.targets?.getOrNull(selected)?.let { items += MenuItem("Open the selected link") { activate() } }
        val backlinks = vault?.backlinks?.get(path).orEmpty()
        items += MenuItem(if (backlinks.isEmpty()) "Linked from: no notes" else "Linked from (${backlinks.size})", enabled = backlinks.isNotEmpty()) {
            @Suppress("DEPRECATION")
            startActivityForResult(PickActivity.backlinksIntent(this, path), REQUEST_PICK)
        }
        val tags = vault?.notes?.get(path)?.tags.orEmpty()
        when (tags.size) {
            0 -> {}
            1 -> items += MenuItem("Notes tagged #${tags[0]}") { openTag(tags[0]) }
            else -> items += MenuItem("Tags of this note (${tags.size})") {
                @Suppress("DEPRECATION")
                startActivityForResult(PickActivity.noteTagsIntent(this, tags), REQUEST_PICK)
            }
        }
        if (rendered?.headings?.isNotEmpty() == true) items += MenuItem("Contents") { openContents() }
        val folds = rendered?.folds.orEmpty()
        if (folds.isNotEmpty()) {
            items += if (folds.any { !it.isOpen }) {
                MenuItem("Open all folded (${folds.count { !it.isOpen }})") { folds.forEach { it.set(true) } }
            } else {
                MenuItem("Fold all (${folds.size})") {
                    folds.forEach { it.set(false) }
                    select(-1)
                }
            }
        }
        items += MenuItem("Top of the note") { scrollView.scrollTo(0, 0) }
        items += MenuItem("Browse the vault") { openVault() }
        items += MenuItem("Reload") {
            current?.scrollY = scrollView.scrollY
            VaultStore.rescan(this)
            load()
        }
        items += MenuItem("Settings") { openNineSettings() }
        menuSheet.show(items)
    }

    companion object {
        private const val EXTRA_PATH = "path"
        private const val EXTRA_HEADING = "heading"
        private const val EXTRA_BLOCK = "block"
        private const val STATE_PATHS = "history_paths"
        private const val STATE_SCROLLS = "history_scrolls"
        private const val REQUEST_PICK = 1
        private const val MAX_EMBEDS = 20

        fun intentFor(context: Context, path: String, heading: String? = null): Intent =
            Intent(context, ReaderActivity::class.java).putExtra(EXTRA_PATH, path).putExtra(EXTRA_HEADING, heading)
    }
}
