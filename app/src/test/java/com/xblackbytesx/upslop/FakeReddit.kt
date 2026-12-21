// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import com.xblackbytesx.upslop.security.SecretCodec
import java.io.ByteArrayOutputStream
import java.util.concurrent.CopyOnWriteArrayList
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.RecordedRequest
import okio.Buffer

/** Seals nothing: tests have no Keystore. */
object FakeCodec : SecretCodec {
    override fun seal(plain: ByteArray, aad: String) = plain
    override fun open(sealed: ByteArray, aad: String) = sealed
}

/**
 * A small Reddit: an account, four subscriptions, a multireddit, one
 * merged hot page with every kind of card, a comment thread, votes.
 * Pictures are gradients drawn here, served by the same server.
 */
class FakeReddit(
    /** Subscriptions that are gone: like Reddit, any combined listing naming one answers 404. */
    private val gone: Set<String> = emptySet(),
    /** People you follow (decision 36), listed among the subscriptions as "u_<name>". */
    private val people: List<String> = emptyList(),
    private val base: () -> String,
) : Dispatcher() {
    val votes = CopyOnWriteArrayList<String>()
    val paths = CopyOnWriteArrayList<String>()

    /** Inbox entries (decision 33) by id; [unread] ids are new. Tests add entries and read them. */
    val inbox = CopyOnWriteArrayList(listOf("r1", "r2", "m1"))
    val unread = CopyOnWriteArrayList(listOf("r1", "m1"))
    val reads = CopyOnWriteArrayList<String>()

    /** Replies sent (decision 34), as "thing_id: text". */
    val replies = CopyOnWriteArrayList<String>()

    /** Edits and deletes of your comments (decision 35), as "thing_id: text" and thing ids. */
    val edits = CopyOnWriteArrayList<String>()
    val deletes = CopyOnWriteArrayList<String>()

    /** Joins and leaves (decision 36), as "sub:<name>" and "unsub:<name>". */
    val subscribes = CopyOnWriteArrayList<String>()

    /** Which token asked for what (decision 38), as "<path> <bearer>". */
    val bearers = CopyOnWriteArrayList<String>()

    override fun dispatch(request: RecordedRequest): MockResponse {
        val path = request.url.encodedPath
        paths += path
        request.headers["Authorization"]?.takeIf { it.startsWith("Bearer ") }?.let { bearers += "$path ${it.removePrefix("Bearer ")}" }
        return when {
            // Each refresh token gets its own access token, so tests can tell accounts apart (decision 38).
            path == "/api/v1/access_token" -> {
                val rt = form(request)["refresh_token"] ?: "RT"
                val at = if (rt == "RT") "AT" else "AT-$rt"
                json("""{"access_token":"$at","token_type":"bearer","expires_in":86400,"scope":"*","refresh_token":"$rt"}""")
            }
            path == "/api/v1/me" -> json("""{"name":"tester","icon_img":""}""")
            path == "/subreddits/mine/subscriber" -> json(subs())
            path == "/api/multi/mine" -> json(
                """[{"kind":"LabeledMulti","data":{"name":"cozy","display_name":"Cozy","path":"/user/tester/m/cozy/","subreddits":[{"name":"aww"},{"name":"pics"}],"icon_url":""}}]""",
            )
            path.startsWith("/img/") -> image(path.removePrefix("/img/").removeSuffix(".png"))
            path.startsWith("/r/") && path.removePrefix("/r/").substringBefore('/').split('+').any { it in gone } ->
                MockResponse.Builder().code(404).body("""{"message":"Not Found","error":404}""").build()
            path == "/user/tester/saved" || path == "/user/tester/overview" -> json(saved())
            path.startsWith("/user/") && path.endsWith("/submitted") && "u_" + path.split('/')[2] in gone ->
                MockResponse.Builder().code(404).body("{}").build()
            path == "/subreddits/search" -> json(
                """{"kind":"Listing","data":{"after":null,"children":[${sub("itookapicture", "I took a picture", 2_400_000)},${sub("pics", "Pictures")}]}}""",
            )
            path == "/api/subscribe" -> {
                val form = form(request)
                subscribes += form["action"] + ":" + form["sr_name"]
                json("{}")
            }
            path.startsWith("/r/") && path.endsWith("/about") -> json(sub(path.split('/')[2], "About"))
            path.endsWith("/about") && path.startsWith("/user/") ->
                json("""{"kind":"t2","data":{"name":"${path.removePrefix("/user/").substringBefore('/')}","link_karma":12000,"comment_karma":3456,"created_utc":1420070400.0,"icon_img":""}}""")
            path.endsWith("/comments") && path.startsWith("/user/") -> json(saved())
            path == "/api/editusertext" -> {
                val form = form(request)
                edits += form["thing_id"] + ": " + form["text"]
                val id = form["thing_id"].orEmpty().removePrefix("t1_")
                json("""{"json":{"errors":[],"data":{"things":[{"kind":"t1","data":{"id":"$id","name":"t1_$id","parent_id":"t1_c2",
                    "author":"tester","body":${quote(form["text"].orEmpty())},"score":1,"likes":true,"saved":false,
                    "created_utc":${System.currentTimeMillis() / 1000},"edited":${System.currentTimeMillis() / 1000}.0,"depth":0}}]}}}""")
            }
            path == "/api/del" -> {
                deletes += form(request)["id"].orEmpty()
                json("{}")
            }
            path == "/message/inbox" -> json(inboxListing(inbox))
            path == "/message/unread" -> json(inboxListing(inbox.filter { it in unread }))
            path == "/api/comment" -> {
                val form = request.body?.utf8().orEmpty().split('&').associate {
                    java.net.URLDecoder.decode(it.substringBefore('='), "UTF-8") to java.net.URLDecoder.decode(it.substringAfter('='), "UTF-8")
                }
                val parent = form["thing_id"].orEmpty()
                val text = form["text"].orEmpty()
                replies += "$parent: $text"
                val id = "mine${replies.size}"
                if (parent.startsWith("t4_")) {
                    json("""{"json":{"errors":[],"data":{"things":[{"kind":"t4","data":{"id":"$id","name":"t4_$id"}}]}}}""")
                } else {
                    json("""{"json":{"errors":[],"data":{"things":[{"kind":"t1","data":{"id":"$id","name":"t1_$id","parent_id":"$parent",
                        "author":"tester","body":${quote(text)},"score":1,"likes":true,"saved":false,
                        "created_utc":${System.currentTimeMillis() / 1000},"depth":0}}]}}}""")
                }
            }
            path == "/api/read_message" || path == "/api/read_all_messages" -> {
                val body = request.body?.utf8().orEmpty()
                reads += path + "?" + body
                if (path.endsWith("all_messages")) unread.clear()
                else java.net.URLDecoder.decode(body.substringAfter("id="), "UTF-8").split(',').forEach { unread.remove(it.substringAfter('_')) }
                json("{}")
            }
            path.startsWith("/r/") || path.startsWith("/user/") -> json(feed())
            path in FRONT_PAGE -> json(feed())
            path.startsWith("/comments/") -> json(comments())
            path == "/api/vote" || path == "/api/save" || path == "/api/unsave" -> {
                votes += request.body?.utf8().orEmpty()
                json("{}")
            }
            else -> MockResponse.Builder().code(404).body("{}").build()
        }
    }

    private fun form(request: RecordedRequest): Map<String, String> = request.body?.utf8().orEmpty().split('&').associate {
        java.net.URLDecoder.decode(it.substringBefore('='), "UTF-8") to java.net.URLDecoder.decode(it.substringAfter('='), "UTF-8")
    }

    private fun json(body: String) = MockResponse.Builder()
        .addHeader("Content-Type", "application/json")
        .addHeader("x-ratelimit-remaining", "99")
        .addHeader("x-ratelimit-reset", "300")
        .body(body)
        .build()

    private fun img(name: String) = "${base()}/img/$name.png"

    private fun sub(name: String, title: String, members: Int = 1000) =
        """{"kind":"t5","data":{"display_name":"$name","title":"$title","subscribers":$members,"over18":false,
        "subreddit_type":"${if (name.startsWith("u_")) "user" else "public"}","community_icon":"","icon_img":""}}"""

    private fun subs(): String {
        val all = listOf(sub("pics", "Pictures"), sub("aww", "Aww"), sub("AskReddit", "Ask"), sub("Android", "Android")) +
            gone.map { sub(it, it) } + people.map { sub("u_$it", it) }
        return """{"kind":"Listing","data":{"after":null,"children":[${all.joinToString(",")}]}}"""
    }

    private fun post(id: String, sub: String, title: String, extra: String, score: Int = 1234, comments: Int = 87, nsfw: Boolean = false, self: String = "") =
        """{"kind":"t3","data":{"id":"$id","name":"t3_$id","subreddit":"$sub","author":"someone_$id","title":"$title",
        "selftext":${quote(self)},"score":$score,"upvote_ratio":0.96,"num_comments":$comments,"created_utc":${System.currentTimeMillis() / 1000 - 3 * 3600},
        "permalink":"/r/$sub/comments/$id/x/","url":"https://www.reddit.com/r/$sub/comments/$id/x/","domain":"self.$sub","is_self":true,
        "over_18":$nsfw,"spoiler":false,"stickied":false,"locked":false,"archived":false,"likes":null,"saved":false,"link_flair_text":null,
        "sr_detail":{"community_icon":"","icon_img":""}$extra}}"""

    private fun picture(name: String, w: Int, h: Int) =
        """"preview":{"images":[{"source":{"url":"${img(name)}","width":$w,"height":$h},"resolutions":[]}]}"""

    fun feed(): String {
        val posts = listOf(
            post("p1", "pics", "A quiet lake at dawn, shot on a phone",
                """,${picture("lake", 1200, 800)},"is_self":false,"post_hint":"image","url":"https://i.redd.it/lake.jpg","domain":"i.redd.it""""),
            post("p2", "AskReddit", "What small thing made your week better?",
                ",\"is_self\":true", score = 5321, comments = 2412,
                self = "Mine: the **bakery** downstairs started making cardamom buns again. Yours?"),
            post("p3", "aww", "Two very serious guard cats on duty",
                ""","is_self":false,"is_gallery":true,"url":"https://www.reddit.com/gallery/p3","domain":"reddit.com",
                "gallery_data":{"items":[{"media_id":"a","id":1},{"media_id":"b","id":2}]},
                "media_metadata":{"a":{"status":"valid","e":"Image","s":{"u":"${img("cat1")}","x":1000,"y":1000},"p":[]},
                                  "b":{"status":"valid","e":"Image","s":{"u":"${img("cat2")}","x":1000,"y":1000},"p":[]}}""", score = 18200),
            post("p4", "Android", "Android 17 QPR2 brings a calmer notification shade",
                """,${picture("link", 1200, 630)},"is_self":false,"url":"https://example.com/android-17","domain":"example.com","post_hint":"link"""", score = 642),
            post("p5", "pics", "Night train through the mountains",
                """,${picture("train", 1280, 720)},"is_self":false,"is_video":true,"url":"https://v.redd.it/p5","domain":"v.redd.it",
                "secure_media":{"reddit_video":{"hls_url":"${base()}/video/p5.m3u8","fallback_url":"${base()}/video/p5.mp4","width":1280,"height":720,"duration":42,"is_gif":false,"has_audio":true}}""", score = 901),
            post("p6", "pics", "Not safe for work, blurred until you tap",
                """,${picture("nsfw", 1000, 1000)},"is_self":false,"post_hint":"image","url":"https://i.redd.it/nsfw.jpg","domain":"i.redd.it"""", nsfw = true, score = 77),
        )
        return """{"kind":"Listing","data":{"after":null,"children":[${posts.joinToString(",")}]}}"""
    }

    /** A saved post and a saved comment. */
    fun saved(): String {
        val comment = """{"kind":"t1","data":{"id":"c4","name":"t1_c4","author":"plantparent","body":"My monstera grew a new leaf. I said **hi** to it.",
            "score":455,"likes":null,"saved":true,"created_utc":${System.currentTimeMillis() / 1000 - 7200},"subreddit":"AskReddit",
            "link_id":"t3_p2","link_title":"What small thing made your week better?"}}"""
        val post = post("p1", "pics", "A quiet lake at dawn, shot on a phone",
            """,${picture("lake", 1200, 800)},"is_self":false,"post_hint":"image","url":"https://i.redd.it/lake.jpg","domain":"i.redd.it","saved":true""")
        return """{"kind":"Listing","data":{"after":null,"children":[$comment,$post]}}"""
    }

    private fun inboxListing(ids: List<String>): String {
        val now = System.currentTimeMillis() / 1000
        fun entry(id: String): String = when {
            id.startsWith("m") -> """{"kind":"t4","data":{"id":"$id","name":"t4_$id","author":"frank","subject":"Your lake photo",
                "body":"Hi! Could I use your **lake photo** for our club newsletter?","new":${id in unread},"created_utc":${now - 1800}}}"""
            id == "r2" -> """{"kind":"t1","data":{"id":"$id","name":"t1_$id","author":"dave","subject":"post reply","type":"post_reply",
                "body":"Lovely light in this one.","context":"/r/pics/comments/p1/x/$id/?context=3","link_title":"A quiet lake at dawn, shot on a phone",
                "subreddit":"pics","new":${id in unread},"created_utc":${now - 86400}}}"""
            else -> """{"kind":"t1","data":{"id":"$id","name":"t1_$id","author":"carol","subject":"comment reply","type":"comment_reply",
                "body":"Same here, the one on the corner is the best.","context":"/r/AskReddit/comments/p2/x/$id/?context=3",
                "link_title":"What small thing made your week better?","subreddit":"AskReddit","new":${id in unread},"created_utc":${now - 600}}}"""
        }
        return """{"kind":"Listing","data":{"after":null,"children":[${ids.joinToString(",") { entry(it) }}]}}"""
    }

    fun comments(): String {
        fun c(id: String, parent: String, author: String, body: String, score: Int, depth: Int, replies: String = "\"\"", op: Boolean = false, extra: String = "") =
            """{"kind":"t1","data":{"id":"$id","name":"t1_$id","parent_id":"$parent","author":"$author","body":${quote(body)},"score":$score,
            "likes":null,"saved":false,"created_utc":${System.currentTimeMillis() / 1000 - 3600},"depth":$depth,"is_submitter":$op,
            "edited":false,"replies":$replies$extra}}"""
        fun listing(vararg items: String) = """{"kind":"Listing","data":{"after":null,"children":[${items.joinToString(",")}]}}"""
        val tree = listing(
            c("c1", "t3_p2", "breadfan", "Cardamom buns are *unfairly* good. Which bakery?", 812, 0,
                listing(
                    c("c2", "t1_c1", "someone_p2", "The little one on the corner. They sell out by nine.", 340, 1, op = true,
                        replies = listing(c("c3", "t1_c2", "earlybird", "Worth the alarm clock, honestly.", 95, 2))),
                    """{"kind":"more","data":{"id":"m1","name":"t1_m1","parent_id":"t1_c1","depth":1,"count":6,"children":["x1","x2"]}}""",
                )),
            c("c4", "t3_p2", "plantparent", "My monstera grew a new leaf. I said hi to it.\n\n>!It did not say hi back.!<", 455, 0),
            c("c5", "t3_p2", "quietreader", "Finished a book on the train without looking at my phone once.\n\n![img](up1)", 301, 0,
                extra = ""","media_metadata":{"up1":{"status":"valid","e":"Image","m":"image/png","s":{"u":"${img("train")}","x":1200,"y":800},"p":[]}}"""),
        )
        return """[{"kind":"Listing","data":{"after":null,"children":[${post("p2", "AskReddit", "What small thing made your week better?", ",\"is_self\":true", 5321, 2412,
            self = "Mine: the **bakery** downstairs started making cardamom buns again. Yours?")}]}},$tree]"""
    }

    // Drawn up front on the test thread: Robolectric's native graphics abort
    // when first used from a server thread.
    private val images: Map<String, ByteArray> = listOf("lake", "cat1", "cat2", "link", "train", "nsfw").associateWith(::draw)

    private fun image(name: String): MockResponse {
        val bytes = images[name] ?: return MockResponse.Builder().code(404).build()
        return MockResponse.Builder().addHeader("Content-Type", "image/png").body(Buffer().write(bytes)).build()
    }

    private fun draw(name: String): ByteArray {
        val colors = when (name) {
            "lake" -> intArrayOf(0xFF1D3B5C.toInt(), 0xFFE9A86B.toInt())
            "cat1" -> intArrayOf(0xFF8A6E5A.toInt(), 0xFFF2D7B6.toInt())
            "cat2" -> intArrayOf(0xFF39424E.toInt(), 0xFFB9C4CE.toInt())
            "link" -> intArrayOf(0xFF2E7D5B.toInt(), 0xFFA8E6CF.toInt())
            "train" -> intArrayOf(0xFF0B1026.toInt(), 0xFF5B4B8A.toInt())
            else -> intArrayOf(0xFFD93A5E.toInt(), 0xFF3A1D5C.toInt())
        }
        val bmp = Bitmap.createBitmap(240, 160, Bitmap.Config.ARGB_8888)
        Canvas(bmp).drawPaint(Paint().apply { shader = LinearGradient(0f, 0f, 240f, 160f, colors[0], colors[1], Shader.TileMode.CLAMP) })
        val out = ByteArrayOutputStream()
        bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
        return out.toByteArray()
    }

    private fun quote(s: String) = buildString {
        append('"')
        s.forEach { ch ->
            when (ch) {
                '"' -> append("\\\"")
                '\\' -> append("\\\\")
                '\n' -> append("\\n")
                else -> append(ch)
            }
        }
        append('"')
    }
}

/** Reddit's front page, every sort (decision 32). */
private val FRONT_PAGE = setOf("/best", "/hot", "/new", "/top", "/rising", "/controversial")
