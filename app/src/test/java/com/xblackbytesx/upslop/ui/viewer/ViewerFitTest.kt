// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.ui.viewer

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.compose.modifiers.resizeWithContentScale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Decision 31 on a 360 x 800 screen: fit shows the whole frame of any
 * shape, fill covers the screen. The same modifiers VideoPage uses.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [37], application = android.app.Application::class, qualifiers = "w360dp-h800dp-mdpi")
@UnstableApi
class ViewerFitTest {
    @get:Rule val rule = createComposeRule()

    /** Video shapes from very tall to wide, in dp as the decoder reports them. */
    private val videos = listOf(Size(400f, 1000f), Size(1080f, 2400f), Size(1080f, 1920f), Size(1080f, 1350f), Size(1080f, 1080f), Size(1920f, 1080f))

    private fun measure(fill: Boolean): Map<Size, IntSize> {
        val sizes = HashMap<Size, IntSize>()
        rule.setContent {
            Box {
                for (v in videos) {
                    Box(Modifier.size(360.dp, 800.dp), contentAlignment = Alignment.Center) {
                        Box(
                            (if (fill) Modifier.fillMaxSize() else Modifier.fillMaxWidth().aspectRatioSafe(v.width / v.height)).clipToBounds(),
                            contentAlignment = Alignment.Center,
                        ) {
                            // What the surface itself is given; the outer node's size is clamped to the box.
                            Box(Modifier.resizeWithContentScale(if (fill) ContentScale.Crop else ContentScale.Fit, v).onSizeChanged { sizes[v] = it }.fillMaxSize())
                        }
                    }
                }
            }
        }
        rule.waitForIdle()
        return sizes
    }

    @Test fun `fit shows the whole frame and touches two edges`() {
        for ((v, s) in measure(fill = false)) {
            assertTrue("$v -> $s", s.width <= 360 && s.height <= 800)
            assertTrue("$v -> $s", s.width == 360 || s.height == 800)
            assertEquals("$v -> $s keeps its shape", v.width / v.height, s.width.toFloat() / s.height, 0.02f)
        }
    }

    @Test fun `fill covers the whole screen`() {
        for ((v, s) in measure(fill = true)) {
            assertTrue("$v -> $s", s.width >= 360 && s.height >= 800)
            assertEquals("$v -> $s keeps its shape", v.width / v.height, s.width.toFloat() / s.height, 0.02f)
        }
    }
}
