// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.reddit

import com.xblackbytesx.upslop.reddit.Wire.await
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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

/** What the client is waiting on right now, for the screens to say so (decision 30). */
sealed interface Waiting {
    /** A call failed for a reason that may pass ([reason]); attempt [attempt] of [of] is next. */
    data class Retrying(val reason: String, val attempt: Int, val of: Int) : Waiting

    /** Reddit's request budget is spent; calls go on at [until] (epoch millis). */
    data class RateLimit(val until: Long) : Waiting
}

/** The request budget is spent for longer than is worth waiting on a spinner. */
class RateLimited(val resetAt: Long, message: String) : RedditException(429, message)

/**
 * The OAuth API at oauth.reddit.com (decision 9). The bearer token goes to
 * that host only, redirects are never followed, every response is read
 * with raw_json=1 so text arrives unescaped, and Reddit's rate limit
 * headers are obeyed (decision 10).
 *
 * Failures that may pass (no connection, a timeout, a 5xx) are retried
 * after [retryDelays], and [waiting] says so meanwhile. Every call UpSlop
 * makes is safe to repeat: reads, and votes and saves, which set a state
 * rather than toggle it (decision 30).
 */
class RedditClient(
    private val http: OkHttpClient,
    private val tokens: TokenSource,
    private val userAgent: () -> String,
    base: String = "https://oauth.reddit.com/",
    private val clock: () -> Long = System::currentTimeMillis,
    private val retryDelays: List<Long> = RETRY_DELAYS,
) {
    private val base: HttpUrl = base.toHttpUrl()
    private val limiter = Mutex()

    /** Requests left in the current window and when it resets (epoch millis); -1 when unknown. */
    @Volatile var remaining: Double = -1.0
        private set
    @Volatile var resetAt: Long = 0
        private set

    private val _waiting = MutableStateFlow<Waiting?>(null)
    val waiting: StateFlow<Waiting?> = _waiting.asStateFlow()

    suspend fun get(path: String, params: Map<String, String?> = emptyMap()): JsonElement =
        send(path, retry = true) { url -> Request.Builder().url(url(path, params, url)).get() }

    /**
     * [retry] false for a write that must not happen twice, such as a new
     * comment (decision 34): one attempt, and an error that says when it
     * may have gone through anyway.
     */
    suspend fun post(path: String, form: Map<String, String>, retry: Boolean = true): JsonElement = send(path, retry) { url ->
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

    private suspend fun send(path: String, retry: Boolean, build: (HttpUrl) -> Request.Builder): JsonElement {
        val attempts = if (retry) retryDelays.size + 1 else 1
        var attempt = 1
        while (true) {
            try {
                val json = once(build)
                clearWaiting()
                return json
            } catch (e: Transient) {
                if (attempt >= attempts) {
                    clearWaiting()
                    // Without a connection nothing left the phone; a timeout or a 5xx may have come after Reddit took it.
                    if (!retry && e.reason != NO_CONNECTION) throw RedditException(e.status, MAYBE_SENT)
                    throw RedditException(e.status, e.message ?: "Can't reach Reddit.")
                }
                _waiting.value = Waiting.Retrying(e.reason, attempt + 1, attempts)
                delay(retryDelays[attempt - 1])
                attempt++
            } catch (e: Throwable) {
                clearWaiting()
                throw e
            }
        }
    }

    /** A failure worth another try; [reason] is what the screen says while it waits. */
    private class Transient(val status: Int, val reason: String, message: String) : Exception(message)

    private fun clearWaiting() {
        if (_waiting.value is Waiting.Retrying) _waiting.value = null
    }

    private suspend fun once(build: (HttpUrl) -> Request.Builder): JsonElement {
        waitForBudget()
        var forced = false
        while (true) {
            val token = try {
                tokens.accessToken(forceRefresh = forced)
            } catch (e: IOException) {
                throw offline(e)
            }
            val request = build(base)
                .header("Authorization", "Bearer $token")
                .header("User-Agent", userAgent())
                .build()
            check(request.url.host == base.host) { "token must not leave ${base.host}" }
            val response = try {
                http.await(request)
            } catch (e: IOException) {
                throw offline(e)
            }
            response.use { r ->
                readLimits(r.headers)
                when {
                    r.code == 401 && !forced -> forced = true
                    r.code == 401 -> throw SignInRequired("Reddit no longer accepts this sign-in.")
                    r.code == 403 -> throw RedditException(403, "Reddit says this is private or not allowed.")
                    r.code == 404 || r.code in 300..399 -> throw RedditException(404, "Not found on Reddit.")
                    r.code == 429 -> {
                        // Never retried in a loop (decision 10); the next calls wait for the reset instead.
                        remaining = 0.0
                        if (resetAt <= clock()) resetAt = clock() + 60_000L
                        throw RedditException(429, "Reddit asks to slow down. Try again in a minute.")
                    }
                    r.code in RETRIED -> throw Transient(r.code, "Reddit is having trouble", "Reddit is having trouble (HTTP ${r.code}).")
                    r.code >= 500 -> throw RedditException(r.code, "Reddit is having trouble (HTTP ${r.code}).")
                    !r.isSuccessful -> throw RedditException(r.code, "Reddit refused this (HTTP ${r.code}).")
                    else -> {
                        val text = try {
                            r.body.string()
                        } catch (e: IOException) {
                            throw offline(e)
                        }
                        val json = runCatching { Wire.json.parseToJsonElement(text) }.getOrNull()
                            ?: throw RedditException(r.code, "Reddit sent something that is not JSON.")
                        apiErrors(json)?.let { throw RedditException(r.code, it) }
                        return json
                    }
                }
            }
        }
    }

    private fun offline(e: IOException): Transient = when (e) {
        is UnknownHostException, is java.net.ConnectException -> Transient(0, NO_CONNECTION, "Can't reach Reddit. Check your connection.")
        is SocketTimeoutException -> Transient(0, "Reddit is slow", "Reddit didn't answer in time. Try again.")
        else -> if (e.message == "timeout") {
            Transient(0, "Reddit is slow", "Reddit didn't answer in time. Try again.")
        } else {
            Transient(0, "The connection dropped", "Can't reach Reddit. Check your connection.")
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

    /**
     * When the budget is spent, a short wait is waited out (and shown); a
     * long one fails at once with the time it ends, instead of a spinner
     * that may turn for ten minutes (decision 30).
     */
    private suspend fun waitForBudget() = limiter.withLock {
        if (remaining in 0.0..<1.0) {
            val wait = resetAt - clock()
            if (wait > MAX_QUIET_WAIT) {
                throw RateLimited(resetAt, "Reddit's request limit for your app is used up. It resets ${Format.clockIn(wait)}.")
            }
            if (wait > 0) {
                _waiting.value = Waiting.RateLimit(resetAt)
                try {
                    delay(wait)
                } finally {
                    if (_waiting.value is Waiting.RateLimit) _waiting.value = null
                }
            }
            remaining = -1.0
        }
    }

    companion object {
        private const val NO_CONNECTION = "No connection"
        const val MAYBE_SENT = "Reddit didn't confirm it. It may have gone through anyway: check before sending again."

        /** Pauses before the second, third and fourth attempt. */
        val RETRY_DELAYS = listOf(1_000L, 3_000L, 7_000L)

        /** Server errors that usually pass: bad gateway, unavailable, gateway timeout, and Reddit's plain 500. */
        val RETRIED = setOf(500, 502, 503, 504)

        /** Rate-limit waits up to this long happen quietly behind the spinner; longer ones fail at once. */
        const val MAX_QUIET_WAIT = 30_000L
    }
}

/** Plain words for a wait. */
internal object Format {
    fun clockIn(millis: Long): String {
        val minutes = (millis + 59_999) / 60_000
        return if (minutes <= 1) "in about a minute" else "in about $minutes minutes"
    }
}
