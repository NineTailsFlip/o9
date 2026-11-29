package dev.o9.read

import android.graphics.Color
import android.text.Editable
import android.text.Spannable
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.view.View
import android.widget.TextView
import dev.o9.md.LinkTarget
import life.furrer.nine.core.ui.Palette

/** What OK does on a selected target. */
sealed interface Action {
    data class Follow(val target: LinkTarget) : Action
    data class Tag(val name: String) : Action

    /** An embedded image or file, opened in the app Android picks (G9 for pictures). */
    data class OpenFile(val path: String) : Action

    /** A foldable callout's title: OK opens or closes it. */
    class Toggle(val fold: Fold) : Action
}

/** A foldable callout (`> [!question]-`): folded, only its title shows, as in Obsidian — so a
 *  "check yourself" answer stays hidden until asked for. The title starts with ▸ or ▾. */
class Fold(private val title: TextView, private val body: View, open: Boolean) {
    var isOpen: Boolean = open
        private set

    init {
        apply()
    }

    fun set(open: Boolean) {
        if (open == isOpen) return
        isOpen = open
        apply()
    }

    private fun apply() {
        body.visibility = if (isOpen) View.VISIBLE else View.GONE
        (title.text as? Editable)?.replace(0, 1, if (isOpen) "▾" else "▸")
    }
}

/** Something Left/Right can select on a note: a link or a tag in a run of text, or a whole view
 *  (an embedded image). Positions are in the note's content coordinates. */
abstract class Target(val action: Action) {
    abstract fun top(content: View): Int
    abstract fun bottom(content: View): Int
    abstract fun setSelected(selected: Boolean)

    /** False inside a folded callout: Left/Right skip it. */
    abstract fun isShown(): Boolean
}

/** The top of [view] within [content], through any containers between them. */
fun offsetIn(view: View, content: View): Int {
    var y = 0
    var v: View = view
    while (v !== content) {
        y += v.top
        v = v.parent as? View ?: break
    }
    return y
}

class TextTarget(private val view: TextView, private val start: Int, private val end: Int, action: Action) : Target(action) {
    override fun top(content: View): Int {
        val layout = view.layout ?: return offsetIn(view, content)
        return offsetIn(view, content) + view.paddingTop + layout.getLineTop(layout.getLineForOffset(start))
    }

    override fun bottom(content: View): Int {
        val layout = view.layout ?: return offsetIn(view, content) + view.height
        return offsetIn(view, content) + view.paddingTop + layout.getLineBottom(layout.getLineForOffset((end - 1).coerceAtLeast(start)))
    }

    override fun isShown(): Boolean = view.isShown

    override fun setSelected(selected: Boolean) {
        val text = view.text as? Spannable ?: return
        if (selected) {
            text.setSpan(SELECTED_BACKGROUND, start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            text.setSpan(SELECTED_FOREGROUND, start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        } else {
            text.removeSpan(SELECTED_BACKGROUND)
            text.removeSpan(SELECTED_FOREGROUND)
        }
    }

    private companion object {
        // One pair for the whole app: only one target is ever selected.
        val SELECTED_BACKGROUND = BackgroundColorSpan(Palette.WHITE)
        val SELECTED_FOREGROUND = ForegroundColorSpan(Color.BLACK)
    }
}

/** A whole view, framed in white while selected: its own padding is the frame. */
class ViewTarget(private val view: View, action: Action) : Target(action) {
    override fun top(content: View): Int = offsetIn(view, content)

    override fun bottom(content: View): Int = offsetIn(view, content) + view.height

    override fun isShown(): Boolean = view.isShown

    override fun setSelected(selected: Boolean) {
        view.setBackgroundColor(if (selected) Palette.WHITE else Color.TRANSPARENT)
    }
}
