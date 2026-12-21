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
import com.xblackbytesx.upslop.data.Session
import com.xblackbytesx.upslop.reddit.SignInRequired
import com.xblackbytesx.upslop.reddit.TokenApi
import com.xblackbytesx.upslop.reddit.TokenSource
import com.xblackbytesx.upslop.reddit.Wire
import com.xblackbytesx.upslop.security.SecretBox
import com.xblackbytesx.upslop.security.SecretCodec
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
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
        // A switch to another account (decision 38): its content only, the other's notification gone.
        graph.scope.launch {
            graph.auth.state.map { (it as? AuthState.SignedIn)?.accountId }.distinctUntilChanged().drop(1).collect {
                graph.playback.stop("feed")
                graph.notifier.clear()
                graph.content.trim()
            }
        }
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
    val notifier: InboxNotifier = SystemInboxNotifier(context),
) {
    private val apiBase = apiBase
    private val retryDelays = retryDelays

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

    init {
        migrateSingleAccount()
    }

    /** A client that asks Reddit with [tokens] only; one per account (decision 38). */
    fun clientFor(tokens: TokenSource) = RedditClient(http, tokens, ::userAgent, base = apiBase, retryDelays = retryDelays)

    @Volatile private var current: Session? = null

    /**
     * The shown account's session (decision 38): built when the account
     * changes, so nothing of one account is ever read for another.
     */
    val session: Session
        get() = synchronized(this) {
            val id = auth.activeId
            current?.takeIf { it.id == id } ?: Session(
                id,
                clientFor(id?.let(auth::tokens) ?: TokenSource { throw SignInRequired("Not signed in.") }),
                Session.dir(context.noBackupFilesDir, id),
                Session.dir(context.cacheDir, id),
                scope,
                notifier,
            ).also { current = it }
        }

    // The shown account's parts, read through the session at each use.
    val client: RedditClient get() = session.client
    val api: RedditApi get() = session.api
    val following: Following get() = session.following
    val interactions: Interactions get() = session.interactions
    val posts: PostCache get() = session.posts
    val inbox: InboxWatch get() = session.inbox
    val replies: com.xblackbytesx.upslop.data.Replies get() = session.replies
    val unavailable: com.xblackbytesx.upslop.data.Unavailable get() = session.unavailable
    val content: com.xblackbytesx.upslop.data.ContentCache get() = session.content

    val signIn = SignInFlow(this)

    /** A notification asked for the inbox; the screen stack opens it and resets this. */
    val openInbox = kotlinx.coroutines.flow.MutableStateFlow(false)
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

    /** Shows account [id] from now on (decision 38). */
    fun switchTo(id: String) = auth.switchTo(id)

    /**
     * Signs account [id] out and forgets what was fetched for it; another
     * signed-in account, if any, is shown next.
     */
    suspend fun signOut(id: String? = auth.activeId) {
        val gone = auth.signOut(id) ?: return
        playback.stop("feed")
        notifier.clear()
        synchronized(this) { if (current?.id == gone) current = null }
        Session.dir(context.noBackupFilesDir, gone).deleteRecursively()
        Session.dir(context.cacheDir, gone).deleteRecursively()
    }

    /** Forgets every account and the app's client id. */
    suspend fun forgetApp() {
        val ids = auth.forgetApp()
        playback.stop("feed")
        notifier.clear()
        synchronized(this) { current = null }
        for (id in ids) {
            Session.dir(context.noBackupFilesDir, id).deleteRecursively()
            Session.dir(context.cacheDir, id).deleteRecursively()
        }
    }

    /** 0.5.0 and before kept one account's files at the top: they move to its folder (decision 38). */
    private fun migrateSingleAccount() {
        val id = auth.activeId ?: return
        val dir = Session.dir(context.noBackupFilesDir, id)
        for (name in Session.LEGACY_FILES) {
            val old = java.io.File(context.noBackupFilesDir, name)
            if (!old.exists()) continue
            dir.mkdirs()
            if (!old.renameTo(java.io.File(dir, name))) old.delete()
        }
        // The shared feed cache of before: a cache, so it is dropped rather than moved.
        java.io.File(context.cacheDir, "content").takeIf { it.exists() }?.deleteRecursively()
    }
}

val Context.graph: AppGraph get() = (applicationContext as UpSlopApp).graph
