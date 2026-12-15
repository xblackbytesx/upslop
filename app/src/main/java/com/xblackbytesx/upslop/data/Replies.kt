// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.data

import com.xblackbytesx.upslop.reddit.CommentNode
import com.xblackbytesx.upslop.reddit.Posted
import com.xblackbytesx.upslop.reddit.RedditApi
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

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

    /** Your edited comments, as Reddit sent them back (decision 35); [lastEdit] as [last] is for replies. */
    private val _edits = MutableSharedFlow<CommentNode.Comment>(extraBufferCapacity = 16)
    val edits: SharedFlow<CommentNode.Comment> = _edits.asSharedFlow()
    private val _lastEdit = MutableStateFlow<CommentNode.Comment?>(null)
    val lastEdit: StateFlow<CommentNode.Comment?> = _lastEdit.asStateFlow()

    fun editHandled(comment: CommentNode.Comment) {
        _lastEdit.compareAndSet(comment, null)
    }

    private val drafts = ConcurrentHashMap<String, String>()

    /** The draft of an edit is kept apart from a reply to the same comment. */
    fun editKey(name: String) = "edit:$name"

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

    /** Replaces your comment's text; retried like a vote, since setting a text twice is harmless (35). */
    suspend fun edit(name: String, text: String, op: String?): CommentNode.Comment {
        val comment = api.edit(name, text, op)
        drafts.remove(editKey(name))
        _lastEdit.value = comment
        _edits.emit(comment)
        return comment
    }

    suspend fun delete(name: String) = api.delete(name)

    fun clear() {
        drafts.clear()
        _last.value = null
        _lastEdit.value = null
    }
}
