// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.data

import com.xblackbytesx.upslop.reddit.Posted
import com.xblackbytesx.upslop.reddit.RedditApi
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/** A reply Reddit accepted: [parent] is the post, comment or message it answers. */
data class Sent(val parent: String, val posted: Posted)

/**
 * Replies (decision 34). Sending goes through here so the screen you came
 * from can show your comment at once. Drafts live in memory per parent
 * while the app runs: leaving the reply screen keeps your text, sending
 * clears it.
 */
class Replies(private val api: RedditApi) {
    private val _sent = MutableSharedFlow<Sent>(extraBufferCapacity = 16)
    val sent: SharedFlow<Sent> = _sent.asSharedFlow()

    /**
     * The last reply, until a screen that wasn't showing while it was sent
     * (the inbox, under the reply screen) has picked it up.
     */
    private val _last = MutableStateFlow<Sent?>(null)
    val last: StateFlow<Sent?> = _last.asStateFlow()

    fun handled(sent: Sent) {
        _last.compareAndSet(sent, null)
    }

    private val drafts = ConcurrentHashMap<String, String>()

    fun draft(parent: String): String = drafts[parent].orEmpty()

    fun keep(parent: String, text: String) {
        if (text.isBlank()) drafts.remove(parent) else drafts[parent] = text
    }

    /** Sends once (never retried, 34); [op] is the thread's author, so your comment is marked when it's yours. */
    suspend fun send(parent: String, text: String, op: String?): Posted {
        val posted = api.reply(parent, text, op)
        drafts.remove(parent)
        val sent = Sent(parent, posted)
        _last.value = sent
        _sent.emit(sent)
        return posted
    }

    fun clear() {
        drafts.clear()
        _last.value = null
    }
}
