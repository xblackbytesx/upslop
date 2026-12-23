// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.reddit

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ParseTest {
    private fun one(extra: String): Post =
        Parse.postListing(Wire.json.parseToJsonElement(Fixtures.listing(null, Fixtures.post("p1", extra = extra)))).items.single()

    @Test fun `a text post has no media and carries the subreddit icon without its query`() {
        val p = one("")
        assertEquals(Media.None, p.media)
        assertEquals("t3_p1", p.name)
        assertEquals("https://styles.redditmedia.com/icon.png", p.subredditIcon)
        assertEquals(Vote.NONE, p.vote)
    }

    @Test fun `an image keeps its downscaled copies, smallest first, and picks the right one`() {
        val m = one(Fixtures.IMAGE_EXTRA).media as Media.Image
        assertEquals(listOf(108, 640, 1080), m.picture.previews.map { it.width })
        assertEquals(640, m.picture.bestFor(500).width)
        assertEquals(1080, m.picture.bestFor(1000).width)
        assertEquals(3000, m.picture.bestFor(2000).width)
        assertEquals(1.5f, m.picture.aspect, 0.01f)
    }

    @Test fun `a reddit video prefers hls and keeps its poster`() {
        val m = one(Fixtures.VIDEO_EXTRA).media as Media.Video
        assertEquals("https://v.redd.it/vid1/HLSPlaylist.m3u8", m.video.best)
        assertTrue(m.video.hasAudio)
        assertFalse(m.video.isGif)
        assertEquals(31, m.video.durationSec)
        assertEquals("https://external-preview.redd.it/poster.png", m.poster?.source?.url)
    }

    @Test fun `a gif plays as reddit's mp4`() {
        val m = one(Fixtures.GIF_EXTRA).media as Media.Video
        assertTrue(m.video.isGif)
        assertEquals("https://preview.redd.it/fun.gif?format=mp4", m.video.best)
    }

    @Test fun `imgur gifv becomes mp4`() {
        val m = one(Fixtures.IMGUR_GIFV_EXTRA).media as Media.Video
        assertEquals("https://i.imgur.com/AbCd.mp4", m.video.mp4)
    }

    @Test fun `a gallery follows gallery_data order and skips failed items`() {
        val g = one(Fixtures.GALLERY_EXTRA).media as Media.Gallery
        assertEquals(listOf("m2", "m1"), g.items.map { it.id })
        assertEquals("https://preview.redd.it/m2.gif?format=mp4", g.items[0].video?.mp4)
        assertEquals("second first", g.items[0].caption)
        assertEquals(1f, g.items[1].aspect, 0.01f)
    }

    @Test fun `a link keeps its domain and preview`() {
        val m = one(Fixtures.LINK_EXTRA).media as Media.Link
        assertEquals("example.com", m.domain)
        assertEquals(1200, m.picture?.source?.width)
    }

    @Test fun `a broken post is skipped instead of failing the page`() {
        val page = Parse.postListing(
            Wire.json.parseToJsonElement(Fixtures.listing("t3_z", Fixtures.post("ok"), """{"kind":"t3","data":[]}""", """{"kind":"t5","data":{}}""")),
        )
        assertEquals(listOf("ok"), page.items.map { it.id })
        assertEquals("t3_z", page.after)
    }

    @Test fun `comments build a tree with more stubs, submitter and edit marks`() {
        val json = Fixtures.COMMENTS.replace("\$POST", Fixtures.post("p1"))
        val (post, tree) = Parse.comments(Wire.json.parseToJsonElement(json))
        assertEquals("p1", post?.id)
        assertEquals(2, tree.size)
        val c1 = tree[0] as CommentNode.Comment
        assertEquals(Vote.UP, c1.vote)
        assertTrue(c1.isSubmitter)
        assertTrue(c1.edited)
        val more = c1.replies[1] as CommentNode.More
        assertEquals(4, more.count)
        assertEquals(1, more.depth)
        val c3 = tree[1] as CommentNode.Comment
        assertEquals(Vote.DOWN, c3.vote)
        assertTrue(c3.scoreHidden)
        assertFalse(c3.edited)
    }

    @Test fun `morechildren is rebuilt into a tree under the stub's depth`() {
        val nodes = Parse.moreChildren(Wire.json.parseToJsonElement(Fixtures.MORE_CHILDREN), parentDepth = 1, op = "alice")
        assertEquals(listOf("t1_c5", "t1_c6"), nodes.map { it.name })
        val c5 = nodes[0] as CommentNode.Comment
        assertEquals(1, c5.depth)
        assertEquals(2, (c5.replies.single() as CommentNode.Comment).depth)
        val stub = (nodes[1] as CommentNode.Comment).replies.single() as CommentNode.More
        assertEquals(2, stub.depth)
    }

    @Test fun `a comment keeps its pictures, gifs and emotes and drops unfinished ones`() {
        val json = """{"id":"c1","author":"a","body":"look ![gif](giphy|xyz|downsized)",
          "media_metadata":{
            "abc1":{"status":"valid","e":"Image","m":"image/png","s":{"u":"https://preview.redd.it/abc1.png?width=900","x":900,"y":600},
              "p":[{"u":"https://preview.redd.it/abc1.png?width=320","x":320,"y":213},{"u":"https://preview.redd.it/abc1.png?width=108","x":108,"y":72}]},
            "giphy|xyz|downsized":{"status":"valid","e":"AnimatedImage","m":"image/gif","s":{"gif":"https://external-preview.redd.it/xyz.gif","mp4":"https://external-preview.redd.it/xyz.mp4","x":200,"y":100}},
            "emote|t5_2qh1i|1234":{"status":"valid","e":"Image","m":"image/png","t":"sticker","s":{"u":"https://reddit-econ-prod-assets-permanent.s3.amazonaws.com/e.png","x":60,"y":60}},
            "late":{"status":"unprocessed"},
            "video":{"status":"valid","e":"RedditVideo","s":{"x":1,"y":1}}}}"""
        val c = Parse.comment(Wire.json.parseToJsonElement(json) as kotlinx.serialization.json.JsonObject, 0, null)
        assertEquals(setOf("abc1", "giphy|xyz|downsized", "emote|t5_2qh1i|1234"), c.media.keys)
        val pic = c.media.getValue("abc1")
        assertNull(pic.gif)
        assertFalse(pic.emote)
        assertEquals(listOf(108, 320), pic.picture.previews.map { it.width })
        assertEquals(1.5f, pic.aspect, 0.001f)
        assertEquals("https://external-preview.redd.it/xyz.gif", c.media.getValue("giphy|xyz|downsized").gif)
        assertTrue(c.media.getValue("emote|t5_2qh1i|1234").emote)
    }

    @Test fun `multis and me parse`() {
        val multis = Parse.multis(
            Wire.json.parseToJsonElement(
                """[{"kind":"LabeledMulti","data":{"name":"cats","display_name":"Cats","path":"/user/me/m/cats/","subreddits":[{"name":"cats"},{"name":"kittens"}],"icon_url":""}}]""",
            ),
        )
        assertEquals("/user/me/m/cats", multis.single().path)
        assertEquals(listOf("cats", "kittens"), multis.single().subreddits)
        assertEquals("me", Parse.me(Wire.json.parseToJsonElement("""{"name":"me","icon_img":"https://x/y.png?a=b"}""")).name)
    }

    private fun parsed(json: String) = Wire.json.parseToJsonElement(json)

    @Test fun `each "continue this thread" has a name of its own`() {
        fun more(parent: String) = """{"kind":"more","data":{"id":"_","name":"t1__","parent_id":"$parent","depth":9,"count":0,"children":[]}}"""
        val op = Fixtures.listing(null, Fixtures.post("p1"))
        val (_, nodes) = Parse.comments(parsed("""[$op,{"kind":"Listing","data":{"after":null,"children":[${more("t1_a")},${more("t1_b")}]}}]"""))
        assertEquals(2, nodes.map { it.name }.toSet().size)
    }

    @Test fun `an empty community icon falls back to the old one`() {
        val sub = Parse.subredditListing(
            parsed("""{"data":{"after":null,"children":[{"kind":"t5","data":{"display_name":"pics","community_icon":"","icon_img":"https://b.thumbs.redditmedia.com/x.png"}}]}}"""),
        ).items.single()
        assertEquals("https://b.thumbs.redditmedia.com/x.png", sub.iconUrl)
    }
}
