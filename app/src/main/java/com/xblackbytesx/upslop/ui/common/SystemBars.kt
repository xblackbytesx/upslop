// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.ui.common

import android.view.Window
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.runtime.Composable
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat

/**
 * Which system bars show (decision 26). Full screen hides the status bar
 * and keeps the navigation bar, so gestures and the home handle stay;
 * [immersive] (the viewer with its controls hidden) hides both. A swipe
 * from the edge shows hidden bars for a moment.
 */
fun Window.applySystemBars(fullScreen: Boolean, immersive: Boolean = false) {
    val controller = WindowCompat.getInsetsController(this, decorView)
    controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    when {
        immersive -> controller.hide(WindowInsetsCompat.Type.systemBars())
        fullScreen -> {
            controller.show(WindowInsetsCompat.Type.navigationBars())
            controller.hide(WindowInsetsCompat.Type.statusBars())
        }
        else -> controller.show(WindowInsetsCompat.Type.systemBars())
    }
}

/**
 * Room for a top bar: the status bar when it shows, and always the camera
 * cutout, which stays when the status bar is hidden (decision 26).
 */
val TopBarInsets: WindowInsets
    @Composable get() = WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)
