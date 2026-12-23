// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.ui.common

import android.content.Context
import android.net.Uri
import com.xblackbytesx.upslop.data.ConfigBackup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What the file picker offers for a config backup: not every app that stores files knows JSON. */
val CONFIG_TYPES = arrayOf("application/json", "text/plain", "application/octet-stream")

/** Reads and checks the config backup you picked (decision 16); nothing is applied here. */
suspend fun readConfig(context: Context, uri: Uri): ConfigBackup.Parsed = withContext(Dispatchers.IO) {
    // One byte past the limit is enough to know the file is too big.
    runCatching { context.contentResolver.openInputStream(uri)?.use { it.readNBytes(ConfigBackup.MAX_BYTES + 1) } }.getOrNull()
        ?.let(ConfigBackup::parse)
        ?: ConfigBackup.Parsed.Bad("Couldn't read that file.")
}
