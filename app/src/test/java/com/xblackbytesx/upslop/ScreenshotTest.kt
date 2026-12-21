// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import coil3.SingletonImageLoader
import coil3.request.allowHardware
import com.github.takahirom.roborazzi.captureRoboImage
import com.xblackbytesx.upslop.data.Autoplay
import com.xblackbytesx.upslop.data.CardMediaShape
import com.xblackbytesx.upslop.data.HomeSource
import com.xblackbytesx.upslop.data.StoredAccount
import com.xblackbytesx.upslop.reddit.Wire
import com.xblackbytesx.upslop.ui.UpSlopRoot
import com.xblackbytesx.upslop.ui.theme.LocalHapticsEnabled
import com.xblackbytesx.upslop.ui.theme.ThemeMode
import com.xblackbytesx.upslop.ui.theme.UpSlopTheme
import java.io.File
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.cancel
import mockwebserver3.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * The real app (root, navigation, view models, OkHttp, Coil) against a
 * fake Reddit, captured as pictures (build/screenshots, or
 * -PupslopScreenshots). Doubles as the end-to-end test: feed, vote, post,
 * comments.
 */
@OptIn(ExperimentalTestApi::class, coil3.annotation.DelicateCoilApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], qualifiers = "w400dp-h880dp-xxhdpi", application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ScreenshotTest {
    @get:Rule val rule = createComposeRule()

    private val out = File(System.getProperty("upslop.screenshots") ?: "build/screenshots").apply { mkdirs() }
    private val server = MockWebServer()
    private lateinit var reddit: FakeReddit
    private lateinit var graph: AppGraph

    @Before fun start() {
        // Robolectric's native graphics look up the java.nio classes on first
        // use; when a Coil decode thread got there first the lookup failed
        // and aborted the JVM ("Class not found: java/nio/ShortBuffer").
        // Touching NIO buffers here does that lookup on the test thread.
        val warm = android.graphics.Bitmap.createBitmap(2, 2, android.graphics.Bitmap.Config.ARGB_8888)
        warm.copyPixelsToBuffer(java.nio.ShortBuffer.allocate(8))
        warm.recycle()
        reddit = FakeReddit { server.url("/").toString().trimEnd('/') }
        server.dispatcher = reddit
        server.start()
        val context = RuntimeEnvironment.getApplication()
        context.noBackupFilesDir.listFiles()?.forEach { it.deleteRecursively() }
        context.filesDir.listFiles()?.forEach { it.deleteRecursively() }
        File(context.cacheDir, "content").deleteRecursively()
    }

    private var loader: coil3.ImageLoader? = null

    /**
     * Stops every background thread before the next test (or the JVM exit):
     * a decode still running while Robolectric's native graphics shut down
     * aborted the test process now and then.
     */
    @After fun stop() {
        rule.waitForIdle()
        loader?.shutdown()
        if (::graph.isInitialized) {
            graph.scope.cancel()
            graph.http.dispatcher.executorService.shutdown()
            graph.http.dispatcher.executorService.awaitTermination(5, TimeUnit.SECONDS)
        }
        server.close()
    }

    private fun start(signedIn: Boolean): AppGraph {
        val context = RuntimeEnvironment.getApplication()
        if (signedIn) {
            val account = StoredAccount(
                id = "acct",
                clientId = "abcDEF123_-xyz",
                username = "tester",
                sealedRefresh = Base64.getEncoder().encodeToString("RT".toByteArray()),
            )
            File(context.noBackupFilesDir, "account.json").writeText(Wire.json.encodeToString(StoredAccount.serializer(), account))
        }
        return AppGraph(
            context,
            FakeCodec,
            apiBase = server.url("/").toString(),
            tokenUrl = server.url("/api/v1/access_token").toString(),
        ).also {
            graph = it
            it.settings.update { s -> s.copy(autoplay = Autoplay.NEVER) }
            // Software bitmaps: Robolectric's render thread aborts on hardware ones.
            loader = it.imageLoader.newBuilder().allowHardware(false).build().also(SingletonImageLoader::setUnsafe)
        }
    }

    private fun show(theme: ThemeMode = ThemeMode.LIGHT, trueBlack: Boolean = false) {
        graph.settings.update { it.copy(theme = theme, trueBlack = trueBlack) }
        rule.setContent {
            UpSlopTheme(theme, trueBlack) {
                CompositionLocalProvider(LocalHapticsEnabled provides false) { UpSlopRoot(graph) }
            }
        }
    }

    private fun shot(name: String) {
        rule.waitForIdle()
        rule.onRoot().captureRoboImage(File(out, "$name.png").path)
    }

    private fun waitForText(text: String, timeout: Long = 10_000) =
        rule.waitUntilAtLeastOneExists(hasText(text, substring = true), timeout)

    /** Lets the main thread run queued work between checks (see slopbuddy's ScreenshotTest). */
    private fun waitForApp(timeout: Long = 10_000, what: String, condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeout
        while (!condition()) {
            if (System.currentTimeMillis() > deadline) throw AssertionError("Timed out after $timeout ms waiting for $what")
            rule.waitForIdle()
            Thread.sleep(20)
        }
    }

    /** Pictures load on Coil's threads; give them a moment so the shots show them. */
    private fun settleImages() {
        repeat(15) {
            rule.waitForIdle()
            Thread.sleep(40)
        }
    }

    @Test fun connect() {
        start(signedIn = false)
        show()
        waitForText("Connect with Reddit")
        shot("connect")
    }

    @Test fun feedVoteAndComments() {
        start(signedIn = true)
        show()
        waitForText("A quiet lake at dawn")
        settleImages()
        shot("feed-light")

        // Home is Reddit's front page by default (decision 32).
        assertTrue(reddit.paths.toString(), reddit.paths.any { it == "/hot" })

        rule.onAllNodesWithContentDescription("Upvote").onFirst().performClick()
        waitForApp(what = "the vote to reach Reddit") { reddit.votes.any { it.contains("id=t3_p1") && it.contains("dir=1") } }
        waitForText("1.2k")
        shot("feed-voted")

        rule.onNodeWithText("What small thing made your week better?").performClick()
        waitForText("Cardamom buns are")
        settleImages()
        shot("post")

        // The comment's text folds its thread; the author's name opens their profile (decision 35).
        rule.onNodeWithText("Which bakery?", substring = true).performClick()
        waitForText("+8")
        shot("post-collapsed")

        // Comments save like posts; the post's own save button comes first.
        rule.onAllNodesWithContentDescription("Save")[1].performClick()
        waitForApp(what = "the comment save to reach Reddit") { reddit.votes.any { it.contains("id=t1_c4") } }

        // The next-thread button scrolls; a picture in a comment opens full screen.
        rule.onNodeWithContentDescription("Next thread").performClick()
        rule.onNode(hasScrollToIndexAction()).performScrollToNode(hasContentDescription("Picture"))
        rule.onNodeWithContentDescription("Picture").performClick()
        waitForApp(what = "the picture viewer") { rule.onAllNodesWithContentDescription("Close").fetchSemanticsNodes().isNotEmpty() }
        settleImages()
        shot("comment-picture")
    }

    @Test fun feedTrueBlack() {
        start(signedIn = true)
        show(ThemeMode.DARK, trueBlack = true)
        waitForText("A quiet lake at dawn")
        settleImages()
        shot("feed-black")
    }

    /** A subscription that is gone no longer empties home: it is skipped and named (decision 4). */
    @Test fun goneSubscriptionIsSkipped() {
        reddit = FakeReddit(gone = setOf("u_deleted_account", "bannedsub")) { server.url("/").toString().trimEnd('/') }
        server.dispatcher = reddit
        start(signedIn = true)
        graph.settings.update { it.copy(homeSource = HomeSource.MERGED) }
        show()
        waitForText("A quiet lake at dawn")
        // The merged feed asks for its subscriptions in combined paths, A-Z.
        assertTrue(reddit.paths.toString(), reddit.paths.any { it.startsWith("/r/Android+AskReddit+") && it.endsWith("/hot") })
        waitForText("Skipped 2 subreddits")
        waitForText("r/bannedsub, u/deleted_account")
        settleImages()
        shot("feed-skipped")
    }

    /** Decision 33: the inbox badge and page, a reply opened at the reply, your scores, saved and history. */
    @Test fun inboxSavedAndHistory() {
        start(signedIn = true)
        show()
        waitForText("A quiet lake at dawn")
        rule.waitUntilAtLeastOneExists(hasContentDescription("Inbox, 2 unread"), 10_000)
        rule.onNodeWithContentDescription("Inbox, 2 unread").performClick()
        waitForText("u/carol replied to your comment")
        waitForText("u/frank: Your lake photo")
        shot("inbox")
        rule.onNodeWithText("u/carol replied to your comment").performClick()
        waitForApp(what = "the reply marked read") { reddit.reads.any { it.contains("t1_r1") } }
        waitForText("Show all comments")
        assertTrue(reddit.paths.toString(), reddit.paths.contains("/comments/p2"))
        rule.onNodeWithContentDescription("Back").performClick()
        rule.onNodeWithText("Your scores").performClick()
        waitForText("My monstera grew a new leaf")
        rule.onNodeWithContentDescription("Back").performClick()

        waitForText("A quiet lake at dawn")
        rule.onNodeWithText("Home").performClick()
        rule.onNodeWithText("Saved").performClick()
        waitForText("My monstera grew a new leaf")
        settleImages()
        shot("saved")
        rule.onNodeWithContentDescription("Back").performClick()
        waitForText("A quiet lake at dawn")
        rule.onNodeWithText("Home").performClick()
        rule.onNodeWithText("History").performClick()
        waitForText("Downvoted")
        waitForText("Two very serious guard cats")
        assertTrue(reddit.paths.toString(), reddit.paths.contains("/user/tester/upvoted"))
    }

    /** Decision 34: reply to a comment with a preview, see it in the thread; reply to a message from the inbox. */
    @Test fun replyToCommentAndMessage() {
        start(signedIn = true)
        show()
        waitForText("What small thing made your week better?")
        rule.onNodeWithText("What small thing made your week better?").performClick()
        waitForText("The little one on the corner")
        // The post's own Reply comes first, then one per comment: c1, then c2 (the submitter's).
        rule.onAllNodesWithContentDescription("Reply")[2].performClick()
        waitForText("to u/someone_p2")
        rule.onNode(hasSetTextAction()).performTextInput("Thanks! I'll be there at **nine** sharp.")
        rule.onNodeWithText("Preview").performClick()
        waitForText("Thanks! I'll be there at nine sharp.")
        shot("reply-preview")
        rule.onNodeWithContentDescription("Send").performClick()
        waitForApp(what = "the reply to reach Reddit") { reddit.replies.isNotEmpty() }
        assertEquals("t1_c2: Thanks! I'll be there at **nine** sharp.", reddit.replies.single())
        waitForText("Thanks! I'll be there at nine sharp.")
        settleImages()
        shot("reply-in-thread")

        rule.onNodeWithContentDescription("Back").performClick()
        waitForText("A quiet lake at dawn")
        rule.waitUntilAtLeastOneExists(hasContentDescription("Inbox, 2 unread"), 10_000)
        rule.onNodeWithContentDescription("Inbox, 2 unread").performClick()
        waitForText("u/frank: Your lake photo")
        rule.onNodeWithContentDescription("Reply to u/frank").performClick()
        waitForText("Could I use your lake photo")
        rule.onNode(hasSetTextAction()).performTextInput("Of course, go ahead.")
        rule.onNodeWithContentDescription("Send").performClick()
        waitForText("Reply sent")
        assertEquals("t4_m1: Of course, go ahead.", reddit.replies.last())
        waitForApp(what = "the message marked read") { reddit.reads.any { it.contains("t4_m1") } }
    }

    /** Decision 35: a name opens the user's posts and comments; your own comment can be edited and deleted. */
    @Test fun userPageAndOwnComment() {
        start(signedIn = true)
        show()
        waitForText("A quiet lake at dawn")
        rule.onNodeWithText("u/someone_p1").performClick()
        waitForText("on Reddit since 20")
        waitForText("A quiet lake at dawn")
        assertTrue(reddit.paths.toString(), reddit.paths.contains("/user/someone_p1/submitted"))
        settleImages()
        shot("user")
        rule.onNodeWithText("Comments").performClick()
        waitForText("My monstera grew a new leaf")
        rule.onNodeWithContentDescription("Back").performClick()

        waitForText("What small thing made your week better?")
        rule.onNodeWithText("What small thing made your week better?").performClick()
        waitForText("The little one on the corner")
        rule.onAllNodesWithContentDescription("Reply")[2].performClick()
        rule.onNode(hasSetTextAction()).performTextInput("First try")
        rule.onNodeWithContentDescription("Send").performClick()
        waitForText("First try")

        rule.onNodeWithContentDescription("More").performClick()
        rule.onNodeWithText("Edit").performClick()
        waitForText("Edit comment")
        rule.onNode(hasSetTextAction()).performTextClearance()
        rule.onNode(hasSetTextAction()).performTextInput("Second, better try")
        rule.onNodeWithContentDescription("Save").performClick()
        waitForText("Second, better try")
        assertEquals(listOf("t1_mine1: Second, better try"), reddit.edits.toList())

        rule.onNodeWithContentDescription("More").performClick()
        rule.onNodeWithText("Delete").performClick()
        waitForText("Delete this comment?")
        shot("delete-comment")
        rule.onNodeWithText("Delete").performClick()
        rule.waitUntilDoesNotExist(hasText("Second, better try", substring = true), 10_000)
        assertEquals(listOf("t1_mine1"), reddit.deletes.toList())
    }

    /** Decision 36: follow a person from their profile, search and join a subreddit, leave one from its feed. */
    @Test fun followSearchAndJoin() {
        reddit = FakeReddit(people = listOf("bob")) { server.url("/").toString().trimEnd('/') }
        server.dispatcher = reddit
        start(signedIn = true)
        // As after a first session: the front page knows who you follow from the list kept on the phone.
        kotlinx.coroutines.runBlocking { graph.following.refresh() }
        show()
        waitForText("A quiet lake at dawn")
        // The front page brings in everything the people you follow post.
        waitForApp(what = "bob's posts asked for") { reddit.paths.contains("/user/bob/submitted") }

        rule.onNodeWithText("u/someone_p1").performClick()
        rule.waitUntilAtLeastOneExists(hasContentDescription("Follow u/someone_p1"), 10_000)
        rule.onNodeWithContentDescription("Follow u/someone_p1").performClick()
        rule.waitUntilAtLeastOneExists(hasContentDescription("Unfollow u/someone_p1"), 10_000)
        assertEquals(listOf("sub:u_someone_p1"), reddit.subscribes.toList())
        assertTrue(graph.following.follows("u_someone_p1"))
        settleImages()
        shot("user-following")
        rule.onNodeWithContentDescription("Back").performClick()

        waitForText("A quiet lake at dawn")
        rule.onAllNodesWithText("Home")[0].performClick()
        waitForText("People")
        waitForText("u/bob")
        rule.onNode(hasSetTextAction()).performTextInput("photo")
        waitForText("On Reddit")
        waitForText("r/itookapicture")
        rule.waitUntilAtLeastOneExists(hasText("members", substring = true), 10_000)
        rule.onNodeWithContentDescription("Join r/itookapicture").performClick()
        rule.waitUntilAtLeastOneExists(hasContentDescription("Leave r/itookapicture"), 10_000)
        assertEquals("sub:itookapicture", reddit.subscribes.last())
        settleImages()
        shot("feeds-search")

        // The result opens its feed, where it can be left again.
        rule.onNodeWithText("r/itookapicture").performClick()
        rule.waitUntilAtLeastOneExists(hasContentDescription("Leave r/itookapicture"), 10_000)
        waitForText("A quiet lake at dawn")
        rule.onNodeWithContentDescription("Leave r/itookapicture").performClick()
        rule.waitUntilAtLeastOneExists(hasContentDescription("Join r/itookapicture"), 10_000)
        assertEquals("unsub:itookapicture", reddit.subscribes.last())
        shot("sub-join")
    }

    /** Decision 38: two accounts, one tap apart; switching rebuilds home with the other account's token. */
    @Test fun switchAccounts() {
        val context = RuntimeEnvironment.getApplication()
        fun account(id: String, name: String) =
            StoredAccount(id, "abcDEF123_-xyz", username = name, sealedRefresh = Base64.getEncoder().encodeToString("RT-$name".toByteArray()))
        File(context.noBackupFilesDir, "accounts.json").writeText(
            Wire.json.encodeToString(
                com.xblackbytesx.upslop.data.StoredAccounts.serializer(),
                com.xblackbytesx.upslop.data.StoredAccounts(listOf(account("a", "alice"), account("b", "bob")), active = "a"),
            ),
        )
        start(signedIn = false)
        show()
        waitForText("A quiet lake at dawn")
        waitForText("u/alice · Hot")
        rule.onNodeWithText("Home").performClick()
        waitForText("Accounts")
        waitForText("Tap to switch")
        settleImages()
        shot("accounts-sheet")
        reddit.bearers.clear()
        rule.onNodeWithText("u/bob").performClick()
        waitForText("u/bob · Hot")
        waitForText("A quiet lake at dawn")
        assertTrue(reddit.bearers.toString(), reddit.bearers.isNotEmpty() && reddit.bearers.all { it.endsWith(" AT-RT-bob") })
        assertEquals("b", graph.auth.activeId)
    }

    /** Decision 25: the card picture presets, beside feed-light (Natural). */
    @Test fun feedCardShapes() {
        start(signedIn = true)
        graph.settings.update { it.copy(cardMedia = CardMediaShape.CAPPED) }
        show()
        waitForText("A quiet lake at dawn")
        settleImages()
        shot("feed-capped")
        graph.settings.update { it.copy(cardMedia = CardMediaShape.EQUAL) }
        settleImages()
        shot("feed-equal")
    }

    @Test fun feedsSheetAndSettings() {
        start(signedIn = true)
        show(ThemeMode.DARK)
        waitForText("A quiet lake at dawn")
        rule.onNodeWithText("Home").performClick()
        waitForText("Multireddits")
        shot("feeds-sheet")
        rule.onNodeWithText("Cozy").performClick()
        waitForText("Two very serious guard cats")
        rule.onNodeWithContentDescription("Back").performClick()
        waitForText("A quiet lake at dawn")
        rule.onNodeWithContentDescription("Settings").performClick()
        // The account list (decision 38).
        rule.onNodeWithText("u/tester").performScrollTo()
        waitForText("In use")
        waitForText("Add an account")
        shot("settings")

        // The license notice, every component, and the full AGPL text (decision 24).
        rule.onNodeWithText("Licenses").performScrollTo().performClick()
        waitForText("Copyright (C) 2026 xblackbytesx")
        waitForText("WITHOUT ANY WARRANTY")
        shot("licenses")
        rule.onNodeWithText("Read the license").performClick()
        waitForText("GNU AFFERO GENERAL PUBLIC LICENSE")
        shot("license-agpl")
    }
}
