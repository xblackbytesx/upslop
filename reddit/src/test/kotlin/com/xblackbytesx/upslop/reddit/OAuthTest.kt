// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.reddit

import java.net.URI
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class OAuthTest {
    private val config = ClientConfig("abcDEF123_-xyz")
    private lateinit var server: MockWebServer

    @Before fun start() { server = MockWebServer().apply { start() } }
    @After fun stop() { server.close() }

    @Test fun `client ids and redirects are validated`() {
        assertTrue(ClientConfig.isValidClientId("abcDEF123_-xyz"))
        assertFalse(ClientConfig.isValidClientId("short"))
        assertFalse(ClientConfig.isValidClientId("has spaces in it here"))
        assertTrue(ClientConfig.isValidRedirect("upslop://auth"))
        assertTrue(ClientConfig.isValidRedirect("upslop://callback/path"))
        assertFalse(ClientConfig.isValidRedirect("https://evil.example/auth"))
        assertFalse(ClientConfig.isValidRedirect("infinity://localhost"))
        assertFalse(ClientConfig.isValidRedirect("upslop://auth?x=1"))
    }

    @Test fun `the authorize url asks for a permanent grant with our state`() {
        val url = URI(OAuth.authorizeUrl(config, "STATE123"))
        assertEquals("www.reddit.com", url.host)
        val q = OAuth.query(url.rawQuery)
        assertEquals("abcDEF123_-xyz", q["client_id"])
        assertEquals("code", q["response_type"])
        assertEquals("STATE123", q["state"])
        assertEquals("upslop://auth", q["redirect_uri"])
        assertEquals("permanent", q["duration"])
        assertTrue(q["scope"]!!.split(' ').containsAll(listOf("identity", "read", "mysubreddits", "vote", "save")))
    }

    @Test fun `only the redirect for our own sign-in is accepted`() {
        val state = OAuth.newState()
        assertEquals(OAuth.Callback.Code("c0de"), OAuth.parseCallback("upslop://auth?state=$state&code=c0de", state, config))
        assertEquals(OAuth.Callback.Refused("access_denied"), OAuth.parseCallback("upslop://auth?state=$state&error=access_denied", state, config))
        assertEquals(OAuth.Callback.Foreign, OAuth.parseCallback("upslop://auth?state=other&code=c0de", state, config))
        assertEquals(OAuth.Callback.Foreign, OAuth.parseCallback("upslop://auth?code=c0de", state, config))
        assertEquals(OAuth.Callback.Foreign, OAuth.parseCallback("upslop://elsewhere?state=$state&code=c0de", state, config))
        assertFalse(OAuth.Callback.Code("secret").toString().contains("secret"))
    }

    @Test fun `code exchange uses basic auth with an empty secret`() = runTest {
        server.enqueue(MockResponse.Builder().body("""{"access_token":"AT","token_type":"bearer","expires_in":86400,"scope":"read identity","refresh_token":"RT"}""").build())
        val api = TokenApi(OkHttpClient(), { "ua" }, tokenUrl = server.url("/token").toString(), clock = { 1_000L })
        val t = api.exchange(config, "c0de")
        assertEquals("AT", t.accessToken)
        assertEquals("RT", t.refreshToken)
        assertEquals(1_000L + (86400 - 60) * 1000, t.expiresAt)
        assertFalse(t.toString().contains("AT,") || t.toString().contains("RT"))
        val req = server.takeRequest()
        val basic = java.util.Base64.getEncoder().encodeToString("abcDEF123_-xyz:".toByteArray())
        assertEquals("Basic $basic", req.headers["Authorization"])
        val form = req.body!!.utf8()
        assertTrue(form.contains("grant_type=authorization_code"))
        assertTrue(form.contains("code=c0de"))
        assertTrue(form.contains("redirect_uri=upslop%3A%2F%2Fauth"))
    }

    @Test fun `refresh keeps the old refresh token and invalid_grant asks to sign in again`() = runTest {
        server.enqueue(MockResponse.Builder().body("""{"access_token":"AT2","expires_in":3600,"scope":"read"}""").build())
        server.enqueue(MockResponse.Builder().code(400).body("""{"error":"invalid_grant"}""").build())
        val api = TokenApi(OkHttpClient(), { "ua" }, tokenUrl = server.url("/token").toString())
        assertEquals("RT", api.refresh(config, "RT").refreshToken)
        try {
            api.refresh(config, "RT")
            fail()
        } catch (_: SignInRequired) {
        }
    }

    @Test fun `a wrong client id is explained`() = runTest {
        server.enqueue(MockResponse.Builder().code(401).body("""{"message":"Unauthorized","error":401}""").build())
        val api = TokenApi(OkHttpClient(), { "ua" }, tokenUrl = server.url("/token").toString())
        try {
            api.exchange(config, "c")
            fail()
        } catch (e: RedditException) {
            assertTrue(e.message!!.contains("client id"))
        }
    }
}
