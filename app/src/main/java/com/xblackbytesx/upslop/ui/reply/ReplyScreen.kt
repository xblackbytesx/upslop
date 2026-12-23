// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.ui.reply

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.xblackbytesx.upslop.AppGraph
import com.xblackbytesx.upslop.reddit.RedditException
import com.xblackbytesx.upslop.reddit.SignInRequired
import com.xblackbytesx.upslop.ui.LocalNav
import com.xblackbytesx.upslop.ui.ReplyKey
import com.xblackbytesx.upslop.ui.common.Segments
import com.xblackbytesx.upslop.ui.common.TopBarInsets
import com.xblackbytesx.upslop.ui.markdown.Markdown
import com.xblackbytesx.upslop.ui.markdown.MarkdownParser
import com.xblackbytesx.upslop.ui.theme.Shapes
import com.xblackbytesx.upslop.ui.theme.Up
import com.xblackbytesx.upslop.ui.theme.rememberHaptics
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.launch

/** Reddit's limit for a comment or message, in characters. */
const val REPLY_MAX = 10_000

private enum class Mode(val label: String) { WRITE("Write"), PREVIEW("Preview") }

/**
 * Writing a reply to a post, comment or message (decision 34): what you
 * answer on top, your text in Markdown with a preview, Send in the top
 * bar. Leaving keeps the draft; Reddit's refusal is shown as it says it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReplyScreen(graph: AppGraph, key: ReplyKey) {
    val nav = LocalNav.current
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    // An edit (decision 35) starts from your comment's text, or from where you left its draft.
    val session = remember { graph.session }
    val draftKey = if (key.edit) session.replies.editKey(key.parent) else key.parent
    val text = rememberTextFieldState(session.replies.draft(draftKey).ifEmpty { if (key.edit) key.body else "" })
    var mode by rememberSaveable { mutableStateOf(Mode.WRITE) }
    var sending by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    LaunchedEffect(mode) { if (mode == Mode.WRITE) focus.requestFocus() }
    // The draft follows your typing, so leaving (or the app being closed in the background) loses nothing.
    LaunchedEffect(text) {
        snapshotFlow { text.text.toString() }.collect { session.replies.keep(draftKey, if (key.edit && it == key.body) "" else it) }
    }

    val body = text.text.toString().trim()
    val canSend = body.isNotEmpty() && body.length <= REPLY_MAX && !sending && !(key.edit && body == key.body.trim())
    fun send() {
        if (!canSend) return
        sending = true
        scope.launch {
            try {
                // On the account's scope: leaving mid-send must not cut off a request Reddit may already have.
                session.scope.async {
                    if (key.edit) session.replies.edit(key.parent, body, key.op) else session.replies.send(key.parent, body, key.op)
                }.await()
                haptics.confirm()
                nav.back()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                sending = false
                haptics.reject()
                snackbar.showSnackbar(message(e))
            }
        }
    }

    Scaffold(
        containerColor = Up.palette.background,
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                windowInsets = TopBarInsets,
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Up.palette.background),
                navigationIcon = { IconButton(onClick = { nav.back() }) { Icon(Icons.Rounded.Close, "Close, keep the draft") } },
                title = {
                    Column {
                        Text(if (key.edit) "Edit comment" else "Reply", style = MaterialTheme.typography.titleLarge, color = Up.palette.ink)
                        key.to?.let { Text("to $it", style = MaterialTheme.typography.labelMedium, color = Up.palette.inkFaint) }
                    }
                },
                actions = {
                    Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                        if (sending) {
                            CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = Up.palette.brand)
                        } else {
                            IconButton(onClick = ::send, enabled = canSend) {
                                Icon(Icons.AutoMirrored.Rounded.Send, if (key.edit) "Save" else "Send", tint = if (canSend) Up.palette.brand else Up.palette.inkFaint)
                            }
                        }
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(top = padding.calculateTopPadding()).imePadding().navigationBarsPadding()) {
            if (key.quote.isNotBlank()) {
                Row(Modifier.padding(horizontal = 16.dp).padding(bottom = 10.dp).height(IntrinsicSize.Min)) {
                    Box(Modifier.width(3.dp).fillMaxHeight().clip(Shapes.pill).background(Up.palette.outline))
                    Spacer(Modifier.width(10.dp))
                    Text(
                        key.quote,
                        style = MaterialTheme.typography.bodyMedium,
                        color = Up.palette.inkMuted,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Segments(Mode.entries, mode, { it.label }, Modifier.padding(horizontal = 12.dp)) {
                haptics.tick()
                mode = it
            }
            Spacer(Modifier.height(8.dp))
            Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp)) {
                if (mode == Mode.WRITE) {
                    OutlinedTextField(
                        state = text,
                        modifier = Modifier.fillMaxSize().focusRequester(focus),
                        enabled = !sending,
                        placeholder = { Text("Your reply") },
                        shape = Shapes.card,
                        colors = OutlinedTextFieldDefaults.colors(
                            unfocusedBorderColor = Up.palette.outline,
                            focusedBorderColor = Up.palette.brand,
                        ),
                    )
                } else {
                    val blocks = remember(body) { MarkdownParser.parse(body) }
                    Column(Modifier.fillMaxHeight().verticalScroll(rememberScrollState()).padding(4.dp)) {
                        if (blocks.isEmpty()) {
                            Text("Nothing to preview yet.", style = MaterialTheme.typography.bodyMedium, color = Up.palette.inkFaint)
                        } else {
                            Markdown(blocks, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            }
            Text(
                if (body.length > REPLY_MAX - 1000) "${body.length} of $REPLY_MAX characters" else "Markdown works: **bold**, *italic*, > quote, [link](https://…)",
                style = MaterialTheme.typography.labelMedium,
                color = if (body.length > REPLY_MAX) Up.palette.down else Up.palette.inkFaint,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
    }
}

private fun message(e: Exception): String = when (e) {
    is SignInRequired -> "Signed out. Sign in again to reply."
    is RedditException -> (e.message ?: "Reddit refused the reply.").replaceFirstChar { it.uppercase() }
    else -> "Couldn't send the reply (${e.javaClass.simpleName})."
}
