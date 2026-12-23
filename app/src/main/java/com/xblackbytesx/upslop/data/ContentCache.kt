// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.data

import com.xblackbytesx.upslop.reddit.CommentNode
import com.xblackbytesx.upslop.reddit.CommentSort
import com.xblackbytesx.upslop.reddit.Feed
import com.xblackbytesx.upslop.reddit.Post
import com.xblackbytesx.upslop.reddit.Sort
import com.xblackbytesx.upslop.reddit.TimeRange
import java.io.File
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class CachedFeed(val version: Int, val savedAt: Long, val posts: List<Post>)

@Serializable
data class CachedThread(val version: Int, val savedAt: Long, val post: Post?, val comments: List<CommentNode>)

/**
 * Posts and threads you have seen, kept on disk so a feed or a post opens
 * with something on screen at once and Reddit is asked only for what's
 * new (decision 29).
 *
 * One gzipped JSON file per feed (and sort) and per thread (and comment
 * sort), in the app's cache folder, which Android may also empty when
 * storage runs low. Reading a file marks it as opened. [trim] drops feeds
 * not opened for [FEED_DAYS] days, threads for [THREAD_DAYS], and then the
 * least recently opened until the whole fits in [maxBytes].
 *
 * A file that no longer reads (a newer app changed the models, a cut-off
 * write) is a miss and is deleted; Reddit fills it again.
 */
class ContentCache(
    root: File,
    private val clock: () -> Long = System::currentTimeMillis,
    private val maxBytes: Long = MAX_BYTES,
) {
    private val feeds = File(root, "feeds")
    private val threads = File(root, "threads")
    private var writes = 0

    /** One write at a time: two for the same feed would share its temp file and leave a broken one. */
    private val lock = Mutex()

    suspend fun feed(feed: Feed, sort: Sort, time: TimeRange): CachedFeed? =
        read(File(feeds, feedKey(feed, sort, time)), CachedFeed.serializer())

    /** Keeps the first [MAX_POSTS] of what the feed shows. */
    suspend fun putFeed(feed: Feed, sort: Sort, time: TimeRange, posts: List<Post>) =
        write(File(feeds, feedKey(feed, sort, time)), CachedFeed.serializer(), CachedFeed(VERSION, savedAt = clock(), posts = posts.take(MAX_POSTS)))

    suspend fun thread(postId: String, sort: CommentSort): CachedThread? =
        read(File(threads, threadKey(postId, sort)), CachedThread.serializer())

    suspend fun putThread(postId: String, sort: CommentSort, post: Post?, comments: List<CommentNode>) =
        write(File(threads, threadKey(postId, sort)), CachedThread.serializer(), CachedThread(VERSION, savedAt = clock(), post = post, comments = comments))

    /** Bytes on disk now. */
    suspend fun size(): Long = withContext(Dispatchers.IO) { files().sumOf { it.length() } }

    suspend fun clear() = withContext(Dispatchers.IO) { lock.withLock { files().forEach { it.delete() } } }

    /** Rolling retention: old entries first, then the least recently opened until it fits. */
    suspend fun trim() = withContext(Dispatchers.IO) { lock.withLock { trimNow() } }

    private fun trimNow() {
        val now = clock()
        for (f in files()) {
            val days = if (f.parentFile == threads) THREAD_DAYS else FEED_DAYS
            if (now - f.lastModified() > days * DAY_MS) f.delete()
        }
        var total = files().sumOf { it.length() }
        if (total <= maxBytes) return
        for (f in files().sortedBy { it.lastModified() }) {
            total -= f.length()
            f.delete()
            if (total <= maxBytes) break
        }
    }

    private fun files(): List<File> = listOf(feeds, threads).flatMap { it.listFiles()?.toList().orEmpty() }.filter { it.isFile }

    private suspend fun <T : Any> read(file: File, serializer: KSerializer<T>): T? = withContext(Dispatchers.IO) {
        if (!file.isFile) return@withContext null
        val value = try {
            GZIPInputStream(file.inputStream().buffered()).use { json.decodeFromString(serializer, it.readBytes().decodeToString()) }
        } catch (_: Exception) {
            null
        }
        if (value == null || versionOf(value) != VERSION) {
            file.delete()
            return@withContext null
        }
        // Opened now: retention counts from the last time you looked, not when it was fetched.
        file.setLastModified(clock())
        value
    }

    private suspend fun <T> write(file: File, serializer: KSerializer<T>, value: T) = withContext(Dispatchers.IO) {
        lock.withLock {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, file.name + ".tmp")
            GZIPOutputStream(tmp.outputStream().buffered()).use { it.write(json.encodeToString(serializer, value).encodeToByteArray()) }
            if (!tmp.renameTo(file)) {
                file.delete()
                tmp.renameTo(file)
            }
            file.setLastModified(clock())
            if (++writes % TRIM_EVERY == 0) trimNow()
        }
    }

    private fun versionOf(value: Any) = when (value) {
        is CachedFeed -> value.version
        is CachedThread -> value.version
        else -> -1
    }

    companion object {
        /** Bump when a model change would read old files wrongly instead of failing. */
        const val VERSION = 2

        /** Opened this recently, the cache is shown and Reddit isn't asked at all. */
        const val FRESH_MS = 2 * 60_000L
        const val MAX_POSTS = 100
        const val FEED_DAYS = 7
        const val THREAD_DAYS = 3
        const val MAX_BYTES = 30L * 1024 * 1024
        private const val DAY_MS = 24 * 60 * 60_000L
        private const val TRIM_EVERY = 25

        private val json = Json {
            ignoreUnknownKeys = true
            encodeDefaults = false
        }

        fun feedKey(feed: Feed, sort: Sort, time: TimeRange): String {
            val id = when (feed) {
                is Feed.Following -> "following"
                is Feed.FrontPage -> "frontpage"
                is Feed.Sub -> "r_" + feed.name.lowercase()
                is Feed.Multi -> "m_" + feed.path.lowercase()
            }
            return hash(id + "|" + sort.name + if (sort.timed) "|" + time.name else "") + ".json.gz"
        }

        fun threadKey(postId: String, sort: CommentSort) = hash(postId + "|" + sort.name) + ".json.gz"

        private fun hash(s: String): String =
            MessageDigest.getInstance("SHA-256").digest(s.encodeToByteArray()).take(16).joinToString("") { "%02x".format(it) }
    }
}
