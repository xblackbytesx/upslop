// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.ui.common

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/**
 * UpSlop's own vote arrow: the chunky rounded arrow of the app icon,
 * outlined when you have not voted, filled when you have. Down is the
 * same arrow turned around, so the pair always matches.
 */
object UpIcons {
    private const val ARROW =
        "M12,3.2 C12.5,3.2 13,3.4 13.3,3.8 L20,11.2 C20.8,12.1 20.2,13.5 19,13.5 L15.6,13.5 L15.6,19 " +
            "C15.6,20.1 14.7,21 13.6,21 L10.4,21 C9.3,21 8.4,20.1 8.4,19 L8.4,13.5 L5,13.5 " +
            "C3.8,13.5 3.2,12.1 4,11.2 L10.7,3.8 C11,3.4 11.5,3.2 12,3.2 Z"

    private fun arrow(filled: Boolean) = ImageVector.Builder(
        name = if (filled) "UpFilled" else "UpOutline",
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    ).addPath(
        pathData = PathParser().parsePathString(ARROW).toNodes(),
        fill = if (filled) SolidColor(Color.Black) else null,
        stroke = if (filled) null else SolidColor(Color.Black),
        strokeLineWidth = if (filled) 0f else 1.8f,
        strokeLineJoin = StrokeJoin.Round,
    ).build()

    val UpOutline: ImageVector by lazy { arrow(false) }
    val UpFilled: ImageVector by lazy { arrow(true) }
}
