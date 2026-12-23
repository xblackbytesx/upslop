// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.ui.feed

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.xblackbytesx.upslop.AppGraph
import com.xblackbytesx.upslop.data.ContentCache
import com.xblackbytesx.upslop.data.NsfwMode
import com.xblackbytesx.upslop.data.Seen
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
    /** Nothing to show yet: no cached posts, the first page is on its way. */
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
    /** Subscriptions Reddit couldn't load, left out of home for now (decision 4). */
    val skipped: List<String> = emptyList(),
    /** Fresher posts arrived while you were reading further down (decision 29). */
    val newPosts: Boolean = false,
    /** A one-off message for the snackbar, such as a background refresh that failed. */
    val notice: String? = null,
    /** Bumped when the list is replaced while you're at the top, so the screen stays at the top. */
    val replaced: Int = 0,
)

/**
 * One feed's posts, page by page (decisions 4 and 29). Opening a feed
 * shows what the cache has at once; when that's older than
 * [ContentCache.FRESH_MS] the first page is fetched in the background.
 * At the top of the list the fresh page takes its place; further down it
 * waits behind a "New posts" pill, so the list never moves under your
 * finger. A failed fetch keeps what is shown.
 */
class FeedViewModel(
    private val graph: AppGraph,
    val feed: Feed,
    private val clock: () -> Long = System::currentTimeMillis,
) : ViewModel() {
    /** The account this feed belongs to, for as long as it lives: it saves its last copy after a switch (decision 38). */
    private val session = graph.session
    private val _state = MutableStateFlow(initialState())
    val state: StateFlow<FeedState> = _state.asStateFlow()

    private var pager: MergedFeed? = null
    /** The fresh first page, held while you read the cached list further down. */
    private var pending: List<Post>? = null
    private var job: Job? = null
    private var moreJob: Job? = null
    private var atTop = true
    /** Bumped on every reset, so a page that arrives after a sort change is dropped. */
    private var generation = 0

    /** Home only: your subscriptions as last fetched, and their icons by lowercase name. */
    private var subscriptions: List<String> = emptyList()
    private var icons: Map<String, String?> = emptyMap()

    init {
        open(clear = false)
    }

    private fun initialState(): FeedState {
        val s = graph.settings.current
        val sort = if (s.feedSort !in sorts) Sort.HOT else s.feedSort
        return FeedState(sort = sort, time = s.feedTime)
    }

    /**
     * The sorts this feed offers: a merged feed cannot rank rising or
     * controversial across listings, and only the front page has Best.
     */
    val sorts: List<Sort> get() = when (feed) {
        is Feed.Following -> MergedFeed.SORTS
        is Feed.FrontPage -> Sort.entries
        else -> Sort.entries - Sort.BEST
    }

    /** Pull to refresh: always asks Reddit, and the answer replaces the list. */
    fun refresh() {
        val gen = restart()
        _state.update { it.copy(refreshing = true, loadingMore = false, error = null, newPosts = false) }
        job = viewModelScope.launch { first(gen, background = false, refreshList = true) }
    }

    fun setSort(sort: Sort, time: TimeRange) {
        if (sort == _state.value.sort && (time == _state.value.time || !sort.timed)) return
        _state.update { it.copy(sort = sort, time = time) }
        open(clear = true)
    }

    /** The screen says whether its list is at the top; only then may fresh posts replace it. */
    fun setAtTop(top: Boolean) {
        atTop = top
    }

    /** The "New posts" pill: the fresh page on top, then what you had, without repeats. */
    fun showNew() {
        val fresh = pending ?: return
        pending = null
        val names = fresh.mapTo(HashSet()) { it.name }
        _state.update { it.copy(posts = fresh + it.posts.filterNot { p -> p.name in names }, newPosts = false, replaced = it.replaced + 1) }
        save()
    }

    fun noticeShown() = _state.update { it.copy(notice = null) }

    fun loadMore() {
        val s = _state.value
        if (s.loading || s.loadingMore || s.refreshing || s.end) return
        _state.update { it.copy(loadingMore = true, error = null) }
        val gen = generation
        val revalidating = job
        moreJob = viewModelScope.launch {
            try {
                // A background refresh on its way brings the pager; wait for it rather than race it.
                revalidating?.join()
                if (gen != generation) return@launch
                val p = pager ?: newPager(refreshList = false)?.also { fresh ->
                    // Cached posts are on screen and Reddit wasn't asked yet: continue after them.
                    fresh.skip(_state.value.posts.map { it.name })
                    pager = fresh
                }
                if (p == null) {
                    _state.update { it.copy(loadingMore = false, end = true) }
                    return@launch
                }
                val more = next(p)
                if (gen != generation) return@launch
                session.posts.put(more)
                remember(p)
                _state.update {
                    it.copy(
                        posts = (it.posts + more).distinctBy { x -> x.name }, loadingMore = false, end = p.exhausted || (more.isEmpty() && !p.incomplete), skipped = skipped(),
                        notice = if (p.incomplete) PARTIAL else it.notice,
                    )
                }
                save()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (gen == generation) _state.update { it.copy(loadingMore = false, error = message(e)) }
            }
        }
    }

    override fun onCleared() {
        // Your votes and saves since the last write go with the copy.
        save()
    }

    /** Opens the feed for the current sort: the cache first, Reddit when it's not fresh. */
    private fun open(clear: Boolean) {
        val gen = restart()
        _state.update {
            it.copy(
                posts = if (clear) emptyList() else it.posts,
                loading = true,
                refreshing = false,
                loadingMore = false,
                end = false,
                error = null,
                newPosts = false,
            )
        }
        job = viewModelScope.launch {
            val s = _state.value
            val cached = session.content.feed(feed, s.sort, s.time)
            if (gen != generation) return@launch
            val posts = cached?.posts?.let(::filter).orEmpty()
            if (cached == null || posts.isEmpty()) {
                first(gen, background = false, refreshList = false)
                return@launch
            }
            session.posts.put(posts)
            listed()?.let { subscriptions = it }
            _state.update { it.copy(posts = posts, loading = false, followsNothing = false, skipped = skipped(), replaced = it.replaced + 1) }
            if (clock() - cached.savedAt >= ContentCache.FRESH_MS) first(gen, background = true, refreshList = false)
        }
    }

    private fun restart(): Int {
        job?.cancel()
        moreJob?.cancel()
        pager = null
        pending = null
        return ++generation
    }

    /**
     * Fetches the first page. In the [background] (cached posts showing)
     * it replaces the list only while you're at the top; otherwise it is
     * held for the pill. Failing in the background keeps the list and says
     * so once.
     */
    private suspend fun first(gen: Int, background: Boolean, refreshList: Boolean) {
        try {
            val fresh = newPager(refreshList)
            if (gen != generation) return
            if (fresh == null) {
                _state.update { it.copy(posts = emptyList(), loading = false, refreshing = false, end = true, followsNothing = true) }
                return
            }
            val first = next(fresh)
            if (gen != generation) return
            remember(fresh)
            session.posts.put(first)
            // Reddit's votes and saves, unless yours are newer than its answer (decision 30).
            session.interactions.reconcile(first.map { Seen(it.name, it.vote, it.saved) })
            val shown = _state.value.posts
            pager = fresh
            if (background && !atTop && shown.isNotEmpty()) {
                val names = shown.mapTo(HashSet()) { it.name }
                pending = first
                // Loading more under the cached list continues from Reddit, past what's already there.
                fresh.skip(names)
                _state.update { it.copy(newPosts = first.any { p -> p.name !in names }, skipped = skipped()) }
                if (fresh.incomplete) _state.update { it.copy(notice = PARTIAL) }
            } else {
                pending = null
                _state.update {
                    it.copy(
                        posts = first, loading = false, refreshing = false, end = fresh.exhausted || (first.isEmpty() && !fresh.incomplete),
                        followsNothing = false, skipped = skipped(), newPosts = false, replaced = it.replaced + 1,
                        notice = if (fresh.incomplete) PARTIAL else it.notice,
                    )
                }
                save()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (gen != generation) return
            if (_state.value.posts.isNotEmpty()) {
                _state.update { it.copy(loading = false, refreshing = false, notice = "Couldn't refresh: " + message(e)) }
            } else {
                _state.update { it.copy(loading = false, refreshing = false, error = message(e)) }
            }
        }
    }

    /**
     * The next posts to show. Hidden NSFW posts can empty a whole page, so it
     * looks a little further, but not through all of a feed that has nothing
     * else: requests are counted (decision 10). Empty means the end.
     */
    private suspend fun next(pager: MergedFeed): List<Post> {
        repeat(HIDDEN_PAGES) {
            val posts = withIcons(filter(pager.next(PAGE)))
            if (posts.isNotEmpty() || pager.exhausted || pager.incomplete) return posts
        }
        return emptyList()
    }

    /** The pager for this feed, or null when you follow nothing. */
    private suspend fun newPager(refreshList: Boolean): MergedFeed? {
        val s = _state.value
        return when (feed) {
            is Feed.Following -> {
                val following = session.following
                // Only a list that was never fetched is waited for: there is nothing else to go on.
                val known = following.snapshot.value.fetchedAt != 0L
                val snapshot = following.ensure()
                // Refreshed beside the posts, never in front of them (decision 29): changes show on the next load.
                // A failure there keeps the last good copy; the app scope logs it.
                if (known) refreshFollowing(refreshList)
                val names = snapshot.subreddits.map { it.name }
                subscriptions = names
                icons = snapshot.subreddits.associate { it.name.lowercase() to it.iconUrl }
                if (names.isEmpty()) return null
                val skip = session.unavailable.current(names)
                val available = names.filterNot { it in skip }
                if (available.isEmpty()) throw RedditException(404, "Reddit couldn't find any of the subreddits you follow.")
                // People you follow come with everything they post, not only their profile's posts (decision 36).
                val (people, subs) = available.partition { it.startsWith("u_") }
                MergedFeed(MergedFeed.paths(subs) + people.map { MergedFeed.personPath(it.removePrefix("u_")) }, s.sort) { path, after ->
                    // The first page needs at most PAGE posts from any one listing: ask for no more, so it comes quickly.
                    val limit = if (after == null) PAGE else HOME_LIMIT
                    MergedFeed.personOf(path)?.let { session.api.userPosts(it, s.sort, s.time, after, limit) }
                        ?: session.api.posts(path, s.sort, s.time, after, limit = limit, detail = false)
                }
            }
            // One listing Reddit puts together: no subscription list to wait for, no names to search (decision 32).
            is Feed.FrontPage -> {
                // The feeds sheet still lists your subreddits: keep that list fresh beside the posts.
                refreshFollowing(refreshList)
                // Reddit's front page shows only what people you follow post on their profile; their other posts are added here (decision 36).
                val people = listed().orEmpty()
                subscriptions = people
                val skip = session.unavailable.current(people)
                val paths = listOf("") + people.filterNot { it in skip }.map { MergedFeed.personPath(it.removePrefix("u_")) }
                MergedFeed(paths, s.sort) { path, after ->
                    MergedFeed.personOf(path)?.let { session.api.userPosts(it, s.sort, s.time, after, if (after == null) PAGE else 25) }
                        ?: session.api.posts(path, s.sort, s.time, after)
                }
            }
            is Feed.Sub -> MergedFeed(listOf("/r/${feed.name}"), s.sort) { path, after -> session.api.posts(path, s.sort, s.time, after) }
            is Feed.Multi -> MergedFeed(listOf(feed.path), s.sort) { path, after -> session.api.posts(path, s.sort, s.time, after) }
        }
    }

    private fun refreshFollowing(now: Boolean) {
        session.scope.launch { if (now) session.following.refresh() else session.following.refreshIfStale() }
    }

    /** Home asks without sr_detail; the icons come from your subscription list. */
    private fun withIcons(posts: List<Post>): List<Post> =
        if (feed !is Feed.Following) posts else posts.map { p -> if (p.subredditIcon != null) p else p.copy(subredditIcon = icons[p.subreddit.lowercase()]) }

    private fun save() {
        val s = _state.value
        if (s.posts.isEmpty()) return
        val posts = session.interactions.applied(s.posts.take(ContentCache.MAX_POSTS))
        session.scope.launch { session.content.putFeed(feed, s.sort, s.time, posts) }
    }

    /**
     * The names this feed is built from and can skip: everything you
     * follow on merged home, the people you follow on the front page
     * (decision 36), nothing elsewhere.
     */
    private fun listed(): List<String>? {
        val subs = session.following.snapshot.value.subreddits
        return when (feed) {
            is Feed.Following -> subs.map { it.name }
            is Feed.FrontPage -> subs.filter { it.isProfile }.map { it.name }
            else -> null
        }
    }

    private fun remember(pager: MergedFeed) {
        if (feed is Feed.Following || feed is Feed.FrontPage) session.unavailable.add(pager.skipped, subscriptions)
    }

    private fun skipped(): List<String> =
        if (feed is Feed.Following || feed is Feed.FrontPage) session.unavailable.current(subscriptions).sortedBy { it.lowercase() } else emptyList()

    private fun filter(posts: List<Post>): List<Post> =
        if (graph.settings.current.nsfw == NsfwMode.HIDE) posts.filterNot { it.over18 } else posts

    private fun message(e: Exception): String = when (e) {
        is SignInRequired -> "Signed out."
        is RedditException -> e.message ?: "Something went wrong."
        else -> "Something went wrong (${e.javaClass.simpleName})."
    }

    companion object {
        const val PAGE = 25
        /** Pages looked through for one that is not all hidden: two or three requests. */
        private const val HIDDEN_PAGES = 8

        /** Posts per later request on home: one answer covers up to 80 subreddits, so take Reddit's maximum. */
        const val HOME_LIMIT = 100

        const val PARTIAL = "Some of your subreddits didn't load. Scroll down or pull to refresh to try them again."
    }
}
