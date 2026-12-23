// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.reddit

import java.util.concurrent.TimeUnit
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import mockwebserver3.SocketEffect
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

/** Decision 30: retries, the rate limit, and home with one listing down. */
class ResilienceTest {
    private lateinit var server: MockWebServer
    private var now = 1_000_000L

    @Before fun start() { server = MockWebServer().apply { start() } }
    @After fun stop() { server.close() }

    private fun client(http: OkHttpClient = Wire.baseClient()) =
        RedditClient(http, { "T" }, { "android:test:v1" }, base = server.url("/").toString(), clock = { now }, retryDelays = listOf(1, 1, 1))

    private fun ok(body: String = "{}") = MockResponse.Builder().body(body).build()

    @Test fun `a 503 is tried again and the answer arrives`() = runTest {
        server.enqueue(MockResponse.Builder().code(503).build())
        server.enqueue(MockResponse.Builder().code(502).build())
        server.enqueue(ok())
        val c = client()
        c.get("/api/v1/me")
        assertEquals(3, server.requestCount)
        assertNull(c.waiting.value)
    }

    @Test fun `a timeout is tried again`() = runTest {
        val http = Wire.baseClient().newBuilder().readTimeout(200, TimeUnit.MILLISECONDS).build()
        server.enqueue(MockResponse.Builder().body("{}").bodyDelay(2, TimeUnit.SECONDS).headersDelay(2, TimeUnit.SECONDS).build())
        server.enqueue(ok())
        client(http).get("/api/v1/me")
        assertEquals(2, server.requestCount)
    }

    @Test fun `after four failures the error says so and nothing waits`() = runTest {
        repeat(4) { server.enqueue(MockResponse.Builder().code(503).build()) }
        val c = client()
        try {
            c.get("/api/v1/me")
            fail()
        } catch (e: RedditException) {
            assertEquals(503, e.status)
            assertEquals("Reddit is having trouble (HTTP 503).", e.message)
        }
        assertEquals(4, server.requestCount)
        assertNull(c.waiting.value)
    }

    @Test fun `not found, forbidden and slow down are never retried`() = runTest {
        for (code in listOf(404, 403, 429)) {
            server.enqueue(MockResponse.Builder().code(code).build())
            val before = server.requestCount
            try {
                client().get("/r/x/hot")
                fail()
            } catch (e: RedditException) {
                assertEquals(code, e.status)
            }
            assertEquals(before + 1, server.requestCount)
        }
    }

    @Test fun `votes are retried too, they set a state`() = runTest {
        server.enqueue(MockResponse.Builder().code(500).build())
        server.enqueue(ok())
        RedditApi(client()).vote("t3_a", Vote.UP)
        assertEquals(2, server.requestCount)
    }

    @Test fun `a spent budget with a long reset fails at once with the time`() = runTest {
        server.enqueue(MockResponse.Builder().body("{}").addHeader("x-ratelimit-remaining", "0").addHeader("x-ratelimit-reset", "240").build())
        val c = client()
        c.get("/api/v1/me")
        try {
            c.get("/api/v1/me")
            fail()
        } catch (e: RateLimited) {
            assertTrue(e.message, e.message!!.contains("4 minutes"))
        }
        assertEquals(1, server.requestCount)
        // Once the window has passed, calls go out again.
        now += 241_000
        server.enqueue(ok())
        c.get("/api/v1/me")
        assertEquals(2, server.requestCount)
    }

    @Test fun `a spent budget with a short reset is waited out`() = runTest {
        server.enqueue(MockResponse.Builder().body("{}").addHeader("x-ratelimit-remaining", "0").addHeader("x-ratelimit-reset", "5").build())
        server.enqueue(ok())
        val c = client()
        c.get("/api/v1/me")
        c.get("/api/v1/me")
        assertEquals(2, server.requestCount)
        assertNull(c.waiting.value)
    }

    @Test fun `a 429 makes the next calls wait instead of hammering`() = runTest {
        server.enqueue(MockResponse.Builder().code(429).addHeader("x-ratelimit-remaining", "0").addHeader("x-ratelimit-reset", "300").build())
        val c = client()
        try {
            c.get("/api/v1/me")
            fail()
        } catch (e: RedditException) {
            assertEquals(429, e.status)
        }
        try {
            c.get("/api/v1/me")
            fail()
        } catch (_: RateLimited) {
        }
        assertEquals(1, server.requestCount)
    }

    @Test fun `a token endpoint in trouble is tried again, and never says a comment may have been sent`() = runTest {
        var failures = 2
        fun client() = RedditClient(
            Wire.baseClient(), { if (failures-- > 0) throw RedditException(503, "down") else "T" }, { "ua" },
            base = server.url("/").toString(), clock = { now }, retryDelays = listOf(1, 1, 1),
        )
        server.enqueue(ok())
        client().get("/api/v1/me")
        assertEquals(1, server.requestCount)
        failures = 1
        try {
            client().post("/api/comment", mapOf("text" to "hi"), retry = false)
            fail()
        } catch (e: RedditException) {
            assertEquals("Reddit is having trouble (HTTP 503).", e.message)
        }
        assertEquals("nothing left the phone", 1, server.requestCount)
    }

    @Test fun `a new comment is not sent again when the connection breaks`() = runTest {
        // The first call leaves an open connection; OkHttp resends by itself when a reused one turns out broken.
        server.enqueue(ok())
        server.enqueue(MockResponse.Builder().onResponseStart(SocketEffect.CloseSocket()).build())
        server.enqueue(ok())
        val c = client()
        c.get("/api/v1/me")
        try {
            c.post("/api/comment", mapOf("text" to "hi"), retry = false)
            fail()
        } catch (_: RedditException) {
        }
        assertEquals(2, server.requestCount)
    }

    @Test fun `a call that succeeds or is left leaves the message of the others alone`() = runBlocking {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest) =
                if (request.url.encodedPath == "/fine") ok() else MockResponse.Builder().code(503).build()
        }
        val c = RedditClient(Wire.baseClient(), { "T" }, { "ua" }, base = server.url("/").toString(), clock = { now }, retryDelays = listOf(1_000_000))
        val stuck = launch { c.get("/down") }
        c.waiting.first { it != null }
        c.get("/fine")
        assertTrue(c.waiting.value is Waiting.Retrying)
        stuck.cancelAndJoin()
        assertNull(c.waiting.value)
    }

    private fun post(name: String, sub: String, created: Long) =
        Parse.post(Wire.json.parseToJsonElement(Fixtures.post(name, sub = sub)).obj!!.obj("data")!!).copy(created = created)

    @Test fun `home shows the listings that loaded when one is down, and retries it later`() = runTest {
        var bDown = true
        val calls = mutableListOf<String>()
        val feed = MergedFeed(listOf("/r/a", "/r/b"), Sort.NEW) { path, after ->
            calls += path
            when {
                path == "/r/b" && bDown -> throw RedditException(503, "Reddit is having trouble (HTTP 503).")
                path == "/r/a" && after == null -> Page(listOf(post("a1", "a", 100), post("a2", "a", 90)), "t3_a2")
                path == "/r/a" -> Page(emptyList(), null)
                else -> Page(listOf(post("b1", "b", 95)), null)
            }
        }
        val first = feed.next(5)
        assertEquals(listOf("t3_a1", "t3_a2"), first.map { it.name })
        assertTrue(feed.incomplete)
        assertFalse(feed.exhausted)
        // One failed try per next(), not a loop.
        assertEquals(1, calls.count { it == "/r/b" })
        bDown = false
        val more = feed.next(5)
        assertEquals(listOf("t3_b1"), more.map { it.name })
        assertFalse(feed.incomplete)
    }

    @Test fun `home with every listing down says why`() = runTest {
        val feed = MergedFeed(listOf("/r/a", "/r/b"), Sort.NEW) { _, _ -> throw RedditException(503, "down") }
        try {
            feed.next()
            fail()
        } catch (e: RedditException) {
            assertEquals("down", e.message)
        }
    }
}
