// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.reddit

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

/** HTTP plumbing shared by the auth and API clients. */
object Wire {
    val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        explicitNulls = false
    }

    /**
     * The one OkHttp client of the app. API calls never follow redirects
     * (decision 9): a redirect could carry the bearer token to another host,
     * and Reddit answers a missing subreddit with one. Media loaders derive
     * their own client from this one with redirects on and no token.
     *
     * The timeouts are per attempt: [RedditClient] retries a slow call
     * (decision 30), so one stuck answer costs 25 seconds, not a minute.
     */
    fun baseClient(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .callTimeout(25, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(true)
        .build()

    /** Runs [request] without blocking a thread; cancelling the coroutine cancels the call. */
    suspend fun OkHttpClient.await(request: Request): Response = suspendCancellableCoroutine { cont ->
        val call = newCall(request)
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onResponse(call: Call, response: Response) {
                cont.resume(response) { _, r, _ -> r.close() }
            }
            override fun onFailure(call: Call, e: IOException) {
                cont.resumeWithException(e)
            }
        })
    }

    /** "android:<package>:v<version> (by /u/<name>)", the format Reddit's API rules ask for. */
    fun userAgent(appId: String, version: String, username: String?): String =
        "android:$appId:v$version" + (username?.let { " (by /u/$it)" } ?: "")
}

/** Something went wrong talking to Reddit. [status] is the HTTP status, 0 for no answer. */
open class RedditException(val status: Int, message: String) : Exception(message)

/** The refresh token no longer works (revoked, or the app was deleted): sign in again. */
class SignInRequired(message: String) : RedditException(401, message)
