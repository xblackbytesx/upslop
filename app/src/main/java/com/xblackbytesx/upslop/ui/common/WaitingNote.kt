// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.ui.common

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xblackbytesx.upslop.AppGraph
import com.xblackbytesx.upslop.reddit.Waiting
import com.xblackbytesx.upslop.ui.theme.Up
import kotlinx.coroutines.delay

/**
 * One line under a spinner that says what the wait is (decision 30): a
 * retry and its count, the rate limit's countdown, or, after a while with
 * neither, that Reddit is simply slow. Nothing for a normal quick load.
 */
@Composable
fun WaitingNote(graph: AppGraph, modifier: Modifier = Modifier) {
    val waiting by graph.client.waiting.collectAsStateWithLifecycle()
    val started = remember { System.currentTimeMillis() }
    var now by remember { mutableLongStateOf(started) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1_000)
            now = System.currentTimeMillis()
        }
    }
    val text = waitingText(waiting, now, now - started)
    AnimatedVisibility(text != null, modifier = modifier, enter = fadeIn(), exit = fadeOut()) {
        Text(
            text.orEmpty(),
            style = MaterialTheme.typography.bodySmall,
            color = Up.palette.inkMuted,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 12.dp),
        )
    }
}

/** The words for [waiting] at [now], [elapsed] after the spinner appeared; null to say nothing. */
fun waitingText(waiting: Waiting?, now: Long, elapsed: Long): String? = when (waiting) {
    is Waiting.Retrying -> "${waiting.reason}. Trying again (${waiting.attempt} of ${waiting.of})…"
    is Waiting.RateLimit -> {
        val seconds = ((waiting.until - now + 999) / 1000).coerceAtLeast(1)
        "Waiting for Reddit's request limit, ${seconds}s…"
    }
    null -> if (elapsed >= SLOW_MS) "Still waiting for Reddit…" else null
}

/** After this long without an answer the spinner says so. */
const val SLOW_MS = 6_000L
