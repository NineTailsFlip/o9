package dev.o9.read

import android.content.Context
import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StrikethroughSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.text.style.UnderlineSpan
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import dev.o9.md.Block
import dev.o9.md.Document
import dev.o9.md.Inline
import dev.o9.md.InlineParser
import dev.o9.md.LinkTarget
import dev.o9.md.ListItem
import dev.o9.md.Property
import dev.o9.md.Sections
import dev.o9.md.Style
import dev.o9.md.headingKey
import life.furrer.nine.core.ui.Dimens
import life.furrer.nine.core.ui.Palette
import life.furrer.nine.core.ui.dp

/** The reading view's colours: the suite's black and grays, with pastel accents for what can be
 *  selected, like the rest of the Nine apps' accents on true black. */
object Ink {
    const val TEXT = 0xFFD8D8D8.toInt()
    const val QUOTE = 0xFFB4B4B4.toInt()
    const val LINK = 0xFFB9A9F5.toInt()
    const val LINK_MISSING = 0xFF8C84AD.toInt()
    const val TAG = 0xFF9CC9E8.toInt()
    const val CODE_TEXT = 0xFFE8BBA6.toInt()
    const val CODE_BACKGROUND = 0xFF1C1C1C.toInt()
    const val BLOCK_BACKGROUND = 0xFF121212.toInt()
    const val HIGHLIGHT = 0xFF594D17.toInt()
}

private val IMAGE_EXTENSIONS = setOf("png", "jpg", "jpeg", "gif", "webp", "bmp", "heic", "heif", "avif")

fun isImagePath(path: String): Boolean = path.substringAfterLast('.', "").lowercase() in IMAGE_EXTENSIONS

class HeadingAnchor(val text: String, val level: Int, val view: View)

/** What [NoteRenderer] made of a note: the views, in one column, and what on them can be
 *  selected or jumped to. */
class RenderedNote(
    val content: LinearLayout,
    val targets: List<Target>,
    /** The note's own headings in order, for `[[#Heading]]` and the Contents list. */
    val headings: List<HeadingAnchor>,
    val blockIds: Map<String, View>,
    val folds: List<Fold>,
)

/** Builds a note's reading view from its [Document]: one column of plain Android views on
 *  black, nothing touchable. Links, tags and embedded images become [Target]s for the reader's
 *  Left/Right/OK.
 *
 *  [resolve] maps a link to a vault path (or null for a missing note), [embeds] holds the
 *  already-read notes that `![[Note]]` shows inline, one level deep, and [loadImage] fills an
 *  embedded picture in later. */
class NoteRenderer(
    private val context: Context,
    private val textSp: Int,
    private val showProperties: Boolean,
    /** Whether `[!kind]-` callouts start folded, as in Obsidian, or open. */
    private val foldCallouts: Boolean,
    private val resolve: (LinkTarget.Note) -> String?,
    private val embeds: Map<String, Document>,
    private val titleOf: (String) -> String,
    private val loadImage: (path: String, view: ImageView, maxWidthPx: Int) -> Unit,
) {
    private val targets = mutableListOf<Target>()
    private val headings = mutableListOf<HeadingAnchor>()
    private val blockIds = HashMap<String, View>()
    private val folds = mutableListOf<Fold>()
    private val side = context.dp(Dimens.SIDE_PADDING_DP)
    private val screenWidth = context.resources.displayMetrics.widthPixels

    private class Pending(val start: Int, val end: Int, val action: Action)

    /** Text drawn in a [color] at [sizeSp], or tables' "no line breaks". */
    private data class Tone(val color: Int, val sizeSp: Float, val inTable: Boolean = false)

    fun render(title: String, folder: String, document: Document): RenderedNote {
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(side, context.dp(8), side, context.dp(24))
        }
        if (folder.isNotEmpty()) {
            column.addView(
                TextView(context).apply {
                    text = folder
                    textSize = 11f
                    setTextColor(Palette.GRAY_MUTED)
                },
            )
        }
        column.addView(
            TextView(context).apply {
                text = title
                textSize = textSp + 7f
                setTextColor(Palette.WHITE)
                setTypeface(typeface, Typeface.BOLD)
            },
        )
        if (showProperties && document.properties.isNotEmpty()) column.addView(properties(document.properties), spaced(8))
        renderBlocks(column, document.blocks, Tone(Ink.TEXT, textSp.toFloat()), depth = 0)
        return RenderedNote(column, targets.toList(), headings.toList(), blockIds.toMap(), folds.toList())
    }

    private fun spaced(topDp: Int): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = context.dp(topDp) }

    private fun textView(tone: Tone): TextView = TextView(context).apply {
        textSize = tone.sizeSp
        setTextColor(tone.color)
        setLineSpacing(0f, 1.12f)
    }

    /** A TextView showing [sb], with its pending links turned into targets. */
    private fun addText(parent: LinearLayout, sb: SpannableStringBuilder, pending: List<Pending>, tone: Tone, topDp: Int, editable: Boolean = false): TextView {
        val view = textView(tone)
        view.setText(sb, if (editable) TextView.BufferType.EDITABLE else TextView.BufferType.SPANNABLE)
        for (p in pending) targets += TextTarget(view, p.start, p.end, p.action)
        parent.addView(view, spaced(topDp))
        return view
    }

    private fun renderBlocks(parent: LinearLayout, blocks: List<Block>, tone: Tone, depth: Int) {
        var lastView: View? = null
        blocks.forEachIndexed { index, block ->
            val top = if (index == 0) 2 else 8
            lastView = when (block) {
                is Block.Heading -> heading(parent, block, tone, depth, if (index == 0) 4 else 16)
                is Block.Paragraph -> paragraph(parent, block.inlines, tone, depth, top)?.also { v ->
                    block.blockId?.let { blockIds.putIfAbsent(it.lowercase(), v) }
                }
                is Block.Code -> code(parent, block, top)
                is Block.Quote -> container(parent, Palette.GRAY_FAINT, null, top) { renderBlocks(it, block.blocks, tone.copy(color = Ink.QUOTE), depth) }
                is Block.Callout -> callout(parent, block, tone, depth, top)
                is Block.ListBlock -> list(parent, block, tone, depth, top)
                is Block.Table -> table(parent, block, tone, top)
                Block.Rule -> View(context).apply { setBackgroundColor(Palette.DIVIDER) }.also {
                    parent.addView(it, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, context.dp(1)).apply { topMargin = context.dp(14); bottomMargin = context.dp(6) })
                }
                is Block.Anchor -> {
                    lastView?.let { blockIds.putIfAbsent(block.id.lowercase(), it) }
                    lastView
                }
            }
        }
    }

    private fun heading(parent: LinearLayout, block: Block.Heading, tone: Tone, depth: Int, topDp: Int): View {
        val extra = when (block.level) {
            1 -> 6f
            2 -> 4f
            3 -> 2f
            4 -> 1f
            else -> 0f
        }
        val sb = SpannableStringBuilder()
        val pending = mutableListOf<Pending>()
        append(sb, block.inlines, pending, tone)
        val view = addText(parent, sb, pending, tone.copy(color = Palette.WHITE, sizeSp = tone.sizeSp + extra), topDp)
        view.setTypeface(view.typeface, Typeface.BOLD)
        if (block.level >= 5) view.setTextColor(Palette.GRAY_DIM)
        if (depth == 0) headings += HeadingAnchor(block.text, block.level, view)
        return view
    }

    /** A paragraph, split around the embeds in it: each image or embedded note sits on its own,
     *  between the runs of text before and after it. */
    private fun paragraph(parent: LinearLayout, inlines: List<Inline>, tone: Tone, depth: Int, topDp: Int): View? {
        var first: View? = null
        var run = mutableListOf<Inline>()
        var top = topDp
        fun flush() {
            val trimmed = run.dropWhile { it == Inline.LineBreak || (it is Inline.Text && it.text.isBlank()) }
                .dropLastWhile { it == Inline.LineBreak || (it is Inline.Text && it.text.isBlank()) }
            run = mutableListOf()
            if (trimmed.isEmpty()) return
            val sb = SpannableStringBuilder()
            val pending = mutableListOf<Pending>()
            append(sb, trimmed, pending, tone)
            val view = addText(parent, sb, pending, tone, top)
            top = 4
            if (first == null) first = view
        }
        for (inline in inlines) {
            if (inline is Inline.Embed && embedsAsBlock(inline)) {
                flush()
                val view = embed(parent, inline, tone, depth, top)
                top = 4
                if (first == null) first = view
            } else {
                run += inline
            }
        }
        flush()
        return first
    }

    private fun embedsAsBlock(embed: Inline.Embed): Boolean = embed.target is LinkTarget.Note

    private fun embed(parent: LinearLayout, embed: Inline.Embed, tone: Tone, depth: Int, topDp: Int): View {
        val target = embed.target as LinkTarget.Note
        val path = resolve(target)
        if (path == null) return linkLine(parent, "⧉ ${embed.alt}", Action.Follow(target), Ink.LINK_MISSING, tone, topDp)
        if (isImagePath(path)) {
            val requested = embed.size?.substringBefore('x')?.toIntOrNull()?.let { context.dp(it) }
            val maxWidth = (screenWidth - 2 * side).let { if (requested != null) minOf(it, requested) else it }
            val image = ImageView(context).apply {
                adjustViewBounds = true
                scaleType = ImageView.ScaleType.FIT_START
                val pad = context.dp(2)
                setPadding(pad, pad, pad, pad)
                minimumHeight = context.dp(24)
                contentDescription = embed.alt
            }
            parent.addView(image, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = context.dp(topDp) })
            loadImage(path, image, maxWidth)
            targets += ViewTarget(image, Action.OpenFile(path))
            return image
        }
        if (!path.endsWith(".md", ignoreCase = true)) {
            return linkLine(parent, "⧉ ${path.substringAfterLast('/')}", Action.OpenFile(path), Ink.LINK, tone, topDp)
        }
        val document = embeds[path]
        val title = titleOf(path) + (target.heading?.let { " > $it" } ?: target.block?.let { " > ^$it" } ?: "")
        if (document == null || depth >= 1) return linkLine(parent, "⧉ $title", Action.Follow(target), Ink.LINK, tone, topDp)
        val blocks = when {
            target.heading != null -> Sections.section(document, target.heading)
            target.block != null -> Sections.block(document, target.block)
            else -> document.blocks
        } ?: return linkLine(parent, "⧉ $title", Action.Follow(target), Ink.LINK_MISSING, tone, topDp)
        return container(parent, Ink.LINK, Ink.BLOCK_BACKGROUND, topDp) { column ->
            linkLine(column, "⧉ $title", Action.Follow(target), Ink.LINK, tone.copy(sizeSp = tone.sizeSp - 2), 0)
            renderBlocks(column, blocks, tone, depth + 1)
        }
    }

    private fun linkLine(parent: LinearLayout, label: String, action: Action, color: Int, tone: Tone, topDp: Int): View {
        val sb = SpannableStringBuilder(label)
        sb.setSpan(ForegroundColorSpan(color), 0, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        sb.setSpan(UnderlineSpan(), 0, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        return addText(parent, sb, listOf(Pending(0, sb.length, action)), tone, topDp)
    }

    /** A bar down the left of [build]'s blocks: quotes, callouts, embedded notes. */
    private fun container(parent: LinearLayout, barColor: Int, background: Int?, topDp: Int, build: (LinearLayout) -> Unit): View {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            background?.let { setBackgroundColor(it) }
        }
        row.addView(View(context).apply { setBackgroundColor(barColor) }, LinearLayout.LayoutParams(context.dp(3), ViewGroup.LayoutParams.MATCH_PARENT))
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(context.dp(10), context.dp(4), context.dp(6), context.dp(6))
        }
        row.addView(column, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        build(column)
        parent.addView(row, spaced(topDp))
        return row
    }

    private fun callout(parent: LinearLayout, block: Block.Callout, tone: Tone, depth: Int, topDp: Int): View {
        val (color, icon) = calloutStyle(block.kind)
        return container(parent, color, (color and 0x00FFFFFF) or 0x1F000000, topDp) { column ->
            val foldable = block.fold != null && block.blocks.isNotEmpty()
            // A foldable title starts with its ▸/▾, which Fold swaps in place.
            val sb = SpannableStringBuilder(if (foldable) "▸ $icon " else "$icon ")
            val pending = mutableListOf<Pending>()
            append(sb, block.title, pending, tone)
            val foldTarget = targets.size
            val title = addText(column, sb, pending, tone.copy(color = color), 0, editable = foldable)
            title.setTypeface(title.typeface, Typeface.BOLD)
            val body = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
            column.addView(body)
            renderBlocks(body, block.blocks, tone, depth)
            if (foldable) {
                val fold = Fold(title, body, open = block.fold == '+' || !foldCallouts)
                folds += fold
                targets.add(foldTarget, TextTarget(title, 0, sb.length, Action.Toggle(fold)))
            }
        }
    }

    private fun list(parent: LinearLayout, block: Block.ListBlock, tone: Tone, depth: Int, topDp: Int): View {
        val column = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        block.items.forEachIndexed { index, item -> listItem(column, item, tone, depth, if (index == 0) 0 else 3) }
        parent.addView(column, spaced(topDp))
        return column
    }

    private fun listItem(parent: LinearLayout, item: ListItem, tone: Tone, depth: Int, topDp: Int) {
        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val done = item.task != null && item.task != ' '
        val marker = when (item.task) {
            null -> item.marker
            ' ' -> "☐"
            'x', 'X' -> "☑"
            else -> "[${item.task}]"
        }
        val markerView = textView(tone.copy(color = if (item.task != null && !done) Palette.WHITE else Palette.GRAY_DIM)).apply {
            text = marker
            setPadding(0, 0, context.dp(6), 0)
            minWidth = context.dp(14)
        }
        row.addView(markerView, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = context.dp(2) })
        val content = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        row.addView(content, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        renderBlocks(content, item.blocks, if (done) tone.copy(color = Palette.GRAY_DIM) else tone, depth)
        parent.addView(row, spaced(topDp))
    }

    private fun code(parent: LinearLayout, block: Block.Code, topDp: Int): View {
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ink.CODE_BACKGROUND)
            setPadding(context.dp(8), context.dp(6), context.dp(8), context.dp(8))
        }
        if (block.language.isNotEmpty()) {
            column.addView(
                TextView(context).apply {
                    text = block.language
                    textSize = 10f
                    setTextColor(Palette.GRAY_MUTED)
                },
            )
        }
        column.addView(
            TextView(context).apply {
                text = block.code
                textSize = textSp - 3f
                typeface = Typeface.MONOSPACE
                setTextColor(0xFFCFCFCF.toInt())
                setLineSpacing(0f, 1.05f)
            },
        )
        parent.addView(column, spaced(topDp))
        return column
    }

    /** A grid when it fits the screen in a monospace font, otherwise one record per row
     *  ("Header: value" lines) — never a table wider than the screen, which no key could scroll. */
    private fun table(parent: LinearLayout, block: Block.Table, tone: Tone, topDp: Int): View {
        val cellTone = tone.copy(sizeSp = tone.sizeSp - 2, inTable = true)
        val probe = textView(cellTone)
        val charWidth = probe.paint.measureText("M")
        val monospace = probe.paint.measureText("i") == charWidth
        val columns = block.header.size
        val headerPlain = block.header.map { cellPlain(it, cellTone) }
        val widths = IntArray(columns) { c -> maxOf(headerPlain[c].length, block.rows.maxOfOrNull { cellPlain(it.getOrElse(c) { emptyList() }, cellTone).length } ?: 0) }
        val available = ((screenWidth - 2 * side) / charWidth).toInt()
        val sb = SpannableStringBuilder()
        val pending = mutableListOf<Pending>()
        if (monospace && widths.sum() + 3 * (columns - 1) <= available) {
            fun row(cells: List<List<Inline>>, bold: Boolean) {
                for (c in 0 until columns) {
                    if (c > 0) sb.append(" │ ")
                    val start = sb.length
                    append(sb, cells.getOrElse(c) { emptyList() }, pending, cellTone)
                    if (bold) sb.setSpan(StyleSpan(Typeface.BOLD), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    if (c < columns - 1) repeat(widths[c] - (sb.length - start)) { sb.append(' ') }
                }
            }
            row(block.header, bold = true)
            sb.append('\n')
            val ruleStart = sb.length
            sb.append(widths.joinToString("─┼─") { "─".repeat(it) })
            sb.setSpan(ForegroundColorSpan(Palette.GRAY_FAINT), ruleStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            for (r in block.rows) {
                sb.append('\n')
                row(r, bold = false)
            }
            val view = addText(parent, sb, pending, cellTone, topDp)
            view.setHorizontallyScrolling(false)
            return view
        }
        block.rows.forEachIndexed { index, r ->
            if (index > 0) sb.append("\n\n")
            for (c in 0 until columns) {
                if (c > 0) sb.append('\n')
                val start = sb.length
                sb.append(headerPlain[c].ifEmpty { "${c + 1}" }).append(": ")
                sb.setSpan(ForegroundColorSpan(Palette.GRAY_DIM), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                append(sb, r.getOrElse(c) { emptyList() }, pending, cellTone)
            }
        }
        return container(parent, Palette.DIVIDER, null, topDp) { addText(it, sb, pending, cellTone, 0) }
    }

    private fun cellPlain(cell: List<Inline>, tone: Tone): String {
        val sb = SpannableStringBuilder()
        append(sb, cell, mutableListOf(), tone)
        return sb.toString()
    }

    /** The frontmatter, compactly: one dim line per property, tags as tags, links as links. */
    private fun properties(properties: List<Property>): View {
        val tone = Tone(Palette.GRAY_DIM, textSp - 3f)
        val sb = SpannableStringBuilder()
        val pending = mutableListOf<Pending>()
        properties.forEachIndexed { index, p ->
            if (index > 0) sb.append('\n')
            val keyStart = sb.length
            sb.append(p.key).append(": ")
            sb.setSpan(ForegroundColorSpan(Palette.GRAY_MUTED), keyStart, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            val isTags = p.key.equals("tags", true) || p.key.equals("tag", true)
            val values = if (isTags) dev.o9.md.Frontmatter.tags(listOf(p)).map { "#$it" } else p.values
            values.forEachIndexed { i, v ->
                if (i > 0) sb.append(if (isTags) " " else ", ")
                append(sb, InlineParser.parse(v), pending, tone)
            }
        }
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Ink.BLOCK_BACKGROUND)
            setPadding(context.dp(8), context.dp(4), context.dp(8), context.dp(6))
        }
        addText(column, sb, pending, tone, 0)
        return column
    }

    private fun append(sb: SpannableStringBuilder, inlines: List<Inline>, pending: MutableList<Pending>, tone: Tone) {
        for (inline in inlines) {
            when (inline) {
                is Inline.Text -> sb.append(inline.text)
                is Inline.Styled -> {
                    val start = sb.length
                    append(sb, inline.children, pending, tone)
                    val span: Any = when (inline.style) {
                        Style.BOLD -> StyleSpan(Typeface.BOLD)
                        Style.ITALIC -> StyleSpan(Typeface.ITALIC)
                        Style.STRIKE -> StrikethroughSpan()
                        Style.HIGHLIGHT -> BackgroundColorSpan(Ink.HIGHLIGHT)
                    }
                    sb.setSpan(span, start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    if (inline.style == Style.BOLD) sb.setSpan(ForegroundColorSpan(brighter(tone.color)), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    if (inline.style == Style.HIGHLIGHT) sb.setSpan(ForegroundColorSpan(Palette.WHITE), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                is Inline.Code -> {
                    val start = sb.length
                    sb.append(inline.text)
                    sb.setSpan(BackgroundColorSpan(Ink.CODE_BACKGROUND), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    sb.setSpan(ForegroundColorSpan(Ink.CODE_TEXT), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    sb.setSpan(TypefaceSpan("monospace"), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                is Inline.Link -> {
                    val start = sb.length
                    append(sb, inline.children, pending, tone)
                    if (sb.length == start) sb.append((inline.target as? LinkTarget.Url)?.url ?: "link")
                    val missing = (inline.target as? LinkTarget.Note)?.let { resolve(it) == null } ?: false
                    link(sb, start, if (missing) Ink.LINK_MISSING else Ink.LINK, pending, Action.Follow(inline.target))
                }
                is Inline.Tag -> {
                    val start = sb.length
                    sb.append('#').append(inline.name)
                    sb.setSpan(ForegroundColorSpan(Ink.TAG), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    pending += Pending(start, sb.length, Action.Tag(inline.name))
                }
                is Inline.Embed -> {
                    // Inline here only where it can't stand on its own (a table cell) or is a web image.
                    val start = sb.length
                    sb.append("⧉ ").append(inline.alt.ifEmpty { (inline.target as? LinkTarget.Url)?.url ?: "embed" })
                    val target = inline.target
                    val action = if (target is LinkTarget.Note) resolve(target)?.takeIf { !it.endsWith(".md", true) }?.let { Action.OpenFile(it) } ?: Action.Follow(target) else Action.Follow(target)
                    link(sb, start, Ink.LINK, pending, action)
                }
                is Inline.FootnoteRef -> {
                    val start = sb.length
                    sb.append('[').append(inline.id).append(']')
                    sb.setSpan(RelativeSizeSpan(0.75f), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                    sb.setSpan(ForegroundColorSpan(Palette.GRAY_DIM), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                }
                Inline.LineBreak -> sb.append(if (tone.inTable) ' ' else '\n')
            }
        }
    }

    private fun link(sb: SpannableStringBuilder, start: Int, color: Int, pending: MutableList<Pending>, action: Action) {
        if (sb.length == start) return
        sb.setSpan(ForegroundColorSpan(color), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        sb.setSpan(UnderlineSpan(), start, sb.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        pending += Pending(start, sb.length, action)
    }

    private fun brighter(color: Int): Int = if (color == Ink.TEXT || color == Ink.QUOTE) Palette.WHITE else color

    companion object {
        /** Obsidian's callout types and their aliases, each with a pastel colour and a glyph the
         *  phone's fonts have. Unknown types look like a note. */
        fun calloutStyle(kind: String): Pair<Int, String> = when (kind) {
            "abstract", "summary", "tldr" -> 0xFF8ED8D8.toInt() to "≡"
            "info" -> 0xFF8AB4F8.toInt() to "ℹ"
            "todo" -> 0xFF8AB4F8.toInt() to "☐"
            "tip", "hint", "important" -> 0xFF8ED8C0.toInt() to "✦"
            "success", "check", "done" -> 0xFF89E1A7.toInt() to "✓"
            "question", "help", "faq" -> 0xFFE8CF8A.toInt() to "?"
            "warning", "caution", "attention" -> 0xFFF0B27A.toInt() to "⚠"
            "failure", "fail", "missing" -> 0xFFE89A9A.toInt() to "✗"
            "danger", "error" -> 0xFFE88A8A.toInt() to "⚡"
            "bug" -> 0xFFE89A9A.toInt() to "✗"
            "example" -> 0xFFC5A8F0.toInt() to "≡"
            "quote", "cite" -> 0xFFB4B4B4.toInt() to "❝"
            else -> 0xFF8AB4F8.toInt() to "✎"
        }

        fun headingMatches(text: String, wanted: String): Boolean = headingKey(text) == headingKey(wanted)
    }
}
