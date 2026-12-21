// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.ui

import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.navigation3.runtime.NavKey
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import com.xblackbytesx.upslop.AppGraph
import com.xblackbytesx.upslop.data.AuthState
import com.xblackbytesx.upslop.reddit.Feed
import com.xblackbytesx.upslop.ui.comments.PostScreen
import com.xblackbytesx.upslop.ui.connect.ConnectScreen
import com.xblackbytesx.upslop.ui.feed.FeedScreen
import com.xblackbytesx.upslop.ui.reply.ReplyScreen
import com.xblackbytesx.upslop.ui.settings.LicenseTextScreen
import com.xblackbytesx.upslop.ui.settings.LicensesScreen
import com.xblackbytesx.upslop.ui.settings.SettingsScreen
import com.xblackbytesx.upslop.ui.theme.Motion
import com.xblackbytesx.upslop.ui.theme.Up
import com.xblackbytesx.upslop.ui.viewer.MediaViewer
import com.xblackbytesx.upslop.ui.viewer.PictureViewer
import com.xblackbytesx.upslop.ui.you.HistoryScreen
import com.xblackbytesx.upslop.ui.you.InboxScreen
import com.xblackbytesx.upslop.ui.you.SavedScreen
import com.xblackbytesx.upslop.ui.you.UserScreen
import kotlinx.serialization.Serializable

// Screens (decision 7). The back stack is plain state: predictive back,
// process death and saved scroll positions come from Navigation 3.
@Serializable data object ConnectKey : NavKey
/** The home feed; which feed it shows is chosen in the feed sheet. */
@Serializable data object HomeKey : NavKey
/** A subreddit or multireddit opened from a card or the sheet. */
@Serializable data class FeedKey(val feed: Feed) : NavKey
/** [comment] opens the thread at that comment, with a few parents (decision 33). */
@Serializable data class PostKey(val postId: String, val comment: String? = null) : NavKey
/** Full-screen media of a post; [index] is the gallery page. */
@Serializable data class MediaKey(val postName: String, val index: Int = 0) : NavKey
/** One picture or gif from a comment's text (decision 22). */
@Serializable data class PictureKey(val url: String, val placeholder: String?, val width: Int, val height: Int) : NavKey
// Lists Reddit keeps for your account (decision 33).
@Serializable data object SavedKey : NavKey
@Serializable data object HistoryKey : NavKey
@Serializable data object InboxKey : NavKey
/**
 * Writing a reply (decision 34) to [parent] (t3, t1 or t4). [to] and
 * [quote] say what you answer; [op] is the thread's author, if known.
 */
@Serializable data class ReplyKey(
    val parent: String,
    val to: String?,
    val quote: String,
    val op: String? = null,
    /** Editing your comment [parent] (decision 35) instead of replying; [body] is its current text. */
    val edit: Boolean = false,
    val body: String = "",
) : NavKey

/** A user's posts and comments (decision 35). */
@Serializable data class UserKey(val name: String) : NavKey
@Serializable data object SettingsKey : NavKey
@Serializable data object LicensesKey : NavKey
@Serializable data class LicenseTextKey(val license: String) : NavKey

/**
 * The viewer fades over the screen it came from instead of sliding: the
 * picture itself flies there (shared element), the chrome should not.
 */
private val viewerTransitions: Map<String, Any> =
    NavDisplay.transitionSpec { fadeIn(tween(180)) togetherWith fadeOut(tween(260)) } +
        NavDisplay.popTransitionSpec { fadeIn(tween(160)) togetherWith fadeOut(tween(220)) } +
        NavDisplay.predictivePopTransitionSpec { _ -> fadeIn(tween(160)) togetherWith fadeOut(tween(220)) }

/** Navigation for screens, without handing them the back stack. */
class Nav(private val stack: MutableList<NavKey>) {
    fun go(key: NavKey) { stack.add(key) }
    fun back() { if (stack.size > 1) stack.removeAt(stack.lastIndex) }
    fun reset(key: NavKey) {
        stack.clear()
        stack.add(key)
    }
}

val LocalNav = staticCompositionLocalOf<Nav> { error("no Nav") }

@OptIn(ExperimentalSharedTransitionApi::class)
val LocalSharedScope = staticCompositionLocalOf<SharedTransitionScope?> { null }

/**
 * The screens of each account apart (decision 38): one ViewModel store per
 * account, kept in the activity so turning the phone keeps it. Showing an
 * account clears every other's, so no screen of one is ever reused for
 * another.
 */
class AccountScreens : ViewModel() {
    private val stores = HashMap<String, ViewModelStore>()

    fun owner(id: String): ViewModelStoreOwner {
        for (other in stores.keys.filter { it != id }) stores.remove(other)?.clear()
        val store = stores.getOrPut(id) { ViewModelStore() }
        return object : ViewModelStoreOwner {
            override val viewModelStore = store
        }
    }

    override fun onCleared() {
        stores.values.forEach { it.clear() }
        stores.clear()
    }
}

@Composable
fun UpSlopRoot(graph: AppGraph) {
    val auth by graph.auth.state.collectAsStateWithLifecycle()
    val account = (auth as? AuthState.SignedIn)?.accountId
    val screens: AccountScreens = viewModel()
    // A new account starts from its own home, with a back stack and screen state of its own.
    key(account) {
        val owner = remember { screens.owner(account ?: "none") }
        CompositionLocalProvider(LocalViewModelStoreOwner provides owner) { Screens(graph) }
    }
}

@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
private fun Screens(graph: AppGraph) {
    val auth by graph.auth.state.collectAsStateWithLifecycle()
    val signedIn = auth is AuthState.SignedIn
    val stack = rememberNavBackStack(if (signedIn) HomeKey else ConnectKey)
    val nav = remember(stack) { Nav(stack) }
    // Signing in opens the feed; signing out (or Reddit revoking the grant) returns to Connect.
    LaunchedEffect(signedIn) {
        val top = stack.firstOrNull()
        if (signedIn && top == ConnectKey) nav.reset(HomeKey)
        if (!signedIn && top != ConnectKey) nav.reset(ConnectKey)
    }
    // The inbox notification (decision 33): on top of whatever is open, once.
    val openInbox by graph.openInbox.collectAsStateWithLifecycle()
    LaunchedEffect(openInbox, signedIn) {
        if (!openInbox || !signedIn) return@LaunchedEffect
        graph.openInbox.value = false
        if (stack.lastOrNull() != InboxKey) nav.go(InboxKey)
    }
    SharedTransitionLayout(Modifier.fillMaxSize().background(Up.palette.background)) {
        CompositionLocalProvider(LocalNav provides nav, LocalSharedScope provides this) {
            NavDisplay(
                backStack = stack,
                onBack = { nav.back() },
                entryDecorators = listOf(
                    rememberSaveableStateHolderNavEntryDecorator(),
                    rememberViewModelStoreNavEntryDecorator(),
                ),
                sharedTransitionScope = this,
                // Deeper screens come from the right; the old one moves less, so depth reads.
                transitionSpec = {
                    (slideInHorizontally(Motion.slide) { it / 3 } + fadeIn(tween(200))) togetherWith
                        (slideOutHorizontally(Motion.slide) { -it / 8 } + fadeOut(tween(160)))
                },
                popTransitionSpec = {
                    (slideInHorizontally(Motion.slide) { -it / 8 } + fadeIn(tween(200))) togetherWith
                        (slideOutHorizontally(Motion.slide) { it / 3 } + fadeOut(tween(160)))
                },
                predictivePopTransitionSpec = { _ ->
                    (slideInHorizontally(Motion.slide) { -it / 8 } + fadeIn(tween(200))) togetherWith
                        (scaleOut(targetScale = 0.9f) + fadeOut(tween(200)))
                },
                entryProvider = entryProvider {
                    entry<ConnectKey> { ConnectScreen(graph) }
                    entry<HomeKey> { FeedScreen(graph, feed = null) }
                    entry<FeedKey> { key -> FeedScreen(graph, feed = key.feed) }
                    entry<PostKey> { key -> PostScreen(graph, key.postId, key.comment) }
                    entry<MediaKey>(metadata = viewerTransitions) { key -> MediaViewer(graph, key.postName, key.index) }
                    entry<PictureKey>(metadata = viewerTransitions) { key -> PictureViewer(graph, key.url, key.placeholder, key.width, key.height) }
                    entry<SavedKey> { SavedScreen(graph) }
                    entry<HistoryKey> { HistoryScreen(graph) }
                    entry<InboxKey> { InboxScreen(graph) }
                    entry<ReplyKey> { key -> ReplyScreen(graph, key) }
                    entry<UserKey> { key -> UserScreen(graph, key.name) }
                    entry<SettingsKey> { SettingsScreen(graph) }
                    entry<LicensesKey> { LicensesScreen() }
                    entry<LicenseTextKey> { key -> LicenseTextScreen(key.license) }
                },
            )
        }
    }
}
