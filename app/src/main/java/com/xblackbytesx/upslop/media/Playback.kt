// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.media

import android.content.Context
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.xblackbytesx.upslop.reddit.VideoRef
import java.io.File
import okhttp3.OkHttpClient

/**
 * One video player for the whole app (decision 14). Only one video plays
 * at a time anyway, and one decoder is cheaper than a pool and avoids the
 * stutter of creating players while scrolling.
 *
 * A screen *claims* the player for a video with an owner name. Claiming
 * the video that is already playing keeps its position, which is how a
 * feed video continues seamlessly into the full-screen viewer and back.
 * Releasing only pauses when the releasing owner still holds the player,
 * so the screen being left cannot pause the screen being opened.
 *
 * Muted playback never takes audio focus, so scrolling past a video does
 * not pause your music. Unmuting takes focus like any player.
 */
@OptIn(UnstableApi::class)
class Playback(private val context: Context, private val http: OkHttpClient) {
    private val cache by lazy {
        SimpleCache(
            File(context.cacheDir, "video"),
            LeastRecentlyUsedCacheEvictor(CACHE_BYTES),
            StandaloneDatabaseProvider(context),
        )
    }

    private var _player: ExoPlayer? = null

    /** Created on first use, on the main thread. */
    val player: ExoPlayer
        get() = _player ?: build().also { _player = it }

    /** The video now loaded, e.g. "t3_abc#0". Compose state, so cards know whether to show the surface. */
    var currentKey by mutableStateOf<String?>(null)
        private set
    var muted by mutableStateOf(true)
        private set

    /**
     * A video is meant to be moving: playing, or buffering on its way to
     * it. The activity keeps the screen awake while this is true
     * (decision 14); a pause, a stop or leaving the app clears it.
     */
    var active by mutableStateOf(false)
        private set
    private var owner: String? = null
    private var appVisible = true
    /** At most 720p (data saver). */
    var capTo720 = false
        set(value) {
            field = value
            _player?.let { applyCap(it) }
        }

    private val attributes = AudioAttributes.Builder()
        .setUsage(C.USAGE_MEDIA)
        .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
        .build()

    fun claim(owner: String, key: String, video: VideoRef, muted: Boolean) {
        val url = video.best ?: return
        val p = player
        this.owner = owner
        if (currentKey != key) {
            currentKey = key
            val item = MediaItem.Builder().setUri(url).setMediaId(key).apply {
                when {
                    url == video.hls -> setMimeType(MimeTypes.APPLICATION_M3U8)
                    url == video.dash -> setMimeType(MimeTypes.APPLICATION_MPD)
                    else -> setMimeType(MimeTypes.VIDEO_MP4)
                }
            }.build()
            p.setMediaItem(item)
            p.prepare()
        }
        // Gifs loop; videos loop in the feed too, like a living picture.
        p.repeatMode = Player.REPEAT_MODE_ONE
        mute(muted || !video.hasAudio)
        if (appVisible) p.play()
    }

    fun mute(mute: Boolean) {
        val p = player
        muted = mute
        p.volume = if (mute) 0f else 1f
        p.setAudioAttributes(attributes, !mute)
    }

    /** Pauses when [owner] still holds the player. */
    fun release(owner: String) {
        if (this.owner != owner) return
        this.owner = null
        _player?.pause()
    }

    /** Stops and unloads: the feed scrolled away from every video. */
    fun stop(owner: String) {
        if (this.owner != owner) return
        this.owner = null
        currentKey = null
        _player?.run { stop(); clearMediaItems() }
    }

    fun onAppHidden() {
        appVisible = false
        _player?.pause()
    }

    fun onAppVisible() {
        appVisible = true
        if (owner != null && currentKey != null) _player?.play()
    }

    private fun build(): ExoPlayer {
        val upstream = OkHttpDataSource.Factory(http)
        val cached = CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory(upstream)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        // Start fast: a feed video should move within a moment, not after 2.5 s of buffer.
        val load = DefaultLoadControl.Builder()
            .setBufferDurationsMs(2_000, 20_000, 400, 1_000)
            .build()
        return ExoPlayer.Builder(context)
            .setMediaSourceFactory(DefaultMediaSourceFactory(cached))
            .setLoadControl(load)
            .setAudioAttributes(attributes, false)
            .setHandleAudioBecomingNoisy(true)
            .build()
            .also {
                it.volume = 0f
                applyCap(it)
                it.addListener(object : Player.Listener {
                    override fun onEvents(player: Player, events: Player.Events) {
                        active = player.playWhenReady &&
                            (player.playbackState == Player.STATE_READY || player.playbackState == Player.STATE_BUFFERING)
                    }
                })
            }
    }

    private fun applyCap(p: ExoPlayer) {
        p.trackSelectionParameters = p.trackSelectionParameters.buildUpon()
            // 1280 on both sides: caps 1080p either way round, portrait included.
            .setMaxVideoSize(if (capTo720) 1280 else Int.MAX_VALUE, if (capTo720) 1280 else Int.MAX_VALUE)
            .build()
    }

    companion object {
        const val CACHE_BYTES = 256L * 1024 * 1024
    }
}
