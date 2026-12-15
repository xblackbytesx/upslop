// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasContentDescription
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
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.cancel
import java.util.Base64
import mockwebserver3.MockWebServer
import org.junit.After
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

        rule.onNodeWithText("breadfan").performClick()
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
        waitForText("Signed in as u/tester")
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
