// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.reddit

import java.net.URI
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull

/**
 * Reddit JSON to our models. Hand-written over the JSON tree rather than
 * generated: Reddit's shapes vary by post kind and age (`edited` is false or
 * a timestamp, `replies` is "" or a listing), and one odd post must never
 * fail a whole page. Every field read here is optional.
 */
object Parse {

    fun postListing(root: JsonElement): Page<Post> {
        val data = root.obj?.obj("data") ?: return Page(emptyList(), null)
        val posts = data.arr("children").orEmpty().mapNotNull { child ->
            val c = child.obj ?: return@mapNotNull null
            if (c.str("kind") != "t3") return@mapNotNull null
            c.obj("data")?.let { runCatching { post(it) }.getOrNull() }
        }
        return Page(posts, data.str("after"))
    }

    fun post(d: JsonObject): Post {
        val id = d.str("id").orEmpty()
        val isSelf = d.bool("is_self") == true
        val own = media(d)
        val crossParent = d.arr("crosspost_parent_list")?.firstOrNull()?.obj
        val media = if (crossParent != null && (own is Media.None || own is Media.Link && onHost(own.domain, "reddit.com"))) {
            media(crossParent)
        } else own
        val srDetail = d.obj("sr_detail")
        return Post(
            id = id,
            name = d.str("name") ?: "t3_$id",
            subreddit = d.str("subreddit").orEmpty(),
            subredditIcon = srDetail?.let { icon(it) },
            author = d.str("author") ?: "[deleted]",
            title = d.str("title").orEmpty(),
            selftext = d.str("selftext").orEmpty(),
            score = d.int("score") ?: 0,
            upvoteRatio = d.double("upvote_ratio")?.toFloat() ?: 0f,
            numComments = d.int("num_comments") ?: 0,
            created = d.long("created_utc") ?: 0,
            permalink = d.str("permalink").orEmpty(),
            url = d.str("url_overridden_by_dest") ?: d.str("url").orEmpty(),
            domain = d.str("domain").orEmpty(),
            isSelf = isSelf,
            over18 = d.bool("over_18") == true,
            spoiler = d.bool("spoiler") == true,
            stickied = d.bool("stickied") == true,
            locked = d.bool("locked") == true,
            archived = d.bool("archived") == true,
            vote = Vote.of(d.bool("likes")),
            saved = d.bool("saved") == true,
            flair = d.str("link_flair_text")?.takeIf { it.isNotBlank() },
            media = media,
            scoreHidden = d.bool("hide_score") == true,
            crosspostFrom = crossParent?.str("subreddit"),
            inlineMedia = if (isSelf) inlineMedia(d) else emptyMap(),
        )
    }

    // ---- media (decision 12) ----

    fun media(d: JsonObject): Media {
        gallery(d)?.let { return it }
        val redditVideo = d.obj("secure_media")?.obj("reddit_video") ?: d.obj("media")?.obj("reddit_video")
        val preview = d.obj("preview")
        val poster = preview?.let(::previewPicture)
        if (redditVideo != null) video(redditVideo, gif = false)?.let { return Media.Video(it, poster) }
        preview?.obj("reddit_video_preview")?.let { v -> video(v, gif = true)?.let { return Media.Video(it, poster) } }

        val url = d.str("url_overridden_by_dest") ?: d.str("url").orEmpty()
        val lower = url.substringBefore('?').lowercase()
        // An animated gif: Reddit transcodes it to mp4, which plays far cheaper than a gif decodes.
        preview?.arr("images")?.firstOrNull()?.obj?.obj("variants")?.obj("mp4")?.let { mp4 ->
            val src = mp4.obj("source")?.let(::imageRef)
            if (src != null) return Media.Video(VideoRef(null, null, src.url, src.width, src.height, 0, isGif = true, hasAudio = false), poster)
        }
        if (lower.endsWith(".gifv") && onHost(hostOf(url), "imgur.com")) {
            // Old posts link imgur over http, which the phone refuses (decision 9); it serves https just as well.
            val mp4 = "https://" + url.substringAfter("://").substringBefore('?').dropLast(5) + ".mp4"
            return Media.Video(VideoRef(null, null, mp4, poster?.source?.width ?: 0, poster?.source?.height ?: 0, 0, true, false), poster)
        }
        if (lower.endsWith(".mp4") && url.startsWith("https://")) {
            return Media.Video(VideoRef(null, null, url, poster?.source?.width ?: 0, poster?.source?.height ?: 0, 0, false, true), poster)
        }
        val isImage = d.str("post_hint") == "image" || IMAGE_EXT.any { lower.endsWith(it) }
        if (isImage && url.startsWith("https://")) {
            return Media.Image(poster ?: Picture(ImageRef(url, 0, 0), emptyList()))
        }
        if (d.bool("is_self") == true || url.isBlank()) return Media.None
        return Media.Link(url, d.str("domain") ?: hostOf(url), poster)
    }

    private fun gallery(d: JsonObject): Media.Gallery? {
        if (d.bool("is_gallery") != true) return null
        val meta = d.obj("media_metadata") ?: return null
        val order = d.obj("gallery_data")?.arr("items").orEmpty().mapNotNull { it.obj }
        val items = order.mapNotNull { item ->
            val mediaId = item.str("media_id") ?: return@mapNotNull null
            val m = meta.obj(mediaId) ?: return@mapNotNull null
            if (m.str("status") != "valid") return@mapNotNull null
            val s = m.obj("s") ?: return@mapNotNull null
            val w = s.int("x") ?: 0
            val h = s.int("y") ?: 0
            val previews = m.arr("p").orEmpty().mapNotNull { p -> p.obj?.let { galleryRef(it) } }.sortedBy { it.width }
            val caption = item.str("caption")?.takeIf { it.isNotBlank() }
            when (m.str("e")) {
                "AnimatedImage" -> {
                    val mp4 = s.str("mp4")
                    val still = previews.lastOrNull()?.let { Picture(it, previews) }
                    if (mp4 != null) {
                        GalleryItem(mediaId, still, VideoRef(null, null, mp4, w, h, 0, isGif = true, hasAudio = false), caption)
                    } else {
                        s.str("gif")?.let { GalleryItem(mediaId, Picture(ImageRef(it, w, h), previews), null, caption) }
                    }
                }
                "Image" -> s.str("u")?.let { GalleryItem(mediaId, Picture(ImageRef(it, w, h), previews), null, caption) }
                else -> null
            }
        }
        return if (items.isEmpty()) null else Media.Gallery(items)
    }

    /**
     * Pictures, gifs and emotes hosted for a comment or a self post
     * (decision 22). Only finished (`valid`) items; anything odd is left
     * out, and the body then shows its plain link. HTTPS is enforced for
     * all traffic by the platform (decision 9), as for every other picture.
     */
    fun inlineMedia(d: JsonObject): Map<String, InlineMedia> {
        val meta = d.obj("media_metadata") ?: return emptyMap()
        val out = LinkedHashMap<String, InlineMedia>()
        for ((id, e) in meta) {
            val m = e.obj ?: continue
            if (m.str("status") != "valid") continue
            val s = m.obj("s") ?: continue
            val w = s.int("x") ?: 0
            val h = s.int("y") ?: 0
            val previews = m.arr("p").orEmpty().mapNotNull { p -> p.obj?.let { galleryRef(it) } }.sortedBy { it.width }
            val item = when (m.str("e")) {
                "Image" -> s.str("u")?.let {
                    InlineMedia(id, Picture(ImageRef(it, w, h), previews), gif = null, emote = m.str("t") == "sticker" || id.startsWith("emote|"))
                }
                "AnimatedImage" -> s.str("gif")?.let {
                    InlineMedia(id, Picture(ImageRef(it, w, h), previews), gif = it, emote = id.startsWith("emote|"))
                }
                else -> null
            }
            if (item != null) out[id] = item
        }
        return out
    }

    private fun video(v: JsonObject, gif: Boolean): VideoRef? {
        val hls = v.str("hls_url")
        val dash = v.str("dash_url")
        val mp4 = v.str("fallback_url")
        if (hls == null && dash == null && mp4 == null) return null
        val isGif = v.bool("is_gif") ?: gif
        return VideoRef(
            hls = hls, dash = dash, mp4 = mp4,
            width = v.int("width") ?: 0,
            height = v.int("height") ?: 0,
            durationSec = v.int("duration") ?: 0,
            isGif = isGif,
            hasAudio = v.bool("has_audio") ?: !isGif,
        )
    }

    private fun previewPicture(preview: JsonObject): Picture? {
        val first = preview.arr("images")?.firstOrNull()?.obj ?: return null
        val source = first.obj("source")?.let(::imageRef) ?: return null
        val sizes = first.arr("resolutions").orEmpty().mapNotNull { it.obj?.let(::imageRef) }.sortedBy { it.width }
        return Picture(source, sizes)
    }

    private fun imageRef(o: JsonObject): ImageRef? {
        val url = o.str("url") ?: return null
        return ImageRef(url, o.int("width") ?: 0, o.int("height") ?: 0)
    }

    private fun galleryRef(o: JsonObject): ImageRef? {
        val url = o.str("u") ?: return null
        return ImageRef(url, o.int("x") ?: 0, o.int("y") ?: 0)
    }

    private fun icon(o: JsonObject): String? =
        // A subreddit without a new-style icon sends community_icon as "".
        listOf("community_icon", "icon_img").firstNotNullOfOrNull { key -> o.str(key)?.substringBefore('?')?.takeIf { it.startsWith("https://") } }

    private val IMAGE_EXT = listOf(".jpg", ".jpeg", ".png", ".webp", ".gif", ".avif")

    private fun hostOf(url: String) = runCatching { URI(url).host.orEmpty() }.getOrDefault("").removePrefix("www.")

    /** [host] is [site] or one of its subdomains, not merely a name that ends the same. */
    private fun onHost(host: String, site: String) = host == site || host.endsWith(".$site")

    // ---- comments ----

    /** /comments/{id}: an array of two listings, the post and its comment tree. */
    fun comments(root: JsonElement): Pair<Post?, List<CommentNode>> {
        val arr = root as? JsonArray ?: return null to emptyList()
        val post = arr.getOrNull(0)?.let(::postListing)?.items?.firstOrNull()
        val tree = arr.getOrNull(1)?.obj?.obj("data")?.arr("children").orEmpty().mapNotNull { node(it, 0, post?.author) }
        return post to tree
    }

    private fun node(e: JsonElement, depth: Int, op: String?): CommentNode? {
        val o = e.obj ?: return null
        val d = o.obj("data") ?: return null
        return when (o.str("kind")) {
            "t1" -> comment(d, depth, op)
            "more" -> more(d, depth)
            else -> null
        }
    }

    fun comment(d: JsonObject, depth: Int, op: String?): CommentNode.Comment {
        val id = d.str("id").orEmpty()
        val author = d.str("author") ?: "[deleted]"
        val replies = d.obj("replies")?.obj("data")?.arr("children").orEmpty().mapNotNull { node(it, depth + 1, op) }
        return CommentNode.Comment(
            id = id,
            name = d.str("name") ?: "t1_$id",
            parentName = d.str("parent_id").orEmpty(),
            author = author,
            body = d.str("body").orEmpty(),
            score = d.int("score") ?: 0,
            scoreHidden = d.bool("score_hidden") == true,
            vote = Vote.of(d.bool("likes")),
            saved = d.bool("saved") == true,
            created = d.long("created_utc") ?: 0,
            depth = d.int("depth") ?: depth,
            isSubmitter = d.bool("is_submitter") == true || (op != null && author == op && author != "[deleted]"),
            stickied = d.bool("stickied") == true,
            distinguished = d.str("distinguished"),
            // false, or the epoch second of the edit.
            edited = d["edited"].let { it is JsonPrimitive && !it.isString && it.booleanOrNull != false },
            flair = d.str("author_flair_text")?.takeIf { it.isNotBlank() },
            replies = replies,
            media = inlineMedia(d),
        )
    }

    private fun more(d: JsonObject, depth: Int): CommentNode.More {
        val id = d.str("id").orEmpty()
        val parent = d.str("parent_id").orEmpty()
        val children = d.arr("children").orEmpty().mapNotNull { (it as? JsonPrimitive)?.content }
        return CommentNode.More(
            id = id,
            // Reddit calls every "continue this thread" t1__, so its parent tells them apart.
            name = if (children.isEmpty()) "more_$parent" else d.str("name") ?: "t1_$id",
            parentName = parent,
            depth = d.int("depth") ?: depth,
            count = d.int("count") ?: 0,
            children = children,
        )
    }

    /**
     * /api/morechildren answers with a flat list in tree order, each thing
     * naming its parent. Rebuilt into a tree under [parentDepth]; things
     * whose parent is not in the answer hang at the top.
     */
    fun moreChildren(root: JsonElement, parentDepth: Int, op: String?): List<CommentNode> {
        val things = root.obj?.obj("json")?.obj("data")?.arr("things").orEmpty().mapNotNull { it.obj }
        data class Raw(val kind: String, val d: JsonObject)
        val raws = things.mapNotNull { t -> t.obj("data")?.let { Raw(t.str("kind").orEmpty(), it) } }
        val byParent = raws.groupBy { it.d.str("parent_id").orEmpty() }
        val names = raws.mapNotNull { it.d.str("name") }.toSet()

        fun build(r: Raw, depth: Int): CommentNode? = when (r.kind) {
            "t1" -> {
                val name = r.d.str("name").orEmpty()
                val kids = byParent[name].orEmpty().mapNotNull { build(it, depth + 1) }
                comment(r.d, depth, op).copy(depth = depth, replies = kids)
            }
            "more" -> more(r.d, depth).copy(depth = depth)
            else -> null
        }
        return raws.filter { it.d.str("parent_id") !in names }.mapNotNull { build(it, parentDepth) }
    }

    // ---- subreddits, multis, me ----

    /**
     * The answer to /api/comment: {"json":{"errors":[],"data":{"things":[...]}}}.
     * Errors were already raised by the client; [op] marks your comment as
     * the submitter's when you posted the thread.
     */
    fun posted(root: JsonElement, op: String?): Posted {
        val thing = root.obj?.obj("json")?.obj("data")?.arr("things")?.firstOrNull()?.obj
            ?: throw RedditException(0, "Reddit didn't confirm the reply. It may have gone through anyway: check before sending again.")
        val d = thing.obj("data") ?: throw RedditException(0, "Reddit sent an empty reply.")
        return when (thing.str("kind")) {
            "t1" -> Posted.Comment(comment(d, 0, op))
            else -> Posted.Message(d.str("name") ?: "t4_" + d.str("id").orEmpty())
        }
    }

    fun profile(root: JsonElement): UserProfile {
        val d = root.obj?.obj("data") ?: throw RedditException(404, "Not found on Reddit.")
        return UserProfile(
            name = d.str("name").orEmpty(),
            karma = (d.int("link_karma") ?: 0) + (d.int("comment_karma") ?: 0),
            created = d.long("created_utc") ?: 0,
            iconUrl = d.str("icon_img")?.substringBefore('?')?.takeIf { it.startsWith("https://") },
            suspended = d.bool("is_suspended") == true,
        )
    }

    /** A listing of posts and comments, such as your saved things or your overview. */
    fun userListing(root: JsonElement): Page<UserItem> {
        val data = root.obj?.obj("data") ?: return Page(emptyList(), null)
        val items = data.arr("children").orEmpty().mapNotNull { child ->
            val c = child.obj ?: return@mapNotNull null
            val d = c.obj("data") ?: return@mapNotNull null
            runCatching {
                when (c.str("kind")) {
                    "t3" -> UserItem.PostItem(post(d))
                    "t1" -> UserItem.CommentItem(userComment(d))
                    else -> null
                }
            }.getOrNull()
        }
        return Page(items, data.str("after"))
    }

    fun userComment(d: JsonObject): UserComment {
        val id = d.str("id").orEmpty()
        return UserComment(
            id = id,
            name = d.str("name") ?: "t1_$id",
            author = d.str("author") ?: "[deleted]",
            body = d.str("body").orEmpty(),
            score = d.int("score") ?: 0,
            scoreHidden = d.bool("score_hidden") == true,
            vote = Vote.of(d.bool("likes")),
            saved = d.bool("saved") == true,
            created = d.long("created_utc") ?: 0,
            subreddit = d.str("subreddit").orEmpty(),
            postId = d.str("link_id").orEmpty().removePrefix("t3_"),
            postTitle = d.str("link_title").orEmpty(),
            media = inlineMedia(d),
        )
    }

    /** Your inbox or its unread part: replies and mentions (t1) and messages (t4). */
    fun inbox(root: JsonElement): Page<InboxItem> {
        val data = root.obj?.obj("data") ?: return Page(emptyList(), null)
        val items = data.arr("children").orEmpty().mapNotNull { child ->
            val c = child.obj ?: return@mapNotNull null
            val d = c.obj("data") ?: return@mapNotNull null
            runCatching { inboxItem(c.str("kind"), d) }.getOrNull()
        }
        return Page(items, data.str("after"))
    }

    private val CONTEXT = Regex("""/comments/([a-z0-9]+)/[^/]*/([a-z0-9]+)""")

    private fun inboxItem(kind: String?, d: JsonObject): InboxItem? {
        val id = d.str("id") ?: return null
        val comment = kind == "t1"
        if (!comment && kind != "t4") return null
        // "/r/sub/comments/<post>/<slug>/<comment>/?context=3"
        val context = d.str("context")?.let { CONTEXT.find(it) }
        return InboxItem(
            name = d.str("name") ?: ((if (comment) "t1_" else "t4_") + id),
            kind = when {
                !comment -> InboxKind.MESSAGE
                d.str("type") == "username_mention" || d.str("subject") == "username mention" -> InboxKind.MENTION
                d.str("type") == "post_reply" || d.str("subject") == "post reply" -> InboxKind.POST_REPLY
                else -> InboxKind.COMMENT_REPLY
            },
            author = d.str("author")?.takeIf { it.isNotBlank() && it != "[deleted]" },
            subject = d.str("subject").orEmpty(),
            body = d.str("body").orEmpty(),
            subreddit = d.str("subreddit")?.takeIf { it.isNotBlank() },
            postTitle = d.str("link_title"),
            postId = context?.groupValues?.get(1),
            commentId = context?.groupValues?.get(2),
            created = d.long("created_utc") ?: 0,
            unread = d.bool("new") == true,
        )
    }

    fun subredditListing(root: JsonElement): Page<Subreddit> {
        val data = root.obj?.obj("data") ?: return Page(emptyList(), null)
        val subs = data.arr("children").orEmpty().mapNotNull { it.obj?.obj("data")?.let(::subreddit) }
        return Page(subs, data.str("after"))
    }

    fun subreddit(d: JsonObject) = Subreddit(
        name = d.str("display_name").orEmpty(),
        title = d.str("title").orEmpty(),
        iconUrl = icon(d),
        over18 = d.bool("over18") == true,
        subscribers = d.long("subscribers") ?: 0,
    )

    fun multis(root: JsonElement): List<Multireddit> = (root as? JsonArray).orEmpty().mapNotNull { e ->
        val d = e.obj?.obj("data") ?: return@mapNotNull null
        Multireddit(
            displayName = d.str("display_name") ?: d.str("name").orEmpty(),
            path = d.str("path")?.trimEnd('/') ?: return@mapNotNull null,
            subreddits = d.arr("subreddits").orEmpty().mapNotNull { it.obj?.str("name") },
        )
    }

    fun me(root: JsonElement): Me {
        val d = root.obj ?: throw RedditException(0, "Reddit sent no account.")
        return Me(d.str("name") ?: throw RedditException(0, "Reddit sent no user name."))
    }
}

internal val JsonElement.obj: JsonObject? get() = this as? JsonObject
internal fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
internal fun JsonObject.arr(key: String): JsonArray? = this[key] as? JsonArray
internal fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
internal fun JsonObject.int(key: String): Int? = long(key)?.toInt()
internal fun JsonObject.double(key: String): Double? = (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toDoubleOrNull()
