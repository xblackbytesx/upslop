// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.ui.theme

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntOffset

/**
 * Motion (decision 17): springs everywhere, interruptible, following the
 * finger. Layout moves without bounce; only a tap's own feedback (a vote
 * arrow, the save mark) may overshoot a little, because that is the
 * moment you want to feel.
 */
object Motion {
    fun <T> settle(): FiniteAnimationSpec<T> = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 420f)
    fun <T> quick(): FiniteAnimationSpec<T> = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = Spring.StiffnessMediumLow)
    /** A tap's own reward: a small overshoot that settles fast. */
    fun <T> pop(): FiniteAnimationSpec<T> = spring(dampingRatio = 0.45f, stiffness = 700f)
    val slide: FiniteAnimationSpec<IntOffset> = spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 520f)
}

/**
 * Haptics with meaning (decision 17), one vocabulary for the whole app.
 * Off in Settings means off everywhere.
 */
class Haptics(private val enabled: Boolean, private val feedback: HapticFeedback) {
    /** Something turned on: an upvote, a save. */
    fun on() = play(HapticFeedbackType.ToggleOn)
    /** Something turned off: a vote or save taken back. */
    fun off() = play(HapticFeedbackType.ToggleOff)
    /** A choice in a list of options: sort, time range, feed. */
    fun tick() = play(HapticFeedbackType.SegmentTick)
    /** A drag crossed the point where letting go acts: dismiss, refresh. */
    fun threshold() = play(HapticFeedbackType.GestureThresholdActivate)
    fun confirm() = play(HapticFeedbackType.Confirm)
    fun reject() = play(HapticFeedbackType.Reject)

    private fun play(type: HapticFeedbackType) {
        if (enabled) feedback.performHapticFeedback(type)
    }
}

val LocalHapticsEnabled = staticCompositionLocalOf { true }

@Composable
fun rememberHaptics(): Haptics {
    val feedback = LocalHapticFeedback.current
    val enabled = LocalHapticsEnabled.current
    return remember(feedback, enabled) { Haptics(enabled, feedback) }
}
