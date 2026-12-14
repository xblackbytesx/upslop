// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.ui.feed

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.xblackbytesx.upslop.AppGraph
import com.xblackbytesx.upslop.data.NsfwMode
import com.xblackbytesx.upslop.reddit.Feed
import com.xblackbytesx.upslop.reddit.MergedFeed
import com.xblackbytesx.upslop.reddit.Post
import com.xblackbytesx.upslop.reddit.RedditException
import com.xblackbytesx.upslop.reddit.SignInRequired
import com.xblackbytesx.upslop.reddit.Sort
import com.xblackbytesx.upslop.reddit.TimeRange
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class FeedState(
    val posts: List<Post> = emptyList(),
    /** The first page, or a new sort, is loading. */
    val loading: Boolean = true,
    /** Pull to refresh in progress; the old posts stay until the new ones are in. */
    val refreshing: Boolean = false,
    val loadingMore: Boolean = false,
    val end: Boolean = false,
    val error: String? = null,
    val sort: Sort = Sort.HOT,
    val time: TimeRange = TimeRange.DAY,
    /** You follow nothing yet. */
    val followsNothing: Boolean = false,
    /** Subscriptions Reddit couldn't load, left out of home this session (decision 4). */
    val skipped: List<String> = emptyList(),
)

/**
 * One feed's posts, page by page (decision 4). Every feed, your merged
 * subscriptions included, goes through [MergedFeed]; a subreddit or a
 * multireddit is just one path. A failed refresh keeps the posts you had.
 */
class FeedViewModel(private val graph: AppGraph, val feed: Feed) : ViewModel() {
    private val _state = MutableStateFlow(initialState())
    val state: StateFlow<FeedState> = _state.asStateFlow()

    private var pager: MergedFeed? = null
    private var job: Job? = null
    /** Bumped on every reset, so a page that arrives after a sort change is dropped. */
    private var generation = 0

    init {
        reset(refreshing = false)
    }

    private fun initialState(): FeedState {
        val s = graph.settings.current
        val sort = if (feed is Feed.Following && s.feedSort !in MergedFeed.SORTS) Sort.HOT else s.feedSort
        return FeedState(sort = sort, time = s.feedTime)
    }

    /** The sorts this feed offers: a merged feed cannot rank rising or controversial across listings. */
    val sorts: List<Sort> get() = if (feed is Feed.Following) MergedFeed.SORTS else Sort.entries

    fun refresh() = reset(refreshing = true)

    fun setSort(sort: Sort, time: TimeRange) {
        if (sort == _state.value.sort && (time == _state.value.time || !sort.timed)) return
        _state.update { it.copy(sort = sort, time = time) }
        reset(refreshing = false, clear = true)
    }

    fun loadMore() {
        val s = _state.value
        if (s.loading || s.loadingMore || s.refreshing || s.end || pager == null) return
        _state.update { it.copy(loadingMore = true, error = null) }
        val gen = generation
        job = viewModelScope.launch {
            try {
                val more = filter(pager!!.next(PAGE))
                if (gen != generation) return@launch
                graph.posts.put(more)
                remember(pager!!)
                _state.update {
                    it.copy(posts = (it.posts + more).distinctBy { p -> p.name }, loadingMore = false, end = pager?.exhausted == true, skipped = skipped())
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (gen == generation) _state.update { it.copy(loadingMore = false, error = message(e)) }
            }
        }
    }

    private fun reset(refreshing: Boolean, clear: Boolean = false) {
        job?.cancel()
        val gen = ++generation
        _state.update {
            it.copy(
                posts = if (clear) emptyList() else it.posts,
                loading = !refreshing,
                refreshing = refreshing,
                loadingMore = false,
                end = false,
                error = null,
            )
        }
        job = viewModelScope.launch {
            try {
                val paths = paths(refreshList = refreshing)
                if (paths.isEmpty()) {
                    _state.update { it.copy(posts = emptyList(), loading = false, refreshing = false, end = true, followsNothing = true) }
                    return@launch
                }
                val s = _state.value
                val fresh = MergedFeed(paths, s.sort) { path, after -> graph.api.posts(path, s.sort, s.time, after) }
                val first = filter(fresh.next(PAGE))
                if (gen != generation) return@launch
                pager = fresh
                remember(fresh)
                graph.posts.put(first)
                // Fresh votes and saves from Reddit replace anything shown locally.
                graph.interactions.forget(first.map { it.name })
                _state.update {
                    it.copy(posts = first, loading = false, refreshing = false, end = fresh.exhausted, followsNothing = false, skipped = skipped())
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (gen == generation) _state.update { it.copy(loading = false, refreshing = false, error = message(e)) }
            }
        }
    }

    private suspend fun paths(refreshList: Boolean): List<String> = when (feed) {
        is Feed.Following -> {
            val following = graph.following
            val snapshot = when {
                refreshList || following.isStale -> runCatching { following.refresh() }.getOrElse {
                    // Last good copy: keep the list we had, unless we never had one.
                    if (following.snapshot.value.fetchedAt == 0L) throw it else following.snapshot.value
                }
                else -> following.ensure()
            }
            val names = snapshot.subreddits.map { it.name }
            val available = names.filterNot { it in graph.unavailable }
            if (names.isNotEmpty() && available.isEmpty()) {
                throw RedditException(404, "Reddit couldn't find any of the subreddits you follow.")
            }
            MergedFeed.paths(available)
        }
        is Feed.Sub -> listOf("/r/${feed.name}")
        is Feed.Multi -> listOf(feed.path)
    }

    private fun remember(pager: MergedFeed) {
        if (feed is Feed.Following) graph.unavailable += pager.skipped
    }

    private fun skipped(): List<String> =
        if (feed is Feed.Following) graph.unavailable.sortedBy { it.lowercase() } else emptyList()

    private fun filter(posts: List<Post>): List<Post> =
        if (graph.settings.current.nsfw == NsfwMode.HIDE) posts.filterNot { it.over18 } else posts

    private fun message(e: Exception): String = when (e) {
        is SignInRequired -> "Signed out."
        is RedditException -> e.message ?: "Something went wrong."
        else -> "Something went wrong (${e.javaClass.simpleName})."
    }

    companion object {
        const val PAGE = 25
    }
}
