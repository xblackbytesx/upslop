// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.data

import com.xblackbytesx.upslop.reddit.InboxItem
import com.xblackbytesx.upslop.reddit.RedditApi
import com.xblackbytesx.upslop.reddit.Wire
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable

/** Where new inbox entries are announced: the system notification in the app, a recorder in tests. */
interface InboxNotifier {
    /** [fresh] arrived since the last check; [unread] is everything unread. */
    fun show(fresh: List<InboxItem>, unread: Int)

    fun clear()
}

/**
 * Your unread inbox (decision 33): the count behind home's badge, and the
 * entries already announced, so a notification is never repeated. An
 * entry the app has already shown you (badge or inbox page) counts as
 * announced too.
 */
class InboxWatch(
    private val api: RedditApi,
    dir: File,
    private val notifier: InboxNotifier?,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    @Serializable
    internal data class Known(val names: List<String> = emptyList(), val asked: Boolean = false)

    private val file = File(dir, "inbox.json")
    private val lock = Mutex()
    @Volatile private var known = read()
    @Volatile private var checkedAt = 0L

    private val _unread = MutableStateFlow(0)
    val unread: StateFlow<Int> = _unread.asStateFlow()

    /** Whether UpSlop has asked once for permission to notify. Android only lets an app ask twice. */
    val askedForPermission: Boolean get() = known.asked

    fun permissionAsked() {
        change { it.copy(asked = true) }
    }

    /**
     * Asks Reddit what's unread. With [notify], entries not seen before are
     * announced; either way they count as seen afterwards.
     */
    suspend fun check(notify: Boolean): List<InboxItem> = lock.withLock {
        val items = api.unread().items
        checkedAt = clock()
        _unread.value = items.size
        val seen = known.names.toHashSet()
        val fresh = items.filter { it.name !in seen }
        if (items.isEmpty()) notifier?.clear() else if (notify && fresh.isNotEmpty()) notifier?.show(fresh, items.size)
        change { k -> k.copy(names = (items.map { it.name } + k.names).distinct().take(KEEP)) }
        items
    }

    /** For screens that only want the badge current: at most one request every [QUIET_MS]. */
    suspend fun refreshIfOld() {
        if (clock() - checkedAt < QUIET_MS) return
        runCatching { check(notify = false) }
    }

    /** The inbox page showed these: they count as announced. */
    fun seen(items: List<InboxItem>) {
        val unread = items.filter { it.unread }.map { it.name }
        if (unread.isEmpty() || known.names.containsAll(unread)) return
        change { it.copy(names = (unread + it.names).distinct().take(KEEP)) }
    }

    suspend fun markRead(names: List<String>) {
        api.markRead(names)
        _unread.update { (it - names.size).coerceAtLeast(0) }
        if (_unread.value == 0) notifier?.clear()
    }

    suspend fun markAllRead() {
        api.markAllRead()
        _unread.value = 0
        notifier?.clear()
    }

    private fun read(): Known = runCatching {
        if (file.exists()) Wire.json.decodeFromString(Known.serializer(), file.readText()) else null
    }.getOrNull() ?: Known()

    /** The check runs in the background while the inbox page reports what it showed: one change at a time. */
    @Synchronized
    private fun change(f: (Known) -> Known) {
        known = f(known)
        AtomicFile.write(file, Wire.json.encodeToString(Known.serializer(), known))
    }

    companion object {
        /** Announced entries remembered; Reddit's unread list is at most 100. */
        const val KEEP = 300

        const val QUIET_MS = 2 * 60_000L
    }
}
