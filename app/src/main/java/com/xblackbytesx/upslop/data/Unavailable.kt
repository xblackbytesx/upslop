// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.data

import com.xblackbytesx.upslop.reddit.Wire
import java.io.File
import kotlinx.serialization.Serializable

/** On disk; top level and not private, so its serializer is reachable on Android too. */
@Serializable
internal data class SkippedFile(val names: Set<String>, val since: Long, val list: Int)

/**
 * Subscriptions Reddit couldn't load (gone, private or banned; decision 4),
 * left out of home so finding them isn't paid for on every launch. Kept a
 * day, then tried again; forgotten at once when your subscription list
 * changes, so subscribing or unsubscribing always starts clean.
 */
class Unavailable(dir: File, private val clock: () -> Long = System::currentTimeMillis) {
    private val file = File(dir, "unavailable.json")
    private var stored: SkippedFile? = read()

    /** The skipped names for this subscription list; empty when the list changed or a day has passed. */
    @Synchronized
    fun current(subscriptions: List<String>): Set<String> {
        val s = stored ?: return emptySet()
        if (s.list != fingerprint(subscriptions) || clock() - s.since > KEEP_MS) {
            stored = null
            file.delete()
            return emptySet()
        }
        return s.names
    }

    @Synchronized
    fun add(names: Collection<String>, subscriptions: List<String>) {
        if (names.isEmpty()) return
        val known = current(subscriptions)
        if (known.containsAll(names)) return
        val next = SkippedFile(known + names, stored?.since ?: clock(), fingerprint(subscriptions))
        stored = next
        AtomicFile.write(file, Wire.json.encodeToString(SkippedFile.serializer(), next))
    }

    @Synchronized
    fun clear() {
        stored = null
        file.delete()
    }

    private fun read(): SkippedFile? = runCatching { Wire.json.decodeFromString(SkippedFile.serializer(), file.readText()) }.getOrNull()

    companion object {
        const val KEEP_MS = 24 * 60 * 60_000L

        fun fingerprint(subscriptions: List<String>): Int = subscriptions.map { it.lowercase() }.sorted().hashCode()
    }
}
