// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.ui.comments

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Reply
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Lock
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.xblackbytesx.upslop.AppGraph
import com.xblackbytesx.upslop.data.CardMediaShape
import com.xblackbytesx.upslop.reddit.CommentSort
import com.xblackbytesx.upslop.reddit.InlineMedia
import com.xblackbytesx.upslop.reddit.Media
import com.xblackbytesx.upslop.reddit.Post
import com.xblackbytesx.upslop.ui.LocalNav
import com.xblackbytesx.upslop.ui.PictureKey
import com.xblackbytesx.upslop.ui.PostKey
import com.xblackbytesx.upslop.ui.ReplyKey
import com.xblackbytesx.upslop.ui.common.Format
import com.xblackbytesx.upslop.ui.common.TopBarInsets
import com.xblackbytesx.upslop.ui.common.WaitingNote
import com.xblackbytesx.upslop.ui.feed.Centered
import com.xblackbytesx.upslop.ui.feed.Message
import com.xblackbytesx.upslop.ui.markdown.InlineMediaHost
import com.xblackbytesx.upslop.ui.markdown.LinkHandler
import com.xblackbytesx.upslop.ui.markdown.LocalInlineMedia
import com.xblackbytesx.upslop.ui.markdown.LocalLinkHandler
import com.xblackbytesx.upslop.ui.markdown.Markdown
import com.xblackbytesx.upslop.ui.markdown.MdBlock
import com.xblackbytesx.upslop.ui.post.ActionIcon
import com.xblackbytesx.upslop.ui.post.CardMedia
import com.xblackbytesx.upslop.ui.post.ConfirmDelete
import com.xblackbytesx.upslop.ui.post.MetaLine
import com.xblackbytesx.upslop.ui.post.OwnComment
import com.xblackbytesx.upslop.ui.post.OwnMenu
import com.xblackbytesx.upslop.ui.post.PostActions
import com.xblackbytesx.upslop.ui.post.SaveButton
import com.xblackbytesx.upslop.ui.post.ShareButton
import com.xblackbytesx.upslop.ui.post.Tag
import com.xblackbytesx.upslop.ui.post.VotePill
import com.xblackbytesx.upslop.ui.post.isUser
import com.xblackbytesx.upslop.ui.post.rememberPostActions
import com.xblackbytesx.upslop.ui.theme.Shapes
import com.xblackbytesx.upslop.ui.theme.Up
import com.xblackbytesx.upslop.ui.theme.rememberHaptics

/**
 * A post with its comments (decision 19). Tap a comment to fold its
 * thread; the arrows on its line vote. Threads are told apart by thin
 * colored rails, one per level.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PostScreen(graph: AppGraph, postId: String, comment: String? = null) {
    val vm: PostViewModel = viewModel(key = "post-$postId-$comment") { PostViewModel(graph, postId, comment) }
    val state by vm.state.collectAsStateWithLifecycle()
    val settings by graph.settings.settings.collectAsStateWithLifecycle()
    val nav = LocalNav.current
    val actions = rememberPostActions(graph)
    val haptics = rememberHaptics()
    val list = rememberLazyListState()
    val snackbar = remember { SnackbarHostState() }
    val bar = TopAppBarDefaults.pinnedScrollBehavior()
    LaunchedEffect(Unit) { graph.interactions.errors.collect { snackbar.showSnackbar(it) } }
    LaunchedEffect(state.error, state.rows.isEmpty()) {
        if (state.error != null && state.rows.isNotEmpty()) snackbar.showSnackbar(state.error!!)
    }
    val post = state.post
    val windowWidth = LocalWindowInfo.current.containerSize.width
    // Pictures and gifs in the text (decision 22): data saver keeps gifs still until opened.
    val media = remember(nav, settings.dataSaver, windowWidth) {
        object : InlineMediaHost {
            override val animate = !settings.dataSaver

            override fun open(media: InlineMedia) {
                val shown = if (animate && media.gif != null) media.gif!! else media.picture.bestFor(windowWidth).url
                val full = media.gif ?: media.picture.source.url
                nav.go(PictureKey(full, shown, media.picture.source.width, media.picture.source.height))
            }
        }
    }
    val jump = settings.jumpButton && state.rows.isNotEmpty()
    // Locked and archived threads take no replies (decision 34).
    val canReply = post != null && !post.locked && !post.archived
    // Your own comments can be edited and deleted (decision 35); deleting asks first.
    val me = graph.auth.username
    var deleting by remember { mutableStateOf<String?>(null) }
    deleting?.let { name ->
        ConfirmDelete(onDismiss = { deleting = null }) {
            deleting = null
            haptics.confirm()
            vm.delete(name)
        }
    }
    // Your reply, once sent: scroll to it (the post, the sort row and "Show all comments" come first).
    LaunchedEffect(state.jumpTo, state.rows) {
        val name = state.jumpTo ?: return@LaunchedEffect
        val i = state.rows.indexOfFirst { it.key == name }
        if (i < 0) return@LaunchedEffect
        list.animateScrollToItem(i + (if (post != null) 2 else 0) + (if (state.focused) 1 else 0))
        vm.jumped()
    }

    CompositionLocalProvider(LocalLinkHandler provides LinkHandler { actions.openLink(it) }, LocalInlineMedia provides media) {
        Scaffold(
            modifier = Modifier.fillMaxSize().nestedScroll(bar.nestedScrollConnection),
            containerColor = Up.palette.background,
            snackbarHost = { SnackbarHost(snackbar) },
            topBar = {
                TopAppBar(
                    windowInsets = TopBarInsets,
                    scrollBehavior = bar,
                    colors = TopAppBarDefaults.topAppBarColors(containerColor = Up.palette.background, scrolledContainerColor = Up.palette.card),
                    navigationIcon = { IconButton(onClick = { nav.back() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
                    title = {
                        Text(
                            post?.let { "r/${it.subreddit}" }.orEmpty(),
                            style = MaterialTheme.typography.titleMedium,
                            color = Up.palette.ink,
                            modifier = Modifier.clickable(enabled = post != null) { post?.let { actions.openSub(it.subreddit) } },
                        )
                    },
                )
            },
        ) { padding ->
            PullToRefreshBox(
                isRefreshing = state.loading && state.rows.isNotEmpty(),
                onRefresh = {
                    haptics.threshold()
                    vm.refresh()
                },
                modifier = Modifier.fillMaxSize().padding(top = padding.calculateTopPadding()),
            ) {
                LazyColumn(
                    state = list,
                    modifier = Modifier.fillMaxSize(),
                    // Room under the last comment for the jump button wherever it sits.
                    contentPadding = PaddingValues(bottom = (if (jump) 84.dp else 24.dp) + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()),
                ) {
                    if (post != null) {
                        item(key = "post", contentType = "post") {
                            PostHeader(post, state.postBlocks, settings, actions, onReply = if (canReply) {
                                { nav.go(ReplyKey(post.name, "u/${post.author}", post.title, op = post.author)) }
                            } else null)
                        }
                        item(key = "sort", contentType = "sort") {
                            SortRow(post, state.sort) {
                                haptics.tick()
                                vm.setSort(it)
                            }
                        }
                    }
                    if (state.focused) {
                        item(key = "all", contentType = "all") {
                            TextButton(onClick = { nav.go(PostKey(postId)) }, modifier = Modifier.padding(horizontal = 8.dp)) {
                                Text("Show all comments")
                            }
                        }
                    }
                    when {
                        state.rows.isEmpty() && state.loading -> item(key = "loading") {
                            Column(Modifier.fillMaxWidth().padding(40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                CircularProgressIndicator(color = Up.palette.brand)
                                WaitingNote(graph)
                            }
                        }
                        state.rows.isEmpty() && state.error != null -> item(key = "error") {
                            Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Message("Couldn't load the comments", state.error.orEmpty())
                                TextButton(onClick = { vm.refresh() }) { Text("Try again") }
                            }
                        }
                        state.rows.isEmpty() -> item(key = "none") {
                            Text(
                                "No comments yet.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = Up.palette.inkFaint,
                                modifier = Modifier.fillMaxWidth().padding(32.dp),
                            )
                        }
                    }
                    items(state.rows, key = { it.key }, contentType = { if (it is CommentRow.Item) "comment" else "more" }) { row ->
                        when (row) {
                            is CommentRow.Item -> CommentItem(
                                row, actions, Modifier.animateItem(),
                                own = if (me != null && row.comment.author.equals(me, ignoreCase = true)) {
                                    OwnComment(
                                        onEdit = {
                                            nav.go(ReplyKey(row.comment.name, null, "", op = post?.author, edit = true, body = row.comment.body))
                                        },
                                        onDelete = { deleting = row.comment.name },
                                    )
                                } else null,
                                onReply = if (canReply) {
                                    { nav.go(ReplyKey(row.comment.name, "u/${row.comment.author}", Format.preview(row.comment.body, 400), op = post?.author)) }
                                } else null,
                            ) {
                                haptics.tick()
                                vm.toggle(row.comment.name)
                            }
                            is CommentRow.More -> MoreItem(row, Modifier.animateItem()) { vm.loadMore(row.more) }
                        }
                    }
                }
                if (jump) {
                    JumpButton(
                        x = settings.jumpButtonX,
                        y = settings.jumpButtonY,
                        onMoved = { x, y -> graph.settings.update { it.copy(jumpButtonX = x, jumpButtonY = y) } },
                        list = list,
                        // The post and the sort row come before the comments.
                        firstRow = if (post != null) 2 else 0,
                        rows = state.rows,
                    )
                }
                if (post == null && !state.loading && state.error != null) {
                    Centered {
                        Message("Couldn't open this post", state.error.orEmpty())
                        TextButton(onClick = { vm.refresh() }) { Text("Try again") }
                    }
                }
            }
        }
    }
}

@Composable
private fun PostHeader(post: Post, blocks: List<MdBlock>, settings: com.xblackbytesx.upslop.data.Settings, actions: PostActions, onReply: (() -> Unit)?) {
    val p = Up.palette
    Column(Modifier.fillMaxWidth().background(p.card).padding(bottom = 4.dp)) {
        if (post.media !is Media.None && !(post.media is Media.Link && (post.media as Media.Link).picture == null)) {
            Box(Modifier.padding(8.dp)) { CardMedia(post, settings, actions, maxAspect = 0.62f, shape = CardMediaShape.NATURAL) }
        }
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            MetaLine(post, showSub = true, actions)
            Text(post.title, style = MaterialTheme.typography.headlineSmall, color = p.ink)
            if (blocks.isNotEmpty()) Markdown(blocks, style = MaterialTheme.typography.bodyLarge)
            val link = post.media as? Media.Link
            if (link != null) {
                Text(
                    link.url,
                    style = MaterialTheme.typography.bodyMedium,
                    color = p.link,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.clip(Shapes.chip).clickable { actions.openLink(link.url) }.padding(vertical = 4.dp),
                )
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            VotePill(post.name, post.vote, post.score, post.scoreHidden, actions, enabled = !post.archived && !post.locked)
            if (post.upvoteRatio > 0f) {
                Text("${(post.upvoteRatio * 100).toInt()}% up", style = MaterialTheme.typography.labelMedium, color = p.inkFaint)
            }
            if (post.locked) Icon(Icons.Rounded.Lock, "Locked", tint = p.inkFaint, modifier = Modifier.size(16.dp))
            Spacer(Modifier.weight(1f))
            if (onReply != null) ActionIcon(Icons.AutoMirrored.Rounded.Reply, "Reply", p.inkMuted, onClick = onReply)
            SaveButton(post.name, post.saved, actions)
            ShareButton { actions.share(post) }
        }
    }
}

@Composable
private fun SortRow(post: Post, sort: CommentSort, onSort: (CommentSort) -> Unit) {
    val p = Up.palette
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("${Format.count(post.numComments)} comments", style = MaterialTheme.typography.titleSmall, color = p.ink, modifier = Modifier.weight(1f))
        Box {
            Row(
                Modifier.clip(Shapes.pill).background(p.sunken).clickable { open = true }.padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(label(sort), style = MaterialTheme.typography.labelLarge, color = p.ink)
                Icon(Icons.Rounded.ExpandMore, null, tint = p.inkMuted, modifier = Modifier.size(20.dp))
            }
            DropdownMenu(open, onDismissRequest = { open = false }, containerColor = p.raised) {
                CommentSort.entries.forEach { s ->
                    DropdownMenuItem(
                        text = { Text(label(s), color = if (s == sort) p.up else p.ink) },
                        onClick = {
                            open = false
                            onSort(s)
                        },
                    )
                }
            }
        }
    }
}

private fun label(s: CommentSort) = when (s) {
    CommentSort.CONFIDENCE -> "Best"
    CommentSort.TOP -> "Top"
    CommentSort.NEW -> "New"
    CommentSort.CONTROVERSIAL -> "Controversial"
    CommentSort.OLD -> "Old"
    CommentSort.QA -> "Q&A"
}

/** One rail color per depth, muted so the text stays in front. */
private val railColors = listOf(
    Color(0xFFFF6A33), Color(0xFF5B8DEF), Color(0xFF3DBE8B), Color(0xFFE0A526), Color(0xFFB86BE0), Color(0xFF39B8C9),
)

@Composable
private fun Rails(depth: Int) {
    if (depth == 0) return
    Row(Modifier.fillMaxHeight()) {
        repeat(depth) { level ->
            Spacer(Modifier.width(if (level == 0) 12.dp else 10.dp))
            Box(Modifier.width(2.dp).fillMaxHeight().background(railColors[level % railColors.size].copy(alpha = 0.45f), Shapes.pill))
        }
    }
}

@Composable
private fun CommentItem(row: CommentRow.Item, actions: PostActions, modifier: Modifier, own: OwnComment?, onReply: (() -> Unit)?, onToggle: () -> Unit) {
    val p = Up.palette
    val c = row.comment
    Row(
        modifier.fillMaxWidth().height(IntrinsicSize.Min).background(p.background)
            .clickable(onClickLabel = if (row.collapsed) "Expand thread" else "Collapse thread", onClick = onToggle),
    ) {
        Rails(c.depth)
        Column(Modifier.weight(1f).padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 6.dp).animateContentSize()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        c.author,
                        style = MaterialTheme.typography.labelLarge,
                        color = when {
                            c.distinguished == "moderator" -> Color(0xFF3DBE8B)
                            c.isSubmitter -> p.up
                            else -> p.ink
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false)
                            .clip(Shapes.chip)
                            .clickable(enabled = isUser(c.author), onClickLabel = "Open u/${c.author}") { actions.openUser(c.author) },
                    )
                    if (c.isSubmitter) Tag("OP", p.up)
                    c.flair?.let { Tag(it, p.inkMuted, filled = true) }
                    Text(
                        Format.age(c.created) + if (c.edited) " · edited" else "",
                        style = MaterialTheme.typography.labelMedium,
                        color = p.inkFaint,
                        maxLines = 1,
                    )
                    if (row.collapsed) Tag("+${row.hidden}", p.inkMuted, filled = true)
                }
                AnimatedVisibility(!row.collapsed) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (onReply != null) ActionIcon(Icons.AutoMirrored.Rounded.Reply, "Reply", p.inkMuted, compact = true, onClick = onReply)
                        SaveButton(c.name, c.saved, actions, compact = true)
                        VotePill(c.name, c.vote, c.score, c.scoreHidden, actions, compact = true)
                        own?.let { OwnMenu(it) }
                    }
                }
            }
            if (!row.collapsed) {
                Spacer(Modifier.height(2.dp))
                Markdown(row.blocks, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

@Composable
private fun MoreItem(row: CommentRow.More, modifier: Modifier, onClick: () -> Unit) {
    val p = Up.palette
    Row(modifier.fillMaxWidth().height(IntrinsicSize.Min).background(p.background).clickable(enabled = !row.loading, onClick = onClick)) {
        Rails(row.depth)
        Row(Modifier.padding(start = 12.dp, top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            if (row.loading) {
                CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = p.brand)
                Spacer(Modifier.width(8.dp))
            }
            Text(
                when {
                    row.more.children.isEmpty() -> "Continue this thread"
                    row.more.count == 1 -> "1 more reply"
                    else -> "${row.more.count} more replies"
                },
                style = MaterialTheme.typography.labelLarge,
                color = p.link,
            )
        }
    }
}
