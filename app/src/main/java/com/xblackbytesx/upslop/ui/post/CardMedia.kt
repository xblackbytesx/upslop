// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.ui.post

import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.compose.PlayerSurface
import androidx.media3.ui.compose.SURFACE_TYPE_TEXTURE_VIEW
import androidx.media3.ui.compose.modifiers.resizeWithContentScale
import androidx.media3.ui.compose.state.rememberPresentationState
import androidx.navigation3.ui.LocalNavAnimatedContentScope
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.xblackbytesx.upslop.data.CardMediaShape
import com.xblackbytesx.upslop.data.NsfwMode
import com.xblackbytesx.upslop.data.Settings
import com.xblackbytesx.upslop.reddit.GalleryItem
import com.xblackbytesx.upslop.reddit.Media
import com.xblackbytesx.upslop.reddit.Picture
import com.xblackbytesx.upslop.reddit.Post
import com.xblackbytesx.upslop.reddit.VideoRef
import com.xblackbytesx.upslop.ui.LocalSharedScope
import com.xblackbytesx.upslop.ui.common.Format
import com.xblackbytesx.upslop.ui.theme.Shapes
import com.xblackbytesx.upslop.ui.theme.Up
import com.xblackbytesx.upslop.ui.theme.rememberHaptics

/** The key of a post's video in [com.xblackbytesx.upslop.media.Playback]. */
fun videoKey(post: Post, index: Int = 0) = "${post.name}#$index"

/** Cards show media between 4:5 (portrait) and 2.4:1 (panorama); the viewer shows all of it. */
fun cardAspect(aspect: Float, fallback: Float = 16f / 9f): Float =
    (if (aspect > 0f) aspect else fallback).coerceIn(0.8f, 2.4f)

/**
 * The shape a card gives its media (decision 25): the natural shape within
 * the card limits and at least [minAspect], or the chosen preset. Media
 * fills its frame (cropped from the center); the viewer shows all of it.
 */
fun mediaAspect(natural: Float, shape: CardMediaShape, minAspect: Float): Float = when (shape) {
    CardMediaShape.NATURAL -> natural.coerceAtLeast(minAspect)
    CardMediaShape.CAPPED -> natural.coerceAtLeast(maxOf(minAspect, 1f))
    CardMediaShape.EQUAL -> 4f / 3f
}

/** Whether a post's media starts hidden behind the veil (decision 13). */
fun veiled(post: Post, s: Settings) = (post.over18 && s.nsfw == NsfwMode.BLUR) || (post.spoiler && s.blurSpoilers)

/**
 * The media on top of a card (decision 11): picture, gallery, video or
 * link preview, edge to edge. Tapping opens the viewer; a veiled post is
 * revealed by the first tap instead.
 */
@Composable
fun CardMedia(
    post: Post,
    settings: Settings,
    actions: PostActions,
    maxAspect: Float = 0.8f,
    shape: CardMediaShape = settings.cardMedia,
) {
    fun aspect(natural: Float, min: Float = maxAspect) = mediaAspect(natural, shape, min)
    val media = post.media
    var revealed by rememberSaveable(post.name) { mutableStateOf(false) }
    val hidden = veiled(post, settings) && !revealed
    val haptics = rememberHaptics()
    val widthPx = LocalWindowInfo.current.containerSize.width.let { if (settings.dataSaver) it * 2 / 3 else it }
    fun onTap(index: Int) {
        if (hidden) {
            haptics.confirm()
            revealed = true
        } else {
            actions.openMedia(post, index)
        }
    }
    when (media) {
        Media.None -> Unit
        is Media.Image -> Frame(aspect(cardAspect(media.picture.aspect, 1f)), hidden, post, { onTap(0) }) {
            RemoteImage(media.picture, widthPx, Modifier.fillMaxSize().sharedMedia(post, 0))
        }
        is Media.Video -> Frame(aspect(cardAspect(media.video.aspect)), hidden, post, { onTap(0) }) {
            CardVideo(post, media.video, media.poster, widthPx, actions, hidden)
        }
        is Media.Gallery -> {
            val pager = rememberPagerState { media.items.size }
            val aspect = aspect(cardAspect(media.items.first().aspect, 1f))
            Frame(aspect, hidden, post, { onTap(pager.currentPage) }) {
                HorizontalPager(pager, Modifier.fillMaxSize(), beyondViewportPageCount = 1, key = { media.items[it].id }) { page ->
                    GalleryPage(media.items[page], widthPx, Modifier.fillMaxSize().sharedMedia(post, page))
                }
                if (!hidden) Counter("${pager.currentPage + 1} / ${media.items.size}", Modifier.align(Alignment.TopEnd))
            }
        }
        is Media.Link -> if (media.picture != null) {
            Frame(aspect(cardAspect(media.picture!!.aspect, 1.91f), min = 1.4f), hidden, post, { onTap(0) }) {
                RemoteImage(media.picture!!, widthPx, Modifier.fillMaxSize())
                Row(
                    Modifier.align(Alignment.BottomStart).padding(10.dp).clip(Shapes.pill)
                        .background(Color.Black.copy(alpha = 0.62f)).padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Rounded.Link, null, tint = Color.White, modifier = Modifier.size(15.dp))
                    Text(" ${media.domain}", style = MaterialTheme.typography.labelMedium, color = Color.White, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun Frame(aspect: Float, hidden: Boolean, post: Post, onTap: () -> Unit, content: @Composable BoxScope.() -> Unit) {
    val p = Up.palette
    Box(
        Modifier
            .fillMaxWidth()
            .aspectRatio(aspect)
            .clip(Shapes.media)
            .background(p.sunken)
            .clickable(onClickLabel = if (hidden) "Show" else "Open media", onClick = onTap),
    ) {
        Box(Modifier.fillMaxSize().then(if (hidden) Modifier.blur(48.dp) else Modifier)) { content() }
        AnimatedVisibility(hidden, enter = fadeIn(), exit = fadeOut(tween(260)), modifier = Modifier.align(Alignment.Center)) {
            Veil(if (post.over18) "NSFW" else "Spoiler")
        }
    }
}

@Composable
private fun Veil(label: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Icon(Icons.Rounded.VisibilityOff, null, tint = Color.White, modifier = Modifier.size(28.dp))
        Text(label, style = MaterialTheme.typography.titleSmall, color = Color.White)
        Text("Tap to show", style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.8f))
    }
}

@Composable
fun RemoteImage(picture: Picture, widthPx: Int, modifier: Modifier, scale: ContentScale = ContentScale.Crop) {
    val context = LocalContext.current
    val ref = picture.bestFor(widthPx)
    val request = remember(ref.url) {
        ImageRequest.Builder(context).data(ref.url).memoryCacheKey(ref.url).crossfade(160).build()
    }
    AsyncImage(model = request, contentDescription = null, contentScale = scale, modifier = modifier)
}

@Composable
private fun GalleryPage(item: GalleryItem, widthPx: Int, modifier: Modifier) {
    Box(modifier) {
        item.picture?.let { RemoteImage(it, widthPx, Modifier.fillMaxSize(), ContentScale.Fit) }
        if (item.video != null) Badge("GIF", Modifier.align(Alignment.BottomEnd))
    }
}

/**
 * A video in a card. The poster is always there; when the feed hands this
 * card the player, the frame fades in over it on the first rendered frame,
 * so nothing ever flashes black. TextureView, because it clips to the
 * rounded corners and fades like any other layer.
 */
@OptIn(UnstableApi::class)
@Composable
private fun BoxScope.CardVideo(post: Post, video: VideoRef, poster: Picture?, widthPx: Int, actions: PostActions, hidden: Boolean) {
    val playback = actions.playback
    val key = videoKey(post)
    val active = playback.currentKey == key && !hidden
    Box(Modifier.fillMaxSize().sharedMedia(post, 0)) {
        poster?.let { RemoteImage(it, widthPx, Modifier.fillMaxSize()) }
        if (active) {
            val player = playback.player
            val presentation = rememberPresentationState(player)
            val alpha by animateFloatAsState(if (presentation.coverSurface) 0f else 1f, tween(220), label = "frame")
            PlayerSurface(
                player = player,
                surfaceType = SURFACE_TYPE_TEXTURE_VIEW,
                modifier = Modifier.resizeWithContentScale(ContentScale.Crop, presentation.videoSizeDp).graphicsLayer { this.alpha = alpha },
            )
        }
    }
    if (!active && !hidden) {
        Box(
            Modifier.align(Alignment.Center).size(52.dp).clip(Shapes.pill).background(Color.Black.copy(alpha = 0.5f)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.PlayArrow, "Play", tint = Color.White, modifier = Modifier.size(32.dp))
        }
    }
    if (!hidden) {
        Row(Modifier.align(Alignment.BottomEnd).padding(8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            when {
                video.isGif -> Badge("GIF")
                video.durationSec > 0 -> Badge(Format.duration(video.durationSec.toLong()))
            }
            if (active && video.hasAudio) {
                val haptics = rememberHaptics()
                Box(
                    Modifier.size(30.dp).clip(Shapes.pill).background(Color.Black.copy(alpha = 0.62f))
                        .clickable(onClickLabel = if (playback.muted) "Unmute" else "Mute") {
                            haptics.tick()
                            playback.mute(!playback.muted)
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        if (playback.muted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                        contentDescription = null,
                        tint = Color.White,
                        modifier = Modifier.size(17.dp),
                    )
                }
            }
        }
    }
}

@Composable
fun Badge(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        color = Color.White,
        modifier = modifier.padding(2.dp).clip(Shapes.pill).background(Color.Black.copy(alpha = 0.62f))
            .padding(horizontal = 8.dp, vertical = 4.dp),
    )
}

@Composable
private fun Counter(text: String, modifier: Modifier) {
    Badge(text, modifier.padding(8.dp))
}

/**
 * The picture flies from the card into the viewer and back (decision 17).
 * Both ends use the same key; outside a navigation entry it is a no-op.
 */
@kotlin.OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun Modifier.sharedMedia(post: Post, index: Int): Modifier {
    val shared = LocalSharedScope.current ?: return this
    val animated = LocalNavAnimatedContentScope.current
    return with(shared) {
        this@sharedMedia.sharedElement(
            rememberSharedContentState("media-${post.name}-$index"),
            animatedVisibilityScope = animated,
        )
    }
}
