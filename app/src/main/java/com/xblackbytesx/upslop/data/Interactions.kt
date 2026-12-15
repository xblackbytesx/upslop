// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.data

import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import com.xblackbytesx.upslop.reddit.Post
import com.xblackbytesx.upslop.reddit.RedditApi
import com.xblackbytesx.upslop.reddit.RedditException
import com.xblackbytesx.upslop.reddit.Vote
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Your changes to a post or comment since it was loaded. Null fields: unchanged. [at]: when you last changed it. */
data class Mark(val vote: Vote? = null, val saved: Boolean? = null, val at: Long = 0)

/** A post or comment as Reddit just described it. */
data class Seen(val name: String, val vote: Vote, val saved: Boolean)

/**
 * Votes and saves, optimistic (decision 18): the screen changes on the
 * tap, the request follows, and a failure puts it back with a message.
 *
 * Each thing has its own Compose state, so a vote recomposes one card,
 * not the feed. The same state is read by the feed, the post page and
 * the viewer, so all of them agree. Rapid taps on one thing coalesce: only
 * the last wanted state is sent.
 */
class Interactions(
    private val api: RedditApi,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val marks = ConcurrentHashMap<String, MutableState<Mark>>()
    private val inFlight = ConcurrentHashMap<String, Job>()
    private val _errors = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val errors: SharedFlow<String> = _errors

    fun mark(name: String): State<Mark> = stateOf(name)

    private fun stateOf(name: String) = marks.getOrPut(name) { mutableStateOf(Mark()) }

    fun vote(name: String, original: Vote, target: Vote) {
        val state = stateOf(name)
        val before = state.value
        state.value = before.copy(vote = target, at = clock())
        send("vote:$name") {
            try {
                api.vote(name, target)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                state.value = state.value.copy(vote = before.vote ?: original)
                _errors.tryEmit((e as? RedditException)?.message ?: "Vote failed.")
            }
        }
    }

    fun save(name: String, saved: Boolean) {
        val state = stateOf(name)
        val before = state.value
        state.value = before.copy(saved = saved, at = clock())
        send("save:$name") {
            try {
                api.save(name, saved)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                state.value = state.value.copy(saved = before.saved ?: !saved)
                _errors.tryEmit((e as? RedditException)?.message ?: "Save failed.")
            }
        }
    }

    /**
     * [posts] as you see them now, your local votes and saves applied, so a
     * cached copy (decision 29) never brings back a vote you changed.
     */
    fun applied(posts: List<Post>): List<Post> = posts.map { p ->
        val m = marks[p.name]?.value ?: return@map p
        val vote = m.voteOr(p.vote)
        p.copy(vote = vote, saved = m.savedOr(p.saved), score = displayScore(p.score, p.vote, vote))
    }

    /**
     * Reddit's copy of these things just arrived. Its reads lag a few
     * seconds behind its writes, so a fresh answer can still show a post
     * as not voted right after you voted. A mark therefore stays until
     * Reddit agrees with it, or until [HOLD_MS] after your tap, when
     * Reddit's answer wins (you may have changed it elsewhere).
     */
    fun reconcile(things: Collection<Seen>) {
        val now = clock()
        for (t in things) {
            val state = marks[t.name] ?: continue
            val m = state.value
            val busy = inFlight["vote:${t.name}"] != null || inFlight["save:${t.name}"] != null
            val holding = busy || now - m.at < HOLD_MS
            val vote = m.vote?.takeIf { it != t.vote && holding }
            val saved = m.saved?.takeIf { it != t.saved && holding }
            if (vote != m.vote || saved != m.saved) state.value = m.copy(vote = vote, saved = saved)
        }
    }

    /** Waits until every vote and save sent so far has its answer (tests). */
    internal suspend fun settle() {
        inFlight.values.toList().forEach { it.join() }
    }

    companion object {
        /** How long your vote or save outranks Reddit's answer when the two differ. */
        const val HOLD_MS = 10 * 60_000L
    }

    private fun send(key: String, block: suspend () -> Unit) {
        inFlight.remove(key)?.cancel()
        // Registered before it starts, and removed only as itself, so a quick answer never leaves a stale entry.
        lateinit var job: Job
        job = scope.launch(start = CoroutineStart.LAZY) {
            try {
                withContext(Dispatchers.IO) { block() }
            } finally {
                inFlight.remove(key, job)
            }
        }
        inFlight[key] = job
        job.start()
    }
}

fun Mark.voteOr(original: Vote) = vote ?: original
fun Mark.savedOr(original: Boolean) = saved ?: original

/** The score shown after your vote: the server's score moved by the difference between your old and new vote. */
fun displayScore(score: Int, original: Vote, now: Vote) = score - original.dir + now.dir

val Post.shareUrl: String get() = "https://www.reddit.com$permalink"
