// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop

import android.os.Looper
import androidx.lifecycle.ViewModelStore
import com.xblackbytesx.upslop.data.AuthState
import com.xblackbytesx.upslop.data.InboxNotifier
import com.xblackbytesx.upslop.data.Session
import com.xblackbytesx.upslop.data.StoredAccount
import com.xblackbytesx.upslop.data.StoredAccounts
import com.xblackbytesx.upslop.reddit.Feed
import com.xblackbytesx.upslop.reddit.InboxItem
import com.xblackbytesx.upslop.reddit.Wire
import com.xblackbytesx.upslop.ui.feed.FeedViewModel
import java.io.File
import java.time.Duration
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Decision 38: each account asks Reddit with its own token, keeps its own
 * files, and nothing of one is read while the other is shown. Decision 37's
 * move of 0.5.0's files into the account's folder.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], application = android.app.Application::class)
class AccountsTest {
    private val server = MockWebServer()
    private lateinit var reddit: FakeReddit
    private val graphs = ArrayList<AppGraph>()
    private var cleared = 0
    private val context get() = RuntimeEnvironment.getApplication()

    private val notifier = object : InboxNotifier {
        override fun show(fresh: List<InboxItem>, unread: Int) = Unit
        override fun clear() {
            cleared++
        }
    }

    @Before fun start() {
        reddit = FakeReddit { server.url("/").toString().trimEnd('/') }
        server.dispatcher = reddit
        server.start()
        context.noBackupFilesDir.listFiles()?.forEach { it.deleteRecursively() }
        context.cacheDir.listFiles()?.forEach { it.deleteRecursively() }
    }

    @After fun stop() {
        for (g in graphs) {
            g.scope.cancel()
            g.http.dispatcher.executorService.shutdown()
            g.http.dispatcher.executorService.awaitTermination(5, TimeUnit.SECONDS)
        }
        server.close()
    }

    private fun graph() = AppGraph(
        context, FakeCodec,
        apiBase = server.url("/").toString(), tokenUrl = server.url("/api/v1/access_token").toString(),
        retryDelays = listOf(1, 1, 1), notifier = notifier,
    ).also { graphs += it }

    private fun account(id: String, name: String) =
        StoredAccount(id, "abcDEF123_-xyz", username = name, sealedRefresh = Base64.getEncoder().encodeToString("RT-$name".toByteArray()))

    private fun twoAccounts() = File(context.noBackupFilesDir, "accounts.json").writeText(
        Wire.json.encodeToString(StoredAccounts.serializer(), StoredAccounts(listOf(account("a", "alice"), account("b", "bob")), active = "a")),
    )

    @Test fun `each account asks with its own token and keeps its own files`() {
        twoAccounts()
        val g = graph()
        val alice = g.session
        runBlocking { g.following.refresh() }
        assertTrue(reddit.bearers.toString(), reddit.bearers.contains("/subreddits/mine/subscriber AT-RT-alice"))
        assertTrue(File(Session.dir(context.noBackupFilesDir, "a"), "following.json").exists())

        g.switchTo("b")
        assertEquals(AuthState.SignedIn(g.auth.app!!, "bob", "b"), g.auth.state.value)
        val bob = g.session
        assertNotSame(alice, bob)
        // Nothing of alice's: bob's list was never fetched.
        assertEquals(0L, g.following.snapshot.value.fetchedAt)
        reddit.bearers.clear()
        runBlocking { g.following.refresh() }
        assertTrue(reddit.bearers.toString(), reddit.bearers.all { it.endsWith(" AT-RT-bob") })
        assertTrue(File(Session.dir(context.noBackupFilesDir, "b"), "following.json").exists())

        // A request alice started keeps alice's token, even after the switch.
        reddit.bearers.clear()
        runBlocking { alice.following.refresh() }
        assertTrue(reddit.bearers.toString(), reddit.bearers.all { it.endsWith(" AT-RT-alice") })

        // Back to alice: her session again, as kept on disk.
        g.switchTo("a")
        assertTrue(g.following.snapshot.value.fetchedAt > 0)
        assertSame(g.session, g.session)
    }

    @Test fun `signing an account out forgets its files and shows the other`() {
        twoAccounts()
        val g = graph()
        runBlocking { g.following.refresh() }
        g.switchTo("b")
        runBlocking { g.following.refresh() }
        val bobDir = Session.dir(context.noBackupFilesDir, "b")
        assertTrue(bobDir.exists())
        val before = cleared
        runBlocking { g.signOut() }
        assertFalse(bobDir.exists())
        assertTrue(Session.dir(context.noBackupFilesDir, "a").exists())
        assertEquals("a", g.auth.activeId)
        assertTrue(g.auth.state.value is AuthState.SignedIn)
        assertTrue("the notification of the account that left goes", cleared > before)
        assertEquals(listOf("alice"), g.auth.accounts.value.map { it.username })
    }

    @Test fun `the files of the one account of 0_5_0 move into its folder`() {
        val one = account("old", "tester")
        File(context.noBackupFilesDir, "account.json").writeText(Wire.json.encodeToString(StoredAccount.serializer(), one))
        File(context.noBackupFilesDir, "following.json").writeText("""{"subreddits":[{"name":"pics","title":"","iconUrl":null,"over18":false,"subscribers":1,"type":"public"}],"fetchedAt":5}""")
        File(context.noBackupFilesDir, "inbox.json").writeText("""{"names":[],"asked":true}""")
        File(context.cacheDir, "content/feeds").mkdirs()
        val g = graph()
        assertEquals("old", g.auth.activeId)
        assertEquals(listOf("pics"), g.following.snapshot.value.subreddits.map { it.name })
        assertTrue(g.inbox.askedForPermission)
        assertFalse(File(context.noBackupFilesDir, "following.json").exists())
        assertFalse(File(context.cacheDir, "content").exists())
    }

    private fun until(what: String, done: () -> Boolean) {
        val end = System.currentTimeMillis() + 10_000
        while (!done()) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10))
            if (System.currentTimeMillis() > end) throw AssertionError("timed out waiting for $what")
            Thread.sleep(10)
        }
    }

    private fun feedsOf(id: String) =
        File(Session.dir(context.cacheDir, id), "content/feeds").listFiles()?.count { it.name.endsWith(".json.gz") } ?: 0

    @Test fun `a feed left by a switch is saved with the account it came from`() {
        twoAccounts()
        val g = graph()
        val store = ViewModelStore()
        val vm = FeedViewModel(g, Feed.FrontPage)
        store.put("feed", vm)
        until("alice's feed") { vm.state.value.posts.isNotEmpty() }
        until("the first save") { feedsOf("a") == 1 }
        g.switchTo("b")
        // A vote or a scroll before the switch: the feed saves itself once more as it goes.
        store.clear()
        repeat(30) { shadowOf(Looper.getMainLooper()).idle(); Thread.sleep(10) }
        assertEquals("nothing of alice's in bob's cache", 0, feedsOf("b"))
    }

    @Test fun `nothing is written for an account after it signed out`() {
        twoAccounts()
        val g = graph()
        val alice = g.session
        runBlocking { g.signOut("a") }
        val late = alice.scope.launch { alice.following.refresh() }
        runBlocking { late.join() }
        assertTrue(late.isCancelled)
        assertFalse(Session.dir(context.noBackupFilesDir, "a").exists())
    }
}
