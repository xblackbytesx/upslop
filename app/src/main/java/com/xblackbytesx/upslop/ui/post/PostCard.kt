// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.ui.post

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.xblackbytesx.upslop.data.Settings
import com.xblackbytesx.upslop.reddit.Media
import com.xblackbytesx.upslop.reddit.Post
import com.xblackbytesx.upslop.ui.common.Format
import com.xblackbytesx.upslop.ui.theme.Shapes
import com.xblackbytesx.upslop.ui.theme.Up

/**
 * A post as a card (decision 11): media on top, then the meta line and
 * title, then the actions. The whole card opens the post; media opens the
 * viewer; the subreddit name opens the subreddit.
 */
@Composable
fun PostCard(post: Post, settings: Settings, actions: PostActions, showSub: Boolean, modifier: Modifier = Modifier) {
    val p = Up.palette
    Column(
        modifier
            .fillMaxWidth()
            .padding(horizontal = 10.dp, vertical = 5.dp)
            .clip(Shapes.card)
            .background(p.card)
            .then(if (p.cardEdge.alpha > 0f) Modifier.border(1.dp, p.cardEdge, Shapes.card) else Modifier)
            .clickable(onClickLabel = "Open post") { actions.openPost(post) },
    ) {
        val hasMedia = post.media !is Media.None && !(post.media is Media.Link && (post.media as Media.Link).picture == null)
        if (hasMedia) {
            Box(Modifier.padding(start = 6.dp, end = 6.dp, top = 6.dp)) {
                CardMedia(post, settings, actions)
            }
        }
        Column(Modifier.padding(start = 14.dp, end = 14.dp, top = if (hasMedia) 10.dp else 14.dp)) {
            MetaLine(post, showSub, actions)
            Spacer(Modifier.size(6.dp))
            Text(post.title, style = MaterialTheme.typography.titleMedium, color = p.ink, maxLines = 6, overflow = TextOverflow.Ellipsis)
            if (post.isSelf && post.selftext.isNotBlank()) {
                val preview = remember(post.selftext) { Format.preview(post.selftext) }
                if (!veiled(post, settings)) {
                    Spacer(Modifier.size(4.dp))
                    Text(preview, style = MaterialTheme.typography.bodyMedium, color = p.inkMuted, maxLines = 4, overflow = TextOverflow.Ellipsis)
                }
            }
            val link = post.media as? Media.Link
            if (link != null && link.picture == null) {
                Spacer(Modifier.size(8.dp))
                LinkChip(link.domain) { actions.openLink(link.url) }
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(start = 8.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            VotePill(post.name, post.vote, post.score, post.scoreHidden, actions, enabled = !post.archived && !post.locked)
            CommentsChip(post.numComments) { actions.openPost(post) }
            Spacer(Modifier.weight(1f))
            SaveButton(post.name, post.saved, actions)
            ShareButton { actions.share(post) }
        }
    }
}

@Composable
fun MetaLine(post: Post, showSub: Boolean, actions: PostActions) {
    val p = Up.palette
    FlowRow(
        verticalArrangement = Arrangement.Center,
        itemVerticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (showSub) {
            Row(
                Modifier.clip(Shapes.pill).clickable(onClickLabel = "Open r/${post.subreddit}") { actions.openSub(post.subreddit) },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SubIcon(post.subreddit, post.subredditIcon, 20)
                Spacer(Modifier.width(6.dp))
                Text("r/${post.subreddit}", style = MaterialTheme.typography.labelMedium, color = p.ink, maxLines = 1)
            }
        }
        // The author opens their posts and comments (decision 35).
        val author = @Composable {
            Text(
                "u/${post.author}",
                style = MaterialTheme.typography.labelMedium,
                color = p.inkFaint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.clip(Shapes.chip)
                    .clickable(enabled = isUser(post.author), onClickLabel = "Open u/${post.author}") { actions.openUser(post.author) },
            )
        }
        if (showSub) {
            Text(Format.age(post.created) + " ·", style = MaterialTheme.typography.labelMedium, color = p.inkFaint, maxLines = 1)
            author()
        } else {
            author()
            Text("· " + Format.age(post.created), style = MaterialTheme.typography.labelMedium, color = p.inkFaint, maxLines = 1)
        }
        if (post.stickied) Icon(Icons.Rounded.PushPin, "Pinned", tint = p.up, modifier = Modifier.size(14.dp))
        if (post.over18) Tag("NSFW", p.nsfw)
        if (post.spoiler) Tag("Spoiler", p.inkMuted)
        post.crosspostFrom?.let { Tag("from r/$it", p.inkMuted) }
        post.flair?.let { Tag(it, p.inkMuted, filled = true) }
    }
}

@Composable
fun Tag(text: String, color: Color, filled: Boolean = false) {
    val p = Up.palette
    Text(
        text,
        style = MaterialTheme.typography.labelSmall,
        color = color,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier
            .clip(Shapes.pill)
            .then(if (filled) Modifier.background(p.sunken) else Modifier.border(1.dp, color.copy(alpha = 0.5f), Shapes.pill))
            .padding(horizontal = 7.dp, vertical = 2.dp),
    )
}

@Composable
private fun LinkChip(domain: String, onClick: () -> Unit) {
    val p = Up.palette
    Row(
        Modifier.clip(Shapes.chip).background(p.sunken).clickable(onClickLabel = "Open link", onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(domain, style = MaterialTheme.typography.labelLarge, color = p.link, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
        Spacer(Modifier.width(6.dp))
        Icon(Icons.AutoMirrored.Rounded.OpenInNew, null, tint = p.link, modifier = Modifier.size(16.dp))
    }
}

/** A subreddit's icon, or its initial on a color picked from its name when it has none. */
@Composable
fun SubIcon(name: String, url: String?, sizeDp: Int) {
    val p = Up.palette
    val modifier = Modifier.size(sizeDp.dp).clip(Shapes.pill)
    if (url != null) {
        AsyncImage(model = url, contentDescription = null, modifier = modifier.background(p.sunken))
    } else {
        val hue = (name.lowercase().hashCode().toUInt() % 360u).toFloat()
        Box(modifier.background(Color.hsl(hue, 0.55f, if (p.dark) 0.38f else 0.55f)), contentAlignment = Alignment.Center) {
            Text(
                name.removePrefix("u_").take(1).uppercase(),
                style = if (sizeDp >= 32) MaterialTheme.typography.titleSmall else MaterialTheme.typography.labelSmall,
                color = Color.White,
            )
        }
    }
}
