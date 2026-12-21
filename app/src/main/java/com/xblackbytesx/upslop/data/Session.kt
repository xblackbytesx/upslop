// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.data

import com.xblackbytesx.upslop.reddit.RedditApi
import com.xblackbytesx.upslop.reddit.RedditClient
import java.io.File
import kotlinx.coroutines.CoroutineScope

/**
 * Everything that belongs to one account (decision 38): its requests
 * (its own client, so its own token and rate limit), what it follows,
 * its votes and saves, inbox, drafts, skipped subscriptions and the feeds
 * and threads kept on disk. Files live in `accounts/<id>/` under
 * noBackupFilesDir and cacheDir. Switching builds a new session; the old
 * one is dropped, never shown again until you switch back.
 */
class Session(
    /** The account, or null while none is signed in. */
    val id: String?,
    val client: RedditClient,
    dataDir: File,
    cacheDir: File,
    scope: CoroutineScope,
    notifier: InboxNotifier,
) {
    val api = RedditApi(client)
    val following = Following(api, dataDir)
    val interactions = Interactions(api, scope)
    val posts = PostCache()

    /** Unread count and the background check's memory (decision 33). */
    val inbox = InboxWatch(api, dataDir, notifier)

    /** Replies and their drafts (decision 34). */
    val replies = Replies(api)

    /** Subscriptions Reddit couldn't load, left out of home for a day (decision 4). */
    val unavailable = Unavailable(dataDir)

    /** Feeds and threads you've seen, on disk (decision 29). */
    val content = ContentCache(File(cacheDir, "content"))

    companion object {
        /** Where an account's files live: one folder per account under [root]. */
        fun dir(root: File, id: String?): File = File(File(root, "accounts"), id ?: "none")

        /** What 0.5.0 and before kept for its one account directly in noBackupFilesDir. */
        val LEGACY_FILES = listOf("following.json", "inbox.json", "unavailable.json")
    }
}
