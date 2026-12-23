// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.data

import com.xblackbytesx.upslop.reddit.Multireddit
import com.xblackbytesx.upslop.reddit.RedditApi
import com.xblackbytesx.upslop.reddit.Subreddit
import com.xblackbytesx.upslop.reddit.Wire
import java.io.File
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable

@Serializable
data class FollowingSnapshot(
    val subreddits: List<Subreddit> = emptyList(),
    val multis: List<Multireddit> = emptyList(),
    val fetchedAt: Long = 0,
)

/**
 * What you follow: subreddits, profiles and multireddits. Kept in
 * following.json so the app opens on your feed without waiting, and kept
 * as it was when a refresh fails (last good copy, decision 4).
 */
class Following(
    private val api: RedditApi,
    dir: File,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val file = File(dir, "following.json")
    private val lock = Mutex()
    private val _snapshot = MutableStateFlow(read())
    val snapshot: StateFlow<FollowingSnapshot> = _snapshot.asStateFlow()

    private val isStale: Boolean get() = clock() - _snapshot.value.fetchedAt > STALE_MS

    /** Fetches both lists; throws on failure and keeps what it had. */
    suspend fun refresh(): FollowingSnapshot = lock.withLock { fetch() }

    /** The list, fetched first if it never was; callers at the same moment share one fetch. */
    suspend fun ensure(): FollowingSnapshot = lock.withLock {
        _snapshot.value.takeIf { it.fetchedAt != 0L } ?: fetch()
    }

    /** [refresh] when the list is old, or was never fetched; callers at the same moment share one fetch. */
    suspend fun refreshIfStale() {
        if (isStale) lock.withLock { if (isStale) fetch() }
    }

    private suspend fun fetch(): FollowingSnapshot {
        val fresh = coroutineScope {
            val subs = async { api.subscriptions() }
            val multis = async { api.multis() }
            FollowingSnapshot(subs.await(), multis.await(), clock())
        }
        _snapshot.value = fresh
        AtomicFile.write(file, Wire.json.encodeToString(FollowingSnapshot.serializer(), fresh))
        return fresh
    }

    /** Whether you follow [name] (a subreddit, or "u_<user>" for a person), as far as the list knows. */
    fun follows(name: String): Boolean = _snapshot.value.subreddits.any { it.name.equals(name, ignoreCase = true) }

    /**
     * Joins or leaves [sub] on Reddit (decision 36), then changes the list
     * here so the button, the feeds sheet and the next home load agree
     * without waiting for a refresh. Throws, changing nothing, on failure.
     */
    suspend fun subscribe(sub: Subreddit, on: Boolean) {
        api.subscribe(sub.name, on)
        lock.withLock {
            val now = _snapshot.value
            val rest = now.subreddits.filterNot { it.name.equals(sub.name, ignoreCase = true) }
            val next = now.copy(subreddits = (if (on) rest + sub else rest).sortedBy { it.name.lowercase() })
            _snapshot.value = next
            AtomicFile.write(file, Wire.json.encodeToString(FollowingSnapshot.serializer(), next))
        }
    }

    private fun read(): FollowingSnapshot = runCatching {
        if (file.exists()) Wire.json.decodeFromString(FollowingSnapshot.serializer(), file.readText()) else null
    }.getOrNull() ?: FollowingSnapshot()

    companion object {
        /** After six hours the list is refreshed in the background on the next feed load. */
        const val STALE_MS = 6 * 60 * 60_000L
    }
}
