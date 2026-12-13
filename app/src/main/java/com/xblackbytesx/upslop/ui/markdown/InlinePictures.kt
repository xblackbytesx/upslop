// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.ui.markdown

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import coil3.compose.AsyncImage
import coil3.decode.BitmapFactoryDecoder
import coil3.request.ImageRequest
import coil3.request.crossfade
import com.xblackbytesx.upslop.reddit.InlineMedia
import com.xblackbytesx.upslop.ui.theme.Shapes
import com.xblackbytesx.upslop.ui.theme.Up

/**
 * What a screen showing Markdown does with hosted pictures (decision 22):
 * open one full screen, and whether gifs move in the text.
 */
@Stable
interface InlineMediaHost {
    /** False with data saver: gifs show their still until opened. */
    val animate: Boolean

    fun open(media: InlineMedia)
}

val LocalInlineMedia = staticCompositionLocalOf<InlineMediaHost?> { null }

/** Tallest a picture in a comment gets; tap it for the whole thing. */
private val MaxHeight = 260.dp

/**
 * A picture or gif in a comment. Its size comes from Reddit's numbers, so
 * the row has its final height before the picture arrives (decision 19).
 */
@Composable
internal fun InlinePicture(media: InlineMedia) {
    val host = LocalInlineMedia.current
    val context = LocalContext.current
    val p = Up.palette
    val width = LocalWindowInfo.current.containerSize.width
    val animate = media.gif != null && host?.animate != false
    val url = if (animate) media.gif!! else media.picture.bestFor(width).url
    val request = remember(url, animate) {
        ImageRequest.Builder(context)
            .data(url)
            .memoryCacheKey(url)
            .crossfade(160)
            .apply {
                // A still where only the gif exists: its first frame, not the animation.
                if (!animate && media.gif == url) decoderFactory(BitmapFactoryDecoder.Factory())
            }
            .build()
    }
    Box(
        Modifier
            .heightIn(max = MaxHeight)
            .aspectRatio(media.aspect, matchHeightConstraintsFirst = true)
            .clip(Shapes.chip)
            .background(p.sunken)
            .clickable(enabled = host != null, onClickLabel = "Open full screen", role = Role.Image) { host?.open(media) },
    ) {
        AsyncImage(model = request, contentDescription = if (media.gif != null) "GIF" else "Picture", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize())
        if (media.gif != null) {
            Text(
                "GIF",
                style = MaterialTheme.typography.labelSmall,
                color = Color.White,
                modifier = Modifier.align(Alignment.BottomStart).padding(6.dp).clip(Shapes.pill)
                    .background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = 6.dp, vertical = 2.dp),
            )
        }
    }
}

internal fun emoteKey(media: InlineMedia) = "emote:" + media.id

/** Emotes as text-sized pictures in the line, keyed by [emoteKey]. */
internal fun emoteContent(inlines: List<Inline>): Map<String, InlineTextContent> {
    val emotes = LinkedHashMap<String, InlineMedia>()
    fun walk(list: List<Inline>) {
        list.forEach { i ->
            when (i) {
                is Inline.Emote -> emotes[emoteKey(i.media)] = i.media
                is Inline.Styled -> walk(i.children)
                is Inline.Link -> walk(i.children)
                else -> Unit
            }
        }
    }
    walk(inlines)
    if (emotes.isEmpty()) return emptyMap()
    return emotes.mapValues { (_, m) ->
        InlineTextContent(Placeholder((1.4f * m.aspect).em, 1.4.em, PlaceholderVerticalAlign.TextCenter)) {
            AsyncImage(model = m.gif ?: m.picture.source.url, contentDescription = "emote", modifier = Modifier.fillMaxSize())
        }
    }
}
