package dev.o9.browse

import android.content.Context
import android.graphics.Color
import android.graphics.Paint
import android.text.TextUtils
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import life.furrer.nine.core.ui.Dimens
import life.furrer.nine.core.ui.Palette
import life.furrer.nine.core.ui.dp

/** One row of a list: a title, and under it a dim line (a folder, a count, where the search
 *  matched). Selected, the title is white and underlined, as everywhere in the suite. */
data class Row(val title: String, val meta: String, val kind: Kind, val value: String, val index: Int = -1, val indent: Int = 0) {
    enum class Kind { FOLDER, NOTE, TAG, HEADING, PARENT }
}

const val ROW_HEIGHT_DP = 50
private const val INDENT_DP = 14

class RowView(context: Context) : LinearLayout(context) {
    private val title = TextView(context)
    private val meta = TextView(context)
    private var bound: Row? = null
    private var boundSelected = false

    init {
        orientation = VERTICAL
        gravity = Gravity.CENTER_VERTICAL
        val side = context.dp(Dimens.SIDE_PADDING_DP)
        setPadding(side, 0, side, 0)
        title.apply {
            textSize = 16f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        meta.apply {
            textSize = 12f
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setTextColor(Palette.GRAY_MUTED)
        }
        addView(title, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        addView(meta, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    fun bind(row: Row, selected: Boolean) {
        if (row == bound && selected == boundSelected) return
        title.text = when (row.kind) {
            Row.Kind.FOLDER -> "${row.title}/"
            Row.Kind.TAG -> "#${row.title}"
            else -> row.title
        }
        // Indented by padding, not spaces, so the selection's underline starts at the text.
        title.setPadding(context.dp(INDENT_DP) * row.indent, 0, 0, 0)
        meta.text = row.meta
        meta.visibility = if (row.meta.isEmpty()) GONE else VISIBLE
        title.setTextColor(if (selected) Color.WHITE else Palette.GRAY_DIM)
        title.paintFlags = if (selected) title.paintFlags or Paint.UNDERLINE_TEXT_FLAG else title.paintFlags and Paint.UNDERLINE_TEXT_FLAG.inv()
        bound = row
        boundSelected = selected
    }
}

fun notesCount(n: Int): String = if (n == 1) "1 note" else "$n notes"
