// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.ui.common

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.core.net.toUri
import com.xblackbytesx.upslop.reddit.Feed
import java.net.URI

/**
 * Opens [url] in a Custom Tab of your default browser when it supports
 * them, else in the browser itself. No WebView of our own: your browser
 * keeps its own cookies, blockers and password manager (decision 9).
 * The Custom Tabs extras are set by hand, so no library is needed. A link
 * that is not one for the web ([webUrl]) does nothing.
 */
fun openInBrowser(context: Context, url: String, ephemeral: Boolean = false) {
    val target = webUrl(url) ?: return
    val intent = Intent(Intent.ACTION_VIEW, target.toUri()).apply {
        putExtras(Bundle().apply { putBinder("android.support.customtabs.extra.SESSION", null) })
        // The tab's own share button stays off; the post has its own.
        putExtra("androidx.browser.customtabs.extra.SHARE_STATE", 2)
        // Adding an account (decision 38): a tab without the browser's cookies, so Reddit asks who you are.
        // Browsers that don't know the extra ignore it.
        if (ephemeral) putExtra("androidx.browser.customtabs.extra.ENABLE_EPHEMERAL_BROWSING", true)
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
    try {
        context.startActivity(intent)
    } catch (_: ActivityNotFoundException) {
        // No browser at all; nothing sensible to do.
    }
}

/**
 * [url] as something a browser (or mail app) may be handed. Links come from
 * strangers' comments, so any other scheme, which could reach into another
 * app, is refused (null). A path alone is Reddit's own.
 */
fun webUrl(url: String): String? = when {
    url.startsWith("//") -> "https:$url"
    url.startsWith("/") -> "https://www.reddit.com$url"
    url.substringBefore(':', "").lowercase() in setOf("https", "http", "mailto") -> url
    else -> null
}

fun share(context: Context, title: String, url: String) {
    val send = Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_SUBJECT, title)
        putExtra(Intent.EXTRA_TEXT, url)
    }
    context.startActivity(Intent.createChooser(send, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

/**
 * Reddit links that UpSlop can open itself: a subreddit, a multireddit,
 * or a post's comments. Anything else goes to the browser.
 */
sealed interface RedditLink {
    data class ToFeed(val feed: Feed) : RedditLink
    data class ToPost(val postId: String) : RedditLink

    /** A user's profile: their posts and comments (decision 35). */
    data class ToUser(val name: String) : RedditLink

    companion object {
        private val hosts = setOf("reddit.com", "www.reddit.com", "old.reddit.com", "new.reddit.com", "np.reddit.com", "m.reddit.com", "redd.it")
        private val sub = Regex("^/r/([A-Za-z0-9_]{2,21})/?$")
        private val post = Regex("^/r/[A-Za-z0-9_]+/comments/([a-z0-9]{3,12})(/.*)?$")
        private val shortPost = Regex("^/([a-z0-9]{3,12})/?$")
        private val multi = Regex("^/(?:user|u)/([A-Za-z0-9_-]{2,30})/m/([A-Za-z0-9_]{2,50})/?$")
        private val bareSub = Regex("^/?r/([A-Za-z0-9_]{2,21})/?$")
        private val user = Regex("^/(?:user|u)/([A-Za-z0-9_-]{2,30})/?$")
        private val bareUser = Regex("^/?u/([A-Za-z0-9_-]{2,30})/?$")

        fun parse(url: String): RedditLink? {
            bareSub.matchEntire(url)?.let { return ToFeed(Feed.Sub(it.groupValues[1])) }
            bareUser.matchEntire(url)?.let { return ToUser(it.groupValues[1]) }
            val uri = runCatching { URI(url) }.getOrNull() ?: return null
            if (uri.scheme != null && uri.scheme != "https" && uri.scheme != "http") return null
            val host = uri.host?.lowercase()
            if (host != null && host !in hosts) return null
            val path = uri.path ?: return null
            if (host == "redd.it") return shortPost.matchEntire(path)?.let { ToPost(it.groupValues[1]) }
            post.matchEntire(path)?.let { return ToPost(it.groupValues[1]) }
            sub.matchEntire(path)?.let { return ToFeed(Feed.Sub(it.groupValues[1])) }
            multi.matchEntire(path)?.let {
                return ToFeed(Feed.Multi("/user/${it.groupValues[1]}/m/${it.groupValues[2]}", it.groupValues[2]))
            }
            user.matchEntire(path)?.let { return ToUser(it.groupValues[1]) }
            return null
        }
    }
}
