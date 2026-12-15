// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import android.view.WindowManager
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.xblackbytesx.upslop.notify.SystemInboxNotifier
import com.xblackbytesx.upslop.reddit.OAuth
import com.xblackbytesx.upslop.ui.UpSlopRoot
import com.xblackbytesx.upslop.ui.theme.LocalHapticsEnabled
import com.xblackbytesx.upslop.ui.theme.UpSlopTheme
import com.xblackbytesx.upslop.ui.common.applySystemBars
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) handle(intent)
        val graph = graph
        setContent {
            val settings by graph.settings.settings.collectAsStateWithLifecycle()
            // A playing video keeps the screen awake (decision 14). A window
            // flag, not a wake lock: no permission, and it ends with the window.
            val playing = graph.playback.active
            LaunchedEffect(playing) {
                if (playing) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
            // Full screen hides the status bar (decision 26). The viewer takes
            // over while it is open and puts this back when it closes.
            LaunchedEffect(settings.fullScreen) { window.applySystemBars(settings.fullScreen) }
            UpSlopTheme(settings.theme, settings.trueBlack) {
                CompositionLocalProvider(LocalHapticsEnabled provides settings.haptics) {
                    UpSlopRoot(graph)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    override fun onStart() {
        super.onStart()
        graph.playback.onAppVisible()
    }

    override fun onStop() {
        super.onStop()
        graph.playback.onAppHidden()
    }

    /**
     * Reddit's sign-in redirect (decision 3). Auth checks the state nonce;
     * a link that is not the answer to our own sign-in does nothing.
     */
    private fun handle(intent: Intent?) {
        // The inbox notification (decision 33).
        if (intent?.action == SystemInboxNotifier.ACTION_OPEN_INBOX) {
            graph.openInbox.value = true
            return
        }
        val uri = intent?.data ?: return
        if (intent.action != Intent.ACTION_VIEW || uri.scheme != OAuth.SCHEME) return
        val graph = graph
        graph.scope.launch { graph.signIn.finish(uri.toString()) }
    }
}
