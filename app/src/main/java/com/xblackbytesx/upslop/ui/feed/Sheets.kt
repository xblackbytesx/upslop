// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.ui.feed

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Inbox
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PersonAdd
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.ViewAgenda
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.SheetState
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Text
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import com.xblackbytesx.upslop.AppGraph
import com.xblackbytesx.upslop.data.NsfwMode
import com.xblackbytesx.upslop.reddit.Feed
import com.xblackbytesx.upslop.reddit.RedditException
import com.xblackbytesx.upslop.reddit.Sort
import com.xblackbytesx.upslop.reddit.Subreddit
import com.xblackbytesx.upslop.reddit.TimeRange
import com.xblackbytesx.upslop.ui.FeedKey
import com.xblackbytesx.upslop.ui.HistoryKey
import com.xblackbytesx.upslop.ui.InboxKey
import com.xblackbytesx.upslop.ui.LocalNav
import com.xblackbytesx.upslop.ui.SavedKey
import com.xblackbytesx.upslop.ui.UserKey
import com.xblackbytesx.upslop.ui.common.Format
import com.xblackbytesx.upslop.ui.common.addAccount
import com.xblackbytesx.upslop.ui.post.SubIcon
import com.xblackbytesx.upslop.ui.theme.Motion
import com.xblackbytesx.upslop.ui.theme.Shapes
import com.xblackbytesx.upslop.ui.theme.Up
import com.xblackbytesx.upslop.ui.theme.rememberHaptics
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/** Sort, then time range for the sorts that have one. Choosing a sort without a range closes the sheet. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SortSheet(sort: Sort, time: TimeRange, sorts: List<Sort>, onDismiss: () -> Unit, onPick: (Sort, TimeRange) -> Unit) {
    val haptics = rememberHaptics()
    var chosen by remember { mutableStateOf(sort) }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Up.palette.raised, sheetState = fullSheet()) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
            Text("Sort", style = MaterialTheme.typography.titleLarge, color = Up.palette.ink, modifier = Modifier.padding(start = 8.dp, bottom = 8.dp))
            sorts.forEach { s ->
                SheetRow(
                    label = s.name.lowercase().replaceFirstChar { it.uppercase() },
                    selected = s == chosen,
                ) {
                    haptics.tick()
                    chosen = s
                    if (!s.timed) {
                        onPick(s, time)
                        onDismiss()
                    }
                }
            }
            AnimatedVisibility(chosen.timed, enter = expandVertically(Motion.settle()) + fadeIn(), exit = shrinkVertically(Motion.settle()) + fadeOut()) {
                Column(Modifier.padding(top = 8.dp, start = 8.dp)) {
                    Text("From", style = MaterialTheme.typography.labelLarge, color = Up.palette.inkMuted)
                    Spacer(Modifier.height(8.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        TimeRange.entries.forEach { t ->
                            FilterChip(
                                selected = chosen == sort && t == time,
                                onClick = {
                                    haptics.tick()
                                    onPick(chosen, t)
                                    onDismiss()
                                },
                                label = { Text(timeLabel(t)) },
                                shape = Shapes.pill,
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = Up.palette.upSoft,
                                    selectedLabelColor = Up.palette.up,
                                ),
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * The feeds you can open (decision 5): your merged subscriptions, your
 * multireddits, every subreddit and person you follow, filterable as you
 * type. Typing also searches Reddit for subreddits to open or join
 * (decision 36).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FeedsSheet(graph: AppGraph, onDismiss: () -> Unit) {
    val nav = LocalNav.current
    val haptics = rememberHaptics()
    val following by graph.following.snapshot.collectAsStateWithLifecycle()
    val query = rememberTextFieldState()
    val scope = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    // With the front page as home nothing else may have fetched the list yet (decision 32).
    LaunchedEffect(Unit) {
        if (graph.following.snapshot.value.fetchedAt != 0L && !graph.following.isStale) return@LaunchedEffect
        refreshing = true
        runCatching { graph.following.refresh() }
        refreshing = false
    }
    fun go(key: NavKey) {
        haptics.tick()
        onDismiss()
        nav.go(key)
    }
    fun open(feed: Feed) = go(FeedKey(feed))
    val context = LocalContext.current
    val accounts by graph.auth.accounts.collectAsStateWithLifecycle()
    // Reddit's subreddit search, a moment after you stop typing (decision 36).
    val nsfw = graph.settings.current.nsfw
    var found by remember { mutableStateOf<List<Subreddit>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var searchError by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        snapshotFlow { searchTerm(query.text.toString()) }.distinctUntilChanged().collectLatest { term ->
            searchError = null
            if (term == null) {
                found = emptyList()
                searching = false
                return@collectLatest
            }
            searching = true
            delay(SEARCH_DELAY_MS)
            found = try {
                graph.api.searchSubreddits(term, nsfw != NsfwMode.HIDE).filterNot { nsfw == NsfwMode.HIDE && it.over18 }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                searchError = (e as? RedditException)?.message ?: "Couldn't search Reddit."
                emptyList()
            }
            searching = false
        }
    }
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = Up.palette.raised, sheetState = fullSheet()) {
        val q = query.text.toString().trim().lowercase()
        val multis = following.multis.filter { q.isEmpty() || it.displayName.lowercase().contains(q) }
        val (people, subs) = following.subreddits
            .filter { q.isEmpty() || it.name.lowercase().contains(q.removePrefix("u/").removePrefix("r/")) || it.title.lowercase().contains(q) }
            .partition { it.isProfile }
        // Results already listed above aren't repeated; one you just joined stays here, as Joined.
        val listed = subs.mapTo(HashSet()) { it.name.lowercase() }
        val elsewhere = found.filterNot { it.name.lowercase() in listed }
        val typedUser = USER_QUERY.find(q)?.groupValues?.get(1)
        Column(Modifier.fillMaxHeight(0.92f)) {
            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    state = query,
                    modifier = Modifier.weight(1f),
                    placeholder = { Text("Find or search subreddits") },
                    leadingIcon = { Icon(Icons.Rounded.Search, null) },
                    lineLimits = androidx.compose.foundation.text.input.TextFieldLineLimits.SingleLine,
                    shape = Shapes.pill,
                    colors = OutlinedTextFieldDefaults.colors(
                        unfocusedBorderColor = Up.palette.outline,
                        focusedBorderColor = Up.palette.brand,
                    ),
                )
                Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                    if (refreshing) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = Up.palette.brand)
                    } else {
                        IconButton(onClick = {
                            refreshing = true
                            scope.launch {
                                runCatching { graph.following.refresh() }.onFailure { haptics.reject() }
                                refreshing = false
                            }
                        }) { Icon(Icons.Rounded.Refresh, "Refresh the list", tint = Up.palette.inkMuted) }
                    }
                }
            }
            LazyColumn(Modifier.fillMaxWidth(), contentPadding = androidx.compose.foundation.layout.PaddingValues(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 32.dp)) {
                // Your accounts, one tap apart (decision 38).
                if (q.isEmpty()) {
                    item(key = "accounts-h") { Header("Accounts") }
                    items(accounts, key = { "a-" + it.id }) { a ->
                        FeedRow(
                            Icons.Rounded.AccountCircle,
                            "u/${a.username}",
                            when {
                                a.active -> "In use"
                                !a.signedIn -> "Signed out. Tap to sign in again"
                                else -> "Tap to switch"
                            },
                            selected = a.active,
                        ) {
                            when {
                                a.active -> haptics.tick()
                                !a.signedIn -> {
                                    haptics.tick()
                                    onDismiss()
                                    addAccount(context, graph)
                                }
                                else -> {
                                    haptics.confirm()
                                    onDismiss()
                                    graph.switchTo(a.id)
                                }
                            }
                        }
                    }
                    item(key = "add-account") {
                        FeedRow(Icons.Rounded.PersonAdd, "Add an account", "Each account keeps its own feeds, inbox and history") {
                            haptics.tick()
                            onDismiss()
                            addAccount(context, graph)
                        }
                    }
                    item(key = "feeds-h") { Header("Feeds") }
                }
                if (q.isEmpty()) {
                    item(key = "home") {
                        val peopleCount = following.subreddits.count { it.isProfile }
                        val subCount = following.subreddits.size - peopleCount
                        FeedRow(
                            Icons.Rounded.Home,
                            "Home",
                            "$subCount subreddits" + if (peopleCount > 0) ", $peopleCount ${if (peopleCount == 1) "person" else "people"} followed" else " followed",
                        ) {
                            haptics.tick()
                            onDismiss()
                        }
                    }
                    // Lists Reddit keeps for your account (decision 33).
                    item(key = "saved") {
                        FeedRow(Icons.Rounded.Bookmark, "Saved", "Posts and comments you saved") { go(SavedKey) }
                    }
                    item(key = "history") {
                        FeedRow(Icons.Rounded.History, "History", "Posts you voted on") { go(HistoryKey) }
                    }
                    item(key = "inbox") {
                        FeedRow(Icons.Rounded.Inbox, "Inbox", "Replies, mentions, messages and your scores") { go(InboxKey) }
                    }
                }
                if (multis.isNotEmpty()) {
                    item(key = "multis-h") { Header("Multireddits") }
                    items(multis, key = { "m-" + it.path }) { m ->
                        FeedRow(Icons.Rounded.ViewAgenda, m.displayName, "${m.subreddits.size} subreddits") {
                            open(Feed.Multi(m.path, m.displayName))
                        }
                    }
                }
                if (typedUser != null) {
                    item(key = "typed-user") {
                        FeedRow(Icons.Rounded.Person, "u/$typedUser", "Open their posts and comments") { go(UserKey(typedUser)) }
                    }
                }
                // People you follow open their profile, where everything they post is (decision 36).
                if (people.isNotEmpty()) {
                    item(key = "people-h") { Header("People") }
                    items(people, key = { "p-" + it.name }) { s ->
                        SubRow(s, null, onClick = { go(UserKey(s.name.removePrefix("u_"))) })
                    }
                }
                if (subs.isNotEmpty()) {
                    item(key = "subs-h") { Header("Subreddits") }
                    items(subs, key = { "s-" + it.name }) { s -> SubRow(s, null, onClick = { open(Feed.Sub(s.name)) }) }
                }
                if (searchTerm(query.text.toString()) != null) {
                    item(key = "found-h") { Header("On Reddit") }
                    when {
                        elsewhere.isNotEmpty() -> items(elsewhere, key = { "f-" + it.name }) { s ->
                            SubRow(
                                s,
                                "${Format.count(s.subscribers.coerceAtMost(Int.MAX_VALUE.toLong()).toInt())} members" + if (s.over18) " · NSFW" else "",
                                onClick = { open(Feed.Sub(s.name)) },
                            ) { JoinButton(graph, s.name, about = { s }) }
                        }
                        searching -> item(key = "found-wait") { Note("Searching Reddit") }
                        else -> item(key = "found-none") { Note(searchError ?: "No other subreddits found.") }
                    }
                }
            }
        }
    }
}

/** A subreddit or person in the sheet, with an optional line under the name and a button at the end. */
@Composable
private fun SubRow(s: Subreddit, subtitle: String?, onClick: () -> Unit, trailing: (@Composable () -> Unit)? = null) {
    Row(
        Modifier.fillMaxWidth().clip(Shapes.chip).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SubIcon(s.name, s.iconUrl, 32)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(s.label, style = MaterialTheme.typography.bodyLarge, color = Up.palette.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            subtitle?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Up.palette.inkFaint, maxLines = 1) }
        }
        trailing?.let {
            Spacer(Modifier.width(8.dp))
            it()
        }
    }
}

@Composable
private fun Note(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = Up.palette.inkFaint,
        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
    )
}

/** What to search Reddit for: the typed text without "r/", or null when it's too short or names a person. */
internal fun searchTerm(typed: String): String? {
    val t = typed.trim().removePrefix("/").removePrefix("r/")
    return t.takeIf { it.length >= 2 && !USER_QUERY.matches(typed.trim().lowercase()) }
}

/** "u/name" typed into the sheet: offered as a profile to open. */
private val USER_QUERY = Regex("^/?u/([a-z0-9_-]{3,20})$")

private const val SEARCH_DELAY_MS = 400L

@Composable
private fun Header(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = Up.palette.inkMuted,
        modifier = Modifier.padding(start = 12.dp, top = 16.dp, bottom = 6.dp),
    )
}

@Composable
private fun FeedRow(icon: ImageVector, title: String, subtitle: String, selected: Boolean = false, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(Shapes.chip).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(32.dp).clip(Shapes.pill).background(Up.palette.upSoft), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = Up.palette.up, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = Up.palette.ink)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = Up.palette.inkFaint)
        }
        if (selected) Icon(Icons.Rounded.Check, null, tint = Up.palette.up)
    }
}

@Composable
private fun SheetRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(Shapes.chip).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge, color = if (selected) Up.palette.up else Up.palette.ink, modifier = Modifier.weight(1f))
        if (selected) Icon(Icons.Rounded.Check, null, tint = Up.palette.up)
    }
}

/** A sheet that opens fully, never half way. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun fullSheet(): SheetState = rememberBottomSheetState(SheetValue.Hidden, setOf(SheetValue.Hidden, SheetValue.Expanded))
