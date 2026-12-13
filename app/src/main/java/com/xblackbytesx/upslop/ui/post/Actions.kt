// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.ui.post

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.rounded.Bookmark
import androidx.compose.material.icons.rounded.BookmarkBorder
import androidx.compose.material.icons.rounded.IosShare
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.xblackbytesx.upslop.data.displayScore
import com.xblackbytesx.upslop.data.savedOr
import com.xblackbytesx.upslop.data.voteOr
import com.xblackbytesx.upslop.reddit.Vote
import com.xblackbytesx.upslop.ui.common.Format
import com.xblackbytesx.upslop.ui.common.UpIcons
import com.xblackbytesx.upslop.ui.theme.Motion
import com.xblackbytesx.upslop.ui.theme.Shapes
import com.xblackbytesx.upslop.ui.theme.Up
import com.xblackbytesx.upslop.ui.theme.rememberHaptics

/**
 * Up, score, down in one pill (decision 11). Tinted with the vote's color,
 * the score rolls up or down to its new value, and the arrow you tapped
 * pops. [compact] is the smaller comment version.
 */
@Composable
fun VotePill(
    name: String,
    original: Vote,
    score: Int,
    scoreHidden: Boolean,
    actions: PostActions,
    enabled: Boolean = true,
    compact: Boolean = false,
) {
    val mark by actions.mark(name)
    val vote = mark.voteOr(original)
    val p = Up.palette
    val haptics = rememberHaptics()
    val bg by animateColorAsState(
        when (vote) {
            Vote.UP -> p.upSoft
            Vote.DOWN -> p.downSoft
            Vote.NONE -> if (compact) Color.Transparent else p.sunken
        },
        Motion.quick(),
        label = "voteBg",
    )
    val ink by animateColorAsState(
        when (vote) {
            Vote.UP -> p.up
            Vote.DOWN -> p.down
            Vote.NONE -> p.ink
        },
        Motion.quick(),
        label = "voteInk",
    )
    fun tap(target: Vote) {
        if (!enabled) {
            haptics.reject()
            return
        }
        val next = if (vote == target) Vote.NONE else target
        if (next == Vote.NONE) haptics.off() else haptics.on()
        actions.vote(name, original, next)
    }
    val arrow = if (compact) 18.dp else 22.dp
    Row(
        Modifier.clip(Shapes.pill).background(bg),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        VoteArrow(up = true, active = vote == Vote.UP, size = arrow, compact = compact) { tap(Vote.UP) }
        val shown = displayScore(score, original, vote)
        AnimatedContent(
            targetState = shown,
            transitionSpec = {
                val rising = targetState > initialState
                (slideInVertically(Motion.quick()) { if (rising) it else -it } + fadeIn(tween(120))) togetherWith
                    (slideOutVertically(Motion.quick()) { if (rising) -it else it } + fadeOut(tween(90))) using
                    SizeTransform(clip = false)
            },
            label = "score",
        ) { value ->
            Text(
                if (scoreHidden) "•" else Format.count(value),
                style = if (compact) MaterialTheme.typography.labelMedium else MaterialTheme.typography.labelLarge,
                color = ink,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(min = if (compact) 18.dp else 24.dp),
            )
        }
        VoteArrow(up = false, active = vote == Vote.DOWN, size = arrow, compact = compact) { tap(Vote.DOWN) }
    }
}

@Composable
private fun VoteArrow(up: Boolean, active: Boolean, size: Dp, compact: Boolean, onClick: () -> Unit) {
    val p = Up.palette
    val tint by animateColorAsState(
        if (!active) p.inkMuted else if (up) p.up else p.down,
        Motion.quick(),
        label = "arrowTint",
    )
    // The pop plays on your tap only, never when a voted post scrolls into view.
    var taps by remember { mutableIntStateOf(0) }
    val scale = remember { Animatable(1f) }
    LaunchedEffect(taps) {
        if (taps > 0) {
            scale.animateTo(if (active) 1.32f else 0.85f, tween(70))
            scale.animateTo(1f, Motion.pop())
        }
    }
    Box(
        Modifier
            .clip(Shapes.pill)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = ripple(bounded = false, radius = size),
                role = Role.Button,
                onClickLabel = if (up) "Upvote" else "Downvote",
            ) {
                taps++
                onClick()
            }
            .padding(horizontal = if (compact) 6.dp else 9.dp, vertical = if (compact) 5.dp else 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            if (active) UpIcons.UpFilled else UpIcons.UpOutline,
            contentDescription = if (up) "Upvote" else "Downvote",
            tint = tint,
            modifier = Modifier
                .size(size)
                .graphicsLayer {
                    scaleX = scale.value
                    scaleY = scale.value
                    rotationZ = if (up) 0f else 180f
                },
        )
    }
}

@Composable
fun SaveButton(name: String, original: Boolean, actions: PostActions, compact: Boolean = false) {
    val mark by actions.mark(name)
    val saved = mark.savedOr(original)
    val p = Up.palette
    val haptics = rememberHaptics()
    val tint by animateColorAsState(if (saved) p.saved else p.inkMuted, Motion.quick(), label = "saveTint")
    var taps by remember { mutableIntStateOf(0) }
    val scale = remember { Animatable(1f) }
    LaunchedEffect(taps) {
        if (taps > 0) {
            scale.animateTo(if (saved) 1.3f else 0.85f, tween(70))
            scale.animateTo(1f, Motion.pop())
        }
    }
    ActionIcon(
        icon = if (saved) Icons.Rounded.Bookmark else Icons.Rounded.BookmarkBorder,
        label = if (saved) "Unsave" else "Save",
        tint = tint,
        compact = compact,
        iconScale = { scale.value },
    ) {
        taps++
        if (saved) haptics.off() else haptics.on()
        actions.save(name, !saved)
    }
}

@Composable
fun CommentsChip(count: Int, onClick: () -> Unit) {
    val p = Up.palette
    Row(
        Modifier.clip(Shapes.pill).background(p.sunken).clickable(onClickLabel = "Open comments", onClick = onClick)
            .padding(start = 12.dp, end = 14.dp).height(38.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.ChatBubbleOutline, contentDescription = null, tint = p.inkMuted, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(Format.count(count), style = MaterialTheme.typography.labelLarge, color = p.ink)
    }
}

@Composable
fun ShareButton(onClick: () -> Unit) {
    ActionIcon(Icons.Rounded.IosShare, "Share", Up.palette.inkMuted, onClick = onClick)
}

@Composable
fun ActionIcon(
    icon: ImageVector,
    label: String,
    tint: Color,
    compact: Boolean = false,
    // A lambda, read while drawing, so a pop animation skips recomposition.
    iconScale: () -> Float = { 1f },
    onClick: () -> Unit,
) {
    Box(
        Modifier
            .size(if (compact) 34.dp else 42.dp)
            .clip(Shapes.pill)
            .clickable(onClickLabel = label, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            icon,
            contentDescription = label,
            tint = tint,
            modifier = Modifier
                .size(if (compact) 18.dp else 22.dp)
                .graphicsLayer {
                    scaleX = iconScale()
                    scaleY = iconScale()
                },
        )
    }
}
