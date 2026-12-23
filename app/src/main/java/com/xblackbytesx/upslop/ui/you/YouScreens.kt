// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.ui.you

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Reply
import androidx.compose.material.icons.automirrored.rounded.Sort
import androidx.compose.material.icons.rounded.AlternateEmail
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.Mail
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.xblackbytesx.upslop.AppGraph
import com.xblackbytesx.upslop.data.Seen
import com.xblackbytesx.upslop.data.Session
import com.xblackbytesx.upslop.notify.SystemInboxNotifier
import com.xblackbytesx.upslop.reddit.InboxItem
import com.xblackbytesx.upslop.reddit.InboxKind
import com.xblackbytesx.upslop.reddit.Page
import com.xblackbytesx.upslop.reddit.Post
import com.xblackbytesx.upslop.reddit.RedditException
import com.xblackbytesx.upslop.reddit.SignInRequired
import com.xblackbytesx.upslop.reddit.Sort
import com.xblackbytesx.upslop.reddit.Subreddit
import com.xblackbytesx.upslop.reddit.TimeRange
import com.xblackbytesx.upslop.reddit.UserComment
import com.xblackbytesx.upslop.reddit.UserItem
import com.xblackbytesx.upslop.reddit.UserProfile
import com.xblackbytesx.upslop.ui.LocalNav
import com.xblackbytesx.upslop.ui.PostKey
import com.xblackbytesx.upslop.ui.ReplyKey
import com.xblackbytesx.upslop.ui.common.Format
import com.xblackbytesx.upslop.ui.common.Segments
import com.xblackbytesx.upslop.ui.common.TopBarInsets
import com.xblackbytesx.upslop.ui.common.WaitingNote
import com.xblackbytesx.upslop.ui.feed.Centered
import com.xblackbytesx.upslop.ui.feed.Footer
import com.xblackbytesx.upslop.ui.feed.JoinButton
import com.xblackbytesx.upslop.ui.feed.LoadMoreEffect
import com.xblackbytesx.upslop.ui.feed.Message
import com.xblackbytesx.upslop.ui.markdown.LinkHandler
import com.xblackbytesx.upslop.ui.markdown.LocalLinkHandler
import com.xblackbytesx.upslop.ui.markdown.Markdown
import com.xblackbytesx.upslop.ui.markdown.MarkdownParser
import com.xblackbytesx.upslop.ui.markdown.MdBlock
import com.xblackbytesx.upslop.ui.post.ActionIcon
import com.xblackbytesx.upslop.ui.post.ConfirmDelete
import com.xblackbytesx.upslop.ui.post.OwnComment
import com.xblackbytesx.upslop.ui.post.OwnMenu
import com.xblackbytesx.upslop.ui.post.PostActions
import com.xblackbytesx.upslop.ui.post.PostCard
import com.xblackbytesx.upslop.ui.post.SaveButton
import com.xblackbytesx.upslop.ui.post.VotePill
import com.xblackbytesx.upslop.ui.post.isUser
import com.xblackbytesx.upslop.ui.post.rememberPostActions
import com.xblackbytesx.upslop.ui.theme.Shapes
import com.xblackbytesx.upslop.ui.theme.Up
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Saved, History and Inbox (decision 33): lists Reddit keeps for your
// account, paged like a feed, never cached on the phone.

data class ListState<T>(
    val items: List<T> = emptyList(),
    val loading: Boolean = true,
    val refreshing: Boolean = false,
    val loadingMore: Boolean = false,
    val end: Boolean = false,
    val error: String? = null,
)

/** One Reddit listing, page by page. [onPage] sees every page as it arrives. */
class PagedViewModel<T : Any>(
    private val load: suspend (after: String?) -> Page<T>,
    private val nameOf: (T) -> String,
    private val onPage: (List<T>) -> Unit = {},
) : ViewModel() {
    private val _state = MutableStateFlow(ListState<T>())
    val state: StateFlow<ListState<T>> = _state.asStateFlow()
    private var after: String? = null
    private var job: Job? = null

    init {
        first()
    }

    fun refresh() = first()

    /** Changes the shown items in place, such as an entry now read. */
    fun change(transform: (List<T>) -> List<T>) = _state.update { it.copy(items = transform(it.items)) }

    private fun first() {
        job?.cancel()
        _state.update { it.copy(refreshing = it.items.isNotEmpty(), loading = it.items.isEmpty(), loadingMore = false, error = null) }
        job = viewModelScope.launch {
            try {
                val page = load(null)
                after = page.after
                onPage(page.items)
                _state.value = ListState(items = page.items, loading = false, end = page.after == null || page.items.isEmpty())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(loading = false, refreshing = false, error = message(e)) }
            }
        }
    }

    fun loadMore() {
        val s = _state.value
        if (s.loading || s.loadingMore || s.refreshing || s.end || s.items.isEmpty()) return
        val from = after ?: return
        _state.update { it.copy(loadingMore = true, error = null) }
        job = viewModelScope.launch {
            try {
                val page = load(from)
                after = page.after
                onPage(page.items)
                _state.update { st ->
                    val shown = st.items.mapTo(HashSet(), nameOf)
                    st.copy(
                        items = st.items + page.items.filter { nameOf(it) !in shown },
                        loadingMore = false,
                        end = page.after == null || page.items.isEmpty(),
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(loadingMore = false, error = message(e)) }
            }
        }
    }

    private fun message(e: Exception): String = when (e) {
        is SignInRequired -> "Signed out."
        is RedditException -> e.message ?: "Something went wrong."
        else -> "Something went wrong (${e.javaClass.simpleName})."
    }
}

/** A post or comment in a list, its text parsed before it is drawn (decision 19). */
data class UserRow(val item: UserItem, val blocks: List<MdBlock> = emptyList()) {
    val name: String get() = item.name
}

private suspend fun Page<UserItem>.parsed(): Page<UserRow> = withContext(Dispatchers.Default) {
    Page(items.map { UserRow(it, if (it is UserItem.CommentItem) MarkdownParser.parse(it.comment.body, it.comment.media) else emptyList()) }, after)
}

// The lists hold on to the values they were opened with (the account, tab and
// sort): they outlive the composition that made them, and its state with it.

/** Reddit's votes and saves for what a page brought, unless yours are newer (decision 30). */
private fun Session.learn(posts: List<Post>, comments: List<UserComment> = emptyList()) {
    this.posts.put(posts)
    interactions.reconcile(posts.map { Seen(it.name, it.vote, it.saved) } + comments.map { Seen(it.name, it.vote, it.saved) })
}

private fun Session.learnRows(rows: List<UserRow>) = learn(
    rows.mapNotNull { (it.item as? UserItem.PostItem)?.post },
    rows.mapNotNull { (it.item as? UserItem.CommentItem)?.comment },
)

private enum class SavedTab(val label: String, val type: String?) { ALL("All", null), POSTS("Posts", "links"), COMMENTS("Comments", "comments") }

/** Everything you saved on Reddit, from any app, newest save first. */
@Composable
fun SavedScreen(graph: AppGraph) {
    var tab by rememberSaveable { mutableStateOf(SavedTab.ALL) }
    val user = graph.auth.username.orEmpty()
    val type = tab.type
    val vm: PagedViewModel<UserRow> = viewModel(key = "saved-$tab") {
        val session = graph.session
        PagedViewModel({ session.api.saved(user, it, type).parsed() }, { it.name }) { session.learnRows(it) }
    }
    val state by vm.state.collectAsStateWithLifecycle()
    ListPage(
        graph, "Saved", state, listKey = tab, onRefresh = vm::refresh, onMore = vm::loadMore,
        empty = "Nothing saved yet" to "Tap the bookmark on a post or comment and it shows up here.",
        tabs = { Segments(SavedTab.entries, tab, { it.label }, Modifier.padding(horizontal = 12.dp)) { tab = it } },
    ) { actions -> userItems(state.items, graph, actions) }
}

private enum class HistoryTab(val label: String, val up: Boolean) { UP("Upvoted", true), DOWN("Downvoted", false) }

/** Posts you voted on: Reddit's own record, so votes from other apps are here too. */
@Composable
fun HistoryScreen(graph: AppGraph) {
    var tab by rememberSaveable { mutableStateOf(HistoryTab.UP) }
    val user = graph.auth.username.orEmpty()
    val up = tab.up
    val vm: PagedViewModel<Post> = viewModel(key = "history-$tab") {
        val session = graph.session
        PagedViewModel({ session.api.voted(user, up, it) }, { it.name }) { session.learn(it) }
    }
    val state by vm.state.collectAsStateWithLifecycle()
    val settings by graph.settings.settings.collectAsStateWithLifecycle()
    ListPage(
        graph, "History", state, listKey = tab, onRefresh = vm::refresh, onMore = vm::loadMore,
        empty = "No votes yet" to "Posts you vote on show up here, newest vote first.",
        tabs = { Segments(HistoryTab.entries, tab, { it.label }, Modifier.padding(horizontal = 12.dp)) { tab = it } },
    ) { actions ->
        items(state.items, key = { it.name }, contentType = { "post" }) { post ->
            PostCard(post, settings, actions, showSub = true, modifier = Modifier.animateItem())
        }
    }
}

private enum class InboxTab(val label: String) { INBOX("Inbox"), SCORES("Your scores") }

/**
 * Replies, mentions and messages, and the scores of what you posted
 * (decision 33). Opening an entry marks it read; a reply opens its thread
 * at the reply.
 */
@Composable
fun InboxScreen(graph: AppGraph) {
    var tab by rememberSaveable { mutableStateOf(InboxTab.INBOX) }
    val user = graph.auth.username.orEmpty()
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val session = remember { graph.session }
    val inbox: PagedViewModel<InboxItem> = viewModel(key = "inbox") {
        PagedViewModel({ session.api.inbox(it) }, { it.name }) { session.inbox.seen(it) }
    }
    // Asked for once you open its tab, not before: requests are counted (decision 10).
    val scores: PagedViewModel<UserRow>? = if (tab == InboxTab.INBOX) null else viewModel(key = "scores") {
        PagedViewModel({ session.api.overview(user, it).parsed() }, { it.name }) { session.learnRows(it) }
    }
    val inboxState by inbox.state.collectAsStateWithLifecycle()
    val scoresState = scores?.state?.collectAsStateWithLifecycle()?.value
    val own = scores?.let { rememberOwnComments(graph, it, snackbar) }
    val state = scoresState ?: inboxState
    // On the account's scope: opening an entry leaves this page, which must not cut the request off.
    fun markRead(name: String) {
        session.scope.launch { runCatching { session.inbox.markRead(listOf(name)) } }
    }
    fun read(names: List<String>) = inbox.change { list -> list.map { if (it.name in names) it.copy(unread = false) else it } }
    // A reply sent from here (decision 34): say so, and the entry you answered is read. This page
    // isn't composed while the reply screen is on top, so it reads the last reply when it comes back.
    LaunchedEffect(Unit) {
        session.replies.last.collect { sent ->
            if (sent == null) return@collect
            val item = inbox.state.value.items.firstOrNull { it.name == sent.parent } ?: return@collect
            session.replies.handled(sent)
            if (item.unread) {
                read(listOf(item.name))
                markRead(item.name)
            }
            snackbar.showSnackbar("Reply sent")
        }
    }

    ListPage(
        graph, "Inbox", state, listKey = tab, snackbar = snackbar,
        onRefresh = { scores?.refresh() ?: inbox.refresh() },
        onMore = { scores?.loadMore() ?: inbox.loadMore() },
        empty = if (tab == InboxTab.INBOX) {
            "Nothing here yet" to "Replies to your posts and comments, mentions and messages show up here."
        } else {
            "Nothing posted yet" to "Your posts and comments show up here with their scores."
        },
        tabs = { Segments(InboxTab.entries, tab, { it.label }, Modifier.padding(horizontal = 12.dp)) { tab = it } },
        actions = {
            if (tab == InboxTab.INBOX && inboxState.items.any { it.unread }) {
                IconButton(onClick = {
                    scope.launch {
                        runCatching { session.inbox.markAllRead() }
                            .onSuccess { read(inboxState.items.map { it.name }) }
                            .onFailure { snackbar.showSnackbar("Couldn't mark everything read.") }
                    }
                }) { Icon(Icons.Rounded.DoneAll, "Mark all read") }
            }
        },
    ) { actions ->
        if (scoresState == null) {
            items(inboxState.items, key = { it.name }, contentType = { "inbox" }) { item ->
                val onReply = item.author?.let { author ->
                    { nav.go(ReplyKey(item.name, "u/$author", Format.preview(item.body, 400))) }
                }
                InboxRow(item, Modifier.animateItem(), onReply) {
                    if (item.unread) {
                        read(listOf(item.name))
                        markRead(item.name)
                    }
                    if (item.postId != null) nav.go(PostKey(item.postId!!, item.commentId))
                }
            }
        } else {
            userItems(scoresState.items, graph, actions, own ?: { null })
        }
    }
}

private fun LazyListScope.userItems(
    list: List<UserRow>,
    graph: AppGraph,
    actions: PostActions,
    own: (UserComment) -> OwnComment? = { null },
) {
    items(list, key = { it.name }, contentType = { if (it.item is UserItem.PostItem) "post" else "comment" }) { row ->
        when (val item = row.item) {
            is UserItem.PostItem -> PostCard(item.post, graph.settings.current, actions, showSub = true, modifier = Modifier.animateItem())
            is UserItem.CommentItem -> UserCommentCard(item.comment, row.blocks, actions, Modifier.animateItem(), own(item.comment))
        }
    }
}

/**
 * Edit and delete for your comments in a list (decision 35): the delete
 * dialog, and an edit applied when you come back from the edit screen
 * (this page isn't composed while it's open, so it reads the last edit).
 */
@Composable
private fun rememberOwnComments(graph: AppGraph, vm: PagedViewModel<UserRow>, snackbar: SnackbarHostState): (UserComment) -> OwnComment? {
    val nav = LocalNav.current
    val scope = rememberCoroutineScope()
    val session = remember { graph.session }
    val me = graph.auth.username
    var deleting by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) {
        session.replies.lastEdit.collect { c ->
            if (c == null || vm.state.value.items.none { it.name == c.name }) return@collect
            session.replies.editHandled(c)
            val blocks = withContext(Dispatchers.Default) { MarkdownParser.parse(c.body, c.media) }
            vm.change { list ->
                list.map { row ->
                    val old = row.item
                    if (old is UserItem.CommentItem && old.name == c.name) UserRow(UserItem.CommentItem(old.comment.copy(body = c.body, media = c.media)), blocks) else row
                }
            }
        }
    }
    deleting?.let { name ->
        ConfirmDelete(onDismiss = { deleting = null }) {
            deleting = null
            scope.launch {
                try {
                    session.scope.async { session.replies.delete(name) }.await()
                    vm.change { list -> list.filterNot { it.name == name } }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    snackbar.showSnackbar((e as? RedditException)?.message ?: "Couldn't delete the comment.")
                }
            }
        }
    }
    return { c ->
        if (me != null && c.author.equals(me, ignoreCase = true)) {
            OwnComment(
                onEdit = { nav.go(ReplyKey(c.name, null, "", edit = true, body = c.body)) },
                onDelete = { deleting = c.name },
            )
        } else {
            null
        }
    }
}

private enum class UserTab(val label: String) { POSTS("Posts"), COMMENTS("Comments") }

private val USER_SORTS = listOf(Sort.NEW to "New", Sort.HOT to "Hot", Sort.TOP to "Top of all time")

/**
 * Anyone's posts and comments (decision 35), opened from a name on a card,
 * a comment or a u/name link. Your own comments get edit and delete.
 */
@Composable
fun UserScreen(graph: AppGraph, name: String) {
    var tab by rememberSaveable { mutableStateOf(UserTab.POSTS) }
    var sort by rememberSaveable { mutableStateOf(Sort.NEW) }
    var sortOpen by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val settings by graph.settings.settings.collectAsStateWithLifecycle()
    val order = sort
    val posts: PagedViewModel<Post> = viewModel(key = "user-$name-posts-$sort") {
        val session = graph.session
        PagedViewModel({ session.api.userPosts(name, order, TimeRange.ALL, it) }, { it.name }) { session.learn(it) }
    }
    // Asked for once you open its tab, not before: requests are counted (decision 10).
    val comments: PagedViewModel<UserRow>? = if (tab == UserTab.POSTS) null else viewModel(key = "user-$name-comments") {
        val session = graph.session
        PagedViewModel({ session.api.userComments(name, it).parsed() }, { it.name }) { session.learnRows(it) }
    }
    val postsState by posts.state.collectAsStateWithLifecycle()
    val commentsState = comments?.state?.collectAsStateWithLifecycle()?.value
    // Karma and age: nice to have, so a failure only leaves the line out.
    val profile by produceState<UserProfile?>(null, name) { value = runCatching { graph.api.profile(name) }.getOrNull() }
    val own = comments?.let { rememberOwnComments(graph, it, snackbar) }
    val onPosts = tab == UserTab.POSTS
    val scope = rememberCoroutineScope()
    val me = graph.auth.username

    ListPage(
        graph, "u/$name", commentsState ?: postsState, listKey = "$tab-$sort", snackbar = snackbar,
        onRefresh = { comments?.refresh() ?: posts.refresh() },
        onMore = { comments?.loadMore() ?: posts.loadMore() },
        empty = if (onPosts) "No posts" to "Nothing posted by u/$name that Reddit shows." else "No comments" to "No comments by u/$name that Reddit shows.",
        tabs = {
            Column {
                profile?.let { ProfileLine(it) }
                Segments(UserTab.entries, tab, { it.label }, Modifier.padding(horizontal = 12.dp)) { tab = it }
            }
        },
        actions = {
            // Following someone puts everything they post in your home feed (decision 36).
            if (me == null || !name.equals(me, ignoreCase = true)) {
                JoinButton(
                    graph,
                    "u_$name",
                    about = { Subreddit("u_$name", "", profile?.iconUrl, over18 = false, subscribers = 0) },
                    onError = { m -> scope.launch { snackbar.showSnackbar(m) } },
                )
            }
            if (onPosts) {
                Box {
                    IconButton(onClick = { sortOpen = true }) { Icon(Icons.AutoMirrored.Rounded.Sort, "Sort") }
                    DropdownMenu(sortOpen, onDismissRequest = { sortOpen = false }, containerColor = Up.palette.raised) {
                        USER_SORTS.forEach { (s, label) ->
                            DropdownMenuItem(
                                text = { Text(label, color = if (s == sort) Up.palette.up else Up.palette.ink) },
                                onClick = {
                                    sortOpen = false
                                    sort = s
                                },
                            )
                        }
                    }
                }
            }
        },
    ) { actions ->
        if (commentsState == null) {
            items(postsState.items, key = { it.name }, contentType = { "post" }) { post ->
                PostCard(post, settings, actions, showSub = true, modifier = Modifier.animateItem())
            }
        } else {
            userItems(commentsState.items, graph, actions, own ?: { null })
        }
    }
}

@Composable
private fun ProfileLine(profile: UserProfile) {
    val since = if (profile.created > 0) {
        " · on Reddit since " + Instant.ofEpochSecond(profile.created).atZone(ZoneId.systemDefault()).year
    } else {
        ""
    }
    Text(
        if (profile.suspended) "This account is suspended." else "${Format.count(profile.karma)} karma$since",
        style = MaterialTheme.typography.labelLarge,
        color = Up.palette.inkMuted,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ListPage(
    graph: AppGraph,
    title: String,
    state: ListState<*>,
    listKey: Any,
    onRefresh: () -> Unit,
    onMore: () -> Unit,
    empty: Pair<String, String>,
    tabs: @Composable () -> Unit,
    snackbar: SnackbarHostState = remember { SnackbarHostState() },
    actions: @Composable RowScope.() -> Unit = {},
    content: LazyListScope.(PostActions) -> Unit,
) {
    val nav = LocalNav.current
    val postActions = rememberPostActions(graph)
    val bar = TopAppBarDefaults.pinnedScrollBehavior()
    LaunchedEffect(Unit) { graph.interactions.errors.collect { snackbar.showSnackbar(it) } }
    CompositionLocalProvider(LocalLinkHandler provides LinkHandler { postActions.openLink(it) }) {
        Scaffold(
            containerColor = Up.palette.background,
            snackbarHost = { SnackbarHost(snackbar) },
            topBar = {
                TopAppBar(
                    windowInsets = TopBarInsets,
                    scrollBehavior = bar,
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Up.palette.background, scrolledContainerColor = Up.palette.background),
                    navigationIcon = { IconButton(onClick = { nav.back() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
                    title = { Text(title, style = MaterialTheme.typography.titleLarge, color = Up.palette.ink) },
                    actions = actions,
                )
            },
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding())) {
                tabs()
                Spacer(Modifier.height(6.dp))
                PullToRefreshBox(isRefreshing = state.refreshing, onRefresh = onRefresh, modifier = Modifier.fillMaxSize()) {
                    AnimatedContent(
                        targetState = when {
                            state.items.isNotEmpty() -> "list"
                            state.loading -> "loading"
                            state.error != null -> "error"
                            else -> "empty"
                        },
                        transitionSpec = { fadeIn(tween(220)) togetherWith fadeOut(tween(120)) },
                        label = "listState",
                    ) { what ->
                        when (what) {
                            "list" -> key(listKey) {
                                val list = rememberLazyListState()
                                LoadMoreEffect(list, enabled = !state.loading && !state.refreshing && state.error == null, onMore)
                                LazyColumn(
                                    state = list,
                                    modifier = Modifier.fillMaxSize(),
                                    contentPadding = PaddingValues(top = 4.dp, bottom = 12.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()),
                                ) {
                                    content(postActions)
                                    item(key = "footer", contentType = "footer") {
                                        Footer(graph, state.loadingMore, state.end, state.error, onMore)
                                    }
                                }
                            }
                            "loading" -> Centered {
                                CircularProgressIndicator(color = Up.palette.brand)
                                WaitingNote(graph)
                            }
                            "error" -> Centered {
                                Message("Couldn't load this list", state.error.orEmpty())
                                TextButton(onClick = onRefresh) { Text("Try again") }
                            }
                            else -> Centered { Message(empty.first, empty.second) }
                        }
                    }
                }
            }
        }
    }
}

/** A comment outside its thread: the post it belongs to on top; tap to open the thread at it. */
@Composable
private fun UserCommentCard(c: UserComment, blocks: List<MdBlock>, actions: PostActions, modifier: Modifier = Modifier, own: OwnComment? = null) {
    val p = Up.palette
    val nav = LocalNav.current
    Column(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 5.dp)
            .clip(Shapes.card)
            .background(p.card)
            .then(if (p.cardEdge.alpha > 0f) Modifier.border(1.dp, p.cardEdge, Shapes.card) else Modifier)
            .clickable(onClickLabel = "Open comment") { nav.go(PostKey(c.postId, c.id)) }
            .padding(start = 14.dp, end = 6.dp, top = 12.dp, bottom = 6.dp),
    ) {
        Text(
            "r/${c.subreddit} · ${c.postTitle}",
            style = MaterialTheme.typography.labelLarge,
            color = p.inkMuted,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(end = 8.dp),
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                "u/${c.author}",
                style = MaterialTheme.typography.labelMedium,
                color = p.inkFaint,
                modifier = Modifier.clip(Shapes.chip).clickable(enabled = isUser(c.author), onClickLabel = "Open u/${c.author}") { actions.openUser(c.author) },
            )
            Text(" · ${Format.age(c.created)}", style = MaterialTheme.typography.labelMedium, color = p.inkFaint)
        }
        Spacer(Modifier.height(6.dp))
        Box(Modifier.padding(end = 8.dp)) { Markdown(blocks, style = MaterialTheme.typography.bodyMedium) }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            VotePill(c.name, c.vote, c.score, c.scoreHidden, actions, compact = true)
            Spacer(Modifier.weight(1f))
            SaveButton(c.name, c.saved, actions, compact = true)
            own?.let { OwnMenu(it) }
        }
    }
}

@Composable
private fun InboxRow(item: InboxItem, modifier: Modifier, onReply: (() -> Unit)?, onClick: () -> Unit) {
    val p = Up.palette
    // Messages have nowhere to go: a tap shows all of it. Replies open their thread.
    var expanded by rememberSaveable(item.name) { mutableStateOf(false) }
    Row(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 4.dp)
            .clip(Shapes.card)
            .background(p.card)
            .then(if (p.cardEdge.alpha > 0f) Modifier.border(1.dp, p.cardEdge, Shapes.card) else Modifier)
            .clickable {
                if (item.postId == null) expanded = !expanded
                onClick()
            }
            .padding(14.dp),
    ) {
        Icon(
            when (item.kind) {
                InboxKind.MESSAGE -> Icons.Rounded.Mail
                InboxKind.MENTION -> Icons.Rounded.AlternateEmail
                else -> Icons.AutoMirrored.Rounded.Reply
            },
            null,
            tint = if (item.unread) p.up else p.inkMuted,
            modifier = Modifier.size(20.dp),
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    SystemInboxNotifier.headline(item),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = if (item.unread) FontWeight.Bold else FontWeight.Normal,
                    color = p.ink,
                    modifier = Modifier.weight(1f),
                )
                if (item.unread) Box(Modifier.size(8.dp).clip(Shapes.pill).background(p.up))
            }
            val where = listOfNotNull(item.subreddit?.let { "r/$it" }, item.postTitle, Format.age(item.created)).joinToString(" · ")
            Text(where, style = MaterialTheme.typography.labelMedium, color = p.inkFaint, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(4.dp))
            if (expanded) {
                Markdown(remember(item.body) { MarkdownParser.parse(item.body) }, style = MaterialTheme.typography.bodyMedium)
            } else {
                Text(
                    remember(item.body) { Format.preview(item.body) },
                    style = MaterialTheme.typography.bodyMedium,
                    color = p.inkMuted,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (onReply != null) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    ActionIcon(Icons.AutoMirrored.Rounded.Reply, "Reply to u/${item.author}", p.inkMuted, compact = true, onClick = onReply)
                }
            }
        }
    }
}
