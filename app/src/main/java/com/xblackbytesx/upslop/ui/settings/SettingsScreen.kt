// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.ui.settings

import android.Manifest
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xblackbytesx.upslop.AppGraph
import com.xblackbytesx.upslop.BuildConfig
import com.xblackbytesx.upslop.Legal
import com.xblackbytesx.upslop.data.AccountInfo
import com.xblackbytesx.upslop.data.AuthState
import com.xblackbytesx.upslop.data.Autoplay
import com.xblackbytesx.upslop.data.CardMediaShape
import com.xblackbytesx.upslop.data.ConfigBackup
import com.xblackbytesx.upslop.data.HomeSource
import com.xblackbytesx.upslop.data.NsfwMode
import com.xblackbytesx.upslop.data.Settings
import com.xblackbytesx.upslop.notify.SystemInboxNotifier
import com.xblackbytesx.upslop.ui.LicensesKey
import com.xblackbytesx.upslop.ui.LocalNav
import com.xblackbytesx.upslop.ui.common.Format
import com.xblackbytesx.upslop.ui.common.Segments
import com.xblackbytesx.upslop.ui.common.TopBarInsets
import com.xblackbytesx.upslop.ui.common.addAccount
import com.xblackbytesx.upslop.ui.common.openInBrowser
import com.xblackbytesx.upslop.ui.theme.Shapes
import com.xblackbytesx.upslop.ui.theme.ThemeMode
import com.xblackbytesx.upslop.ui.theme.Up
import com.xblackbytesx.upslop.ui.theme.rememberHaptics
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(graph: AppGraph) {
    val nav = LocalNav.current
    val context = LocalContext.current
    val haptics = rememberHaptics()
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val s by graph.settings.settings.collectAsStateWithLifecycle()
    val auth by graph.auth.state.collectAsStateWithLifecycle()
    var confirmSignOut by remember { mutableStateOf<AccountInfo?>(null) }
    val accounts by graph.auth.accounts.collectAsStateWithLifecycle()
    var pendingImport by remember { mutableStateOf<ConfigBackup.Parsed.Ok?>(null) }
    fun set(change: (Settings) -> Settings) {
        haptics.tick()
        graph.settings.update(change)
    }

    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val text = ConfigBackup.export(graph.auth.app, graph.settings.current, BuildConfig.VERSION_NAME, System.currentTimeMillis())
            val ok = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(text.toByteArray()) } != null }.getOrDefault(false)
            }
            if (ok) haptics.confirm() else haptics.reject()
            snackbar.showSnackbar(if (ok) "Config saved." else "Couldn't write that file.")
        }
    }
    val downloadFolder by graph.downloads.folder.collectAsStateWithLifecycle()
    // Inbox alerts need Android's permission to notify (decision 33); re-read when you come back from system settings.
    var canNotify by remember { mutableStateOf(SystemInboxNotifier.canNotify(context)) }
    LifecycleResumeEffect(Unit) {
        canNotify = SystemInboxNotifier.canNotify(context)
        onPauseOrDispose { }
    }
    val askNotify = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        graph.inbox.permissionAsked()
        canNotify = SystemInboxNotifier.canNotify(context)
    }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) runCatching { graph.downloads.choose(uri) }.onFailure {
            Toast.makeText(context, "UpSlop can't save to that folder.", Toast.LENGTH_SHORT).show()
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
                    snackbar.showSnackbar(parsed.reason)
                }
                is ConfigBackup.Parsed.Ok -> pendingImport = parsed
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
                navigationIcon = { IconButton(onClick = { nav.back() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
                title = { Text("Settings", style = MaterialTheme.typography.titleLarge) },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())
                .windowInsetsPadding(WindowInsets.navigationBars).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Section("Look") {
                Label("Theme")
                Segments(ThemeMode.entries, s.theme, { it.name.lowercase().replaceFirstChar { c -> c.uppercase() } }) { v -> set { it.copy(theme = v) } }
                Toggle("True black", "Pure black in dark mode, for OLED screens.", s.trueBlack) { v -> set { it.copy(trueBlack = v) } }
                Toggle("Full screen", "Hide the status bar for a little more room. Swipe down from the top to see it.", s.fullScreen) { v -> set { it.copy(fullScreen = v) } }
                Label("Card pictures")
                Segments(CardMediaShape.entries, s.cardMedia, {
                    when (it) {
                        CardMediaShape.NATURAL -> "Natural"
                        CardMediaShape.CAPPED -> "Capped"
                        CardMediaShape.EQUAL -> "Equal"
                    }
                }) { v -> set { it.copy(cardMedia = v) } }
                Text(
                    when (s.cardMedia) {
                        CardMediaShape.NATURAL -> "Each picture at its own shape, from tall to panorama."
                        CardMediaShape.CAPPED -> "Tall pictures are cropped to a square, so no card fills the screen."
                        CardMediaShape.EQUAL -> "Every picture the same shape, cropped to fill. Tap to see all of it."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = Up.palette.inkMuted,
                )
                Toggle("Haptics", "Feel votes, saves and gestures land.", s.haptics) { v -> graph.settings.update { it.copy(haptics = v) } }
            }
            Section("Media") {
                Label("Play videos in the feed")
                Segments(Autoplay.entries, s.autoplay, {
                    when (it) {
                        Autoplay.ALWAYS -> "Always"
                        Autoplay.WIFI -> "Wi-Fi only"
                        Autoplay.NEVER -> "Never"
                    }
                }) { v -> set { it.copy(autoplay = v) } }
                Toggle("Start muted", "Feed videos play without sound until you unmute.", s.startMuted) { v -> set { it.copy(startMuted = v) } }
                Toggle("Data saver", "Smaller pictures, video up to 720p.", s.dataSaver) { v -> set { it.copy(dataSaver = v) } }
            }
            Section("Downloads") {
                Label("Save to")
                Text(
                    graph.downloads.folderName(downloadFolder) + if (downloadFolder == null) " (default)" else "",
                    style = MaterialTheme.typography.bodyLarge,
                    color = Up.palette.ink,
                )
                Text(
                    "The save button in the full-screen viewer puts pictures, gifs and videos here. Videos keep their sound.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Up.palette.inkMuted,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { folderPicker.launch(null) }) { Text("Choose folder") }
                    if (downloadFolder != null) TextButton(onClick = { graph.downloads.useDefault() }) { Text("Use default") }
                }
            }
            Section("Storage") {
                var cacheBytes by remember { mutableStateOf<Long?>(null) }
                LaunchedEffect(Unit) { cacheBytes = graph.content.size() }
                Label("Feeds and threads on this phone")
                Text(
                    cacheBytes?.let { Format.bytes(it) } ?: "…",
                    style = MaterialTheme.typography.bodyLarge,
                    color = Up.palette.ink,
                )
                Text(
                    "Feeds and threads you've opened, so they show at once next time. Dropped after a week unused (threads after three days), and never more than 30 MB.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Up.palette.inkMuted,
                )
                TextButton(onClick = {
                    scope.launch {
                        graph.content.clear()
                        cacheBytes = graph.content.size()
                    }
                }) { Text("Clear") }
                // Decision 30: whether a long wait was Reddit's limit, at a glance.
                Label("Reddit requests left")
                val left = graph.client.remaining
                val resetIn = graph.client.resetAt - System.currentTimeMillis()
                Text(
                    if (left < 0 || resetIn <= 0) "Not counted yet" else "${left.toInt()}, renewed in ${(resetIn + 59_999) / 60_000} min",
                    style = MaterialTheme.typography.bodyLarge,
                    color = Up.palette.ink,
                )
                Text(
                    "Reddit allows your app a number of requests every ten minutes. When they run out, UpSlop shows what it has saved until they're renewed.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Up.palette.inkMuted,
                )
            }
            Section("Inbox") {
                Toggle(
                    "Notify me",
                    "Replies to your posts and comments, mentions and messages. UpSlop checks about every half hour while you're signed in.",
                    s.inboxAlerts,
                ) { v ->
                    set { it.copy(inboxAlerts = v) }
                    if (v && !canNotify) askNotify.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
                if (s.inboxAlerts && !canNotify) {
                    Text(
                        "Android has notifications off for UpSlop, so the inbox only shows a count on home.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Up.palette.inkMuted,
                    )
                    TextButton(onClick = {
                        context.startActivity(
                            Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, context.packageName),
                        )
                    }) { Text("Open notification settings") }
                }
            }
            Section("Content") {
                Label("Home")
                Segments(HomeSource.entries, s.homeSource, {
                    when (it) {
                        HomeSource.FRONT_PAGE -> "Front page"
                        HomeSource.MERGED -> "Merged"
                    }
                }) { v -> set { it.copy(homeSource = v) } }
                Text(
                    when (s.homeSource) {
                        HomeSource.FRONT_PAGE -> "Reddit puts home together from what you follow. One quick request, and it can sort by Best."
                        HomeSource.MERGED -> "UpSlop merges your subreddits itself, sorted across all of them. Slower to load, more requests."
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = Up.palette.inkMuted,
                )
                Label("NSFW posts")
                Segments(NsfwMode.entries, s.nsfw, {
                    when (it) {
                        NsfwMode.BLUR -> "Blur"
                        NsfwMode.SHOW -> "Show"
                        NsfwMode.HIDE -> "Hide"
                    }
                }) { v -> set { it.copy(nsfw = v) } }
                Toggle("Blur spoilers", "Spoiler pictures stay hidden until you tap.", s.blurSpoilers) { v -> set { it.copy(blurSpoilers = v) } }
                Toggle(
                    "Next thread button",
                    "On a post: tap for the next thread, hold for the one before. Drag it anywhere.",
                    s.jumpButton,
                ) { v -> set { it.copy(jumpButton = v) } }
            }
            Section("Accounts") {
                // Every account on this phone, each with its own content (decision 38).
                for (a in accounts) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("u/${a.username}", style = MaterialTheme.typography.bodyLarge, color = Up.palette.ink)
                            Text(
                                when {
                                    a.active -> "In use"
                                    !a.signedIn -> "Signed out"
                                    else -> "Signed in"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = Up.palette.inkMuted,
                            )
                        }
                        when {
                            !a.signedIn -> TextButton(onClick = { addAccount(context, graph) }) { Text("Sign in") }
                            !a.active -> TextButton(onClick = {
                                haptics.confirm()
                                graph.switchTo(a.id)
                            }) { Text("Use") }
                        }
                        TextButton(onClick = { confirmSignOut = a }) { Text("Sign out", color = Up.palette.nsfw) }
                    }
                }
                if (accounts.isEmpty()) Text("Not signed in.", style = MaterialTheme.typography.bodyMedium, color = Up.palette.inkMuted)
                graph.auth.app?.let { app ->
                    Text("Your app's client id: ${mask(app.clientId)}", style = MaterialTheme.typography.bodySmall, color = Up.palette.inkMuted)
                }
                if (auth is AuthState.SignedIn) {
                    TextButton(onClick = { addAccount(context, graph) }) { Text("Add an account") }
                    Text(
                        "Reddit signs in whoever your browser is signed in as. If it shows your other account, sign out of Reddit in the browser first.",
                        style = MaterialTheme.typography.bodySmall,
                        color = Up.palette.inkMuted,
                    )
                }
            }
            Section("Backup") {
                Text(
                    "Your settings and your app's client id, as a file you keep. Never your sign-in: after importing on a new phone, connect once.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Up.palette.inkMuted,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { exporter.launch("upslop-config.json") }) { Text("Export config") }
                    TextButton(onClick = { importer.launch(arrayOf("application/json", "text/plain", "application/octet-stream")) }) { Text("Import config") }
                }
            }
            Section("About") {
                Text("UpSlop ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.bodyLarge, color = Up.palette.ink)
                Text(Legal.COPYRIGHT, style = MaterialTheme.typography.bodySmall, color = Up.palette.inkMuted)
                Text(
                    "Free software under the GNU AGPL 3.0 or later, with NO WARRANTY. No ads, no analytics, no tracking: UpSlop talks only to Reddit and the hosts of the media you open.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Up.palette.inkMuted,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { nav.go(LicensesKey) }) { Text("Licenses") }
                    TextButton(onClick = { openInBrowser(context, Legal.SOURCE_URL) }) { Text("Source code") }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }

    confirmSignOut?.let { a ->
        AlertDialog(
            onDismissRequest = { confirmSignOut = null },
            title = { Text("Sign out of u/${a.username}?") },
            text = {
                Text(
                    "UpSlop forgets this account's sign-in and what it kept for it, and tells Reddit to revoke it. " +
                        if (accounts.count { it.signedIn } > 1) "Your other account stays signed in." else "Your app's client id stays, so connecting again is one tap.",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    confirmSignOut = null
                    scope.launch { graph.signOut(a.id) }
                }) { Text("Sign out") }
            },
            dismissButton = { TextButton(onClick = { confirmSignOut = null }) { Text("Cancel") } },
        )
    }
    pendingImport?.let { parsed ->
        val date = remember(parsed) {
            if (parsed.file.exportedAt > 0) DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(parsed.file.exportedAt)) else "an unknown date"
        }
        val sameApp = parsed.app == null || parsed.app == graph.auth.app
        AlertDialog(
            onDismissRequest = { pendingImport = null },
            title = { Text("Import this config?") },
            text = {
                Text(
                    "Saved $date. It replaces all your settings." +
                        if (!sameApp) " It also names a different Reddit app (${mask(parsed.app.clientId)}), which is not switched to while you are signed in: sign out first and import it on the Connect screen to use it." else "",
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingImport = null
                    haptics.confirm()
                    graph.settings.replace(parsed.file.settings)
                    scope.launch { snackbar.showSnackbar("Config imported.") }
                }) { Text("Import") }
            },
            dismissButton = { TextButton(onClick = { pendingImport = null }) { Text("Cancel") } },
        )
    }
}

/** "abcd…wxyz": enough to recognize your app, not to copy it from a screenshot. */
private fun mask(id: String) = if (id.length <= 8) id else id.take(4) + "…" + id.takeLast(4)

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clip(Shapes.card).background(Up.palette.card).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(title, style = MaterialTheme.typography.titleMedium, color = Up.palette.ink)
        content()
    }
}

@Composable
private fun Label(text: String) {
    Text(text, style = MaterialTheme.typography.labelLarge, color = Up.palette.inkMuted)
}

@Composable
private fun Toggle(title: String, body: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(Shapes.chip).clickable { onChange(!value) }.padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, color = Up.palette.ink)
            Text(body, style = MaterialTheme.typography.bodySmall, color = Up.palette.inkMuted)
        }
        Switch(
            checked = value,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(checkedTrackColor = Up.palette.brand, checkedThumbColor = Up.palette.onBrand),
        )
    }
}
