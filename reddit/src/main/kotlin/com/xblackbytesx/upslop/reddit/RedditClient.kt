// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.reddit

import com.xblackbytesx.upslop.reddit.Wire.await
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonElement
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/** Hands out a valid access token; [forceRefresh] after Reddit answered 401. */
fun interface TokenSource {
    suspend fun accessToken(forceRefresh: Boolean): String
}

/**
 * The OAuth API at oauth.reddit.com (decision 9). The bearer token goes to
 * that host only, redirects are never followed, every response is read
 * with raw_json=1 so text arrives unescaped, and Reddit's rate limit
 * headers are obeyed: when the window is spent, calls wait for the reset
 * instead of being refused (decision 10).
 */
class RedditClient(
    private val http: OkHttpClient,
    private val tokens: TokenSource,
    private val userAgent: () -> String,
    base: String = "https://oauth.reddit.com/",
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val base: HttpUrl = base.toHttpUrl()
    private val limiter = Mutex()

    /** Requests left in the current window and when it resets (epoch millis); -1 when unknown. */
    @Volatile var remaining: Double = -1.0
        private set
    @Volatile var resetAt: Long = 0
        private set

    suspend fun get(path: String, params: Map<String, String?> = emptyMap()): JsonElement =
        send(path) { url -> Request.Builder().url(url(path, params, url)).get() }

    suspend fun post(path: String, form: Map<String, String>): JsonElement = send(path) { url ->
        val body = FormBody.Builder().apply { form.forEach { (k, v) -> add(k, v) } }.build()
        Request.Builder().url(url(path, mapOf("api_type" to "json"), url)).post(body)
    }

    private fun url(path: String, params: Map<String, String?>, root: HttpUrl): HttpUrl {
        require(!path.contains("://") && !path.contains("..")) { "not an API path" }
        val b = root.newBuilder()
        path.trim('/').split('/').filter { it.isNotEmpty() }.forEach { b.addPathSegment(it) }
        params.forEach { (k, v) -> if (v != null) b.addQueryParameter(k, v) }
        b.addQueryParameter("raw_json", "1")
        return b.build()
    }

    private suspend fun send(path: String, build: (HttpUrl) -> Request.Builder): JsonElement {
        waitForBudget()
        var forced = false
        while (true) {
            val token = tokens.accessToken(forceRefresh = forced)
            val request = build(base)
                .header("Authorization", "Bearer $token")
                .header("User-Agent", userAgent())
                .build()
            check(request.url.host == base.host) { "token must not leave ${base.host}" }
            val response = try {
                http.await(request)
            } catch (e: java.io.IOException) {
                throw RedditException(0, "Can't reach Reddit. Check your connection.")
            }
            response.use { r ->
                readLimits(r.headers)
                when {
                    r.code == 401 && !forced -> forced = true
                    r.code == 401 -> throw SignInRequired("Reddit no longer accepts this sign-in.")
                    r.code == 403 -> throw RedditException(403, "Reddit says this is private or not allowed.")
                    r.code == 404 || r.code in 300..399 -> throw RedditException(404, "Not found on Reddit.")
                    r.code == 429 -> throw RedditException(429, "Reddit asks to slow down. Try again in a minute.")
                    r.code >= 500 -> throw RedditException(r.code, "Reddit is having trouble (HTTP ${r.code}).")
                    !r.isSuccessful -> throw RedditException(r.code, "Reddit refused this (HTTP ${r.code}).")
                    else -> {
                        val text = r.body.string()
                        val json = runCatching { Wire.json.parseToJsonElement(text) }.getOrNull()
                            ?: throw RedditException(r.code, "Reddit sent something that is not JSON.")
                        apiErrors(json)?.let { throw RedditException(r.code, it) }
                        return json
                    }
                }
            }
        }
    }

    /** POSTs with api_type=json report problems inside a 200: {"json":{"errors":[["CODE","message","field"]]}}. */
    private fun apiErrors(json: JsonElement): String? {
        val errors = json.obj?.obj("json")?.arr("errors") ?: return null
        val first = errors.firstOrNull() as? kotlinx.serialization.json.JsonArray ?: return null
        return (first.getOrNull(1) as? kotlinx.serialization.json.JsonPrimitive)?.content ?: "Reddit refused this."
    }

    private fun readLimits(h: okhttp3.Headers) {
        val rem = h["x-ratelimit-remaining"]?.toDoubleOrNull() ?: return
        val reset = h["x-ratelimit-reset"]?.toDoubleOrNull() ?: return
        remaining = rem
        resetAt = clock() + (reset * 1000).toLong()
    }

    private suspend fun waitForBudget() = limiter.withLock {
        if (remaining in 0.0..<1.0) {
            val wait = resetAt - clock()
            if (wait > 0) delay(wait.coerceAtMost(10 * 60_000L))
            remaining = -1.0
        }
    }
}
