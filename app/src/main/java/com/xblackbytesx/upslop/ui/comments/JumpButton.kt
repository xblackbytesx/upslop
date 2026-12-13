// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.ui.comments

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardDoubleArrowDown
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.xblackbytesx.upslop.ui.theme.Motion
import com.xblackbytesx.upslop.ui.theme.Shapes
import com.xblackbytesx.upslop.ui.theme.Up
import com.xblackbytesx.upslop.ui.theme.rememberHaptics
import kotlin.math.roundToInt
import kotlinx.coroutines.launch

private val Size = 52.dp
private val Margin = 16.dp

/**
 * The next-thread button (decision 23). Tap scrolls to the next top-level
 * comment, a long press to the one before. Drag it anywhere: it stays
 * where you let go, on every post, as a fraction of the free area so it
 * keeps its corner when the phone turns. Starts bottom right.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun JumpButton(x: Float, y: Float, onMoved: (Float, Float) -> Unit, list: LazyListState, firstRow: Int, rows: List<CommentRow>) {
    val p = Up.palette
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    val bottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val margin = with(density) { Margin.toPx() }
        val size = with(density) { Size.toPx() }
        val freeW = (constraints.maxWidth - size - 2 * margin).coerceAtLeast(0f)
        val freeH = (constraints.maxHeight - size - 2 * margin - with(density) { bottomInset.toPx() }).coerceAtLeast(0f)
        // While dragging, the finger's position; otherwise where the settings put it.
        var dragging by remember { mutableStateOf<Offset?>(null) }
        val resting = Offset(x.coerceIn(0f, 1f) * freeW, y.coerceIn(0f, 1f) * freeH)
        val at = dragging ?: resting
        val start by rememberUpdatedState(resting)
        val moved by rememberUpdatedState(onMoved)
        val lift = remember { Animatable(1f) }

        fun jump(forward: Boolean) {
            val target = if (forward) nextThread(list, firstRow, rows) else previousThread(list, firstRow, rows)
            if (target == null) {
                haptics.reject()
            } else {
                haptics.tick()
                scope.launch { list.animateScrollToItem(target) }
            }
        }

        Box(
            Modifier
                .offset { IntOffset((margin + at.x).roundToInt(), (margin + at.y).roundToInt()) }
                .size(Size)
                .scale(lift.value)
                .shadow(6.dp, Shapes.pill)
                .background(p.raised, Shapes.pill)
                .pointerInput(freeW, freeH) {
                    detectDragGestures(
                        onDragStart = {
                            haptics.threshold()
                            dragging = start
                            scope.launch { lift.animateTo(1.12f, Motion.pop()) }
                        },
                        onDragEnd = {
                            dragging?.let { o -> moved(if (freeW > 0f) o.x / freeW else 1f, if (freeH > 0f) o.y / freeH else 1f) }
                            dragging = null
                            scope.launch { lift.animateTo(1f, Motion.pop()) }
                        },
                        onDragCancel = {
                            dragging = null
                            scope.launch { lift.animateTo(1f, Motion.pop()) }
                        },
                    ) { change, delta ->
                        change.consume()
                        val o = (dragging ?: Offset.Zero) + delta
                        dragging = Offset(o.x.coerceIn(0f, freeW), o.y.coerceIn(0f, freeH))
                    }
                }
                .combinedClickable(
                    role = Role.Button,
                    onClickLabel = "Next thread",
                    onLongClickLabel = "Previous thread",
                    onLongClick = { jump(forward = false) },
                    onClick = { jump(forward = true) },
                ),
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Rounded.KeyboardDoubleArrowDown, contentDescription = "Next thread", tint = p.ink)
        }
    }
}

/** The list index of the first top-level row below the one at the top of the screen. */
internal fun nextThread(list: LazyListState, firstRow: Int, rows: List<CommentRow>): Int? {
    val top = list.firstVisibleItemIndex
    val i = rows.indices.firstOrNull { it + firstRow > top && rows[it].depth == 0 } ?: return null
    return i + firstRow
}

/**
 * The thread before: the start of the one you are in when you have
 * scrolled into it, else the one above.
 */
internal fun previousThread(list: LazyListState, firstRow: Int, rows: List<CommentRow>): Int? {
    val top = list.firstVisibleItemIndex
    val inside = list.firstVisibleItemScrollOffset > 0
    val i = rows.indices.lastOrNull { val idx = it + firstRow; rows[it].depth == 0 && (idx < top || inside && idx == top) }
    return i?.plus(firstRow) ?: if (top > 0) 0 else null
}
