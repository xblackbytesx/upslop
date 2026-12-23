// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.ui.feed

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xblackbytesx.upslop.AppGraph
import com.xblackbytesx.upslop.reddit.RedditException
import com.xblackbytesx.upslop.reddit.Subreddit
import com.xblackbytesx.upslop.ui.theme.Shapes
import com.xblackbytesx.upslop.ui.theme.Up
import com.xblackbytesx.upslop.ui.theme.rememberHaptics
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

/**
 * Join or leave a subreddit, follow or unfollow a person ([name]
 * "u_<user>"), on Reddit (decision 36). [about] gives what the list keeps
 * about it, asked only when joining something the list doesn't know.
 * Leaving doesn't ask: joining again is one tap.
 */
@Composable
fun JoinButton(
    graph: AppGraph,
    name: String,
    modifier: Modifier = Modifier,
    about: (suspend () -> Subreddit)? = null,
    onError: (String) -> Unit = {},
) {
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()
    val snapshot by graph.following.snapshot.collectAsStateWithLifecycle()
    var busy by remember { mutableStateOf(false) }
    // With the front page as home the list may never have been fetched: the button needs it to know.
    LaunchedEffect(Unit) { runCatching { graph.following.ensure() } }
    val known = snapshot.subreddits.firstOrNull { it.name.equals(name, ignoreCase = true) }
    val joined = known != null
    val person = name.startsWith("u_")
    val label = when {
        person && joined -> "Following"
        person -> "Follow"
        joined -> "Joined"
        else -> "Join"
    }
    val action = when {
        person && joined -> "Unfollow u/${name.removePrefix("u_")}"
        person -> "Follow u/${name.removePrefix("u_")}"
        joined -> "Leave r/$name"
        else -> "Join r/$name"
    }
    val onClick: () -> Unit = {
        if (!busy) {
            haptics.tick()
            busy = true
            val session = graph.session
            scope.launch {
                try {
                    // On the account's scope: leaving the screen doesn't cut the request off.
                    session.scope.async {
                        val sub = known ?: about?.invoke() ?: session.api.subreddit(name)
                        session.following.subscribe(sub, !joined)
                    }.await()
                    haptics.confirm()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    haptics.reject()
                    onError((e as? RedditException)?.message ?: "Couldn't reach Reddit.")
                } finally {
                    busy = false
                }
            }
        }
    }
    val padding = PaddingValues(horizontal = 14.dp, vertical = 0.dp)
    val m = modifier.semantics { contentDescription = action }
    val content: @Composable () -> Unit = {
        if (busy) {
            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = if (joined) Up.palette.brand else Up.palette.onBrand)
        } else {
            Text(label)
        }
    }
    if (joined) {
        OutlinedButton(
            onClick = onClick, modifier = m, shape = Shapes.pill, contentPadding = padding,
            border = BorderStroke(1.dp, Up.palette.outline),
            colors = ButtonDefaults.outlinedButtonColors(contentColor = Up.palette.inkMuted),
        ) { content() }
    } else {
        Button(
            onClick = onClick, modifier = m, shape = Shapes.pill, contentPadding = padding,
            colors = ButtonDefaults.buttonColors(containerColor = Up.palette.brand, contentColor = Up.palette.onBrand),
        ) { content() }
    }
}
