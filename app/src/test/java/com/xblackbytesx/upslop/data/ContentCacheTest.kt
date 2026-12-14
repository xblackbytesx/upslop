// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.data

import com.xblackbytesx.upslop.reddit.CommentNode
import com.xblackbytesx.upslop.reddit.CommentSort
import com.xblackbytesx.upslop.reddit.Feed
import com.xblackbytesx.upslop.reddit.ImageRef
import com.xblackbytesx.upslop.reddit.Media
import com.xblackbytesx.upslop.reddit.Picture
import com.xblackbytesx.upslop.reddit.Post
import com.xblackbytesx.upslop.reddit.Sort
import com.xblackbytesx.upslop.reddit.TimeRange
import com.xblackbytesx.upslop.reddit.VideoRef
import com.xblackbytesx.upslop.reddit.Vote
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Decision 29: what the cache keeps, for how long, and what it refuses. */
class ContentCacheTest {
    private val dir: File = Files.createTempDirectory("upslop-content").toFile()
    private var now = 1_800_000_000_000L
    private val cache = ContentCache(dir, { now })

    @After fun clean() {
        dir.deleteRecursively()
    }

    private fun post(id: String, media: Media = Media.None) = Post(
        id = id, name = "t3_$id", subreddit = "pics", subredditIcon = null, author = "a", title = "Post $id", selftext = "",
        score = 10, upvoteRatio = 0.9f, numComments = 3, created = 1_765_000_000, permalink = "/r/pics/comments/$id/x/",
        url = "https://www.reddit.com/r/pics/comments/$id/x/", domain = "self.pics", isSelf = true, over18 = false,
        spoiler = false, stickied = false, locked = false, archived = false, vote = Vote.UP, saved = true, flair = null, media = media,
    )

    @Test fun `every kind of media survives the round trip`() = runTest {
        val pic = Picture(ImageRef("https://i.redd.it/a.jpg", 100, 80), listOf(ImageRef("https://preview.redd.it/a.jpg?w=1", 10, 8)))
        val posts = listOf(
            post("a"),
            post("b", Media.Image(pic)),
            post("c", Media.Video(VideoRef("h", "d", "m", 1, 2, 3, isGif = false, hasAudio = true), pic)),
            post("d", Media.Link("https://x.org", "x.org", null)),
        )
        cache.putFeed(Feed.Following, Sort.HOT, TimeRange.DAY, posts)
        val back = cache.feed(Feed.Following, Sort.HOT, TimeRange.DAY)!!
        assertEquals(posts, back.posts)
        assertEquals(now, back.savedAt)
    }

    @Test fun `a thread keeps its tree`() = runTest {
        val tree = listOf(
            CommentNode.Comment(
                "c1", "t1_c1", "t3_a", "bob", "hi", 5, false, Vote.NONE, false, 1, 0, false, false, null, false, null,
                listOf(CommentNode.More("m1", "t1_m1", "t1_c1", 1, 4, listOf("x", "y"))),
            ),
        )
        cache.putThread("a", CommentSort.TOP, post("a"), tree)
        assertEquals(tree, cache.thread("a", CommentSort.TOP)!!.comments)
        assertNull(cache.thread("a", CommentSort.NEW))
    }

    @Test fun `each feed and sort has its own entry, and untimed sorts ignore the time range`() {
        val home = ContentCache.feedKey(Feed.Following, Sort.HOT, TimeRange.DAY)
        assertEquals(home, ContentCache.feedKey(Feed.Following, Sort.HOT, TimeRange.WEEK))
        assertNotEquals(home, ContentCache.feedKey(Feed.Following, Sort.NEW, TimeRange.DAY))
        assertNotEquals(ContentCache.feedKey(Feed.Following, Sort.TOP, TimeRange.DAY), ContentCache.feedKey(Feed.Following, Sort.TOP, TimeRange.WEEK))
        assertEquals(ContentCache.feedKey(Feed.Sub("Pics"), Sort.HOT, TimeRange.DAY), ContentCache.feedKey(Feed.Sub("pics"), Sort.HOT, TimeRange.DAY))
        assertNotEquals(home, ContentCache.feedKey(Feed.Sub("pics"), Sort.HOT, TimeRange.DAY))
    }

    @Test fun `only the first hundred posts are kept`() = runTest {
        cache.putFeed(Feed.Sub("pics"), Sort.NEW, TimeRange.DAY, (1..250).map { post("p$it") })
        assertEquals(ContentCache.MAX_POSTS, cache.feed(Feed.Sub("pics"), Sort.NEW, TimeRange.DAY)!!.posts.size)
    }

    @Test fun `a broken or outdated file is a miss and goes away`() = runTest {
        cache.putFeed(Feed.Following, Sort.HOT, TimeRange.DAY, listOf(post("a")))
        val file = File(dir, "feeds/" + ContentCache.feedKey(Feed.Following, Sort.HOT, TimeRange.DAY))
        file.writeText("not gzip")
        assertNull(cache.feed(Feed.Following, Sort.HOT, TimeRange.DAY))
        assertFalse(file.exists())
    }

    @Test fun `retention counts from the last time you opened it`() = runTest {
        cache.putFeed(Feed.Sub("old"), Sort.HOT, TimeRange.DAY, listOf(post("a")))
        cache.putFeed(Feed.Sub("kept"), Sort.HOT, TimeRange.DAY, listOf(post("b")))
        cache.putThread("t", CommentSort.TOP, post("t"), emptyList())
        now += 5 * DAY
        cache.feed(Feed.Sub("kept"), Sort.HOT, TimeRange.DAY) // opened: its clock starts again
        now += 3 * DAY
        cache.trim()
        assertNull(cache.feed(Feed.Sub("old"), Sort.HOT, TimeRange.DAY))
        assertNull(cache.thread("t", CommentSort.TOP))
        assertTrue(cache.feed(Feed.Sub("kept"), Sort.HOT, TimeRange.DAY) != null)
    }

    @Test fun `over the size cap the least recently opened go first`() = runTest {
        val small = ContentCache(dir, { now }, maxBytes = 64 * 1024)
        val random = java.util.Random(7)
        // Random text, so gzip can't squeeze it away: about 20 KB per feed.
        fun noise() = String(CharArray(200) { ('a' + random.nextInt(26)) })
        for (i in 0 until 8) {
            now += 1000
            small.putFeed(Feed.Sub("s$i"), Sort.HOT, TimeRange.DAY, (1..100).map { post("p$it").copy(selftext = noise()) })
        }
        small.trim()
        assertTrue(small.size() <= 64 * 1024)
        assertNull(small.feed(Feed.Sub("s0"), Sort.HOT, TimeRange.DAY))
        assertTrue(small.feed(Feed.Sub("s7"), Sort.HOT, TimeRange.DAY) != null)
    }

    @Test fun `skipped subscriptions last a day and reset when the list changes`() {
        var clock = 0L
        val list = listOf("pics", "gone")
        Unavailable(dir) { clock }.add(listOf("gone"), list)
        // Read back by a new instance: it survives a restart.
        assertEquals(setOf("gone"), Unavailable(dir) { clock }.current(list))
        assertEquals(emptySet<String>(), Unavailable(dir) { clock }.current(list + "new"))
        Unavailable(dir) { clock }.add(listOf("gone"), list)
        clock += Unavailable.KEEP_MS + 1
        assertEquals(emptySet<String>(), Unavailable(dir) { clock }.current(list))
    }

    private companion object {
        const val DAY = 24 * 60 * 60_000L
    }
}
