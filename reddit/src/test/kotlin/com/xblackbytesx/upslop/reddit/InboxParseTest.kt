// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.reddit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Decision 33: saved things, your overview and the inbox, as Reddit sends them. */
class InboxParseTest {
    private fun parse(s: String) = Wire.json.parseToJsonElement(s)

    private val savedComment = """{"kind":"t1","data":{"id":"c9","name":"t1_c9","author":"bob","body":"Good **point**",
        "score":42,"likes":true,"saved":true,"created_utc":1765000000.0,"subreddit":"Android",
        "link_id":"t3_p7","link_title":"Phones in 2026","permalink":"/r/Android/comments/p7/x/c9/"}}"""

    @Test fun `a user listing keeps posts and comments in order, each comment with its post`() {
        val page = Parse.userListing(parse(Fixtures.listing("t1_c9", Fixtures.post("p1"), savedComment, """{"kind":"t5","data":{}}""")))
        assertEquals(listOf("t3_p1", "t1_c9"), page.items.map { it.name })
        val c = (page.items[1] as UserItem.CommentItem).comment
        assertEquals("p7", c.postId)
        assertEquals("Phones in 2026", c.postTitle)
        assertEquals("Android", c.subreddit)
        assertEquals(Vote.UP, c.vote)
        assertTrue(c.saved)
        assertEquals("t1_c9", page.after)
    }

    @Test fun `inbox entries say what they are and where they lead`() {
        val json = """{"kind":"Listing","data":{"after":null,"children":[
            {"kind":"t1","data":{"id":"r1","name":"t1_r1","author":"carol","body":"Agreed","subject":"comment reply","type":"comment_reply",
              "context":"/r/pics/comments/abc12/a_lake/r1/?context=3","link_title":"A lake","subreddit":"pics","new":true,"created_utc":1765000100.0,"was_comment":true}},
            {"kind":"t1","data":{"id":"r2","name":"t1_r2","author":"dave","body":"Nice","subject":"post reply","type":"post_reply",
              "context":"/r/pics/comments/abc12/a_lake/r2/?context=3","link_title":"A lake","subreddit":"pics","new":false,"created_utc":1765000000.0}},
            {"kind":"t1","data":{"id":"r3","name":"t1_r3","author":"erin","body":"u/tester look","subject":"username mention",
              "context":"/r/aww/comments/zz9/cats/r3/?context=3","link_title":"Cats","subreddit":"aww","new":true,"created_utc":1765000000.0}},
            {"kind":"t4","data":{"id":"m1","name":"t4_m1","author":"frank","body":"Hi there","subject":"Hello","subreddit":null,"new":true,"created_utc":1765000000.0}},
            {"kind":"t4","data":{"id":"m2","name":"t4_m2","author":null,"body":"Welcome","subject":"From Reddit","new":false,"created_utc":1765000000.0}}
        ]}}"""
        val items = Parse.inbox(parse(json)).items
        assertEquals(
            listOf(InboxKind.COMMENT_REPLY, InboxKind.POST_REPLY, InboxKind.MENTION, InboxKind.MESSAGE, InboxKind.MESSAGE),
            items.map { it.kind },
        )
        val reply = items[0]
        assertEquals("abc12", reply.postId)
        assertEquals("r1", reply.commentId)
        assertEquals("A lake", reply.postTitle)
        assertTrue(reply.unread)
        assertFalse(items[1].unread)
        val message = items[3]
        assertNull(message.postId)
        assertEquals("Hello", message.subject)
        assertNull(message.subreddit)
        assertNull(items[4].author)
    }
}
