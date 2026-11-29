package dev.o9.md

/** The parts of a note an embed or a link can name: `#Heading` and `#^block`. */
object Sections {

    /** The heading matching [heading] and everything under it, up to the next heading of the same
     *  or a higher level; null when the note has no such heading. */
    fun section(document: Document, heading: String): List<Block>? {
        val key = headingKey(heading)
        val blocks = document.blocks
        val start = blocks.indexOfFirst { it is Block.Heading && headingKey(it.text) == key }
        if (start < 0) return null
        val level = (blocks[start] as Block.Heading).level
        var end = start + 1
        while (end < blocks.size) {
            val b = blocks[end]
            if (b is Block.Heading && b.level <= level) break
            end++
        }
        return blocks.subList(start, end)
    }

    /** The block carrying `^id`: a paragraph or list item with it at its end, or the block just
     *  above a `^id` line of its own. */
    fun block(document: Document, id: String): List<Block>? = findBlock(document.blocks, id)

    private fun findBlock(blocks: List<Block>, id: String): List<Block>? {
        blocks.forEachIndexed { index, block ->
            when (block) {
                is Block.Paragraph -> if (block.blockId.equals(id, ignoreCase = true)) return listOf(block)
                is Block.Anchor -> if (block.id.equals(id, ignoreCase = true)) return blocks.getOrNull(index - 1)?.let { listOf(it) }
                is Block.ListBlock -> for (item in block.items) {
                    findBlock(item.blocks, id)?.let { found ->
                        // A list item's id names the whole item, its sub-items included.
                        return if (found.firstOrNull() === item.blocks.firstOrNull()) listOf(Block.ListBlock(block.ordered, listOf(item))) else found
                    }
                }
                is Block.Quote -> findBlock(block.blocks, id)?.let { return it }
                is Block.Callout -> findBlock(block.blocks, id)?.let { return it }
                else -> {}
            }
        }
        return null
    }

    /** Every heading, in order, for the Contents list. */
    fun headings(document: Document): List<Block.Heading> = document.blocks.filterIsInstance<Block.Heading>()
}
