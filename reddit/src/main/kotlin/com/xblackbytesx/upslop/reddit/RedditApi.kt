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

    suspend fun comments(postId: String, sort: CommentSort, focus: String? = null): Pair<Post?, List<CommentNode>> =
        Parse.comments(
            client.get(
                "/comments/$postId",
                mapOf("sort" to sort.param, "limit" to "200", "sr_detail" to "1", "comment" to focus),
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

    suspend fun vote(name: String, vote: Vote) {
        client.post("/api/vote", mapOf("id" to name, "dir" to vote.dir.toString()))
    }

    suspend fun save(name: String, saved: Boolean) {
        client.post(if (saved) "/api/save" else "/api/unsave", mapOf("id" to name))
    }
}
