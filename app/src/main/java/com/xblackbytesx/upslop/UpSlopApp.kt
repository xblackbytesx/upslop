// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop

import android.app.Application
import android.content.Context
import android.net.ConnectivityManager
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.gif.AnimatedImageDecoder
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import com.xblackbytesx.upslop.data.Auth
import com.xblackbytesx.upslop.data.AuthState
import com.xblackbytesx.upslop.data.Following
import com.xblackbytesx.upslop.data.InboxNotifier
import com.xblackbytesx.upslop.data.InboxWatch
import com.xblackbytesx.upslop.data.Interactions
import com.xblackbytesx.upslop.data.PostCache
import com.xblackbytesx.upslop.data.SettingsStore
import com.xblackbytesx.upslop.data.SignInFlow
import com.xblackbytesx.upslop.media.Playback
import com.xblackbytesx.upslop.notify.InboxJob
import com.xblackbytesx.upslop.notify.SystemInboxNotifier
import com.xblackbytesx.upslop.reddit.RedditApi
import com.xblackbytesx.upslop.reddit.RedditClient
import com.xblackbytesx.upslop.reddit.TokenApi
import com.xblackbytesx.upslop.reddit.Wire
import com.xblackbytesx.upslop.security.SecretBox
import com.xblackbytesx.upslop.security.SecretCodec
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okio.Path.Companion.toOkioPath

class UpSlopApp : Application(), SingletonImageLoader.Factory {
    val graph: AppGraph by lazy { AppGraph(this) }

    override fun onCreate() {
        super.onCreate()
        val graph = graph
        graph.scope.launch {
            graph.settings.settings.collect { graph.playback.capTo720 = it.dataSaver }
        }
        graph.scope.launch { graph.content.trim() }
        // The background inbox check runs while you're signed in with alerts on (decision 33).
        graph.scope.launch {
            combine(graph.settings.settings, graph.auth.state) { s, a -> s.inboxAlerts && a is AuthState.SignedIn }
                .distinctUntilChanged()
                .collect { on -> InboxJob.sync(this@UpSlopApp, on) }
        }
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader = graph.imageLoader
}

/**
 * Everything long-lived, built once (decision 6). Small enough that a DI
 * framework would only add build time.
 */
class AppGraph(
    private val context: Context,
    secrets: SecretCodec = SecretBox(),
    /** Tests point the client at a fake Reddit. */
    apiBase: String = "https://oauth.reddit.com/",
    tokenUrl: String = com.xblackbytesx.upslop.reddit.OAuth.TOKEN,
    retryDelays: List<Long> = RedditClient.RETRY_DELAYS,
    /** Tests record what would be notified. */
    notifier: InboxNotifier = SystemInboxNotifier(context),
) {
    /** App-wide work. A failure in one job is logged, never a crash (release builds strip the log). */
    val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default +
            CoroutineExceptionHandler { _, e -> android.util.Log.w("UpSlop", "background job failed", e) },
    )
    val settings = SettingsStore(context.filesDir)

    /** API traffic: no redirects, the bearer only to oauth.reddit.com (decision 9). */
    val http: OkHttpClient = Wire.baseClient()

    /**
     * Pictures and video: redirects allowed (CDNs use them), never a token,
     * no cookies. The same connection pool as the API but its own
     * dispatcher, so a screen full of pictures never queues the posts
     * themselves; no whole-call timeout, so a long video can finish saving
     * on a slow connection (decision 30).
     */
    val mediaHttp: OkHttpClient = http.newBuilder()
        .dispatcher(okhttp3.Dispatcher())
        .callTimeout(0, java.util.concurrent.TimeUnit.SECONDS)
        .readTimeout(30, java.util.concurrent.TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .addInterceptor { chain ->
            chain.proceed(chain.request().newBuilder().header("User-Agent", userAgent()).build())
        }
        .build()

    fun userAgent(): String = Wire.userAgent(BuildConfig.APPLICATION_ID, BuildConfig.VERSION_NAME, auth.username)

    val tokenApi = TokenApi(http, ::userAgent, tokenUrl = tokenUrl)
    val auth = Auth(context.noBackupFilesDir, secrets, tokenApi)
    val client = RedditClient(http, auth, ::userAgent, base = apiBase, retryDelays = retryDelays)
    val api = RedditApi(client)

    val following = Following(api, context.noBackupFilesDir)
    val signIn = SignInFlow(auth, api, following)
    val interactions = Interactions(api, scope)
    val posts = PostCache()

    /** Unread count and the background check's memory (decision 33). */
    val inbox = InboxWatch(api, context.noBackupFilesDir, notifier)

    /** Replies and their drafts (decision 34). */
    val replies = com.xblackbytesx.upslop.data.Replies(api)

    /** A notification asked for the inbox; the screen stack opens it and resets this. */
    val openInbox = kotlinx.coroutines.flow.MutableStateFlow(false)

    /** Subscriptions Reddit couldn't load, left out of home for a day (decision 4). */
    val unavailable = com.xblackbytesx.upslop.data.Unavailable(context.noBackupFilesDir)

    /** Feeds and threads you've seen, on disk (decision 29). */
    val content = com.xblackbytesx.upslop.data.ContentCache(java.io.File(context.cacheDir, "content"))
    val playback = Playback(context, mediaHttp)
    val downloads = com.xblackbytesx.upslop.media.Downloads(context, mediaHttp, scope)

    val imageLoader: ImageLoader by lazy {
        ImageLoader.Builder(context)
            .components {
                add(OkHttpNetworkFetcherFactory(callFactory = { mediaHttp }))
                // Gifs in comments move (decision 22); the platform decoder, no bundled one.
                add(AnimatedImageDecoder.Factory())
            }
            .memoryCache { MemoryCache.Builder().maxSizePercent(context, 0.25).build() }
            .diskCache {
                DiskCache.Builder()
                    .directory(context.cacheDir.resolve("images").toOkioPath())
                    .maxSizeBytes(512L * 1024 * 1024)
                    .build()
            }
            .build()
    }

    /** Whether the current network is metered, for "autoplay on Wi-Fi only". */
    fun isMetered(): Boolean {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return true
        return cm.isActiveNetworkMetered
    }

    /** Signs out and forgets what was fetched for the account. */
    suspend fun signOut() {
        auth.signOut()
        following.clear()
        unavailable.clear()
        content.clear()
        inbox.clear()
        replies.clear()
        playback.stop("feed")
    }
}

val Context.graph: AppGraph get() = (applicationContext as UpSlopApp).graph
