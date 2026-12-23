// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.reddit

import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sign
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/**
 * One or more listings as a single feed, page by page. Every feed goes
 * through here (decision 5): "Your subreddits", merged on the phone from
 * your subscription list (decision 4), the front page with the people you
 * follow beside it (decisions 32 and 36), a subreddit or a multireddit.
 *
 * Subreddits are joined into "/r/a+b+c" paths of at most [MAX_NAMES] names
 * and [MAX_PATH] characters. One path: Reddit orders it. Several: each is
 * fetched as its own listing and they are merged on the phone, always
 * taking the best head by the sort's own key (hot score, time, score).
 * That keeps each listing's order intact, so a merge never invents a
 * ranking Reddit did not give.
 *
 * Reddit fails a whole "/r/a+b+c" listing with 404 (or 403) when one name
 * in it is gone, private or banned, and you can still be subscribed to
 * such a subreddit or to a deleted account's profile. So a combined path
 * that fails that way is split in halves and tried again until the bad
 * names stand alone; those are skipped and listed in [skipped], and the
 * rest of the feed loads. A feed of one subreddit, or a multireddit, still
 * fails with Reddit's answer.
 */
class MergedFeed(
    paths: List<String>,
    private val sort: Sort,
    private val fetch: suspend (path: String, after: String?) -> Page<Post>,
) {
    private class Source(val path: String) {
        val buffer = ArrayDeque<Post>()
        var after: String? = null
        var done = false
    }

    private val sources = ArrayList(paths.map(::Source))
    private val seen = HashSet<String>()
    private val totalNames = paths.sumOf { namesOf(it)?.size ?: 1 }
    private val _skipped = ArrayList<String>()

    /** Names Reddit could not load (not found or not allowed), in the order found. */
    val skipped: List<String> get() = _skipped

    val exhausted: Boolean get() = sources.all { it.done && it.buffer.isEmpty() }

    /**
     * Some listings failed in the last [next] for a reason that may pass
     * (timeout, 5xx, rate limit): the posts shown are from the others, and
     * the next [next] tries the failed ones again (decision 30).
     */
    var incomplete: Boolean = false
        private set

    /** Posts already on screen (from the cache, decision 29): [next] passes over them. */
    fun skip(names: Collection<String>) {
        seen.addAll(names)
    }

    /** The next [count] posts, or fewer when every source has run out. */
    suspend fun next(count: Int = 25): List<Post> {
        val out = ArrayList<Post>(count)
        val gaveUp = HashSet<Source>()
        var error: RedditException? = null
        while (out.size < count) {
            refill(gaveUp)?.let { error = it }
            val pick = sources.filter { it.buffer.isNotEmpty() }.maxByOrNull { key(it.buffer.first()) } ?: break
            val post = pick.buffer.removeFirst()
            if (seen.add(post.name)) out += post
        }
        incomplete = gaveUp.isNotEmpty()
        // Nothing from anywhere: say why rather than show an empty feed.
        if (out.isEmpty()) error?.let { throw it }
        return out
    }

    /**
     * Fetches, in parallel, every source whose buffer ran dry. A combined
     * path Reddit can't find is split and its halves fetched in the next
     * round, until each bad name is alone and skipped. With several
     * sources, one that fails for a passing reason is left out of this
     * [next] ([gaveUp]) and its error returned; a single source throws.
     */
    private suspend fun refill(gaveUp: MutableSet<Source>): RedditException? {
        var passing: RedditException? = null
        while (true) {
            val dry = sources.filter { it.buffer.isEmpty() && !it.done && it !in gaveUp }
            if (dry.isEmpty()) return passing
            val several = sources.size > 1
            // Each fetch touches only its own source; the shared lists are changed after the round.
            val outcomes = coroutineScope {
                dry.map { s ->
                    async {
                        try {
                            val page = fetch(s.path, s.after)
                            s.buffer.addAll(page.items)
                            s.after = page.after
                            if (page.after == null || page.items.isEmpty()) s.done = true
                            null
                        } catch (e: RedditException) {
                            when {
                                isMissing(e) && totalNames > 1 && namesOf(s.path) != null -> s to null
                                // A followed person whose account is gone (decision 36): skipped like a gone subreddit.
                                isMissing(e) && several && personOf(s.path) != null -> s to null
                                several && e !is SignInRequired -> s to e
                                else -> throw e
                            }
                        }
                    }
                }.awaitAll().filterNotNull()
            }
            for ((s, e) in outcomes) if (e != null) {
                gaveUp += s
                passing = e
            }
            val failed = outcomes.filter { it.second == null }.map { it.first }
            if (failed.isEmpty()) continue
            for (s in failed) {
                val at = sources.indexOf(s)
                sources.removeAt(at)
                val person = personOf(s.path)
                if (person != null) {
                    _skipped += "u_$person"
                    continue
                }
                val names = namesOf(s.path)!!
                if (names.size == 1) {
                    _skipped += names[0]
                } else {
                    val half = names.size / 2
                    sources.addAll(at, listOf(Source(join(names.take(half))), Source(join(names.drop(half)))))
                }
            }
            if (sources.isEmpty()) throw RedditException(404, "Reddit couldn't find any of the subreddits you follow.")
        }
    }

    private fun isMissing(e: RedditException) = e !is SignInRequired && (e.status == 404 || e.status == 403)

    private fun key(p: Post): Double = when (sort) {
        Sort.NEW -> p.created.toDouble()
        Sort.TOP, Sort.CONTROVERSIAL -> p.score.toDouble()
        Sort.BEST, Sort.HOT, Sort.RISING -> hot(p.score, p.created)
    }

    companion object {
        /** Unverified against Reddit's own limit; small enough to be safe, large enough for few requests. */
        const val MAX_NAMES = 80
        const val MAX_PATH = 1800

        /** Reddit's published hot formula: log10 of the score plus a bonus that grows by 1 every 12.5 hours. */
        fun hot(score: Int, created: Long): Double {
            val order = log10(max(abs(score), 1).toDouble())
            val s = score.toDouble().sign
            val seconds = created - 1134028003L
            return s * order + seconds / 45000.0
        }

        /** "/r/a+b+c" paths covering [names], in their order. */
        fun paths(names: List<String>): List<String> {
            val out = ArrayList<String>()
            var current = ArrayList<String>()
            var length = 3
            for (n in names) {
                if (current.isNotEmpty() && (current.size >= MAX_NAMES || length + n.length + 1 > MAX_PATH)) {
                    out += "/r/" + current.joinToString("+")
                    current = ArrayList()
                    length = 3
                }
                current += n
                length += n.length + 1
            }
            if (current.isNotEmpty()) out += "/r/" + current.joinToString("+")
            return out
        }

        private val SUBREDDITS = Regex("^/r/([^/]+)$")

        /** The names in a "/r/a+b" path, or null for any other path (a multireddit). */
        fun namesOf(path: String): List<String>? = SUBREDDITS.find(path.trimEnd('/'))?.groupValues?.get(1)?.split('+')

        private fun join(names: List<String>) = "/r/" + names.joinToString("+")

        private val PERSON = Regex("^/user/([^/]+)/submitted$")

        /** Where a followed person's posts are: all of them, not only those on their profile (decision 36). */
        fun personPath(user: String) = "/user/$user/submitted"

        /** The person in a [personPath], or null for any other path. */
        fun personOf(path: String): String? = PERSON.find(path)?.groupValues?.get(1)

        /** Sorts the merged feed supports: rising and controversial have no comparable key across listings. */
        val SORTS = listOf(Sort.HOT, Sort.NEW, Sort.TOP)
    }
}
