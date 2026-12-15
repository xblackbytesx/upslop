// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.reddit

import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Decision 36: search and join subreddits, follow people, their posts in home. */
class FollowTest {
    private lateinit var server: MockWebServer

    @Before fun start() { server = MockWebServer().apply { start() } }
    @After fun stop() { server.close() }

    private fun api() = RedditApi(
        RedditClient(Wire.baseClient(), { "T" }, { "android:test:v1" }, base = server.url("/").toString(), retryDelays = listOf(1, 1, 1)),
    )

    private fun form(body: String) = java.net.URLDecoder.decode(body, "UTF-8")

    @Test fun `joining and following are one call, leaving names no extras, and both are retried`() = runTest {
        server.enqueue(MockResponse.Builder().code(503).build())
        server.enqueue(MockResponse.Builder().body("{}").build())
        server.enqueue(MockResponse.Builder().body("{}").build())
        val a = api()
        a.subscribe("u_bob", true)
        assertEquals(2, server.requestCount)
        server.takeRequest()
        val join = server.takeRequest()
        assertEquals("/api/subscribe", join.url.encodedPath)
        assertEquals("action=sub&sr_name=u_bob&skip_initial_defaults=true", form(join.body!!.utf8()))
        a.subscribe("pics", false)
        assertEquals("action=unsub&sr_name=pics", form(server.takeRequest().body!!.utf8()))
    }

    @Test fun `search asks for subreddits, with NSFW only when shown`() = runTest {
        val listing = """{"kind":"Listing","data":{"children":[{"kind":"t5","data":{"display_name":"itookapicture","title":"ITAP","subscribers":2400000}}]}}"""
        server.enqueue(MockResponse.Builder().body(listing).build())
        server.enqueue(MockResponse.Builder().body(listing).build())
        val a = api()
        val found = a.searchSubreddits("photo", nsfw = false)
        assertEquals("itookapicture", found.single().name)
        assertEquals(2_400_000L, found.single().subscribers)
        val r = server.takeRequest()
        assertEquals("/subreddits/search", r.url.encodedPath)
        assertEquals("photo", r.url.queryParameter("q"))
        assertEquals(null, r.url.queryParameter("include_over_18"))
        a.searchSubreddits("photo", nsfw = true)
        assertEquals("on", server.takeRequest().url.queryParameter("include_over_18"))
    }

    @Test fun `a person's posts sort by hot where profiles have no best`() = runTest {
        server.enqueue(MockResponse.Builder().body(Fixtures.listing(null, Fixtures.post("p1"))).build())
        api().userPosts("bob", Sort.BEST, TimeRange.DAY, null)
        assertEquals("hot", server.takeRequest().url.queryParameter("sort"))
    }

    @Test fun `followed people join the merged feed, and one whose account is gone is skipped`() = runTest {
        val asked = ArrayList<String>()
        val feed = MergedFeed(MergedFeed.paths(listOf("pics")) + listOf(MergedFeed.personPath("bob"), MergedFeed.personPath("gone")), Sort.NEW) { path, _ ->
            synchronized(asked) { asked += path }
            when (MergedFeed.personOf(path)) {
                "gone" -> throw RedditException(404, "Not found on Reddit.")
                "bob" -> Page(listOf(post("b1", 300)), null)
                else -> Page(listOf(post("s1", 200)), null)
            }
        }
        val posts = feed.next()
        assertEquals(listOf("t3_b1", "t3_s1"), posts.map { it.name })
        assertEquals(listOf("u_gone"), feed.skipped)
        assertTrue(asked.toString(), "/user/bob/submitted" in asked)
        assertEquals(false, feed.incomplete)
    }

    private fun post(id: String, created: Long): Post =
        Parse.postListing(Wire.json.parseToJsonElement(Fixtures.listing(null, Fixtures.post(id)))).items.single().copy(created = created)
}
