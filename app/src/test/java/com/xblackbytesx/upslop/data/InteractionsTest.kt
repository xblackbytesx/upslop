// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.data

import com.xblackbytesx.upslop.reddit.RedditApi
import com.xblackbytesx.upslop.reddit.RedditClient
import com.xblackbytesx.upslop.reddit.Vote
import com.xblackbytesx.upslop.reddit.Wire
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/** Decision 30: your vote outlives Reddit's lagging reads. */
class InteractionsTest {
    private lateinit var server: MockWebServer
    private val scope = CoroutineScope(SupervisorJob())
    private var now = 1_000_000L
    private lateinit var interactions: Interactions

    @Before fun start() {
        server = MockWebServer().apply { start() }
        val client = RedditClient(Wire.baseClient(), { "T" }, { "test" }, base = server.url("/").toString(), retryDelays = listOf(1, 1, 1))
        interactions = Interactions(RedditApi(client), scope) { now }
    }

    @After fun stop() {
        scope.cancel()
        server.close()
    }

    private fun voteAndSave() = runBlocking {
        server.enqueue(MockResponse.Builder().body("{}").build())
        server.enqueue(MockResponse.Builder().body("{}").build())
        interactions.vote("t3_a", Vote.NONE, Vote.UP)
        interactions.save("t3_a", true)
        interactions.settle()
    }

    @Test fun `a stale answer from Reddit does not undo your vote`() {
        voteAndSave()
        // Opening the post: Reddit's read hasn't caught up yet.
        now += 5_000
        interactions.reconcile(listOf(Seen("t3_a", Vote.NONE, saved = false)))
        assertEquals(Vote.UP, interactions.mark("t3_a").value.vote)
        assertEquals(true, interactions.mark("t3_a").value.saved)
    }

    @Test fun `once Reddit agrees the mark is dropped`() {
        voteAndSave()
        interactions.reconcile(listOf(Seen("t3_a", Vote.UP, saved = true)))
        assertNull(interactions.mark("t3_a").value.vote)
        assertNull(interactions.mark("t3_a").value.saved)
    }

    @Test fun `after the hold Reddit's answer wins`() {
        voteAndSave()
        now += Interactions.HOLD_MS + 1
        interactions.reconcile(listOf(Seen("t3_a", Vote.DOWN, saved = false)))
        assertNull(interactions.mark("t3_a").value.vote)
        assertNull(interactions.mark("t3_a").value.saved)
    }

    @Test fun `a vote that hits a passing failure is sent again, not undone`() = runBlocking {
        server.enqueue(MockResponse.Builder().code(503).build())
        server.enqueue(MockResponse.Builder().body("{}").build())
        interactions.vote("t3_b", Vote.NONE, Vote.UP)
        interactions.settle()
        assertEquals(2, server.requestCount)
        assertEquals(Vote.UP, interactions.mark("t3_b").value.vote)
    }
}
