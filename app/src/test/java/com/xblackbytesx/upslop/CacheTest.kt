// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop

import android.os.Looper
import com.xblackbytesx.upslop.data.ContentCache
import com.xblackbytesx.upslop.data.StoredAccount
import com.xblackbytesx.upslop.reddit.Feed
import com.xblackbytesx.upslop.reddit.Sort
import com.xblackbytesx.upslop.reddit.Wire
import com.xblackbytesx.upslop.ui.comments.PostViewModel
import com.xblackbytesx.upslop.ui.feed.FeedViewModel
import java.io.File
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.cancel
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Decision 29 by counting what reaches Reddit: a cached feed or thread
 * opens without a request while fresh, with one background request when
 * older, and keeps its posts when that request fails.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], application = android.app.Application::class)
class CacheTest {
    private val server = MockWebServer()
    private val requests = CopyOnWriteArrayList<String>()
    @Volatile private var failListings = false
    private lateinit var graph: AppGraph

    @Before fun start() {
        val fake = FakeReddit { server.url("/").toString().trimEnd('/') }
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val target = request.url.encodedPath + (request.url.encodedQuery?.let { "?$it" } ?: "")
                requests += target
                if (failListings && target.startsWith("/r/")) return MockResponse.Builder().code(503).body("{}").build()
                return fake.dispatch(request)
            }
        }
        server.start()
        val context = RuntimeEnvironment.getApplication()
        context.noBackupFilesDir.listFiles()?.forEach { it.deleteRecursively() }
        context.filesDir.listFiles()?.forEach { it.deleteRecursively() }
        File(context.cacheDir, "content").deleteRecursively()
        File(context.cacheDir, "accounts").deleteRecursively()
        val account = StoredAccount(id = "acct", clientId = "abcDEF123_-xyz", username = "tester", sealedRefresh = Base64.getEncoder().encodeToString("RT".toByteArray()))
        File(context.noBackupFilesDir, "account.json").writeText(Wire.json.encodeToString(StoredAccount.serializer(), account))
        graph = AppGraph(context, FakeCodec, apiBase = server.url("/").toString(), tokenUrl = server.url("/api/v1/access_token").toString(), retryDelays = listOf(1, 1, 1))
    }

    @After fun stop() {
        graph.scope.cancel()
        graph.http.dispatcher.executorService.shutdown()
        graph.http.dispatcher.executorService.awaitTermination(5, TimeUnit.SECONDS)
        server.close()
    }

    /** Runs the main looper until [done], for work that hops between threads. */
    private fun until(what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!done()) {
            // Moves the looper's clock too, so retry pauses on the main thread end (decision 30).
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(10))
            if (System.currentTimeMillis() > end) throw AssertionError("timed out waiting for $what")
            Thread.sleep(10)
        }
    }

    /** Lets background work settle, for "nothing else happened" checks. */
    private fun settle() = repeat(30) {
        shadowOf(Looper.getMainLooper()).idle()
        Thread.sleep(10)
    }

    private fun listings() = requests.count { it.startsWith("/r/") }

    private fun openHome(clock: () -> Long = System::currentTimeMillis): FeedViewModel {
        val vm = FeedViewModel(graph, Feed.Following, clock)
        until("home") { vm.state.value.posts.isNotEmpty() || vm.state.value.error != null }
        return vm
    }

    /** A finished cache file (not the temporary one it is written to first). */
    private fun written(folder: String) =
        File(com.xblackbytesx.upslop.data.Session.dir(RuntimeEnvironment.getApplication().cacheDir, "acct"), "content/$folder").listFiles()?.any { it.name.endsWith(".json.gz") } == true

    private fun cached() = written("feeds")

    @Test fun `home asks for a small first page without subreddit details, icons come from your list`() {
        val vm = openHome()
        assertTrue(vm.state.value.posts.isNotEmpty())
        val listing = requests.first { it.startsWith("/r/") }
        assertTrue(listing, listing.contains("limit=25"))
        assertFalse(listing, listing.contains("sr_detail"))
    }

    @Test fun `the front page is one listing request, with Best on offer`() {
        val vm = FeedViewModel(graph, Feed.FrontPage)
        until("front page") { vm.state.value.posts.isNotEmpty() || vm.state.value.error != null }
        assertEquals(null, vm.state.value.error)
        // Your subscription list may refresh beside it, for the feeds sheet; it is never waited for.
        val side = listOf("/api/v1/access_token", "/img/", "/subreddits/mine/", "/api/multi/mine")
        val reddit = requests.filterNot { r -> side.any { r.startsWith(it) } }
        assertEquals(reddit.toString(), 1, reddit.size)
        assertTrue(reddit[0], reddit[0].startsWith("/hot?"))
        assertTrue(reddit[0], reddit[0].contains("sr_detail=1"))
        assertTrue(Sort.BEST in vm.sorts)
        assertFalse(Sort.BEST in FeedViewModel(graph, Feed.Sub("pics")).sorts)
    }

    @Test fun `a fresh cached feed opens without asking Reddit`() {
        openHome()
        until("the cache write") { cached() }
        val before = listings()
        val again = openHome()
        settle()
        assertEquals(requests.toString(), before, listings())
        assertTrue(again.state.value.posts.isNotEmpty())
        assertFalse(again.state.value.loading)
    }

    @Test fun `an older cached feed shows at once and refreshes once in the background`() {
        val first = openHome().state.value.posts
        until("the cache write") { cached() }
        val before = listings()
        val later = { System.currentTimeMillis() + ContentCache.FRESH_MS + 60_000 }
        val vm = FeedViewModel(graph, Feed.Following, later)
        until("cached posts") { vm.state.value.posts.isNotEmpty() }
        assertEquals(first.map { it.name }, vm.state.value.posts.map { it.name })
        until("the background refresh") { listings() > before }
        settle()
        assertEquals(before + 1, listings())
    }

    @Test fun `a failed background refresh keeps the posts and says so once`() {
        openHome()
        until("the cache write") { cached() }
        failListings = true
        val vm = FeedViewModel(graph, Feed.Following) { System.currentTimeMillis() + ContentCache.FRESH_MS + 60_000 }
        until("the notice") { vm.state.value.notice != null }
        assertTrue(vm.state.value.posts.isNotEmpty())
        assertTrue(vm.state.value.notice!!, vm.state.value.notice!!.startsWith("Couldn't refresh"))
        assertEquals(null, vm.state.value.error)
    }

    @Test fun `fresh posts wait behind the pill while you read further down`() {
        openHome()
        until("the cache write") { cached() }
        val vm = FeedViewModel(graph, Feed.Following) { System.currentTimeMillis() + ContentCache.FRESH_MS + 60_000 }
        vm.setAtTop(false)
        val before = listings()
        until("cached posts") { vm.state.value.posts.isNotEmpty() }
        val shown = vm.state.value.posts
        until("the background refresh") { listings() > before }
        settle()
        // The list didn't move; the same posts came back, so there's nothing new to offer.
        assertEquals(shown.map { it.name }, vm.state.value.posts.map { it.name })
        assertFalse(vm.state.value.newPosts)
    }

    @Test fun `a fresh cached thread opens without asking Reddit`() {
        val first = PostViewModel(graph, "p1")
        until("comments") { first.state.value.rows.isNotEmpty() }
        until("the thread write") { written("threads") }
        val before = requests.count { it.startsWith("/comments/") }
        val again = PostViewModel(graph, "p1")
        until("cached comments") { again.state.value.rows.isNotEmpty() }
        settle()
        assertEquals(before, requests.count { it.startsWith("/comments/") })
        assertNotNull(again.state.value.post)
        assertEquals(first.state.value.rows.map { it.key }, again.state.value.rows.map { it.key })
    }
}
