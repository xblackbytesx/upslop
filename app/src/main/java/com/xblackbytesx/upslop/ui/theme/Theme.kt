// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

enum class ThemeMode { SYSTEM, LIGHT, DARK }

val LocalPalette = staticCompositionLocalOf { LightPalette }

object Up {
    val palette: Palette @Composable get() = LocalPalette.current
}

object Shapes {
    val card = RoundedCornerShape(20.dp)
    val media = RoundedCornerShape(14.dp)
    val pill = RoundedCornerShape(50)
    val sheet = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    val chip = RoundedCornerShape(12.dp)
}

@Composable
fun UpSlopTheme(mode: ThemeMode = ThemeMode.SYSTEM, trueBlack: Boolean = false, content: @Composable () -> Unit) {
    val dark = when (mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    // True black applies whenever the theme is dark, also when it follows the phone.
    val p = when {
        !dark -> LightPalette
        trueBlack -> BlackPalette
        else -> DarkPalette
    }
    val base = if (dark) darkColorScheme() else lightColorScheme()
    val scheme = base.copy(
        primary = p.brand, onPrimary = p.onBrand, primaryContainer = p.upSoft, onPrimaryContainer = p.ink,
        secondary = p.down, onSecondary = Color.White, secondaryContainer = p.downSoft, onSecondaryContainer = p.ink,
        background = p.background, onBackground = p.ink, surface = p.card, onSurface = p.ink,
        surfaceVariant = p.sunken, onSurfaceVariant = p.inkMuted,
        surfaceContainerLowest = p.sunken, surfaceContainerLow = p.card, surfaceContainer = p.raised,
        surfaceContainerHigh = p.raised, surfaceContainerHighest = p.raised,
        surfaceBright = p.raised, surfaceDim = p.background,
        outline = p.outline, outlineVariant = p.outline,
        error = p.nsfw, onError = Color.White,
        inverseSurface = p.ink, inverseOnSurface = p.background,
        scrim = Color.Black,
    )
    CompositionLocalProvider(LocalPalette provides p) {
        MaterialTheme(colorScheme = scheme, typography = UpTypography, content = content)
    }
}
