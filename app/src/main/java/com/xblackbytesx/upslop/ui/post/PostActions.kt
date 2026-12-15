// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.ui.post

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.xblackbytesx.upslop.AppGraph
import com.xblackbytesx.upslop.data.Mark
import com.xblackbytesx.upslop.data.Settings
import com.xblackbytesx.upslop.data.shareUrl
import com.xblackbytesx.upslop.media.Playback
import com.xblackbytesx.upslop.reddit.Feed
import com.xblackbytesx.upslop.reddit.Media
import com.xblackbytesx.upslop.reddit.Post
import com.xblackbytesx.upslop.reddit.Vote
import com.xblackbytesx.upslop.ui.FeedKey
import com.xblackbytesx.upslop.ui.LocalNav
import com.xblackbytesx.upslop.ui.MediaKey
import com.xblackbytesx.upslop.ui.Nav
import com.xblackbytesx.upslop.ui.PostKey
import com.xblackbytesx.upslop.ui.UserKey
import com.xblackbytesx.upslop.ui.common.RedditLink
import com.xblackbytesx.upslop.ui.common.openInBrowser
import com.xblackbytesx.upslop.ui.common.share

/**
 * Everything a card can do, in one stable object, so cards take a single
 * parameter and skip recomposition when their post did not change.
 */
@Stable
class PostActions(private val graph: AppGraph, private val nav: Nav, private val context: Context) {
    val playback: Playback get() = graph.playback
    val settings: Settings get() = graph.settings.current

    fun mark(name: String): State<Mark> = graph.interactions.mark(name)

    fun vote(name: String, original: Vote, target: Vote) = graph.interactions.vote(name, original, target)
    fun save(name: String, saved: Boolean) = graph.interactions.save(name, saved)

    fun openPost(post: Post) {
        graph.posts.put(post)
        nav.go(PostKey(post.id))
    }

    fun openMedia(post: Post, index: Int = 0) {
        graph.posts.put(post)
        if (post.media is Media.Link) openLink((post.media as Media.Link).url) else nav.go(MediaKey(post.name, index))
    }

    fun openSub(name: String) = nav.go(FeedKey(Feed.Sub(name)))

    /** A user's posts and comments (decision 35); deleted accounts have none to show. */
    fun openUser(name: String) {
        if (isUser(name)) nav.go(UserKey(name))
    }

    /** Reddit links stay in UpSlop; everything else opens in your browser. */
    fun openLink(url: String) {
        when (val link = RedditLink.parse(url)) {
            is RedditLink.ToFeed -> nav.go(FeedKey(link.feed))
            is RedditLink.ToPost -> nav.go(PostKey(link.postId))
            is RedditLink.ToUser -> openUser(link.name)
            null -> openInBrowser(context, url)
        }
    }

    fun share(post: Post) = share(context, post.title, post.shareUrl)
}

@Composable
fun rememberPostActions(graph: AppGraph): PostActions {
    val nav = LocalNav.current
    val context = LocalContext.current
    return remember(graph, nav, context) { PostActions(graph, nav, context) }
}

/** Whether [name] is an account that can be opened: not "[deleted]" or empty. */
fun isUser(name: String?): Boolean = !name.isNullOrBlank() && name != "[deleted]" && !name.startsWith("[")
