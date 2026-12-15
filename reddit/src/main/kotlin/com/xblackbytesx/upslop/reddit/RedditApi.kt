// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.reddit

/** The calls UpSlop makes, as plain suspend functions over [RedditClient]. */
class RedditApi(val client: RedditClient) {

    suspend fun me(): Me = Parse.me(client.get("/api/v1/me"))

    /** Every subreddit and profile you follow, all pages, A-Z. */
    suspend fun subscriptions(): List<Subreddit> {
        val out = ArrayList<Subreddit>()
        var after: String? = null
        var pages = 0
        do {
            val page = Parse.subredditListing(client.get("/subreddits/mine/subscriber", mapOf("limit" to "100", "after" to after)))
            out += page.items
            after = page.after
        } while (after != null && ++pages < 50)
        return out.distinctBy { it.name.lowercase() }.sortedBy { it.name.lowercase() }
    }

    suspend fun multis(): List<Multireddit> =
        Parse.multis(client.get("/api/multi/mine", mapOf("expand_srs" to "false"))).sortedBy { it.displayName.lowercase() }

    /**
     * One page of [path] ("/r/pics", "/r/a+b", "/user/x/m/y"). sr_detail adds
     * the subreddit icon to every post, for the card's meta line; home
     * leaves it out ([detail] false) and takes the icons from your
     * subscription list instead, which makes each answer far smaller
     * (decision 29).
     */
    suspend fun posts(path: String, sort: Sort, time: TimeRange, after: String?, limit: Int = 25, detail: Boolean = true): Page<Post> {
        val params = mapOf(
            "limit" to limit.toString(),
            "after" to after,
            "t" to if (sort.timed) time.param else null,
            "sr_detail" to if (detail) "1" else null,
        )
        return Parse.postListing(client.get("${path.trimEnd('/')}/${sort.path}", params))
    }

    suspend fun postsById(names: List<String>): List<Post> =
        if (names.isEmpty()) emptyList() else Parse.postListing(client.get("/by_id/${names.joinToString(",")}", mapOf("sr_detail" to "1"))).items

    /** [focus] a comment id to open the thread at; [context] how many of its parents come along. */
    suspend fun comments(postId: String, sort: CommentSort, focus: String? = null, context: Int? = null): Pair<Post?, List<CommentNode>> =
        Parse.comments(
            client.get(
                "/comments/$postId",
                mapOf("sort" to sort.param, "limit" to "200", "sr_detail" to "1", "comment" to focus, "context" to context?.toString()),
            ),
        )

    /** At most 100 ids per call, as Reddit allows. */
    suspend fun moreChildren(linkName: String, more: CommentNode.More, sort: CommentSort, op: String?): List<CommentNode> {
        val ids = more.children.take(100)
        val json = client.get(
            "/api/morechildren",
            mapOf("api_type" to "json", "link_id" to linkName, "children" to ids.joinToString(","), "sort" to sort.param, "limit_children" to "false"),
        )
        val built = Parse.moreChildren(json, more.depth, op)
        val rest = more.children.drop(100)
        return if (rest.isEmpty()) built else built + more.copy(children = rest, count = (more.count - ids.size).coerceAtLeast(rest.size))
    }

    /** Posts and comments you saved, newest save first; [type] "links" or "comments" narrows it (decision 33). */
    suspend fun saved(user: String, after: String?, type: String? = null): Page<UserItem> =
        Parse.userListing(client.get("/user/$user/saved", mapOf("limit" to "25", "after" to after, "type" to type, "sr_detail" to "1")))

    /** Posts you voted on, most recent vote first: Reddit's own record, from every app you use. */
    suspend fun voted(user: String, up: Boolean, after: String?): Page<Post> =
        Parse.postListing(client.get("/user/$user/${if (up) "upvoted" else "downvoted"}", mapOf("limit" to "25", "after" to after, "sr_detail" to "1")))

    /** Your own posts and comments, newest first, with their scores. */
    suspend fun overview(user: String, after: String?): Page<UserItem> =
        Parse.userListing(client.get("/user/$user/overview", mapOf("limit" to "25", "after" to after, "sort" to "new", "sr_detail" to "1")))

    /** The whole inbox, newest first. mark=false: reading it never marks anything read. */
    suspend fun inbox(after: String?): Page<InboxItem> =
        Parse.inbox(client.get("/message/inbox", mapOf("limit" to "25", "after" to after, "mark" to "false")))

    /** What you haven't read yet, newest first. */
    suspend fun unread(): Page<InboxItem> =
        Parse.inbox(client.get("/message/unread", mapOf("limit" to "100", "mark" to "false")))

    suspend fun markRead(names: List<String>) {
        if (names.isNotEmpty()) client.post("/api/read_message", mapOf("id" to names.joinToString(",")))
    }

    suspend fun markAllRead() {
        client.post("/api/read_all_messages", emptyMap())
    }

    /**
     * Replies to a post (t3), comment (t1) or message (t4) with Markdown
     * [text]. Sent once, never retried (decision 34).
     */
    suspend fun reply(thing: String, text: String, op: String? = null): Posted =
        Parse.posted(client.post("/api/comment", mapOf("thing_id" to thing, "text" to text), retry = false), op)

    /**
     * [user]'s posts (decision 35). Profiles sort with a parameter, not a
     * path, and only by hot, new, top or controversial: best and rising
     * become hot.
     */
    suspend fun userPosts(user: String, sort: Sort, time: TimeRange, after: String?, limit: Int = 25): Page<Post> {
        val by = if (sort == Sort.BEST || sort == Sort.RISING) Sort.HOT else sort
        return Parse.postListing(
            client.get(
                "/user/$user/submitted",
                mapOf("limit" to limit.toString(), "after" to after, "sort" to by.path, "t" to if (by.timed) time.param else null, "sr_detail" to "1"),
            ),
        )
    }

    /** Subreddits matching [query], most relevant first (decision 36). */
    suspend fun searchSubreddits(query: String, nsfw: Boolean): List<Subreddit> = Parse.subredditListing(
        client.get("/subreddits/search", mapOf("q" to query, "limit" to "25", "include_over_18" to if (nsfw) "on" else null)),
    ).items

    /** One subreddit's details, for its Join button. */
    suspend fun subreddit(name: String): Subreddit =
        client.get("/r/$name/about").obj?.obj("data")?.let(Parse::subreddit) ?: throw RedditException(404, "Not found on Reddit.")

    /**
     * Joins or leaves [name]: a subreddit, or "u_<user>" to follow or
     * unfollow a person. A state, so retried like a vote (decision 36).
     */
    suspend fun subscribe(name: String, on: Boolean) {
        client.post(
            "/api/subscribe",
            if (on) mapOf("action" to "sub", "sr_name" to name, "skip_initial_defaults" to "true") else mapOf("action" to "unsub", "sr_name" to name),
        )
    }

    /** [user]'s comments, newest first, each with its post. */
    suspend fun userComments(user: String, after: String?): Page<UserItem> =
        Parse.userListing(client.get("/user/$user/comments", mapOf("limit" to "25", "after" to after, "sort" to "new")))

    suspend fun profile(user: String): UserProfile = Parse.profile(client.get("/user/$user/about"))

    /**
     * Replaces the text of your comment [thing]. Setting a text is safe to
     * repeat, so the usual retries apply (decision 35).
     */
    suspend fun edit(thing: String, text: String, op: String? = null): CommentNode.Comment =
        (Parse.posted(client.post("/api/editusertext", mapOf("thing_id" to thing, "text" to text)), op) as? Posted.Comment)?.comment
            ?: throw RedditException(0, "Reddit didn't send the edited comment back.")

    /** Deletes your post or comment. Deleting twice is harmless, so it is retried like a vote. */
    suspend fun delete(thing: String) {
        client.post("/api/del", mapOf("id" to thing))
    }

    suspend fun vote(name: String, vote: Vote) {
        client.post("/api/vote", mapOf("id" to name, "dir" to vote.dir.toString()))
    }

    suspend fun save(name: String, saved: Boolean) {
        client.post(if (saved) "/api/save" else "/api/unsave", mapOf("id" to name))
    }
}
