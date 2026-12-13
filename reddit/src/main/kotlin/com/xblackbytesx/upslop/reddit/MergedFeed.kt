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
 * "Your subreddits": the posts of what you follow and nothing else
 * (decision 4). Reddit's own home listing mixes in recommendations, so
 * UpSlop builds the feed itself from your subscription list.
 *
 * Subreddits are joined into "/r/a+b+c" paths of at most [MAX_NAMES] names
 * and [MAX_PATH] characters. One path: Reddit orders it. Several: each is
 * fetched as its own listing and they are merged on the phone, always
 * taking the best head by the sort's own key (hot score, time, score).
 * That keeps each listing's order intact, so a merge never invents a
 * ranking Reddit did not give.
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

    private val sources = paths.map(::Source)
    private val seen = HashSet<String>()

    val exhausted: Boolean get() = sources.all { it.done && it.buffer.isEmpty() }

    /** The next [count] posts, or fewer when every source has run out. */
    suspend fun next(count: Int = 25): List<Post> {
        val out = ArrayList<Post>(count)
        while (out.size < count) {
            refill()
            val pick = sources.filter { it.buffer.isNotEmpty() }.maxByOrNull { key(it.buffer.first()) } ?: break
            val post = pick.buffer.removeFirst()
            if (seen.add(post.name)) out += post
        }
        return out
    }

    /** Fetches, in parallel, every source whose buffer ran dry. */
    private suspend fun refill() = coroutineScope {
        sources.filter { it.buffer.isEmpty() && !it.done }.map { s ->
            async {
                val page = fetch(s.path, s.after)
                s.buffer.addAll(page.items)
                s.after = page.after
                if (page.after == null || page.items.isEmpty()) s.done = true
            }
        }.awaitAll()
    }

    private fun key(p: Post): Double = when (sort) {
        Sort.NEW -> p.created.toDouble()
        Sort.TOP, Sort.CONTROVERSIAL -> p.score.toDouble()
        Sort.HOT, Sort.RISING -> hot(p.score, p.created)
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

        /** Sorts the merged feed supports: rising and controversial have no comparable key across listings. */
        val SORTS = listOf(Sort.HOT, Sort.NEW, Sort.TOP)
    }
}
