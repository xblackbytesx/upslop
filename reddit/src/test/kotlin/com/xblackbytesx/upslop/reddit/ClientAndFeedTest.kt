// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.reddit

import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class ClientAndFeedTest {
    private lateinit var server: MockWebServer

    @Before fun start() { server = MockWebServer().apply { start() } }
    @After fun stop() { server.close() }

    private fun client(tokens: TokenSource = TokenSource { "T" }) =
        RedditClient(Wire.baseClient(), tokens, { "android:test:v1" }, base = server.url("/").toString())

    @Test fun `requests carry the bearer, the user agent and raw_json`() = runTest {
        server.enqueue(MockResponse.Builder().body(Fixtures.listing(null)).build())
        RedditApi(client()).posts("/r/pics", Sort.TOP, TimeRange.WEEK, after = "t3_a")
        val req = server.takeRequest()
        assertEquals("Bearer T", req.headers["Authorization"])
        assertEquals("android:test:v1", req.headers["User-Agent"])
        assertEquals("/r/pics/top", req.url.encodedPath)
        assertEquals("1", req.url.queryParameter("raw_json"))
        assertEquals("week", req.url.queryParameter("t"))
        assertEquals("t3_a", req.url.queryParameter("after"))
    }

    @Test fun `a 401 refreshes the token once, then asks to sign in`() = runTest {
        val forced = AtomicInteger()
        val c = client { force -> if (force) { forced.incrementAndGet(); "T2" } else "T1" }
        server.enqueue(MockResponse.Builder().code(401).build())
        server.enqueue(MockResponse.Builder().body("{}").build())
        c.get("/api/v1/me")
        assertEquals("Bearer T1", server.takeRequest().headers["Authorization"])
        assertEquals("Bearer T2", server.takeRequest().headers["Authorization"])
        server.enqueue(MockResponse.Builder().code(401).build())
        server.enqueue(MockResponse.Builder().code(401).build())
        try {
            c.get("/api/v1/me")
            fail()
        } catch (_: SignInRequired) {
        }
        assertEquals(2, forced.get())
    }

    @Test fun `redirects are not followed and read as not found`() = runTest {
        server.enqueue(MockResponse.Builder().code(302).addHeader("Location", "https://elsewhere.example/").build())
        try {
            client().get("/r/doesnotexist/hot")
            fail()
        } catch (e: RedditException) {
            assertEquals(404, e.status)
        }
        assertEquals(1, server.requestCount)
    }

    @Test fun `api errors inside a 200 are raised`() = runTest {
        server.enqueue(MockResponse.Builder().body("""{"json":{"errors":[["RATELIMIT","you are doing that too much","vote"]]}}""").build())
        try {
            client().post("/api/vote", mapOf("id" to "t3_a", "dir" to "1"))
            fail()
        } catch (e: RedditException) {
            assertEquals("you are doing that too much", e.message)
        }
        assertTrue(server.takeRequest().body!!.utf8().contains("dir=1"))
    }

    @Test fun `paths split long subscription lists`() {
        val names = (1..200).map { "sub$it" }
        val paths = MergedFeed.paths(names)
        assertEquals(3, paths.size)
        assertTrue(paths.all { it.length <= MergedFeed.MAX_PATH + 3 })
        assertEquals(names, paths.flatMap { it.removePrefix("/r/").split('+') })
        assertEquals(listOf("/r/a+b"), MergedFeed.paths(listOf("a", "b")))
    }

    @Test fun `merged new feed interleaves by time and keeps each listing's order`() = runTest {
        fun p(id: String, created: Long) = Parse.post(
            Wire.json.parseToJsonElement(Fixtures.post(id, created = created)).obj!!.obj("data")!!,
        )
        val a = listOf(p("a1", 100), p("a2", 80), p("a3", 10))
        val b = listOf(p("b1", 90), p("b2", 85), p("b3", 5))
        val pages = mapOf(
            "/r/a" to listOf(Page(a.take(2), "next"), Page(a.drop(2), null)),
            "/r/b" to listOf(Page(b, null)),
        )
        val calls = mutableMapOf<String, Int>()
        val feed = MergedFeed(listOf("/r/a", "/r/b"), Sort.NEW) { path, _ ->
            val i = calls.merge(path, 1, Int::plus)!! - 1
            pages.getValue(path)[i]
        }
        assertEquals(listOf("a1", "b1", "b2", "a2"), feed.next(4).map { it.id })
        assertEquals(listOf("a3", "b3"), feed.next(10).map { it.id })
        assertTrue(feed.exhausted)
        assertEquals(2, calls["/r/a"])
        assertEquals(1, calls["/r/b"])
    }

    /** Reddit fails a whole combined listing when one name in it is gone; [gone] names do that here. */
    private fun fakeReddit(gone: Set<String>, calls: MutableList<String>): suspend (String, String?) -> Page<Post> = { path, _ ->
        calls += path
        val names = MergedFeed.namesOf(path)!!
        if (names.any { it in gone }) throw RedditException(404, "Not found on Reddit.")
        Page(names.map { n -> Parse.post(Wire.json.parseToJsonElement(Fixtures.post("p_$n", sub = n)).obj!!.obj("data")!!) }, null)
    }

    @Test fun `a gone subreddit is skipped and the rest of home still loads`() = runTest {
        val names = (1..20).map { "sub$it" } + "u_deleted_account"
        val calls = mutableListOf<String>()
        val feed = MergedFeed(MergedFeed.paths(names.sorted()), Sort.NEW, fakeReddit(setOf("u_deleted_account", "sub7"), calls))
        val posts = feed.next(50)
        assertEquals(names.size - 2, posts.size)
        assertEquals(setOf("u_deleted_account", "sub7"), feed.skipped.toSet())
        // Halving finds each in about 2 * log2(names) requests, not one per subreddit:
        // 2 bad among 21 is at most 1 + 2 * 2 * 5 = 21 (here 15).
        assertTrue("${calls.size} calls", calls.size <= 21)
    }

    @Test fun `when every subreddit fails, home says so instead of showing nothing`() = runTest {
        val feed = MergedFeed(listOf("/r/a+b"), Sort.HOT, fakeReddit(setOf("a", "b"), mutableListOf()))
        try {
            feed.next()
            fail()
        } catch (e: RedditException) {
            assertEquals(404, e.status)
        }
    }

    @Test fun `one missing subreddit or multireddit keeps Reddit's own answer`() = runTest {
        for (path in listOf("/r/gone", "/user/bob/m/gone")) {
            val feed = MergedFeed(listOf(path), Sort.HOT) { _, _ -> throw RedditException(404, "Not found on Reddit.") }
            try {
                feed.next()
                fail(path)
            } catch (e: RedditException) {
                assertEquals("Not found on Reddit.", e.message)
            }
        }
    }

    @Test fun `rate limits and sign-in problems are never mistaken for a gone subreddit`() = runTest {
        for (error in listOf(RedditException(429, "slow down"), SignInRequired("again"), RedditException(503, "down"))) {
            val feed = MergedFeed(listOf("/r/a+b"), Sort.HOT) { _, _ -> throw error }
            try {
                feed.next()
                fail(error.message)
            } catch (e: RedditException) {
                assertEquals(error.message, e.message)
                assertTrue(feed.skipped.isEmpty())
            }
        }
    }

    @Test fun `hot score rises with score and with time`() {
        assertTrue(MergedFeed.hot(100, 1_765_000_000) > MergedFeed.hot(10, 1_765_000_000))
        assertTrue(MergedFeed.hot(10, 1_765_045_000) > MergedFeed.hot(10, 1_765_000_000))
        // 10x the score is worth 12.5 hours.
        assertEquals(MergedFeed.hot(100, 1_765_000_000), MergedFeed.hot(10, 1_765_045_000), 1e-9)
    }
}
