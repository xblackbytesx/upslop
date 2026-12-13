// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.ui

import androidx.compose.foundation.lazy.LazyListState
import com.xblackbytesx.upslop.reddit.CommentNode
import com.xblackbytesx.upslop.reddit.ImageRef
import com.xblackbytesx.upslop.reddit.InlineMedia
import com.xblackbytesx.upslop.reddit.Picture
import com.xblackbytesx.upslop.reddit.Vote
import com.xblackbytesx.upslop.ui.comments.CommentRow
import com.xblackbytesx.upslop.ui.comments.nextThread
import com.xblackbytesx.upslop.ui.comments.previousThread
import com.xblackbytesx.upslop.ui.markdown.Inline
import com.xblackbytesx.upslop.ui.markdown.MarkdownParser
import com.xblackbytesx.upslop.ui.markdown.MdBlock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Decisions 22 (pictures in comments) and 23 (the next-thread button). */
class CommentMediaAndJumpTest {
    private fun media(id: String, gif: Boolean = false, emote: Boolean = false) =
        InlineMedia(id, Picture(ImageRef("https://i.redd.it/$id.png", 600, 400), emptyList()), if (gif) "https://i.redd.it/$id.gif" else null, emote)

    private val known = mapOf(
        "abc1" to media("abc1"),
        "giphy|xyz|downsized" to media("giphy|xyz|downsized", gif = true),
        "emote|t5_1|9" to media("emote|t5_1|9", emote = true),
    )

    @Test fun `a gif splits its paragraph into text, the gif, text`() {
        val blocks = MarkdownParser.parse("before ![gif](giphy|xyz|downsized) after", known)
        assertEquals(3, blocks.size)
        assertEquals("before", ((blocks[0] as MdBlock.Para).inlines.single() as Inline.Text).text.trim())
        assertEquals("giphy|xyz|downsized", (blocks[1] as MdBlock.Picture).media.id)
        assertEquals("after", ((blocks[2] as MdBlock.Para).inlines.single() as Inline.Text).text.trim())
    }

    @Test fun `a bare preview link to a known upload becomes the picture, an unknown one stays text`() {
        val blocks = MarkdownParser.parse(
            "look\n\nhttps://preview.redd.it/abc1.png?width=640&format=png&auto=webp&s=x\n\nhttps://preview.redd.it/other.png?width=1",
            known,
        )
        assertEquals(3, blocks.size)
        assertEquals("abc1", (blocks[1] as MdBlock.Picture).media.id)
        assertTrue(blocks[2] is MdBlock.Para)
    }

    @Test fun `a link to a known upload shows the picture, an emote stays in the line`() {
        val linked = MarkdownParser.parse("[my cat](https://preview.redd.it/abc1.png?width=640)", known)
        assertEquals("abc1", (linked.single() as MdBlock.Picture).media.id)
        val emote = MarkdownParser.parse("nice ![img](emote|t5_1|9)", known).single() as MdBlock.Para
        assertTrue(emote.inlines.last() is Inline.Emote)
    }

    @Test fun `without media an image stays a link`() {
        val p = MarkdownParser.parse("![gif](giphy|xyz|downsized)").single() as MdBlock.Para
        assertTrue(p.inlines.single() is Inline.Link)
    }

    private fun row(name: String, depth: Int) = CommentRow.Item(
        CommentNode.Comment(name, name, "t3_p", "a", "", 1, false, Vote.NONE, false, 0, depth, false, false, null, false, null, emptyList()),
        emptyList(), collapsed = false, hidden = 0,
    )

    // List: 0 post, 1 sort row, then rows from index 2.
    private val rows = listOf(row("a", 0), row("a1", 1), row("a2", 2), row("b", 0), row("b1", 1), row("c", 0))

    @Test fun `next goes to the next top-level comment below the top of the screen`() {
        assertEquals(2, nextThread(LazyListState(0, 0), 2, rows))
        assertEquals(5, nextThread(LazyListState(2, 40), 2, rows))
        assertEquals(5, nextThread(LazyListState(3, 0), 2, rows))
        assertEquals(7, nextThread(LazyListState(5, 0), 2, rows))
        assertNull(nextThread(LazyListState(7, 0), 2, rows))
    }

    @Test fun `previous goes to the start of the thread you are in, then the one above, then the post`() {
        assertEquals(5, previousThread(LazyListState(6, 0), 2, rows))
        assertEquals(5, previousThread(LazyListState(5, 30), 2, rows))
        assertEquals(2, previousThread(LazyListState(5, 0), 2, rows))
        assertEquals(0, previousThread(LazyListState(2, 0), 2, rows))
        assertNull(previousThread(LazyListState(0, 0), 2, rows))
    }
}
