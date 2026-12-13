// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.data

import com.xblackbytesx.upslop.reddit.ClientConfig
import com.xblackbytesx.upslop.reddit.OAuth
import com.xblackbytesx.upslop.reddit.Wire
import kotlinx.serialization.Serializable

/**
 * The config backup (decision 16): your Reddit app's client id and every
 * setting, as readable JSON you keep wherever you like. It never holds a
 * token: after an import on a new phone you press Connect once and sign
 * in. What you follow lives on Reddit and comes back by itself.
 */
@Serializable
data class ConfigFile(
    val format: String = FORMAT,
    val version: Int = VERSION,
    val exportedAt: Long = 0,
    val appVersion: String = "",
    val app: AppSection? = null,
    val settings: Settings = Settings(),
) {
    @Serializable
    data class AppSection(val clientId: String, val redirectUri: String = OAuth.DEFAULT_REDIRECT)

    companion object {
        const val FORMAT = "upslop-config"
        const val VERSION = 1
    }
}

object ConfigBackup {
    /** Files bigger than this are not an UpSlop config; refuse before parsing. */
    const val MAX_BYTES = 256 * 1024

    fun export(app: ClientConfig?, settings: Settings, appVersion: String, now: Long): String =
        Wire.json.encodeToString(
            ConfigFile.serializer(),
            ConfigFile(
                exportedAt = now,
                appVersion = appVersion,
                app = app?.let { ConfigFile.AppSection(it.clientId, it.redirectUri) },
                settings = settings,
            ),
        )

    sealed interface Parsed {
        data class Ok(val file: ConfigFile, val app: ClientConfig?) : Parsed
        data class Bad(val reason: String) : Parsed
    }

    /** Reads and checks a file; nothing is applied here. */
    fun parse(bytes: ByteArray): Parsed {
        if (bytes.size > MAX_BYTES) return Parsed.Bad("This file is too big to be an UpSlop config.")
        val file = runCatching { Wire.json.decodeFromString(ConfigFile.serializer(), bytes.decodeToString()) }.getOrNull()
            ?: return Parsed.Bad("This is not an UpSlop config file.")
        if (file.format != ConfigFile.FORMAT) return Parsed.Bad("This is not an UpSlop config file.")
        if (file.version > ConfigFile.VERSION) return Parsed.Bad("This config is from a newer UpSlop. Update the app first.")
        val app = file.app?.let { a ->
            runCatching { ClientConfig(a.clientId.trim(), a.redirectUri.trim()) }.getOrNull()
                ?: return Parsed.Bad("The Reddit client id in this file is not valid.")
        }
        return Parsed.Ok(file, app)
    }
}
