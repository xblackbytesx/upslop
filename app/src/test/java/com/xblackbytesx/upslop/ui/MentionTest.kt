// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.ui

import com.xblackbytesx.upslop.ui.common.RedditLink
import com.xblackbytesx.upslop.ui.markdown.Inline
import com.xblackbytesx.upslop.ui.markdown.MarkdownParser
import com.xblackbytesx.upslop.ui.markdown.MdBlock
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Decision 35: u/name and r/name link like on Reddit, and profile links open the profile. */
class MentionTest {
    private fun inlines(md: String) = (MarkdownParser.parse(md).single() as MdBlock.Para).inlines

    @Test fun `mentions in text become links`() {
        val parts = inlines("thanks /u/sloppymcslopface and u/bob_2, see r/Android.")
        val links = parts.filterIsInstance<Inline.Link>()
        assertEquals(listOf("/u/sloppymcslopface", "/u/bob_2", "/r/Android"), links.map { it.url })
        assertEquals("/u/sloppymcslopface", (links[0].children.single() as Inline.Text).text)
        assertEquals("u/bob_2", (links[1].children.single() as Inline.Text).text)
    }

    @Test fun `paths, words and names inside a link are left alone`() {
        assertTrue(inlines("reddit.com/u/bob and menu/bar and r/pics/comments/x").none { it is Inline.Link })
        val link = inlines("[ask u/bob](https://example.com)").single() as Inline.Link
        assertEquals("https://example.com", link.url)
        assertTrue(link.children.none { it is Inline.Link })
    }

    @Test fun `profile links open the profile, multireddits still open the multi`() {
        assertEquals(RedditLink.ToUser("sloppymcslopface"), RedditLink.parse("/u/sloppymcslopface"))
        assertEquals(RedditLink.ToUser("bob"), RedditLink.parse("u/bob"))
        assertEquals(RedditLink.ToUser("bob-2"), RedditLink.parse("https://www.reddit.com/user/bob-2/"))
        assertTrue(RedditLink.parse("https://www.reddit.com/user/bob/m/cozy") is RedditLink.ToFeed)
    }
}
