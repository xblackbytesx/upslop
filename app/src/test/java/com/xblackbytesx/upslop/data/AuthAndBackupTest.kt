// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.data

import com.xblackbytesx.upslop.FakeCodec
import com.xblackbytesx.upslop.reddit.ClientConfig
import com.xblackbytesx.upslop.reddit.Feed
import com.xblackbytesx.upslop.reddit.OAuth
import com.xblackbytesx.upslop.reddit.SignInRequired
import com.xblackbytesx.upslop.reddit.TokenApi
import com.xblackbytesx.upslop.reddit.Wire
import com.xblackbytesx.upslop.ui.common.Format
import com.xblackbytesx.upslop.ui.common.RedditLink
import com.xblackbytesx.upslop.ui.common.webUrl
import com.xblackbytesx.upslop.ui.markdown.MarkdownParser
import com.xblackbytesx.upslop.ui.markdown.MdBlock
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import mockwebserver3.SocketEffect
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class AuthAndBackupTest {
    private lateinit var server: MockWebServer
    private lateinit var dir: File
    private var now = 1_000_000L
    private val config = ClientConfig("abcDEF123_-xyz")

    @Before fun start() {
        server = MockWebServer().apply { start() }
        dir = Files.createTempDirectory("upslop-auth").toFile()
    }

    @After fun stop() {
        server.close()
        dir.deleteRecursively()
    }

    private fun auth(codec: com.xblackbytesx.upslop.security.SecretCodec = FakeCodec) = Auth(dir, codec, TokenApi(OkHttpClient(), { "ua" }, tokenUrl = server.url("/token").toString(), revokeUrl = server.url("/revoke").toString(), clock = { now }), clock = { now })

    private fun tokens(access: String, refresh: String? = "RT") = MockResponse.Builder()
        .body("""{"access_token":"$access","expires_in":3600,"scope":"read"${refresh?.let { ""","refresh_token":"$it"""" } ?: ""}}""").build()

    private fun stateOf(url: String) = OAuth.query(java.net.URI(url).rawQuery)["state"]!!

    @Test fun `sign-in completes only for our own state, and survives a restart`() = runTest {
        val a = auth()
        val url = a.begin(config)
        assertTrue(a.state.value is AuthState.Ready)
        assertEquals(Auth.Completion.Ignored, a.complete("upslop://auth?state=forged&code=c") { "x" })

        server.enqueue(tokens("AT1"))
        val done = a.complete("upslop://auth?state=${stateOf(url)}&code=c") { "tester" }
        assertEquals(Auth.Completion.Done("tester", adding = false, again = false), done)
        val id = a.activeId!!
        assertEquals(AuthState.SignedIn(config, "tester", id), a.state.value)
        // The state is single use.
        assertEquals(Auth.Completion.Ignored, a.complete("upslop://auth?state=${stateOf(url)}&code=c") { "x" })

        val stored = File(dir, "accounts.json").readText()
        assertFalse("the access token is never written", stored.contains("AT1"))

        val again = auth()
        assertEquals(AuthState.SignedIn(config, "tester", id), again.state.value)
        server.enqueue(tokens("AT2", refresh = null))
        assertEquals("AT2", again.tokens(id).accessToken(false))
        assertEquals("AT2", again.tokens(id).accessToken(false))
        now += 3_600_000
        server.enqueue(tokens("AT3", refresh = null))
        assertEquals("AT3", again.tokens(id).accessToken(false))
    }

    @Test fun `a slow sign-in expires`() = runTest {
        val a = auth()
        val url = a.begin(config)
        now += Auth.PENDING_TTL + 1
        val r = a.complete("upslop://auth?state=${stateOf(url)}&code=c") { "x" }
        assertTrue(r is Auth.Completion.Failed)
    }

    @Test fun `a revoked grant returns to Connect with the reason`() = runTest {
        val a = auth()
        val url = a.begin(config)
        server.enqueue(tokens("AT1"))
        a.complete("upslop://auth?state=${stateOf(url)}&code=c") { "tester" }
        server.enqueue(MockResponse.Builder().code(400).body("""{"error":"invalid_grant"}""").build())
        try {
            a.tokens(a.activeId!!).accessToken(forceRefresh = true)
            fail()
        } catch (_: SignInRequired) {
        }
        val s = a.state.value as AuthState.Ready
        assertEquals(config, s.config)
        assertTrue(s.problem!!.contains("Connect again"))
    }

    @Test fun `sign out keeps the client id and tells Reddit`() = runTest {
        val a = auth()
        val url = a.begin(config)
        server.enqueue(tokens("AT1"))
        a.complete("upslop://auth?state=${stateOf(url)}&code=c") { "tester" }
        server.takeRequest()
        server.enqueue(MockResponse.Builder().code(204).build())
        a.signOut()
        assertEquals(AuthState.Ready(config), a.state.value)
        val revoke = server.takeRequest()
        assertEquals("/revoke", revoke.url.encodedPath)
        assertTrue(revoke.body!!.utf8().contains("token=RT"))
    }

    /** Decision 37: a locked phone is not a lost sign-in. */
    @Test fun `a sign-in that can't be opened now stays, one whose key is gone ends`() = runTest {
        var failure: com.xblackbytesx.upslop.security.SecretUnavailable? = null
        val codec = object : com.xblackbytesx.upslop.security.SecretCodec {
            override fun seal(plain: ByteArray, aad: String) = plain
            override fun open(sealed: ByteArray, aad: String): ByteArray = failure?.let { throw it } ?: sealed
        }
        val a = auth(codec)
        val url = a.begin(config)
        server.enqueue(tokens("AT1"))
        a.complete("upslop://auth?state=${stateOf(url)}&code=c") { "tester" }
        val id = a.activeId!!

        failure = com.xblackbytesx.upslop.security.SecretUnavailable("locked", permanent = false)
        try {
            a.tokens(id).accessToken(forceRefresh = true)
            fail()
        } catch (e: SignInRequired) {
            fail("a locked phone must not sign you out")
        } catch (e: com.xblackbytesx.upslop.reddit.RedditException) {
            assertTrue(e.message!!.contains("Unlock"))
        }
        assertTrue(a.state.value is AuthState.SignedIn)

        failure = null
        server.enqueue(tokens("AT2", refresh = null))
        assertEquals("AT2", a.tokens(id).accessToken(forceRefresh = true))

        failure = com.xblackbytesx.upslop.security.SecretUnavailable("key missing", permanent = true)
        try {
            a.tokens(id).accessToken(forceRefresh = true)
            fail()
        } catch (_: SignInRequired) {
        }
        assertTrue(a.state.value is AuthState.Ready)
    }

    /** Decision 37: a token sealed under the old key is sealed again under the new one when it opens. */
    @Test fun `a sign-in under the old key is sealed again`() = runTest {
        val sealedWith = ArrayList<String>()
        val codec = object : com.xblackbytesx.upslop.security.SecretCodec {
            override fun seal(plain: ByteArray, aad: String): ByteArray = plain.also { sealedWith += it.decodeToString() }
            override fun open(sealed: ByteArray, aad: String) = sealed
            override fun openWithVersion(sealed: ByteArray, aad: String) = sealed to true
        }
        val a = auth(codec)
        val url = a.begin(config)
        server.enqueue(tokens("AT1"))
        a.complete("upslop://auth?state=${stateOf(url)}&code=c") { "tester" }
        sealedWith.clear()
        server.enqueue(tokens("AT2", refresh = null))
        a.tokens(a.activeId!!).accessToken(forceRefresh = true)
        assertEquals(listOf("RT"), sealedWith)
    }

    /** Decision 38: two accounts, each with its own token; switching, signing one out, the same one twice. */
    @Test fun `accounts are added, switched and signed out apart`() = runTest {
        val a = auth()
        server.enqueue(tokens("AT-A", refresh = "RT-A"))
        a.complete("upslop://auth?state=${stateOf(a.begin(config))}&code=a") { "alice" }
        val alice = a.activeId!!

        // Adding keeps alice shown until bob is back.
        val url = a.begin(config, adding = true)
        assertEquals(alice, a.activeId)
        server.enqueue(tokens("AT-B", refresh = "RT-B"))
        val done = a.complete("upslop://auth?state=${stateOf(url)}&code=b") { "bob" } as Auth.Completion.Done
        assertTrue(done.adding && !done.again)
        val bob = a.activeId!!
        assertTrue(bob != alice)
        assertEquals(listOf("alice", "bob"), a.accounts.value.map { it.username })
        assertEquals("AT-B", a.tokens(bob).accessToken(false))
        assertEquals("AT-A", a.tokens(alice).accessToken(false))

        a.switchTo(alice)
        assertEquals(AuthState.SignedIn(config, "alice", alice), a.state.value)

        // The browser still signed in as alice: no second alice.
        server.enqueue(tokens("AT-A2", refresh = "RT-A2"))
        val twice = a.complete("upslop://auth?state=${stateOf(a.begin(config, adding = true))}&code=a2") { "Alice" } as Auth.Completion.Done
        assertTrue(twice.again)
        assertEquals(2, a.accounts.value.size)
        assertEquals(alice, a.activeId)

        // Signing alice out shows bob; signing bob out keeps the client id.
        server.enqueue(MockResponse.Builder().code(204).build())
        val requests = server.requestCount
        var forgotten: String? = null
        a.signOut(alice) {
            forgotten = it
            assertEquals("its data goes before Reddit is told", requests, server.requestCount)
        }
        assertEquals(alice, forgotten)
        assertEquals(AuthState.SignedIn(config, "bob", bob), a.state.value)
        server.enqueue(MockResponse.Builder().code(204).build())
        a.signOut()
        assertEquals(AuthState.Ready(config), a.state.value)
        assertTrue(a.accounts.value.isEmpty())
    }

    /** Decision 38: the one account of 0.5.0 carries over. */
    @Test fun `the single account file of before becomes the first account`() {
        val old = StoredAccount("old-id", config.clientId, username = "tester", sealedRefresh = java.util.Base64.getEncoder().encodeToString("RT".toByteArray()))
        File(dir, Auth.LEGACY_FILE).writeText(Wire.json.encodeToString(StoredAccount.serializer(), old))
        val a = auth()
        assertEquals(AuthState.SignedIn(config, "tester", "old-id"), a.state.value)
        assertFalse(File(dir, Auth.LEGACY_FILE).exists())
        assertTrue(File(dir, "accounts.json").exists())
    }

    @Test fun `config backup round-trips settings and the app, never a token`() {
        val settings = Settings(trueBlack = true, autoplay = Autoplay.NEVER, nsfw = NsfwMode.HIDE)
        val text = ConfigBackup.export(config, settings, "0.1.0", 42)
        assertFalse(text.contains("refresh"))
        val parsed = ConfigBackup.parse(text.toByteArray()) as ConfigBackup.Parsed.Ok
        assertEquals(settings, parsed.file.settings)
        assertEquals(config, parsed.app)
    }

    @Test fun `config import refuses what is not ours`() {
        assertTrue(ConfigBackup.parse("""{"format":"other"}""".toByteArray()) is ConfigBackup.Parsed.Bad)
        assertTrue(ConfigBackup.parse("not json".toByteArray()) is ConfigBackup.Parsed.Bad)
        assertTrue(ConfigBackup.parse("""{"format":"upslop-config","version":99}""".toByteArray()) is ConfigBackup.Parsed.Bad)
        assertTrue(ConfigBackup.parse("""{"format":"upslop-config","app":{"clientId":"bad id"}}""".toByteArray()) is ConfigBackup.Parsed.Bad)
        assertTrue(ConfigBackup.parse(ByteArray(ConfigBackup.MAX_BYTES + 1)) is ConfigBackup.Parsed.Bad)
        // Settings this version does not know yet are ignored; missing ones get defaults.
        val older = ConfigBackup.parse("""{"format":"upslop-config","version":1,"settings":{"trueBlack":true,"futureThing":3}}""".toByteArray())
        assertEquals(Settings(trueBlack = true), (older as ConfigBackup.Parsed.Ok).file.settings)
        assertNull(older.app)
    }

    @Test fun `settings survive a restart and a broken file falls back to defaults`() {
        val store = SettingsStore(dir)
        store.update { it.copy(haptics = false) }
        assertFalse(SettingsStore(dir).current.haptics)
        File(dir, "settings.json").writeText("{broken")
        assertEquals(Settings(), SettingsStore(dir).current)
    }

    @Test fun `format helpers`() {
        assertEquals("3h", Format.age(1000, nowMs = (1000 + 3 * 3600) * 1000L))
        assertEquals("999", Format.count(999))
        assertEquals("1.2k", Format.count(1234))
        assertEquals("1k", Format.count(1000))
        assertEquals("18k", Format.count(18200))
        assertEquals("2.5M", Format.count(2_500_000))
        assertEquals("1:02:03", Format.duration(3723))
        assertEquals("Read this and that", Format.preview("Read **this** and [that](https://x)"))
    }

    @Test fun `reddit links open inside the app`() {
        assertEquals(RedditLink.ToPost("abc123"), RedditLink.parse("https://www.reddit.com/r/pics/comments/abc123/some_title/"))
        assertEquals(RedditLink.ToPost("abc123"), RedditLink.parse("https://redd.it/abc123"))
        assertEquals(RedditLink.ToFeed(Feed.Sub("Android")), RedditLink.parse("https://old.reddit.com/r/Android/"))
        assertEquals(RedditLink.ToFeed(Feed.Sub("Android")), RedditLink.parse("/r/Android"))
        assertEquals(RedditLink.ToFeed(Feed.Multi("/user/bob/m/cozy", "cozy")), RedditLink.parse("https://www.reddit.com/user/bob/m/cozy"))
        assertNull(RedditLink.parse("https://example.com/r/pics"))
        assertNull(RedditLink.parse("javascript:alert(1)"))
    }

    @Test fun `signing out while the token refreshes does not bring the sign-in back`() = runTest {
        val a = auth()
        val url = a.begin(config)
        server.enqueue(tokens("AT1"))
        a.complete("upslop://auth?state=${stateOf(url)}&code=c") { "tester" }
        val id = a.activeId!!
        val gate = CountDownLatch(1)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.url.encodedPath == "/revoke") return MockResponse.Builder().code(204).build()
                gate.await(5, TimeUnit.SECONDS)
                return tokens("AT2", refresh = "RT2")
            }
        }
        val refresh = async(Dispatchers.IO) { runCatching { a.tokens(id).accessToken(forceRefresh = true) } }
        withContext(Dispatchers.IO) { while (server.requestCount < 2) Thread.sleep(5) }
        a.signOut()
        gate.countDown()
        assertTrue(refresh.await().exceptionOrNull() is SignInRequired)
        assertTrue(a.state.value is AuthState.Ready)
        assertTrue(auth().state.value is AuthState.Ready)
    }

    @Test fun `a sign-in that loses its connection fails with a reason`() = runTest {
        val a = auth()
        val url = a.begin(config)
        server.enqueue(MockResponse.Builder().onRequestStart(SocketEffect.CloseSocket()).build())
        server.enqueue(MockResponse.Builder().onRequestStart(SocketEffect.CloseSocket()).build())
        assertTrue(a.complete("upslop://auth?state=${stateOf(url)}&code=c") { "x" } is Auth.Completion.Failed)
    }

    @Test fun `only links for the web leave the app`() {
        assertEquals("https://example.com/a", webUrl("https://example.com/a"))
        assertEquals("HTTP://example.com", webUrl("HTTP://example.com"))
        assertEquals("https://www.reddit.com/r/pics", webUrl("/r/pics"))
        assertEquals("https://example.com/a", webUrl("//example.com/a"))
        for (bad in listOf("intent://x#Intent;end", "file:///sdcard/x", "tel:123", "content://a/b", "javascript:alert(1)", "nonsense")) {
            assertNull(bad, webUrl(bad))
        }
    }

    @Test fun `a thousand quotes in one line do not nest a thousand deep`() {
        fun depth(blocks: List<MdBlock>): Int = blocks.maxOfOrNull { if (it is MdBlock.Quote) 1 + depth(it.blocks) else 0 } ?: 0
        assertTrue(depth(MarkdownParser.parse(">".repeat(1000) + " hi")) in 1..30)
    }
}
