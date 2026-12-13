// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.data

import com.xblackbytesx.upslop.FakeCodec
import com.xblackbytesx.upslop.reddit.ClientConfig
import com.xblackbytesx.upslop.reddit.OAuth
import com.xblackbytesx.upslop.reddit.SignInRequired
import com.xblackbytesx.upslop.reddit.TokenApi
import com.xblackbytesx.upslop.reddit.Wire
import com.xblackbytesx.upslop.ui.common.Format
import com.xblackbytesx.upslop.ui.common.RedditLink
import com.xblackbytesx.upslop.reddit.Feed
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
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

    private fun auth() = Auth(dir, FakeCodec, TokenApi(OkHttpClient(), { "ua" }, tokenUrl = server.url("/token").toString(), revokeUrl = server.url("/revoke").toString(), clock = { now }), clock = { now })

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
        assertEquals(Auth.Completion.Done("tester"), done)
        assertEquals(AuthState.SignedIn(config, "tester"), a.state.value)
        // The state is single use.
        assertEquals(Auth.Completion.Ignored, a.complete("upslop://auth?state=${stateOf(url)}&code=c") { "x" })

        val stored = File(dir, "account.json").readText()
        assertFalse("the access token is never written", stored.contains("AT1"))

        val again = auth()
        assertEquals(AuthState.SignedIn(config, "tester"), again.state.value)
        server.enqueue(tokens("AT2", refresh = null))
        assertEquals("AT2", again.accessToken(false))
        assertEquals("AT2", again.accessToken(false))
        now += 3_600_000
        server.enqueue(tokens("AT3", refresh = null))
        assertEquals("AT3", again.accessToken(false))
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
            a.accessToken(forceRefresh = true)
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
}
