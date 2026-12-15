// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop

import android.os.Looper
import com.xblackbytesx.upslop.data.InboxNotifier
import com.xblackbytesx.upslop.data.StoredAccount
import com.xblackbytesx.upslop.notify.SystemInboxNotifier
import com.xblackbytesx.upslop.reddit.InboxItem
import com.xblackbytesx.upslop.reddit.InboxKind
import com.xblackbytesx.upslop.reddit.Wire
import com.xblackbytesx.upslop.ui.comments.CommentRow
import com.xblackbytesx.upslop.ui.comments.PostViewModel
import com.xblackbytesx.upslop.ui.markdown.Inline
import com.xblackbytesx.upslop.ui.markdown.MdBlock
import java.io.File
import java.util.Base64
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Decision 33: the inbox check announces each entry once, marks read, and
 * replies open at the reply. Decision 34: your reply shows in its thread
 * at once and stays through a refresh that doesn't have it yet.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], application = android.app.Application::class)
class InboxTest {
    private val server = MockWebServer()
    private lateinit var reddit: FakeReddit
    private lateinit var graph: AppGraph
    private val shown = CopyOnWriteArrayList<List<String>>()
    private var cleared = 0

    private val recorder = object : InboxNotifier {
        override fun show(fresh: List<InboxItem>, unread: Int) {
            shown += fresh.map { it.name }
        }

        override fun clear() {
            cleared++
        }
    }

    @Before fun start() {
        reddit = FakeReddit { server.url("/").toString().trimEnd('/') }
        server.dispatcher = reddit
        server.start()
        val context = RuntimeEnvironment.getApplication()
        context.noBackupFilesDir.listFiles()?.forEach { it.deleteRecursively() }
        context.filesDir.listFiles()?.forEach { it.deleteRecursively() }
        File(context.cacheDir, "content").deleteRecursively()
        val account = StoredAccount(id = "acct", clientId = "abcDEF123_-xyz", username = "tester", sealedRefresh = Base64.getEncoder().encodeToString("RT".toByteArray()))
        File(context.noBackupFilesDir, "account.json").writeText(Wire.json.encodeToString(StoredAccount.serializer(), account))
        graph = AppGraph(
            context, FakeCodec,
            apiBase = server.url("/").toString(), tokenUrl = server.url("/api/v1/access_token").toString(),
            retryDelays = listOf(1, 1, 1), notifier = recorder,
        )
    }

    @After fun stop() {
        graph.scope.cancel()
        graph.http.dispatcher.executorService.shutdown()
        graph.http.dispatcher.executorService.awaitTermination(5, TimeUnit.SECONDS)
        server.close()
    }

    private fun checks() = reddit.paths.count { it == "/message/unread" }

    @Test fun `each new entry is announced once, entries already seen never again`() = runBlocking {
        graph.inbox.check(notify = true)
        assertEquals(listOf(listOf("t1_r1", "t4_m1")), shown)
        assertEquals(2, graph.inbox.unread.value)

        graph.inbox.check(notify = true)
        assertEquals(1, shown.size)

        reddit.inbox.add(0, "r3")
        reddit.unread.add("r3")
        graph.inbox.check(notify = true)
        assertEquals(listOf("t1_r3"), shown.last())
        assertEquals(3, graph.inbox.unread.value)
    }

    @Test fun `what the app already showed you is not announced later`() = runBlocking {
        graph.inbox.check(notify = false)
        graph.inbox.check(notify = true)
        assertTrue(shown.isEmpty())
    }

    @Test fun `the badge asks Reddit at most once in two minutes`() = runBlocking {
        graph.inbox.refreshIfOld()
        graph.inbox.refreshIfOld()
        assertEquals(1, checks())
    }

    @Test fun `marking read tells Reddit and lowers the count, all read clears the notification`() = runBlocking {
        graph.inbox.check(notify = true)
        graph.inbox.markRead(listOf("t1_r1"))
        assertTrue(reddit.reads.toString(), reddit.reads.any { it.startsWith("/api/read_message?") && it.contains("t1_r1") })
        assertEquals(1, graph.inbox.unread.value)
        graph.inbox.markAllRead()
        assertEquals(0, graph.inbox.unread.value)
        assertTrue(cleared > 0)
        graph.inbox.check(notify = true)
        assertEquals(0, graph.inbox.unread.value)
    }

    @Test fun `signing out forgets the inbox`() = runBlocking {
        graph.inbox.check(notify = true)
        graph.signOut()
        assertEquals(0, graph.inbox.unread.value)
        // A new account starts fresh: nothing of what was announced stays.
        assertFalse(File(RuntimeEnvironment.getApplication().noBackupFilesDir, "inbox.json").exists())
    }

    @Test fun `a reply opens its thread at the reply, with parents, and leaves the cached thread alone`() {
        val vm = PostViewModel(graph, "p2", "c4")
        val end = System.currentTimeMillis() + 10_000
        while (vm.state.value.loading) {
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(10))
            if (System.currentTimeMillis() > end) throw AssertionError("timed out")
            Thread.sleep(10)
        }
        assertTrue(vm.state.value.focused)
        val request = server.takeRequestsUntil { it.url.encodedPath == "/comments/p2" }
        assertTrue(request, request.contains("comment=c4") && request.contains("context=3"))
        repeat(20) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        val threads = File(RuntimeEnvironment.getApplication().cacheDir, "content/threads").listFiles().orEmpty()
        assertFalse(threads.joinToString(), threads.any { it.name.endsWith(".json.gz") })
    }

    private fun loaded(vm: PostViewModel, what: String = "thread", done: () -> Boolean = { !vm.state.value.loading }) {
        val end = System.currentTimeMillis() + 10_000
        while (!done()) {
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(10))
            if (System.currentTimeMillis() > end) throw AssertionError("timed out waiting for $what")
            Thread.sleep(10)
        }
    }

    @Test fun `a reply shows under its comment at once and survives a refresh that lacks it`() {
        val vm = PostViewModel(graph, "p2")
        loaded(vm)
        runBlocking { graph.replies.send("t1_c2", "Me too, **every** week.", op = "someone_p2") }
        loaded(vm, "the reply in the thread") { vm.state.value.rows.any { it.key == "t1_mine1" } }
        val rows = vm.state.value.rows.map { it.key to it.depth }
        val at = rows.indexOfFirst { it.first == "t1_mine1" }
        assertEquals("t1_c2", rows[at - 1].first)
        assertEquals(2, rows[at].second)
        assertEquals("t1_mine1", vm.state.value.jumpTo)
        assertEquals(listOf("t1_c2: Me too, **every** week."), reddit.replies)

        // Reddit's copy of the thread doesn't have it yet (its reads lag): it stays.
        vm.refresh()
        loaded(vm, "the refresh") { reddit.paths.count { it == "/comments/p2" } >= 2 && !vm.state.value.loading }
        repeat(20) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(10)
        }
        assertTrue(vm.state.value.rows.any { it.key == "t1_mine1" })
    }

    @Test fun `a reply to the post goes on top, and a draft is kept until it is sent`() {
        val vm = PostViewModel(graph, "p2")
        loaded(vm)
        graph.replies.keep("t3_p2", "Half written")
        assertEquals("Half written", graph.replies.draft("t3_p2"))
        runBlocking { graph.replies.send("t3_p2", "Fresh bread.", op = "someone_p2") }
        loaded(vm, "the reply on top") { vm.state.value.rows.firstOrNull()?.key == "t1_mine1" }
        assertEquals(0, vm.state.value.rows.first().depth)
        assertEquals("", graph.replies.draft("t3_p2"))
    }

    @Test fun `editing your comment changes it in place, deleting removes it or leaves deleted for its replies`() {
        val vm = PostViewModel(graph, "p2")
        loaded(vm)
        runBlocking { graph.replies.send("t1_c2", "First try", op = "someone_p2") }
        loaded(vm, "the reply") { vm.state.value.rows.any { it.key == "t1_mine1" } }

        runBlocking { graph.replies.edit("t1_mine1", "Second, *better* try", op = "someone_p2") }
        loaded(vm, "the edit") {
            (vm.state.value.rows.firstOrNull { it.key == "t1_mine1" } as? CommentRow.Item)?.comment?.body == "Second, *better* try"
        }
        val edited = vm.state.value.rows.first { it.key == "t1_mine1" } as CommentRow.Item
        assertTrue(edited.comment.edited)
        assertEquals("Second, better try", (edited.blocks.single() as MdBlock.Para).inlines.joinToString("") { i ->
            when (i) {
                is Inline.Text -> i.text
                is Inline.Styled -> (i.children.single() as Inline.Text).text
                else -> ""
            }
        })

        // No replies under it: it goes.
        vm.delete("t1_mine1")
        loaded(vm, "the delete") { vm.state.value.rows.none { it.key == "t1_mine1" } }
        assertEquals(listOf("t1_mine1"), reddit.deletes)

        // With replies (c2 has c3 under it): it stays as [deleted], the reply keeps its place.
        vm.delete("t1_c2")
        loaded(vm, "the second delete") { (vm.state.value.rows.first { it.key == "t1_c2" } as CommentRow.Item).comment.author == "[deleted]" }
        assertTrue(vm.state.value.rows.any { it.key == "t1_c3" })
    }

    @Test fun `headlines say who and what`() {
        fun item(kind: InboxKind, author: String?) =
            InboxItem("t1_x", kind, author, "Hello", "", null, null, null, null, 0, true)
        assertEquals("u/carol replied to your comment", SystemInboxNotifier.headline(item(InboxKind.COMMENT_REPLY, "carol")))
        assertEquals("u/dave replied to your post", SystemInboxNotifier.headline(item(InboxKind.POST_REPLY, "dave")))
        assertEquals("u/erin mentioned you", SystemInboxNotifier.headline(item(InboxKind.MENTION, "erin")))
        assertEquals("Reddit: Hello", SystemInboxNotifier.headline(item(InboxKind.MESSAGE, null)))
    }
}

/** The target of the first recorded request matching [match], path and query. */
private fun MockWebServer.takeRequestsUntil(match: (mockwebserver3.RecordedRequest) -> Boolean): String {
    while (true) {
        val r = takeRequest(5, TimeUnit.SECONDS) ?: throw AssertionError("no matching request")
        if (match(r)) return r.url.encodedPath + "?" + r.url.encodedQuery.orEmpty()
    }
}
