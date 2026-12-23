// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.ui.comments

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.xblackbytesx.upslop.AppGraph
import com.xblackbytesx.upslop.data.ContentCache
import com.xblackbytesx.upslop.data.Seen
import com.xblackbytesx.upslop.data.Sent
import com.xblackbytesx.upslop.reddit.CommentNode
import com.xblackbytesx.upslop.reddit.CommentSort
import com.xblackbytesx.upslop.reddit.Post
import com.xblackbytesx.upslop.reddit.Posted
import com.xblackbytesx.upslop.reddit.RedditException
import com.xblackbytesx.upslop.reddit.Vote
import com.xblackbytesx.upslop.ui.markdown.MarkdownParser
import com.xblackbytesx.upslop.ui.markdown.MdBlock
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One line of the comment list: the tree flattened, collapsed branches left out. */
sealed interface CommentRow {
    val key: String
    val depth: Int

    data class Item(val comment: CommentNode.Comment, val blocks: List<MdBlock>, val collapsed: Boolean, val hidden: Int) : CommentRow {
        override val key get() = comment.name
        override val depth get() = comment.depth
    }

    data class More(val more: CommentNode.More, val loading: Boolean) : CommentRow {
        override val key get() = "more-" + more.name
        override val depth get() = more.depth
    }
}

data class PostState(
    val post: Post? = null,
    val postBlocks: List<MdBlock> = emptyList(),
    val rows: List<CommentRow> = emptyList(),
    val sort: CommentSort = CommentSort.CONFIDENCE,
    val loading: Boolean = true,
    val error: String? = null,
    /** Opened at one comment (a reply from the inbox, a saved comment): only its branch shows. */
    val focused: Boolean = false,
    /** A comment to scroll to once, such as the reply you just sent (decision 34). */
    val jumpTo: String? = null,
)

/**
 * A post and its comments (decision 19). Markdown is parsed here, off the
 * main thread and once per comment, so every row has its final height on
 * first layout and the list never jumps while you scroll.
 */
class PostViewModel(
    graph: AppGraph,
    private val postId: String,
    /** A comment id to open the thread at, with a few of its parents (decision 33). */
    private val focus: String? = null,
    private val clock: () -> Long = System::currentTimeMillis,
) : ViewModel() {
    /** The account this thread was opened with, also for what it writes after a switch (decision 38). */
    private val session = graph.session
    private val cached: Post? = session.posts.get("t3_$postId")
    private val _state = MutableStateFlow(PostState(post = cached, sort = graph.settings.current.commentSort, focused = focus != null))
    val state: StateFlow<PostState> = _state.asStateFlow()

    private var tree: List<CommentNode> = emptyList()

    /** The sort [tree] came in; the chosen one may be ahead of it, and the cache must not mix them up. */
    private var treeSort = _state.value.sort
    private val collapsed = HashSet<String>()
    private val loadingMore = HashSet<String>()
    private val parsed = ConcurrentHashMap<String, List<MdBlock>>()
    private var job: Job? = null

    /** Your replies here, by name with their parent, kept in place until Reddit's copy of the thread has them (decision 34). */
    private val mine = LinkedHashMap<String, Pair<String, CommentNode.Comment>>()

    init {
        cached?.let { p -> viewModelScope.launch { _state.update { it.copy(postBlocks = parse(p)) } } }
        open()
        viewModelScope.launch { session.replies.sent.collect { onSent(it) } }
        viewModelScope.launch { session.replies.edits.collect { onEdited(it) } }
    }

    /** Your comment, edited (decision 35): its new text in place, marked edited. */
    private suspend fun onEdited(c: CommentNode.Comment) {
        if (!contains(tree, c.name)) return
        parsed.remove(c.name)
        tree = change(tree, c.name) { it.copy(body = c.body, media = c.media, edited = true) }
        mine[c.name]?.let { (parent, old) -> mine[c.name] = parent to old.copy(body = c.body, media = c.media, edited = true) }
        val rows = flatten()
        _state.update { it.copy(rows = rows) }
        save()
    }

    /**
     * Deletes your comment (decision 35). Like Reddit, one with replies stays
     * as "[deleted]" so the replies keep their place; one without goes.
     */
    fun delete(name: String) {
        viewModelScope.launch {
            try {
                // On the app's scope: leaving the thread doesn't cut the request off.
                session.scope.async { session.replies.delete(name) }.await()
                parsed.remove(name)
                mine.remove(name)
                tree = remove(tree, name)
                val rows = flatten()
                _state.update { s -> s.copy(rows = rows, post = s.post?.let { it.copy(numComments = (it.numComments - 1).coerceAtLeast(0)) }) }
                save()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(error = (e as? RedditException)?.message ?: "Couldn't delete the comment.") }
            }
        }
    }

    private fun change(nodes: List<CommentNode>, name: String, f: (CommentNode.Comment) -> CommentNode.Comment): List<CommentNode> =
        nodes.map { n ->
            when {
                n !is CommentNode.Comment -> n
                n.name == name -> f(n)
                else -> n.copy(replies = change(n.replies, name, f))
            }
        }

    private fun remove(nodes: List<CommentNode>, name: String): List<CommentNode> = nodes.mapNotNull { n ->
        when {
            n !is CommentNode.Comment -> n
            n.name != name -> n.copy(replies = remove(n.replies, name))
            n.replies.isEmpty() -> null
            else -> n.copy(author = "[deleted]", body = "[deleted]", isSubmitter = false, flair = null, media = emptyMap(), vote = Vote.NONE)
        }
    }

    fun jumped() = _state.update { it.copy(jumpTo = null) }

    private suspend fun onSent(sent: Sent) {
        val c = (sent.posted as? Posted.Comment)?.comment ?: return
        if (sent.parent != "t3_$postId" && !contains(tree, sent.parent)) return
        mine[c.name] = sent.parent to c
        collapsed.remove(sent.parent)
        tree = place(tree, sent.parent, c)
        val rows = flatten()
        _state.update { s -> s.copy(rows = rows, jumpTo = c.name, post = s.post?.let { it.copy(numComments = it.numComments + 1) }) }
        save()
    }

    /** Puts [c] first under [parent]: the post (top level) or a comment, one level deeper. */
    private fun place(nodes: List<CommentNode>, parent: String, c: CommentNode.Comment): List<CommentNode> {
        if (contains(nodes, c.name)) return nodes
        if (parent == "t3_$postId") return listOf(c.copy(depth = 0)) + nodes
        return nodes.map { n ->
            when {
                n !is CommentNode.Comment -> n
                n.name == parent -> n.copy(replies = listOf(c.copy(depth = n.depth + 1, parentName = parent)) + n.replies)
                else -> n.copy(replies = place(n.replies, parent, c))
            }
        }
    }

    private fun contains(nodes: List<CommentNode>, name: String): Boolean =
        nodes.any { it is CommentNode.Comment && (it.name == name || contains(it.replies, name)) }

    /** Reddit's reads lag its writes: a fresh thread may not have your reply yet, so it is put back. */
    private fun withMine(nodes: List<CommentNode>): List<CommentNode> =
        mine.values.fold(nodes) { t, (parent, c) -> if (parent == "t3_$postId" || contains(t, parent)) place(t, parent, c) else t }

    fun setSort(sort: CommentSort) {
        if (sort == _state.value.sort) return
        _state.update { it.copy(sort = sort) }
        open()
    }

    /** Pull to refresh: always asks Reddit. */
    fun refresh() {
        job?.cancel()
        job = viewModelScope.launch { fetch(quiet = false) }
    }

    /**
     * The cached thread first (decision 29), then Reddit when the copy is
     * older than [ContentCache.FRESH_MS]. The list keeps your place when
     * fresh comments arrive: rows are keyed by comment.
     */
    private fun open() {
        job?.cancel()
        job = viewModelScope.launch {
            // One branch is not the thread: never read from or written to its cached copy.
            val sort = _state.value.sort
            val disk = if (focus == null) session.content.thread(postId, sort) else null
            if (disk == null) {
                fetch(quiet = false)
                return@launch
            }
            tree = withMine(disk.comments)
            treeSort = sort
            // The feed's copy of the post is at least as new as the cached one.
            val post = _state.value.post ?: disk.post?.also { session.posts.put(it) }
            val blocks = post?.let { parse(it) } ?: _state.value.postBlocks
            val rows = flatten()
            _state.update { it.copy(post = post, postBlocks = blocks, rows = rows, loading = false, error = null) }
            if (clock() - disk.savedAt >= ContentCache.FRESH_MS) fetch(quiet = true)
        }
    }

    /** Fetches the thread; [quiet] when cached comments are showing, so no spinner. */
    private suspend fun fetch(quiet: Boolean) {
        if (!quiet) _state.update { it.copy(loading = true, error = null) }
        try {
            val sort = _state.value.sort
            val (post, comments) = session.api.comments(postId, sort, focus = focus, context = focus?.let { CONTEXT })
            tree = withMine(comments)
            treeSort = sort
            post?.let { session.posts.put(it) }
            // Reddit's votes and saves, unless yours are newer than its answer (decision 30).
            session.interactions.reconcile(listOfNotNull(post?.let { Seen(it.name, it.vote, it.saved) }) + seen(comments))
            val blocks = post?.let { parse(it) } ?: _state.value.postBlocks
            val rows = flatten()
            _state.update { it.copy(post = post ?: it.post, postBlocks = blocks, rows = rows, loading = false, error = null) }
            save()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val reason = (e as? RedditException)?.message
            _state.update {
                it.copy(
                    loading = false,
                    error = if (it.rows.isNotEmpty()) "Couldn't refresh the comments" + (reason?.let { r -> ": $r" } ?: ".") else reason ?: "Couldn't load the comments.",
                )
            }
        }
    }

    private fun save() {
        val post = _state.value.post?.let { session.interactions.applied(listOf(it)).first() }
        val tree = tree
        val sort = treeSort
        if (tree.isEmpty() && post == null) return
        if (focus != null) return
        session.scope.launch { session.content.putThread(postId, sort, post, tree) }
    }

    /** Collapses or expands a comment and everything under it. */
    fun toggle(name: String) {
        if (!collapsed.add(name)) collapsed.remove(name)
        viewModelScope.launch { _state.update { it.copy(rows = flatten()) } }
    }

    fun loadMore(more: CommentNode.More) {
        val post = _state.value.post ?: return
        if (!loadingMore.add(more.name)) return
        viewModelScope.launch {
            _state.update { it.copy(rows = flatten()) }
            try {
                val replacement = if (more.children.isEmpty()) {
                    // "Continue this thread": the parent's subtree, fetched as its own focus.
                    val parentId = more.parentName.removePrefix("t1_")
                    session.api.comments(postId, treeSort, focus = parentId).second
                        .flatMap { (it as? CommentNode.Comment)?.replies.orEmpty() }
                        .map { shift(it, more.depth - it.depth) }
                } else {
                    session.api.moreChildren(post.name, more, treeSort, post.author)
                }
                tree = replace(tree, more.name, replacement)
                save()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(error = (e as? RedditException)?.message ?: "Couldn't load more comments.") }
            } finally {
                loadingMore.remove(more.name)
                _state.update { it.copy(rows = flatten()) }
            }
        }
    }

    private suspend fun flatten(): List<CommentRow> {
        // Copies taken on the main thread; the walk runs on a worker.
        val tree = tree
        val collapsed = HashSet(collapsed)
        val loadingMore = HashSet(loadingMore)
        return withContext(Dispatchers.Default) { flatten(tree, collapsed, loadingMore) }
    }

    private fun flatten(tree: List<CommentNode>, collapsed: Set<String>, loadingMore: Set<String>): List<CommentRow> {
        val out = ArrayList<CommentRow>()
        // Loading more can bring a comment that is already there, such as the reply you just sent; two rows with one key crash the list.
        val shown = HashSet<String>()
        fun add(row: CommentRow) = shown.add(row.key).also { if (it) out += row }
        fun walk(nodes: List<CommentNode>) {
            for (n in nodes) when (n) {
                is CommentNode.Comment -> {
                    val isCollapsed = n.name in collapsed
                    val blocks = parsed.getOrPut(n.name) { MarkdownParser.parse(n.body, n.media) }
                    val added = add(CommentRow.Item(n, blocks, isCollapsed, if (isCollapsed) count(n.replies) else 0))
                    if (added && !isCollapsed) walk(n.replies)
                }
                is CommentNode.More -> add(CommentRow.More(n, n.name in loadingMore))
            }
        }
        walk(tree)
        return out
    }

    private suspend fun parse(post: Post): List<MdBlock> =
        if (post.selftext.isBlank()) emptyList() else withContext(Dispatchers.Default) { MarkdownParser.parse(post.selftext, post.inlineMedia) }

    companion object {
        /** Parents shown above a focused comment, as Reddit's own "context" link does. */
        const val CONTEXT = 3

        fun count(nodes: List<CommentNode>): Int = nodes.sumOf {
            when (it) {
                is CommentNode.Comment -> 1 + count(it.replies)
                is CommentNode.More -> it.count
            }
        }

        fun seen(nodes: List<CommentNode>): List<Seen> = nodes.flatMap {
            when (it) {
                is CommentNode.Comment -> listOf(Seen(it.name, it.vote, it.saved)) + seen(it.replies)
                is CommentNode.More -> emptyList()
            }
        }

        /**
         * Puts [replacement] where the "more" node named [name] was, anywhere in
         * the tree. Reddit names it after the first comment it stands for, so
         * that comment, once loaded, must not be taken for it.
         */
        fun replace(nodes: List<CommentNode>, name: String, replacement: List<CommentNode>): List<CommentNode> =
            nodes.flatMap { n ->
                when {
                    n is CommentNode.Comment -> listOf(n.copy(replies = replace(n.replies, name, replacement)))
                    n.name == name -> replacement
                    else -> listOf(n)
                }
            }

        fun shift(n: CommentNode, by: Int): CommentNode = when (n) {
            is CommentNode.Comment -> n.copy(depth = n.depth + by, replies = n.replies.map { shift(it, by) })
            is CommentNode.More -> n.copy(depth = n.depth + by)
        }
    }
}
