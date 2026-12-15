// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.data

import com.xblackbytesx.upslop.reddit.CommentSort
import com.xblackbytesx.upslop.reddit.Sort
import com.xblackbytesx.upslop.reddit.TimeRange
import com.xblackbytesx.upslop.reddit.Wire
import com.xblackbytesx.upslop.ui.theme.ThemeMode
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable

enum class Autoplay { ALWAYS, WIFI, NEVER }

/** Where home comes from (decision 32). */
enum class HomeSource {
    /** Reddit's front page: one quick request, put together by Reddit. */
    FRONT_PAGE,

    /** Your subreddits merged on the phone (decision 4): slower, but sorted by UpSlop alone. */
    MERGED,
}

/** How posts marked NSFW appear (decision 13). */
enum class NsfwMode { BLUR, SHOW, HIDE }

/**
 * The shape of the media on feed cards (decision 25). Only the media is
 * shaped: titles and buttons never get cut, so a card stays readable.
 */
enum class CardMediaShape {
    /** Each picture at its own shape, from tall 4:5 to a wide 2.4:1 panorama. */
    NATURAL,

    /** Tall pictures are cropped to a square; wide ones keep their shape. */
    CAPPED,

    /** Every picture, video and gallery the same 4:3 shape, cropped to fill. */
    EQUAL,
}

/**
 * Every setting, as one value (decision 16): what the config backup
 * writes and reads. New fields always get a default, so an older backup
 * still imports. Nothing secret lives here.
 */
@Serializable
data class Settings(
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val trueBlack: Boolean = false,
    val autoplay: Autoplay = Autoplay.WIFI,
    val startMuted: Boolean = true,
    /** Smaller pictures and at most 720p video, also on Wi-Fi. */
    val dataSaver: Boolean = false,
    val nsfw: NsfwMode = NsfwMode.BLUR,
    val blurSpoilers: Boolean = true,
    val haptics: Boolean = true,
    val feedSort: Sort = Sort.HOT,
    val feedTime: TimeRange = TimeRange.DAY,
    val commentSort: CommentSort = CommentSort.CONFIDENCE,
    /** The button on a post page that jumps to the next thread (decision 23). */
    val jumpButton: Boolean = true,
    /** Where you dragged it: 0 is the left (top) edge of the free area, 1 the right (bottom). */
    val jumpButtonX: Float = 1f,
    val jumpButtonY: Float = 1f,
    /** Hide the status bar for a little more room (decision 26). The navigation bar stays. */
    val fullScreen: Boolean = true,
    val cardMedia: CardMediaShape = CardMediaShape.NATURAL,
    val homeSource: HomeSource = HomeSource.FRONT_PAGE,
    /** Check the inbox in the background and notify of new entries (decision 33). */
    val inboxAlerts: Boolean = true,
)

/** Settings in settings.json, written whole on every change (it is tiny). */
class SettingsStore(private val dir: File) {
    private val file = File(dir, "settings.json")
    private val _settings = MutableStateFlow(read())
    val settings: StateFlow<Settings> = _settings.asStateFlow()

    val current: Settings get() = _settings.value

    fun update(change: (Settings) -> Settings) {
        _settings.update(change)
        write(_settings.value)
    }

    fun replace(settings: Settings) = update { settings }

    private fun read(): Settings = runCatching {
        if (file.exists()) Wire.json.decodeFromString(Settings.serializer(), file.readText()) else null
    }.getOrNull() ?: Settings()

    @Synchronized
    private fun write(s: Settings) {
        AtomicFile.write(file, Wire.json.encodeToString(Settings.serializer(), s))
    }
}

/** Write to a temp file in the same folder, then rename: a crash never leaves half a file. */
object AtomicFile {
    fun write(file: File, text: String) {
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(file)) {
            file.delete()
            tmp.renameTo(file)
        }
    }
}
