// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.ui.feed

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListLayoutInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.ArrowUpward
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Inbox
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.xblackbytesx.upslop.AppGraph
import com.xblackbytesx.upslop.data.Autoplay
import com.xblackbytesx.upslop.data.HomeSource
import com.xblackbytesx.upslop.notify.SystemInboxNotifier
import com.xblackbytesx.upslop.reddit.Feed
import com.xblackbytesx.upslop.reddit.Media
import com.xblackbytesx.upslop.reddit.Post
import com.xblackbytesx.upslop.reddit.Sort
import com.xblackbytesx.upslop.reddit.TimeRange
import com.xblackbytesx.upslop.ui.InboxKey
import com.xblackbytesx.upslop.ui.LocalNav
import com.xblackbytesx.upslop.ui.SettingsKey
import com.xblackbytesx.upslop.ui.common.TopBarInsets
import com.xblackbytesx.upslop.ui.common.WaitingNote
import com.xblackbytesx.upslop.ui.post.PostCard
import com.xblackbytesx.upslop.ui.post.rememberPostActions
import com.xblackbytesx.upslop.ui.post.veiled
import com.xblackbytesx.upslop.ui.post.videoKey
import com.xblackbytesx.upslop.ui.theme.Shapes
import com.xblackbytesx.upslop.ui.theme.Up
import com.xblackbytesx.upslop.ui.theme.rememberHaptics
import kotlin.math.abs
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * A feed of cards. [feed] null is home: Reddit's front page or your
 * subscriptions merged here, as Settings say (decisions 4 and 32), with
 * the feed sheet behind the title.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FeedScreen(graph: AppGraph, feed: Feed?) {
    val isHome = feed == null
    val settings by graph.settings.settings.collectAsStateWithLifecycle()
    val shown = feed ?: if (settings.homeSource == HomeSource.MERGED) Feed.Following else Feed.FrontPage
    val vm: FeedViewModel = viewModel(key = "feed-$shown") { FeedViewModel(graph, shown) }
    val state by vm.state.collectAsStateWithLifecycle()
    val nav = LocalNav.current
    val actions = rememberPostActions(graph)
    val haptics = rememberHaptics()
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var sheet by rememberSaveable { mutableStateOf<String?>(null) }
    val bar = TopAppBarDefaults.enterAlwaysScrollBehavior()

    LaunchedEffect(Unit) { graph.interactions.errors.collect { snackbar.showSnackbar(it) } }
    val accounts by graph.auth.accounts.collectAsStateWithLifecycle()
    // What came of adding an account (decision 38), said once on home.
    if (isHome) {
        val notice by graph.signIn.notice.collectAsStateWithLifecycle()
        LaunchedEffect(notice) {
            val n = notice ?: return@LaunchedEffect
            graph.signIn.noticeShown()
            snackbar.showSnackbar(n, withDismissAction = true, duration = SnackbarDuration.Long)
        }
    }

    // The inbox badge (decision 33): current whenever home comes back, at most one request in two minutes.
    val unread by graph.inbox.unread.collectAsStateWithLifecycle()
    if (isHome) {
        LifecycleResumeEffect(Unit) {
            val check = scope.launch { graph.inbox.refreshIfOld() }
            onPauseOrDispose { check.cancel() }
        }
        // Asked once, on home, while alerts are on; Settings can ask again.
        val askNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { graph.inbox.permissionAsked() }
        val context = LocalContext.current
        LaunchedEffect(settings.inboxAlerts) {
            if (settings.inboxAlerts && !graph.inbox.askedForPermission && !SystemInboxNotifier.canNotify(context)) {
                graph.inbox.permissionAsked()
                askNotify.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
    LaunchedEffect(state.error, state.posts.isEmpty()) {
        val e = state.error
        if (e != null && state.posts.isNotEmpty()) snackbar.showSnackbar(e)
    }
    LaunchedEffect(state.notice) {
        val n = state.notice ?: return@LaunchedEffect
        vm.noticeShown()
        snackbar.showSnackbar(n)
    }
    // Decision 29: fresh posts may replace the list only while it is at the top.
    LaunchedEffect(list) {
        snapshotFlow { list.firstVisibleItemIndex == 0 && list.firstVisibleItemScrollOffset < 120 }
            .distinctUntilChanged()
            .collect { vm.setAtTop(it) }
    }
    // A replaced list starts at the top, not wherever its old first post ended up. Saved, so coming
    // back from a post (a new composition) doesn't count as a replacement and keeps your place.
    var handledReplace by rememberSaveable { mutableIntStateOf(state.replaced) }
    LaunchedEffect(state.replaced) {
        if (state.replaced != handledReplace) {
            handledReplace = state.replaced
            list.scrollToItem(0)
        }
    }

    // Load the next page while five cards are still left.
    LoadMoreEffect(list, enabled = !state.loading && !state.refreshing && state.error == null, vm::loadMore)

    AutoplayEffect(graph, list, state.posts, owner = "feed-$shown", autoplay = settings.autoplay, startMuted = settings.startMuted) { veiled(it, settings) }

    Scaffold(
        modifier = Modifier.fillMaxSize().nestedScroll(bar.nestedScrollConnection),
        containerColor = Up.palette.background,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                windowInsets = TopBarInsets,
                scrollBehavior = bar,
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = Up.palette.background,
                    scrolledContainerColor = Up.palette.background,
                ),
                navigationIcon = {
                    if (!isHome) {
                        IconButton(onClick = { nav.back() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
                    }
                },
                title = {
                    FeedTitle(
                        title = titleOf(shown),
                        // With more than one account, home says whose it is (decision 38).
                        subtitle = (if (isHome && accounts.size > 1) graph.auth.username?.let { "u/$it · " }.orEmpty() else "") +
                            sortLabel(state.sort, state.time),
                        onClick = if (isHome) {
                            {
                                haptics.tick()
                                sheet = "feeds"
                            }
                        } else null,
                    )
                },
                actions = {
                    // A subreddit's own feed can be joined or left from here (decision 36).
                    if (shown is Feed.Sub && !shown.name.startsWith("u_")) {
                        JoinButton(graph, shown.name, onError = { m -> scope.launch { snackbar.showSnackbar(m) } })
                    }
                    IconButton(onClick = {
                        haptics.tick()
                        sheet = "sort"
                    }) { Icon(Icons.AutoMirrored.Rounded.Sort, "Sort") }
                    if (isHome) {
                        IconButton(onClick = { nav.go(InboxKey) }) {
                            BadgedBox(badge = {
                                if (unread > 0) Badge(containerColor = Up.palette.up, contentColor = Up.palette.onBrand) { Text(if (unread > 99) "99+" else "$unread") }
                            }) { Icon(Icons.Rounded.Inbox, if (unread > 0) "Inbox, $unread unread" else "Inbox") }
                        }
                        IconButton(onClick = { nav.go(SettingsKey) }) { Icon(Icons.Rounded.Settings, "Settings") }
                    }
                },
            )
        },
    ) { padding ->
        PullToRefreshBox(
            isRefreshing = state.refreshing,
            onRefresh = {
                haptics.threshold()
                vm.refresh()
            },
            modifier = Modifier.fillMaxSize().padding(top = padding.calculateTopPadding()),
        ) {
            AnimatedContent(
                targetState = when {
                    state.posts.isNotEmpty() -> "list"
                    state.loading -> "loading"
                    state.followsNothing -> "nothing"
                    state.error != null -> "error"
                    else -> "empty"
                },
                transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(120)) },
                label = "feedState",
            ) { what ->
                when (what) {
                    "list" -> LazyColumn(
                        state = list,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(top = 4.dp, bottom = 12.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()),
                    ) {
                        if (state.skipped.isNotEmpty()) {
                            item(key = "skipped", contentType = "skipped") {
                                SkippedNotice(state.skipped, Modifier.animateItem())
                            }
                        }
                        items(state.posts, key = { it.name }, contentType = { kindOf(it) }) { post ->
                            PostCard(post, settings, actions, showSub = shown !is Feed.Sub, modifier = Modifier.animateItem())
                        }
                        item(key = "footer", contentType = "footer") {
                            Footer(graph, state.loadingMore, state.end, state.error) { vm.loadMore() }
                        }
                    }
                    "loading" -> Centered {
                        CircularProgressIndicator(color = Up.palette.brand)
                        WaitingNote(graph)
                    }
                    "nothing" -> Centered {
                        Message(
                            "You don't follow anything yet",
                            "Follow subreddits on Reddit and they show up here. UpSlop never fills this feed with suggestions.",
                        )
                    }
                    "error" -> Centered {
                        Message("Couldn't load this feed", state.error.orEmpty())
                        TextButton(onClick = { vm.refresh() }) { Text("Try again") }
                    }
                    else -> Centered { Message("Nothing here", "This feed has no posts for this sort.") }
                }
            }
            AnimatedVisibility(
                state.newPosts,
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 8.dp),
                enter = fadeIn(tween(160)) + slideInVertically { -it },
                exit = fadeOut(tween(120)) + slideOutVertically { -it },
            ) {
                NewPostsPill {
                    haptics.tick()
                    vm.showNew()
                    scope.launch { list.animateScrollToItem(0) }
                }
            }
        }
    }

    when (sheet) {
        "sort" -> SortSheet(state.sort, state.time, vm.sorts, onDismiss = { sheet = null }) { s, t ->
            vm.setSort(s, t)
            scope.launch { list.scrollToItem(0) }
        }
        "feeds" -> FeedsSheet(graph, onDismiss = { sheet = null })
    }
}

/**
 * Asks for the next page while the last few rows are in view. The row count
 * is part of what is watched: a short page can leave the list still near
 * its end, and that must ask again. Not [enabled] while the list is being
 * replaced, or after an error, when the footer offers to try again.
 */
@Composable
internal fun LoadMoreEffect(list: LazyListState, enabled: Boolean, onMore: () -> Unit) {
    val more by rememberUpdatedState(onMore)
    LaunchedEffect(list, enabled) {
        if (!enabled) return@LaunchedEffect
        snapshotFlow {
            val info = list.layoutInfo
            val last = info.visibleItemsInfo.lastOrNull()?.index ?: 0
            info.totalItemsCount.takeIf { it > 0 && last >= it - 6 }
        }.distinctUntilChanged().collect { near -> if (near != null) more() }
    }
}

/**
 * Plays the video card that is most in view (decision 14): at least 60%
 * visible, nearest the middle wins. Respects the autoplay setting and,
 * for "Wi-Fi only", whether the network is metered. Leaving the screen
 * releases the player, unless the viewer already took it over.
 */
@Composable
private fun AutoplayEffect(
    graph: AppGraph,
    list: LazyListState,
    posts: List<Post>,
    owner: String,
    autoplay: Autoplay,
    startMuted: Boolean,
    isVeiled: (Post) -> Boolean,
) {
    val playback = graph.playback
    LaunchedEffect(list, posts, autoplay, startMuted) {
        val allowed = when (autoplay) {
            Autoplay.ALWAYS -> true
            Autoplay.WIFI -> !graph.isMetered()
            Autoplay.NEVER -> false
        }
        if (!allowed) {
            playback.stop(owner)
            return@LaunchedEffect
        }
        val byName = posts.associateBy { it.name }
        snapshotFlow { pickVideo(list.layoutInfo, byName, isVeiled) }
            .distinctUntilChanged()
            .collect { post ->
                val media = post?.media as? Media.Video
                if (post == null || media == null) {
                    playback.stop(owner)
                } else {
                    playback.claim(owner, videoKey(post), media.video, muted = startMuted)
                }
            }
    }
    DisposableEffect(owner) { onDispose { playback.release(owner) } }
}

private fun pickVideo(info: LazyListLayoutInfo, posts: Map<String, Post>, isVeiled: (Post) -> Boolean): Post? {
    val top = info.viewportStartOffset
    val bottom = info.viewportEndOffset
    val middle = (top + bottom) / 2
    return info.visibleItemsInfo.mapNotNull { item ->
        // By key, not by index: the "skipped" notice may be the first row.
        val post = posts[item.key] ?: return@mapNotNull null
        if (post.media !is Media.Video || isVeiled(post)) return@mapNotNull null
        val start = item.offset
        val end = item.offset + item.size
        val visible = (minOf(end, bottom) - maxOf(start, top)).toFloat() / item.size.coerceAtLeast(1)
        if (visible < 0.6f) null else Triple(post, visible, abs((start + end) / 2 - middle))
    }.sortedWith(compareByDescending<Triple<Post, Float, Int>> { it.second }.thenBy { it.third }).firstOrNull()?.first
}

private fun kindOf(post: Post): String = when (post.media) {
    Media.None -> "text"
    is Media.Image -> "image"
    is Media.Video -> "video"
    is Media.Gallery -> "gallery"
    is Media.Link -> "link"
}

fun titleOf(feed: Feed): String = when (feed) {
    Feed.Following -> "Your subreddits"
    Feed.FrontPage -> "Home"
    is Feed.Sub -> if (feed.name.startsWith("u_")) "u/${feed.name.removePrefix("u_")}" else "r/${feed.name}"
    is Feed.Multi -> feed.displayName
}

@Composable
private fun FeedTitle(title: String, subtitle: String, onClick: (() -> Unit)?) {
    Row(
        Modifier.then(if (onClick != null) Modifier.clickable(onClickLabel = "Choose feed", onClick = onClick) else Modifier),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column {
            Text(title, style = MaterialTheme.typography.titleLarge, color = Up.palette.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = MaterialTheme.typography.labelMedium, color = Up.palette.inkFaint)
        }
        if (onClick != null) {
            Spacer(Modifier.width(2.dp))
            Icon(Icons.Rounded.ExpandMore, null, tint = Up.palette.inkMuted)
        }
    }
}

@Composable
internal fun Footer(graph: AppGraph, loadingMore: Boolean, end: Boolean, error: String?, retry: () -> Unit) {
    Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) {
        when {
            loadingMore -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.5.dp, color = Up.palette.brand)
                WaitingNote(graph)
            }
            error != null -> TextButton(onClick = retry) { Text("Couldn't load more. Try again") }
            end -> Text("You're all caught up", style = MaterialTheme.typography.labelMedium, color = Up.palette.inkFaint)
        }
    }
}

@Composable
fun Centered(content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) { content() }
}

@Composable
fun Message(title: String, body: String) {
    Text(title, style = MaterialTheme.typography.titleLarge, color = Up.palette.ink, textAlign = TextAlign.Center)
    Spacer(Modifier.size(8.dp))
    Text(body, style = MaterialTheme.typography.bodyMedium, color = Up.palette.inkMuted, textAlign = TextAlign.Center)
}

fun sortLabel(sort: Sort, time: TimeRange): String {
    val name = sort.name.lowercase().replaceFirstChar { it.uppercase() }
    return if (sort.timed) "$name · ${timeLabel(time)}" else name
}

fun timeLabel(t: TimeRange) = when (t) {
    TimeRange.HOUR -> "Past hour"
    TimeRange.DAY -> "Today"
    TimeRange.WEEK -> "This week"
    TimeRange.MONTH -> "This month"
    TimeRange.YEAR -> "This year"
    TimeRange.ALL -> "All time"
}

/**
 * Subscriptions Reddit couldn't load, left out of home (decision 4). Shown
 * until dismissed; they are tried again after a day, or when your
 * subscription list changes.
 */
@Composable
private fun SkippedNotice(names: List<String>, modifier: Modifier = Modifier) {
    var dismissed by rememberSaveable(names) { mutableStateOf(false) }
    if (dismissed) return
    val p = Up.palette
    Row(
        modifier
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .fillMaxWidth()
            .clip(Shapes.card)
            .background(p.card)
            .padding(start = 16.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                if (names.size == 1) "Skipped 1 subreddit Reddit couldn't load" else "Skipped ${names.size} subreddits Reddit couldn't load",
                style = MaterialTheme.typography.titleSmall,
                color = p.ink,
            )
            Text(
                names.joinToString(", ") { if (it.startsWith("u_")) "u/" + it.removePrefix("u_") else "r/$it" },
                style = MaterialTheme.typography.bodySmall,
                color = p.ink,
            )
            Text(
                "They may be banned, private or deleted. Unsubscribe on Reddit to stop seeing this.",
                style = MaterialTheme.typography.bodySmall,
                color = p.inkMuted,
            )
        }
        IconButton(onClick = { dismissed = true }) { Icon(Icons.Rounded.Close, "Dismiss") }
    }
}

/** Fresher posts are waiting above (decision 29); tap to put them on top. */
@Composable
private fun NewPostsPill(onClick: () -> Unit) {
    val p = Up.palette
    Row(
        Modifier
            .clip(Shapes.pill)
            .background(p.brand)
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(Icons.Rounded.ArrowUpward, null, tint = Color.White, modifier = Modifier.size(18.dp))
        Text("New posts", style = MaterialTheme.typography.labelLarge, color = Color.White)
    }
}
