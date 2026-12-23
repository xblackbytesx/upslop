// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.ui.viewer

import android.app.Activity
import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.ZoomInMap
import androidx.compose.material.icons.rounded.ZoomOutMap
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.compose.PlayerSurface
import androidx.media3.ui.compose.SURFACE_TYPE_TEXTURE_VIEW
import androidx.media3.ui.compose.modifiers.resizeWithContentScale
import androidx.media3.ui.compose.state.rememberPlayPauseButtonState
import androidx.media3.ui.compose.state.rememberPresentationState
import androidx.media3.ui.compose.state.rememberProgressStateWithTickInterval
import coil3.compose.AsyncImage
import coil3.memory.MemoryCache
import coil3.request.ImageRequest
import coil3.size.Precision
import com.xblackbytesx.upslop.AppGraph
import com.xblackbytesx.upslop.media.Playback
import com.xblackbytesx.upslop.media.SavePlan
import com.xblackbytesx.upslop.reddit.ImageRef
import com.xblackbytesx.upslop.reddit.Media
import com.xblackbytesx.upslop.reddit.Picture
import com.xblackbytesx.upslop.reddit.Post
import com.xblackbytesx.upslop.reddit.VideoRef
import com.xblackbytesx.upslop.ui.LocalNav
import com.xblackbytesx.upslop.ui.common.Format
import com.xblackbytesx.upslop.ui.common.applySystemBars
import com.xblackbytesx.upslop.ui.common.openInBrowser
import com.xblackbytesx.upslop.ui.post.CommentsChip
import com.xblackbytesx.upslop.ui.post.SaveButton
import com.xblackbytesx.upslop.ui.post.VotePill
import com.xblackbytesx.upslop.ui.post.rememberPostActions
import com.xblackbytesx.upslop.ui.post.sharedMedia
import com.xblackbytesx.upslop.ui.post.videoKey
import com.xblackbytesx.upslop.ui.theme.Motion
import com.xblackbytesx.upslop.ui.theme.Shapes
import com.xblackbytesx.upslop.ui.theme.rememberHaptics
import kotlin.math.abs
import kotlinx.coroutines.launch

private data class ViewerItem(
    val picture: Picture?,
    val video: VideoRef?,
    val caption: String?,
    /** What is already on screen (memory cache key), shown while the full picture loads. */
    val placeholder: String? = null,
)

private fun itemsOf(post: Post): List<ViewerItem> = when (val m = post.media) {
    is Media.Image -> listOf(ViewerItem(m.picture, null, null))
    is Media.Video -> listOf(ViewerItem(m.poster, m.video, null))
    is Media.Gallery -> m.items.map { ViewerItem(it.picture, it.video, it.caption) }
    is Media.Link -> listOfNotNull(m.picture?.let { ViewerItem(it, null, null) })
    Media.None -> emptyList()
}

/**
 * Full-screen media (decisions 14, 17): pictures zoom, galleries page,
 * videos keep playing from where the card was. Drag down (or up) to put
 * it back; a tick tells you when letting go will close it. Tap toggles
 * the chrome and the system bars.
 */
@Composable
fun MediaViewer(graph: AppGraph, postName: String, startIndex: Int) {
    val nav = LocalNav.current
    var failed by remember { mutableStateOf(false) }
    val session = remember { graph.session }
    val post by produceState(session.posts.get(postName), postName) {
        if (value == null) {
            value = runCatching { session.api.postsById(listOf(postName)).firstOrNull() }.getOrNull()?.also { session.posts.put(it) }
            failed = value == null
        }
    }
    val p = post
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        if (failed) {
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Couldn't load this post.", style = MaterialTheme.typography.bodyLarge, color = Color.White)
                TextButton(onClick = { nav.back() }) { Text("Close", color = Color.White) }
            }
        } else if (p == null) {
            CircularProgressIndicator(Modifier.align(Alignment.Center), color = Color.White)
        } else {
            Viewer(graph, remember(p) { itemsOf(p) }, p, startIndex) { nav.back() }
        }
    }
}

/**
 * One picture or gif from a comment (decision 22): the same zoom and drag
 * to dismiss as a post's media, with only a close and an open-in-browser.
 */
@Composable
fun PictureViewer(graph: AppGraph, url: String, placeholder: String?, width: Int, height: Int) {
    val nav = LocalNav.current
    val items = remember(url) { listOf(ViewerItem(Picture(ImageRef(url, width, height), emptyList()), null, null, placeholder)) }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Viewer(graph, items, post = null, startIndex = 0) { nav.back() }
    }
}

@Composable
private fun Viewer(graph: AppGraph, items: List<ViewerItem>, post: Post?, startIndex: Int, close: () -> Unit) {
    val pager = rememberPagerState(initialPage = startIndex.coerceIn(0, (items.size - 1).coerceAtLeast(0))) { items.size }
    val zooms = remember { mutableStateMapOf<Int, ZoomState>() }
    var chrome by rememberSaveable { mutableStateOf(true) }
    // Decision 31: videos fit the screen; fill is asked for, and lasts while the viewer is open.
    var fill by rememberSaveable { mutableStateOf(false) }
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()
    val drag = remember { Animatable(0f) }
    var armed by remember { mutableStateOf(false) }
    val fullScreen = graph.settings.settings.collectAsStateWithLifecycle().value.fullScreen
    SystemBars(chrome, fullScreen)

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val height = constraints.maxHeight.toFloat().coerceAtLeast(1f)
        val threshold = height * 0.14f
        // Read while drawing only, so following the finger doesn't recompose the viewer.
        fun progress() = (abs(drag.value) / (height * 0.5f)).coerceIn(0f, 1f)
        val resting by remember(height) { derivedStateOf { progress() < 0.05f } }
        val zoomed = zooms[pager.currentPage]?.zoomed == true
        Box(
            Modifier
                .fillMaxSize()
                .draggable(
                    orientation = Orientation.Vertical,
                    enabled = !zoomed,
                    state = rememberDraggableState { delta ->
                        scope.launch { drag.snapTo(drag.value + delta) }
                        val past = abs(drag.value + delta) > threshold
                        if (past != armed) {
                            armed = past
                            if (past) haptics.threshold()
                        }
                    },
                    onDragStopped = { velocity ->
                        if (abs(drag.value) > threshold || abs(velocity) > 2600f) {
                            close()
                        } else {
                            armed = false
                            drag.animateTo(0f, Motion.settle())
                        }
                    },
                ),
        ) {
            HorizontalPager(
                pager,
                modifier = Modifier.fillMaxSize().graphicsLayer {
                    translationY = drag.value
                    val s = 1f - progress() * 0.12f
                    scaleX = s
                    scaleY = s
                },
                beyondViewportPageCount = 1,
                userScrollEnabled = !zoomed,
            ) { page ->
                val item = items[page]
                val zoom = rememberZoomState()
                DisposableEffect(page, zoom) {
                    zooms[page] = zoom
                    onDispose { zooms.remove(page) }
                }
                if (item.video != null && post != null) {
                    VideoPage(
                        graph, post, page, item, active = pager.currentPage == page, fill = fill,
                        onDoubleTap = {
                            haptics.tick()
                            fill = !fill
                        },
                    ) { chrome = !chrome }
                } else if (item.picture != null) {
                    ImagePage(post, page, item, item.picture, graph.settings.current.dataSaver, zoom) { chrome = !chrome }
                }
            }
            AnimatedVisibility(chrome && resting, enter = fadeIn(tween(160)), exit = fadeOut(tween(160))) {
                if (post != null) {
                    Chrome(graph, post, items, pager.currentPage, fill, { fill = !fill }, close)
                } else {
                    PictureChrome(graph, items[pager.currentPage].picture?.source?.url, close)
                }
            }
        }
    }
}

@Composable
private fun ImagePage(post: Post?, page: Int, item: ViewerItem, picture: Picture, dataSaver: Boolean, zoom: ZoomState, onTap: () -> Unit) {
    val context = LocalContext.current
    val window = LocalWindowInfo.current.containerSize
    val cardWidth = if (dataSaver) window.width * 2 / 3 else window.width
    val cardUrl = item.placeholder ?: picture.bestFor(cardWidth).url
    val full = if (dataSaver) picture.bestFor(window.width).url else picture.source.url
    val request = remember(full) {
        ImageRequest.Builder(context)
            .data(full)
            // The card's copy shows at once while the full picture loads.
            .placeholderMemoryCacheKey(MemoryCache.Key(cardUrl))
            // Twice the screen: sharp when zoomed, without decoding a 50 MP original.
            .size(window.width * 2, window.height * 2)
            .precision(Precision.INEXACT)
            .build()
    }
    Box(Modifier.fillMaxSize().zoomable(zoom, onTap), contentAlignment = Alignment.Center) {
        AsyncImage(
            model = request,
            contentDescription = post?.title ?: "Picture",
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxWidth()
                .then(if (picture.aspect > 0f) Modifier.aspectRatioSafe(picture.aspect) else Modifier)
                .then(if (post != null) Modifier.sharedMedia(post, page) else Modifier),
        )
    }
}

/** Tall pictures fit by height, wide ones by width. */
internal fun Modifier.aspectRatioSafe(aspect: Float) = aspectRatio(aspect, matchHeightConstraintsFirst = aspect < 0.6f)

/**
 * A video page. It claims the shared player for this video. When the card
 * was already playing it (decision 14): a muted preview of a video with
 * sound starts over, so the first seconds aren't missed; one you were
 * already hearing, a silent video or a gif just continues.
 */
@OptIn(UnstableApi::class)
@Composable
private fun VideoPage(
    graph: AppGraph,
    post: Post,
    page: Int,
    item: ViewerItem,
    active: Boolean,
    fill: Boolean,
    onDoubleTap: () -> Unit,
    onTap: () -> Unit,
) {
    val playback = graph.playback
    val video = item.video!!
    val key = videoKey(post, page)
    // Each page for itself, so a page going away can't pause the one you swiped to.
    val owner = "viewer#$page"
    // Decided once, as the viewer opens: the preview's state at the tap.
    val startOver = remember(key) {
        playback.currentKey == key && playback.muted && video.hasAudio && !video.isGif
    }
    var claimed by remember(key) { mutableStateOf(false) }
    LaunchedEffect(active) {
        if (active) {
            playback.claim(
                owner, key, video,
                muted = video.isGif || !video.hasAudio,
                fromStart = startOver && !claimed,
                speed = playback.viewerSpeed,
            )
            claimed = true
        } else {
            // Swiped to a picture: the video must not play on out of sight.
            playback.release(owner)
        }
    }
    val playing = active && playback.currentKey == key
    val presentation = if (playing) rememberPresentationState(playback.player) else null
    // The decoded picture's own shape once it's known; Reddit's numbers until then.
    val decoded = presentation?.videoSizeDp?.takeIf { it.width > 0f && it.height > 0f }
    val aspect = decoded?.let { it.width / it.height } ?: video.aspect
    val scale = if (fill) ContentScale.Crop else ContentScale.Fit
    Box(
        Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures(onDoubleTap = { onDoubleTap() }, onTap = { onTap() }) },
        contentAlignment = Alignment.Center,
    ) {
        Box(
            (if (fill) Modifier.fillMaxSize() else Modifier.fillMaxWidth().aspectRatioSafe(aspect))
                .clipToBounds()
                .sharedMedia(post, page),
            contentAlignment = Alignment.Center,
        ) {
            item.picture?.let { poster ->
                AsyncImage(model = poster.bestFor(LocalWindowInfo.current.containerSize.width).url, contentDescription = null, contentScale = scale, modifier = Modifier.fillMaxSize())
            }
            if (presentation != null) {
                PlayerSurface(
                    player = playback.player,
                    surfaceType = SURFACE_TYPE_TEXTURE_VIEW,
                    modifier = Modifier.resizeWithContentScale(scale, decoded ?: Size(video.width.toFloat(), video.height.toFloat()).takeIf { video.width > 0 && video.height > 0 })
                        .graphicsLayer { alpha = if (presentation.coverSurface) 0f else 1f },
                )
            }
        }
    }
    DisposableEffect(Unit) { onDispose { playback.release(owner) } }
}

@OptIn(UnstableApi::class)
@Composable
private fun Chrome(graph: AppGraph, post: Post, items: List<ViewerItem>, page: Int, fill: Boolean, onFill: () -> Unit, close: () -> Unit) {
    val context = LocalContext.current
    val actions = rememberPostActions(graph)
    val item = items.getOrNull(page)
    Box(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.7f), Color.Transparent)))
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 4.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = close) { Icon(Icons.Rounded.Close, "Close", tint = Color.White) }
            Text("r/${post.subreddit}", style = MaterialTheme.typography.titleSmall, color = Color.White, modifier = Modifier.weight(1f))
            if (items.size > 1) Text("${page + 1} / ${items.size}", style = MaterialTheme.typography.labelLarge, color = Color.White)
            val plan = remember(post, page) {
                item?.let { SavePlan.of(it.picture, it.video, SavePlan.name(post.subreddit, post.id, page, items.size)) }
            }
            if (plan != null) DownloadButton(graph, "${post.name}#$page", plan)
            IconButton(onClick = { openInBrowser(context, (post.media as? Media.Link)?.url ?: post.url) }) {
                Icon(Icons.AutoMirrored.Rounded.OpenInNew, "Open in browser", tint = Color.White)
            }
        }
        Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.8f))))
                .windowInsetsPadding(WindowInsets.safeDrawing)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(post.title, style = MaterialTheme.typography.titleMedium, color = Color.White, maxLines = 3, overflow = TextOverflow.Ellipsis)
            item?.caption?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = Color.White.copy(alpha = 0.85f)) }
            if (item?.video != null && graph.playback.currentKey == videoKey(post, page)) VideoControls(graph, item.video, fill, onFill)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                VotePill(post.name, post.vote, post.score, post.scoreHidden, actions, enabled = !post.archived && !post.locked)
                CommentsChip(post.numComments) { actions.openPost(post) }
                Spacer(Modifier.weight(1f))
                SaveButton(post.name, post.saved, actions)
            }
        }
    }
}

/** The comment picture's chrome: close, save, and the original in your browser. */
@Composable
private fun PictureChrome(graph: AppGraph, url: String?, close: () -> Unit) {
    val context = LocalContext.current
    Row(
        Modifier.fillMaxWidth()
            .background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.7f), Color.Transparent)))
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(horizontal = 4.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onClick = close) { Icon(Icons.Rounded.Close, "Close", tint = Color.White) }
        Spacer(Modifier.weight(1f))
        if (url != null) {
            DownloadButton(graph, url, SavePlan.Single(url, video = false, SavePlan.name(null, null, 0, 1, url)))
            IconButton(onClick = { openInBrowser(context, url) }) {
                Icon(Icons.AutoMirrored.Rounded.OpenInNew, "Open in browser", tint = Color.White)
            }
        }
    }
}

@OptIn(UnstableApi::class)
@Composable
private fun VideoControls(graph: AppGraph, video: VideoRef, fill: Boolean, onFill: () -> Unit) {
    val playback = graph.playback
    val player = playback.player
    val playPause = rememberPlayPauseButtonState(player)
    val progress = rememberProgressStateWithTickInterval(player, tickIntervalMs = 250)
    val haptics = rememberHaptics()
    val duration = progress.durationMs.takeIf { it > 0 } ?: (video.durationSec * 1000L)
    var scrub by remember { mutableFloatStateOf(-1f) }
    val fraction = if (scrub >= 0f) scrub else if (duration > 0) progress.currentPositionMs.toFloat() / duration else 0f
    var speeds by rememberSaveable { mutableStateOf(false) }
    AnimatedVisibility(speeds, enter = fadeIn(tween(160)) + expandVertically(), exit = fadeOut(tween(120)) + shrinkVertically()) {
        SpeedPicker(playback.viewerSpeed) { v ->
            haptics.tick()
            playback.changeViewerSpeed(v)
            speeds = false
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = {
            haptics.tick()
            playPause.onClick()
        }) {
            Icon(if (playPause.showPlay) Icons.Rounded.PlayArrow else Icons.Rounded.Pause, if (playPause.showPlay) "Play" else "Pause", tint = Color.White)
        }
        Text(Format.duration((fraction * duration / 1000).toLong()), style = MaterialTheme.typography.labelMedium, color = Color.White)
        Spacer(Modifier.width(10.dp))
        Box(
            Modifier.weight(1f).height(32.dp)
                .pointerInput(duration) {
                    detectTapGestures { o -> if (duration > 0) player.seekTo((o.x / size.width * duration).toLong()) }
                }
                .pointerInput(duration) {
                    detectHorizontalDragGestures(
                        onDragStart = { o -> scrub = (o.x / size.width).coerceIn(0f, 1f) },
                        onDragEnd = {
                            if (duration > 0) player.seekTo((scrub * duration).toLong())
                            scrub = -1f
                        },
                        onDragCancel = { scrub = -1f },
                    ) { change, _ -> scrub = (change.position.x / size.width).coerceIn(0f, 1f) }
                },
            contentAlignment = Alignment.CenterStart,
        ) {
            Box(Modifier.fillMaxWidth().height(if (scrub >= 0f) 6.dp else 4.dp).clip(Shapes.pill).background(Color.White.copy(alpha = 0.3f)))
            Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(if (scrub >= 0f) 6.dp else 4.dp).clip(Shapes.pill).background(Color.White))
        }
        Spacer(Modifier.width(10.dp))
        Text(Format.duration(duration / 1000), style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = 0.8f))
        Spacer(Modifier.width(6.dp))
        SpeedButton(playback.viewerSpeed, open = speeds) {
            haptics.tick()
            speeds = !speeds
        }
        IconButton(onClick = {
            haptics.tick()
            onFill()
        }) {
            Icon(
                if (fill) Icons.Rounded.ZoomInMap else Icons.Rounded.ZoomOutMap,
                if (fill) "Fit to screen" else "Fill the screen",
                tint = Color.White,
            )
        }
        if (video.hasAudio && !video.isGif) {
            IconButton(onClick = {
                haptics.tick()
                playback.mute(!playback.muted)
            }) {
                Icon(
                    if (playback.muted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                    if (playback.muted) "Unmute" else "Mute",
                    tint = Color.White,
                )
            }
        }
    }
}

/** Saves what is on screen (decision 28); a spinner while it is saving. */
@Composable
private fun DownloadButton(graph: AppGraph, key: String, plan: SavePlan) {
    val haptics = rememberHaptics()
    val busy = key in graph.downloads.busy
    IconButton(
        onClick = {
            haptics.tick()
            graph.downloads.save(key, plan)
        },
        enabled = !busy,
    ) {
        if (busy) {
            CircularProgressIndicator(Modifier.size(20.dp), color = Color.White, strokeWidth = 2.dp)
        } else {
            Icon(Icons.Rounded.Download, "Save to phone", tint = Color.White)
        }
    }
}

/** The current speed as a small pill; filled when it isn't 1x, so a changed speed is never a surprise. */
@Composable
private fun SpeedButton(speed: Float, open: Boolean, onClick: () -> Unit) {
    val changed = speed != 1f
    Box(
        Modifier.height(48.dp).clip(Shapes.pill).clickable(onClickLabel = "Playback speed", onClick = onClick).padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            Playback.speedLabel(speed),
            style = MaterialTheme.typography.labelLarge,
            color = if (changed) Color.Black else Color.White,
            modifier = Modifier
                .clip(Shapes.pill)
                .background(if (changed) Color.White else Color.White.copy(alpha = if (open) 0.3f else 0.15f))
                .padding(horizontal = 10.dp, vertical = 4.dp)
                .semantics { contentDescription = "Playback speed ${Playback.speedLabel(speed)}" },
        )
    }
}

/** Every speed in one row, the current one filled (decision 27). */
@Composable
private fun SpeedPicker(current: Float, onPick: (Float) -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
    ) {
        for (v in Playback.SPEEDS) {
            val on = v == current
            Text(
                Playback.speedLabel(v),
                style = MaterialTheme.typography.labelLarge,
                color = if (on) Color.Black else Color.White,
                modifier = Modifier
                    .clip(Shapes.pill)
                    .background(if (on) Color.White else Color.White.copy(alpha = 0.15f))
                    .clickable { onPick(v) }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }
    }
}

/**
 * Light bar icons on black while the viewer is open; bars hide with the
 * chrome. Closing puts back the app's own choice (decision 26).
 */
@Composable
private fun SystemBars(visible: Boolean, fullScreen: Boolean) {
    val view = LocalView.current
    val window = (view.context as? Activity)?.window ?: return
    val controller = remember(window, view) { WindowCompat.getInsetsController(window, view) }
    DisposableEffect(controller) {
        val light = controller.isAppearanceLightStatusBars
        val lightNav = controller.isAppearanceLightNavigationBars
        controller.isAppearanceLightStatusBars = false
        controller.isAppearanceLightNavigationBars = false
        onDispose {
            window.applySystemBars(fullScreen)
            controller.isAppearanceLightStatusBars = light
            controller.isAppearanceLightNavigationBars = lightNav
        }
    }
    LaunchedEffect(visible, fullScreen) {
        window.applySystemBars(fullScreen, immersive = !visible)
    }
}
