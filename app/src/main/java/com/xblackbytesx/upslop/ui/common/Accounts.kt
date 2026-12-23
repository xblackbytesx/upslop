// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.ui.common

import android.content.Context
import com.xblackbytesx.upslop.AppGraph

/**
 * Signs in a further account beside the one shown (decision 38), in a
 * browser tab without the browser's Reddit cookies where the browser
 * allows it.
 */
fun addAccount(context: Context, graph: AppGraph) {
    val config = graph.auth.app ?: return
    openInBrowser(context, graph.signIn.start(config, adding = true), ephemeral = true)
}
