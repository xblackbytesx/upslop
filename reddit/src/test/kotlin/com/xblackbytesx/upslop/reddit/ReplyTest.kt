// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.reddit

import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

/** Decision 34: a reply is sent once, and Reddit's answer becomes a comment to show. */
class ReplyTest {
    private lateinit var server: MockWebServer

    @Before fun start() { server = MockWebServer().apply { start() } }
    @After fun stop() { server.close() }

    private fun api() = RedditApi(
        RedditClient(Wire.baseClient(), { "T" }, { "android:test:v1" }, base = server.url("/").toString(), retryDelays = listOf(1, 1, 1)),
    )

    private val made = """{"json":{"errors":[],"data":{"things":[{"kind":"t1","data":{"id":"new1","name":"t1_new1","parent_id":"t1_c1",
        "author":"tester","body":"Thanks **all**","score":1,"likes":true,"saved":false,"created_utc":1765000000.0,"depth":0}}]}}}"""

    @Test fun `a reply posts the thing and the text, and comes back as a comment`() = runTest {
        server.enqueue(MockResponse.Builder().body(made).build())
        val posted = api().reply("t1_c1", "Thanks **all**", op = "tester")
        val c = (posted as Posted.Comment).comment
        assertEquals("t1_new1", c.name)
        assertEquals("t1_c1", c.parentName)
        assertEquals(Vote.UP, c.vote)
        assertTrue(c.isSubmitter)
        val request = server.takeRequest()
        assertEquals("/api/comment", request.url.encodedPath)
        val body = java.net.URLDecoder.decode(request.body!!.utf8(), "UTF-8")
        assertTrue(body, body.contains("thing_id=t1_c1") && body.contains("text=Thanks **all**"))
    }

    @Test fun `a message reply comes back as a message`() = runTest {
        server.enqueue(MockResponse.Builder().body("""{"json":{"errors":[],"data":{"things":[{"kind":"t4","data":{"id":"m9","name":"t4_m9"}}]}}}""").build())
        assertEquals(Posted.Message("t4_m9"), api().reply("t4_m1", "Sure"))
    }

    @Test fun `a reply that fails on Reddit's side is not sent again, and says it may have gone through`() = runTest {
        repeat(4) { server.enqueue(MockResponse.Builder().code(503).build()) }
        try {
            api().reply("t1_c1", "Hello")
            fail()
        } catch (e: RedditException) {
            assertEquals(RedditClient.MAYBE_SENT, e.message)
        }
        assertEquals(1, server.requestCount)
    }

    @Test fun `an edit sends the new text and comes back as the comment`() = runTest {
        server.enqueue(MockResponse.Builder().body(made).build())
        val c = api().edit("t1_new1", "Thanks **all**")
        assertEquals("t1_new1", c.name)
        val request = server.takeRequest()
        assertEquals("/api/editusertext", request.url.encodedPath)
        assertTrue(java.net.URLDecoder.decode(request.body!!.utf8(), "UTF-8").contains("thing_id=t1_new1"))
    }

    @Test fun `delete names the thing, and is retried like a vote`() = runTest {
        server.enqueue(MockResponse.Builder().code(503).build())
        server.enqueue(MockResponse.Builder().body("{}").build())
        api().delete("t1_new1")
        assertEquals(2, server.requestCount)
        server.takeRequest()
        val request = server.takeRequest()
        assertEquals("/api/del", request.url.encodedPath)
        assertEquals("id=t1_new1", request.body!!.utf8())
    }

    @Test fun `a user's posts sort by parameter, and the profile reads karma and suspension`() = runTest {
        server.enqueue(MockResponse.Builder().body(Fixtures.listing(null, Fixtures.post("p1"))).build())
        server.enqueue(MockResponse.Builder().body("""{"kind":"t2","data":{"name":"bob","link_karma":10,"comment_karma":5,"created_utc":1420070400.0}}""").build())
        server.enqueue(MockResponse.Builder().body("""{"kind":"t2","data":{"name":"gone","is_suspended":true}}""").build())
        val a = api()
        assertEquals(1, a.userPosts("bob", Sort.TOP, TimeRange.ALL, null).items.size)
        val r = server.takeRequest()
        assertEquals("/user/bob/submitted", r.url.encodedPath)
        assertEquals("top", r.url.queryParameter("sort"))
        assertEquals("all", r.url.queryParameter("t"))
        val bob = a.profile("bob")
        assertEquals(15, bob.karma)
        assertEquals(1420070400L, bob.created)
        assertTrue(a.profile("gone").suspended)
    }

    @Test fun `Reddit's own refusal is shown as it says it`() = runTest {
        server.enqueue(MockResponse.Builder().body("""{"json":{"errors":[["RATELIMIT","you are doing that too much. try again in 5 minutes.","ratelimit"]]}}""").build())
        try {
            api().reply("t1_c1", "Hello")
            fail()
        } catch (e: RedditException) {
            assertEquals("you are doing that too much. try again in 5 minutes.", e.message)
        }
        assertEquals(1, server.requestCount)
    }
}
