// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.xblackbytesx.upslop.BuildConfig
import com.xblackbytesx.upslop.Legal
import com.xblackbytesx.upslop.ui.LicenseTextKey
import com.xblackbytesx.upslop.ui.LocalNav
import com.xblackbytesx.upslop.ui.common.openInBrowser
import com.xblackbytesx.upslop.ui.theme.Shapes
import com.xblackbytesx.upslop.ui.theme.Up
import com.xblackbytesx.upslop.ui.common.TopBarInsets
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** UpSlop's own notice, then everything it ships with (decision 24). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LicensesScreen() {
    val nav = LocalNav.current
    val context = LocalContext.current
    Scaffold(
        containerColor = Up.palette.background,
        topBar = {
            TopAppBar(
                windowInsets = TopBarInsets,
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Up.palette.background),
                navigationIcon = { IconButton(onClick = { nav.back() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
                title = { Text("Licenses", style = MaterialTheme.typography.titleLarge) },
            )
        },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding() + 8.dp, bottom = padding.calculateBottomPadding() + 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item(key = "upslop") {
                Column(
                    Modifier.fillMaxWidth().clip(Shapes.card).background(Up.palette.card).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text("UpSlop ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.titleMedium, color = Up.palette.ink)
                    Text(Legal.COPYRIGHT, style = MaterialTheme.typography.bodyMedium, color = Up.palette.ink)
                    Text(Legal.NOTICE, style = MaterialTheme.typography.bodySmall, color = Up.palette.inkMuted)
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = { nav.go(LicenseTextKey(Legal.License.AGPL.name)) }) { Text("Read the license") }
                        TextButton(onClick = { openInBrowser(context, Legal.SOURCE_URL) }) { Text("Source code") }
                    }
                }
            }
            item(key = "header") {
                Text(
                    "UpSlop is built with",
                    style = MaterialTheme.typography.titleMedium,
                    color = Up.palette.ink,
                    modifier = Modifier.padding(start = 4.dp, top = 10.dp),
                )
            }
            items(Legal.components, key = { it.name }) { c ->
                Column(
                    Modifier.fillMaxWidth().clip(Shapes.card).background(Up.palette.card)
                        .clickable(onClickLabel = "Read the license") { nav.go(LicenseTextKey(c.license.name)) }
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(c.name, style = MaterialTheme.typography.bodyLarge, color = Up.palette.ink)
                    Text("${c.by} · ${c.license.title}", style = MaterialTheme.typography.bodySmall, color = Up.palette.inkMuted)
                    c.notice?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Up.palette.inkMuted) }
                }
            }
        }
    }
}

/** The full text of one bundled license, read from assets off the main thread. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LicenseTextScreen(licenseName: String) {
    val nav = LocalNav.current
    val context = LocalContext.current
    val license = remember(licenseName) { Legal.License.entries.firstOrNull { it.name == licenseName } ?: Legal.License.AGPL }
    var text by remember(license) { mutableStateOf<String?>(null) }
    LaunchedEffect(license) {
        text = withContext(Dispatchers.IO) { context.assets.open(license.asset).bufferedReader().use { it.readText() } }
    }
    Scaffold(
        containerColor = Up.palette.background,
        topBar = {
            TopAppBar(
                windowInsets = TopBarInsets,
                colors = TopAppBarDefaults.topAppBarColors(containerColor = Up.palette.background),
                navigationIcon = { IconButton(onClick = { nav.back() }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") } },
                title = { Text(license.title, style = MaterialTheme.typography.titleMedium) },
            )
        },
    ) { padding ->
        // License files are hard-wrapped at about 72 columns for terminals;
        // on a phone that wraps twice. Each paragraph is joined into one
        // line and reflowed to the screen. One item per paragraph keeps a
        // 34 KB text cheap to lay out and scroll.
        val paragraphs = remember(text) {
            text?.split(Regex("\n\\s*\n"))
                ?.map { p -> p.lines().joinToString(" ") { it.trim() }.trim() }
                ?.filter { it.isNotEmpty() }
                .orEmpty()
        }
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = padding.calculateTopPadding() + 8.dp, bottom = padding.calculateBottomPadding() + 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            items(paragraphs) { p ->
                Text(p, style = MaterialTheme.typography.bodyMedium, color = Up.palette.ink)
            }
        }
    }
}
