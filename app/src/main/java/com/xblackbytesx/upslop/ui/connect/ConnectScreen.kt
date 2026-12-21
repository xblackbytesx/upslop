// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.ui.connect

import android.content.ClipData
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.text.input.setTextAndPlaceCursorAtEnd
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xblackbytesx.upslop.AppGraph
import com.xblackbytesx.upslop.R
import com.xblackbytesx.upslop.data.AuthState
import com.xblackbytesx.upslop.data.ConfigBackup
import com.xblackbytesx.upslop.data.SignInFlow
import com.xblackbytesx.upslop.reddit.ClientConfig
import com.xblackbytesx.upslop.reddit.OAuth
import com.xblackbytesx.upslop.ui.common.openInBrowser
import com.xblackbytesx.upslop.ui.theme.Motion
import com.xblackbytesx.upslop.ui.theme.Shapes
import com.xblackbytesx.upslop.ui.theme.Up
import com.xblackbytesx.upslop.ui.theme.rememberHaptics
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Bring your own key (decision 2): you create an "installed app" on
 * Reddit, paste its client id here and sign in through your browser.
 * Nothing about the app is baked into UpSlop.
 */
@Composable
fun ConnectScreen(graph: AppGraph) {
    val p = Up.palette
    val context = LocalContext.current
    val clipboard = LocalClipboard.current
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()
    val auth by graph.auth.state.collectAsStateWithLifecycle()
    val step by graph.signIn.step.collectAsStateWithLifecycle()
    val known = (auth as? AuthState.Ready)?.config
    val clientId = rememberTextFieldState(known?.clientId.orEmpty())
    val redirect = rememberTextFieldState(known?.redirectUri ?: OAuth.DEFAULT_REDIRECT)
    var advanced by rememberSaveable { mutableStateOf(known != null && known.redirectUri != OAuth.DEFAULT_REDIRECT) }
    var importNote by rememberSaveable { mutableStateOf<String?>(null) }
    val problem = (auth as? AuthState.Ready)?.problem
    val accounts by graph.auth.accounts.collectAsStateWithLifecycle()

    // An app from an imported config fills the fields.
    LaunchedEffect(known) {
        if (known != null && clientId.text.isEmpty()) {
            clientId.setTextAndPlaceCursorAtEnd(known.clientId)
            redirect.setTextAndPlaceCursorAtEnd(known.redirectUri)
        }
    }

    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val bytes = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openInputStream(uri)?.use { it.readNBytes(ConfigBackup.MAX_BYTES + 1) } }.getOrNull()
            }
            when (val parsed = bytes?.let(ConfigBackup::parse) ?: ConfigBackup.Parsed.Bad("Couldn't read that file.")) {
                is ConfigBackup.Parsed.Bad -> {
                    haptics.reject()
                    importNote = parsed.reason
                }
                is ConfigBackup.Parsed.Ok -> {
                    haptics.confirm()
                    graph.settings.replace(parsed.file.settings)
                    parsed.app?.let {
                        graph.auth.setApp(it)
                        clientId.setTextAndPlaceCursorAtEnd(it.clientId)
                        redirect.setTextAndPlaceCursorAtEnd(it.redirectUri)
                    }
                    importNote = if (parsed.app != null) "Settings and your app's client id are in. Connect to sign in." else "Settings imported."
                }
            }
        }
    }

    val id = clientId.text.toString().trim()
    val uri = redirect.text.toString().trim()
    val idOk = ClientConfig.isValidClientId(id)
    val uriOk = ClientConfig.isValidRedirect(uri)
    val busy = step is SignInFlow.Step.Finishing

    Column(
        Modifier
            .fillMaxSize()
            .background(p.background)
            .verticalScroll(rememberScrollState())
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .imePadding()
            .padding(horizontal = 24.dp, vertical = 16.dp),
    ) {
        Spacer(Modifier.height(24.dp))
        Box(Modifier.size(64.dp).clip(Shapes.card).background(p.brand), contentAlignment = Alignment.Center) {
            Image(painterResource(R.drawable.ic_launcher_foreground), null, modifier = Modifier.size(96.dp).graphicsLayer { scaleX = 1.1f; scaleY = 1.1f })
        }
        Spacer(Modifier.height(20.dp))
        Text("UpSlop", style = MaterialTheme.typography.displaySmall, color = p.ink)
        Spacer(Modifier.height(6.dp))
        Text(
            "Reddit with your own key: your subscriptions, no ads, no tracking, no suggestions.",
            style = MaterialTheme.typography.bodyLarge,
            color = p.inkMuted,
        )
        Spacer(Modifier.height(28.dp))

        StepCard(1, "Open your Reddit apps", "Signed in to Reddit in your browser, go to reddit.com/prefs/apps.") {
            TextButton(onClick = { openInBrowser(context, "https://www.reddit.com/prefs/apps") }) {
                Text("Open reddit.com/prefs/apps")
                Spacer(Modifier.width(6.dp))
                Icon(Icons.AutoMirrored.Rounded.OpenInNew, null, Modifier.size(16.dp))
            }
        }
        StepCard(2, "Create an installed app", "Choose \"installed app\", give it any name, and use this redirect uri:") {
            Row(
                Modifier.fillMaxWidth().clip(Shapes.chip).background(p.sunken)
                    .clickable(onClickLabel = "Copy") {
                        haptics.confirm()
                        scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("redirect uri", uri.ifBlank { OAuth.DEFAULT_REDIRECT }))) }
                    }
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(uri.ifBlank { OAuth.DEFAULT_REDIRECT }, fontFamily = FontFamily.Monospace, color = p.ink, modifier = Modifier.weight(1f))
                Icon(Icons.Rounded.ContentCopy, "Copy", tint = p.inkMuted, modifier = Modifier.size(18.dp))
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "Already have an app, like one baked into a custom Infinity build? Edit its redirect uri to the one above, or set its own below if it starts with upslop://.",
                style = MaterialTheme.typography.bodySmall,
                color = p.inkFaint,
            )
        }
        StepCard(3, "Paste the client id", "The code under your app's name, next to the app icon.") {
            OutlinedTextField(
                state = clientId,
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Client id") },
                lineLimits = TextFieldLineLimits.SingleLine,
                isError = id.isNotEmpty() && !idOk,
                supportingText = if (id.isNotEmpty() && !idOk) {
                    { Text("A client id is 10 to 40 letters, digits, - or _.") }
                } else null,
                shape = Shapes.chip,
                colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = p.brand, unfocusedBorderColor = p.outline),
            )
            Row(
                Modifier.clip(Shapes.pill).clickable { advanced = !advanced }.padding(vertical = 8.dp, horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Different redirect uri", style = MaterialTheme.typography.labelLarge, color = p.inkMuted)
                Icon(Icons.Rounded.ExpandMore, null, tint = p.inkMuted, modifier = Modifier.graphicsLayer { rotationZ = if (advanced) 180f else 0f })
            }
            AnimatedVisibility(advanced, enter = expandVertically(Motion.settle()) + fadeIn(), exit = shrinkVertically(Motion.settle()) + fadeOut()) {
                OutlinedTextField(
                    state = redirect,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Redirect uri") },
                    lineLimits = TextFieldLineLimits.SingleLine,
                    isError = !uriOk,
                    supportingText = { Text(if (uriOk) "Must match your app on Reddit exactly." else "Must start with upslop://") },
                    shape = Shapes.chip,
                    colors = OutlinedTextFieldDefaults.colors(focusedBorderColor = p.brand, unfocusedBorderColor = p.outline),
                )
            }
        }

        // Another account still signed in on this phone (decision 38): one tap back to it.
        val others = accounts.filter { it.signedIn && !it.active }
        if (others.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            for (a in others) {
                OutlinedButton(
                    onClick = {
                        haptics.confirm()
                        graph.signIn.dismissError()
                        graph.switchTo(a.id)
                    },
                    modifier = Modifier.fillMaxWidth(),
                    shape = Shapes.pill,
                ) { Text("Use u/${a.username} instead") }
            }
        }

        val message = (step as? SignInFlow.Step.Failed)?.message ?: problem ?: importNote
        AnimatedVisibility(message != null) {
            Text(
                message.orEmpty(),
                style = MaterialTheme.typography.bodyMedium,
                color = if (step is SignInFlow.Step.Failed || problem != null) p.nsfw else p.inkMuted,
                modifier = Modifier.padding(vertical = 8.dp),
            )
        }

        Spacer(Modifier.height(12.dp))
        Button(
            onClick = {
                haptics.confirm()
                importNote = null
                graph.signIn.dismissError()
                val url = graph.signIn.start(ClientConfig(id, uri))
                openInBrowser(context, url)
            },
            enabled = idOk && uriOk && !busy,
            modifier = Modifier.fillMaxWidth().height(54.dp),
            shape = Shapes.pill,
            colors = ButtonDefaults.buttonColors(containerColor = p.brand, contentColor = p.onBrand),
        ) {
            if (busy) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = p.onBrand)
                Spacer(Modifier.width(10.dp))
                Text("Signing in…")
            } else {
                Text(if (step is SignInFlow.Step.InBrowser) "Open Reddit again" else "Connect with Reddit", style = MaterialTheme.typography.labelLarge)
            }
        }
        Spacer(Modifier.height(4.dp))
        TextButton(onClick = { importer.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }, modifier = Modifier.align(Alignment.CenterHorizontally)) {
            Text("Import a config backup")
        }
        Spacer(Modifier.height(16.dp))
        Text(
            "UpSlop talks only to Reddit and the hosts of the pictures and videos you open. Your sign-in stays on this phone, sealed by its keystore. Since late 2025 Reddit reviews new API apps before they work; an app you already have keeps working.",
            style = MaterialTheme.typography.bodySmall,
            color = p.inkFaint,
        )
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun StepCard(n: Int, title: String, body: String, content: @Composable () -> Unit) {
    val p = Up.palette
    Row(Modifier.fillMaxWidth().padding(bottom = 18.dp)) {
        Box(Modifier.size(28.dp).clip(Shapes.pill).background(p.upSoft), contentAlignment = Alignment.Center) {
            Text("$n", style = MaterialTheme.typography.labelLarge, color = p.up)
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = p.ink)
            Text(body, style = MaterialTheme.typography.bodyMedium, color = p.inkMuted)
            Spacer(Modifier.height(4.dp))
            content()
        }
    }
}
