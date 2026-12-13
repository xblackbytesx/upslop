// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.ui.viewer

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.IntSize
import kotlin.math.abs
import kotlin.math.max
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Pinch, pan and double-tap zoom for one picture (decision 17). At 1x it
 * leaves one-finger drags alone, so the pager swipes and the viewer's
 * pull-down dismiss work; zoomed in, one finger pans until the picture's
 * edge, then hands a sideways drag back to the pager.
 */
@Stable
class ZoomState(private val scope: CoroutineScope) {
    var scale by mutableFloatStateOf(1f)
        private set
    var offset by mutableStateOf(Offset.Zero)
        private set
    var size = IntSize.Zero
    private var anim: Job? = null

    val zoomed: Boolean get() = scale > 1.01f

    fun reset() = animateTo(1f, Offset.Zero)

    fun toggle(at: Offset) {
        if (zoomed) {
            reset()
        } else {
            val target = 2.5f
            val center = Offset(size.width / 2f, size.height / 2f)
            animateTo(target, clamp((center - at) * (target - 1f), target))
        }
    }

    internal fun snap(newScale: Float, newOffset: Offset) {
        // Never let a NaN in: a layer moved by NaN draws nothing, and the
        // picture turned black until the viewer was closed.
        if (!newScale.isFinite() || !newOffset.x.isFinite() || !newOffset.y.isFinite()) return
        anim?.cancel()
        scale = newScale
        offset = newOffset
    }

    private fun animateTo(targetScale: Float, targetOffset: Offset) {
        anim?.cancel()
        val fromScale = scale
        val fromOffset = offset
        anim = scope.launch {
            animate(0f, 1f, animationSpec = spring(Spring.DampingRatioNoBouncy, 500f)) { t, _ ->
                scale = fromScale + (targetScale - fromScale) * t
                offset = fromOffset + (targetOffset - fromOffset) * t
            }
        }
    }

    fun clamp(o: Offset, s: Float = scale): Offset {
        val maxX = max(0f, size.width * (s - 1f) / 2f)
        val maxY = max(0f, size.height * (s - 1f) / 2f)
        return Offset(o.x.coerceIn(-maxX, maxX), o.y.coerceIn(-maxY, maxY))
    }
}

@Composable
fun rememberZoomState(): ZoomState {
    val scope = rememberCoroutineScope()
    return remember { ZoomState(scope) }
}

fun Modifier.zoomable(state: ZoomState, onTap: () -> Unit): Modifier = this
    .onSizeChanged { state.size = it }
    .pointerInput(state) {
        detectTapGestures(onDoubleTap = { state.toggle(it) }, onTap = { onTap() })
    }
    .pointerInput(state) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            do {
                val event = awaitPointerEvent()
                val fingers = event.changes.count { it.pressed }
                // The event that lifts the last finger (or puts one down) has
                // no finger that was down before and still is: no centroid,
                // so nothing to zoom or pan by. Using it gave a NaN offset.
                val centroid = event.calculateCentroid(useCurrent = true)
                if ((fingers >= 2 || state.zoomed) && centroid.isSpecified) {
                    val zoom = event.calculateZoom()
                    val pan = event.calculatePan()
                    val newScale = (state.scale * zoom).coerceIn(1f, 6f)
                    val center = Offset(state.size.width / 2f, state.size.height / 2f)
                    // Zoom around the fingers, not the middle.
                    val zoomShift = (centroid - center - state.offset) * (1 - newScale / state.scale)
                    val wanted = state.offset + pan + zoomShift
                    val clamped = state.clamp(wanted, newScale)
                    val atEdge = fingers < 2 && abs(wanted.x - clamped.x) > 0.5f && abs(pan.x) > abs(pan.y)
                    if (!atEdge) {
                        state.snap(newScale, clamped)
                        event.changes.forEach { if (it.positionChanged()) it.consume() }
                    }
                }
            } while (event.changes.any { it.pressed })
            if (state.scale < 1.01f && state.offset != Offset.Zero) state.reset()
        }
    }
    .graphicsLayer {
        scaleX = state.scale
        scaleY = state.scale
        translationX = state.offset.x
        translationY = state.offset.y
    }
