// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.reddit

import kotlinx.serialization.Serializable

/** Your vote on a post or comment. */
@Serializable
enum class Vote(val dir: Int) {
    UP(1), NONE(0), DOWN(-1);

    companion object {
        fun of(likes: Boolean?) = when (likes) {
            true -> UP
            false -> DOWN
            null -> NONE
        }
    }
}

@Serializable
data class ImageRef(val url: String, val width: Int, val height: Int) {
    val aspect: Float get() = if (width > 0 && height > 0) width.toFloat() / height else 0f
}

/** One picture with Reddit's downscaled copies, smallest first. */
@Serializable
data class Picture(val source: ImageRef, val previews: List<ImageRef>) {
    /**
     * The smallest copy at least [widthPx] wide, so a card never downloads
     * the 4000 px original (decision 13). The source when none is big enough.
     */
    fun bestFor(widthPx: Int): ImageRef =
        previews.firstOrNull { it.width >= widthPx } ?: source.takeIf { it.width > 0 } ?: previews.lastOrNull() ?: source

    val aspect: Float get() = source.aspect.takeIf { it > 0f } ?: previews.lastOrNull()?.aspect ?: 0f
}

/** A playable stream. [hls] when Reddit gives one (it carries audio), else [mp4]. */
@Serializable
data class VideoRef(
    val hls: String?,
    val dash: String?,
    val mp4: String?,
    val width: Int,
    val height: Int,
    val durationSec: Int,
    /** Silent loop: Reddit gifs, imgur gifv. Plays muted and repeats, no audio controls. */
    val isGif: Boolean,
    val hasAudio: Boolean,
) {
    val aspect: Float get() = if (width > 0 && height > 0) width.toFloat() / height else 16f / 9f
    val best: String? get() = hls ?: dash ?: mp4
}

@Serializable
data class GalleryItem(val id: String, val picture: Picture?, val video: VideoRef?, val caption: String?) {
    val aspect: Float get() = video?.aspect ?: picture?.aspect ?: 1f
}

/**
 * A picture, gif or emote that Reddit hosts inside a comment or a text
 * post (`media_metadata`), keyed by its media id (decision 22). The body
 * names it with `![gif](id)`, or with a bare preview.redd.it link.
 */
@Serializable
data class InlineMedia(
    val id: String,
    /** The still: the original with Reddit's smaller copies. For a gif the original is the gif itself. */
    val picture: Picture,
    /** The animated gif, when it moves. */
    val gif: String?,
    /** Subreddit emotes: drawn in the line of text, not as a block. */
    val emote: Boolean,
) {
    val aspect: Float get() = picture.aspect.takeIf { it > 0f } ?: 1f
}

/** What a post shows on top of its card (decision 11). Resolved once, in [Parse]. */
@Serializable
sealed interface Media {
    @Serializable
    data object None : Media
    @Serializable
    data class Image(val picture: Picture) : Media
    @Serializable
    data class Gallery(val items: List<GalleryItem>) : Media
    @Serializable
    data class Video(val video: VideoRef, val poster: Picture?) : Media
    /** A link to somewhere else, with Reddit's preview picture when it has one. */
    @Serializable
    data class Link(val url: String, val domain: String, val picture: Picture?) : Media
}

@Serializable
data class Post(
    val id: String,
    /** "t3_" + id: what vote, save and comments use. */
    val name: String,
    val subreddit: String,
    val subredditIcon: String?,
    val author: String,
    val title: String,
    /** Markdown, already unescaped (raw_json=1). Empty for link posts. */
    val selftext: String,
    val score: Int,
    val upvoteRatio: Float,
    val numComments: Int,
    /** Epoch seconds. */
    val created: Long,
    val permalink: String,
    val url: String,
    val domain: String,
    val isSelf: Boolean,
    val over18: Boolean,
    val spoiler: Boolean,
    val stickied: Boolean,
    val locked: Boolean,
    val archived: Boolean,
    val vote: Vote,
    val saved: Boolean,
    val flair: String?,
    val media: Media,
    val scoreHidden: Boolean = false,
    val crosspostFrom: String? = null,
    /** Pictures inside the text of a self post, by media id. */
    val inlineMedia: Map<String, InlineMedia> = emptyMap(),
)

@Serializable
sealed interface CommentNode {
    val name: String
    val depth: Int

    @Serializable
    data class Comment(
        val id: String,
        override val name: String,
        val parentName: String,
        val author: String,
        /** Markdown, already unescaped. */
        val body: String,
        val score: Int,
        val scoreHidden: Boolean,
        val vote: Vote,
        val saved: Boolean,
        val created: Long,
        override val depth: Int,
        val isSubmitter: Boolean,
        val stickied: Boolean,
        val distinguished: String?,
        val edited: Boolean,
        val flair: String?,
        val replies: List<CommentNode>,
        /** Pictures, gifs and emotes in [body], by media id. */
        val media: Map<String, InlineMedia> = emptyMap(),
    ) : CommentNode

    /** "Load N more": children Reddit did not send yet. [children] empty with [count] 0 means "continue this thread". */
    @Serializable
    data class More(
        val id: String,
        override val name: String,
        val parentName: String,
        override val depth: Int,
        val count: Int,
        val children: List<String>,
    ) : CommentNode
}

@Serializable
data class Subreddit(
    val name: String,
    val title: String,
    val iconUrl: String?,
    val over18: Boolean,
    val subscribers: Long,
    /** "user" for a followed profile (u_name), "public" etc. otherwise. */
    val type: String,
) {
    val isProfile: Boolean get() = name.startsWith("u_")
    val label: String get() = if (isProfile) "u/${name.removePrefix("u_")}" else "r/$name"
}

@Serializable
data class Multireddit(
    val name: String,
    val displayName: String,
    /** "/user/<owner>/m/<name>", the listing path. */
    val path: String,
    val subreddits: List<String>,
    val iconUrl: String?,
)

data class Me(val name: String, val iconUrl: String?, val over18: Boolean)

data class Page<T>(val items: List<T>, val after: String?)

/**
 * A comment outside its thread (your saved comments, your own comments):
 * it carries the post it belongs to, so it can be opened there.
 */
@Serializable
data class UserComment(
    val id: String,
    /** "t1_" + id. */
    val name: String,
    val author: String,
    /** Markdown, already unescaped. */
    val body: String,
    val score: Int,
    val scoreHidden: Boolean,
    val vote: Vote,
    val saved: Boolean,
    /** Epoch seconds. */
    val created: Long,
    val subreddit: String,
    /** The post's id, without "t3_". */
    val postId: String,
    val postTitle: String,
    val media: Map<String, InlineMedia> = emptyMap(),
)

/** One entry of a user listing that mixes posts and comments (saved, overview). */
@Serializable
sealed interface UserItem {
    val name: String

    @Serializable
    data class PostItem(val post: Post) : UserItem {
        override val name get() = post.name
    }

    @Serializable
    data class CommentItem(val comment: UserComment) : UserItem {
        override val name get() = comment.name
    }
}

/** A user's public profile (decision 35). */
data class UserProfile(
    val name: String,
    val karma: Int,
    /** Epoch seconds; 0 when Reddit doesn't say (suspended accounts). */
    val created: Long,
    val iconUrl: String?,
    val suspended: Boolean,
)

/** What Reddit made of a reply (decision 34). */
sealed interface Posted {
    /** A comment, ready to show in its thread. */
    data class Comment(val comment: CommentNode.Comment) : Posted

    /** A private message. */
    data class Message(val name: String) : Posted
}

/** What an inbox entry is (decision 33). */
@Serializable
enum class InboxKind { COMMENT_REPLY, POST_REPLY, MENTION, MESSAGE }

/** One inbox entry: a reply, a mention or a private message. */
@Serializable
data class InboxItem(
    /** "t1_..." for replies and mentions, "t4_..." for messages: what marking it read takes. */
    val name: String,
    val kind: InboxKind,
    /** Null for messages from Reddit itself or a subreddit's moderators. */
    val author: String?,
    val subject: String,
    /** Markdown, already unescaped. */
    val body: String,
    val subreddit: String?,
    val postTitle: String?,
    /** Replies and mentions: the post and the comment to open it at. */
    val postId: String?,
    val commentId: String?,
    /** Epoch seconds. */
    val created: Long,
    val unread: Boolean,
)

/** What a listing shows. */
@Serializable
sealed interface Feed {
    /** Your subscriptions, merged on the phone (decision 4): home when Settings say "Merged". */
    @Serializable
    data object Following : Feed

    /** Reddit's own front page, one listing (decision 32): home by default. */
    @Serializable
    data object FrontPage : Feed
    @Serializable
    data class Sub(val name: String) : Feed
    @Serializable
    data class Multi(val path: String, val displayName: String) : Feed
}

@Serializable
enum class Sort(val path: String, val timed: Boolean) {
    /** The front page only (decision 32); subreddits don't offer it. */
    BEST("best", false),
    HOT("hot", false),
    NEW("new", false),
    TOP("top", true),
    RISING("rising", false),
    CONTROVERSIAL("controversial", true),
}

@Serializable
enum class TimeRange(val param: String) { HOUR("hour"), DAY("day"), WEEK("week"), MONTH("month"), YEAR("year"), ALL("all") }

@Serializable
enum class CommentSort(val param: String) {
    CONFIDENCE("confidence"), TOP("top"), NEW("new"), CONTROVERSIAL("controversial"), OLD("old"), QA("qa"),
}
