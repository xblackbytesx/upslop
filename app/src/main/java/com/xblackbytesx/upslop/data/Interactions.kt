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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Your changes to a post or comment since it was loaded. Null fields: unchanged. */
data class Mark(val vote: Vote? = null, val saved: Boolean? = null)

/**
 * Votes and saves, optimistic (decision 18): the screen changes on the
 * tap, the request follows, and a failure puts it back with a message.
 *
 * Each thing has its own Compose state, so a vote recomposes one card,
 * not the feed. The same state is read by the feed, the post page and
 * the viewer, so all of them agree. Rapid taps on one thing coalesce: only
 * the last wanted state is sent.
 */
class Interactions(private val api: RedditApi, private val scope: CoroutineScope) {
    private val marks = ConcurrentHashMap<String, MutableState<Mark>>()
    private val inFlight = ConcurrentHashMap<String, Job>()
    private val _errors = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val errors: SharedFlow<String> = _errors

    fun mark(name: String): State<Mark> = stateOf(name)

    private fun stateOf(name: String) = marks.getOrPut(name) { mutableStateOf(Mark()) }

    fun vote(name: String, original: Vote, target: Vote) {
        val state = stateOf(name)
        val before = state.value
        state.value = before.copy(vote = target)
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
        state.value = before.copy(saved = saved)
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

    /** Fresh data from Reddit wins: drops the local marks for these things. */
    /**
     * [posts] as you see them now, your local votes and saves applied, so a
     * cached copy (decision 29) never brings back a vote you changed.
     */
    fun applied(posts: List<Post>): List<Post> = posts.map { p ->
        val m = marks[p.name]?.value ?: return@map p
        val vote = m.voteOr(p.vote)
        p.copy(vote = vote, saved = m.savedOr(p.saved), score = displayScore(p.score, p.vote, vote))
    }

    fun forget(names: Collection<String>) {
        names.forEach { n ->
            if (inFlight["vote:$n"] == null && inFlight["save:$n"] == null) marks[n]?.value = Mark()
        }
    }

    private fun send(key: String, block: suspend () -> Unit) {
        inFlight.remove(key)?.cancel()
        inFlight[key] = scope.launch {
            withContext(Dispatchers.IO) { block() }
            inFlight.remove(key)
        }
    }
}

fun Mark.voteOr(original: Vote) = vote ?: original
fun Mark.savedOr(original: Boolean) = saved ?: original

/** The score shown after your vote: the server's score moved by the difference between your old and new vote. */
fun displayScore(score: Int, original: Vote, now: Vote) = score - original.dir + now.dir

val Post.shareUrl: String get() = "https://www.reddit.com$permalink"
