// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/**
 * UpSlop's own colors (decision 15). Content first: the chrome is quiet
 * neutrals so pictures and video carry the color. Orange means "up" and is
 * the brand; periwinkle means "down"; amber means "saved". These meanings
 * never change between themes.
 */
@Immutable
data class Palette(
    val dark: Boolean,
    /** Behind the cards. */
    val background: Color,
    /** The card itself. */
    val card: Color,
    /** A thin edge around cards; only visible where card and background are both black. */
    val cardEdge: Color,
    val raised: Color,
    val sunken: Color,
    val ink: Color,
    val inkMuted: Color,
    val inkFaint: Color,
    val outline: Color,
    val up: Color,
    val upSoft: Color,
    val down: Color,
    val downSoft: Color,
    val saved: Color,
    val brand: Color,
    val onBrand: Color,
    val nsfw: Color,
    val link: Color,
)

val LightPalette = Palette(
    dark = false,
    background = Color(0xFFF4F4F2),
    card = Color(0xFFFFFFFF),
    cardEdge = Color(0x00000000),
    raised = Color(0xFFFFFFFF),
    sunken = Color(0xFFEDEDEA),
    ink = Color(0xFF16171A),
    inkMuted = Color(0xFF5D6068),
    inkFaint = Color(0xFF8E9199),
    outline = Color(0xFFE3E3DF),
    up = Color(0xFFF2541B),
    upSoft = Color(0xFFFFE6DB),
    down = Color(0xFF5865E8),
    downSoft = Color(0xFFE4E6FF),
    saved = Color(0xFFD99A00),
    brand = Color(0xFFFF5A1F),
    onBrand = Color(0xFFFFFFFF),
    nsfw = Color(0xFFD93A5E),
    link = Color(0xFF2F6FDB),
)

val DarkPalette = Palette(
    dark = true,
    background = Color(0xFF0E0F11),
    card = Color(0xFF1A1B1F),
    cardEdge = Color(0x00000000),
    raised = Color(0xFF24262B),
    sunken = Color(0xFF131417),
    ink = Color(0xFFECECEE),
    inkMuted = Color(0xFFA4A7AF),
    inkFaint = Color(0xFF71747C),
    outline = Color(0xFF2A2C31),
    up = Color(0xFFFF6A33),
    upSoft = Color(0xFF3A2016),
    down = Color(0xFF8C96FF),
    downSoft = Color(0xFF22253F),
    saved = Color(0xFFFFC233),
    brand = Color(0xFFFF5A1F),
    onBrand = Color(0xFFFFFFFF),
    nsfw = Color(0xFFFF5C80),
    link = Color(0xFF7FB0FF),
)

/**
 * True black for OLED (decision 15): every surface is #000, so the panel
 * switches those pixels off. Cards are told apart by a hairline edge
 * instead of a lighter fill.
 */
val BlackPalette = DarkPalette.copy(
    background = Color(0xFF000000),
    card = Color(0xFF000000),
    cardEdge = Color(0xFF1F2024),
    raised = Color(0xFF111214),
    sunken = Color(0xFF0A0A0B),
    outline = Color(0xFF1F2024),
    upSoft = Color(0xFF2A140B),
    downSoft = Color(0xFF15172B),
)
