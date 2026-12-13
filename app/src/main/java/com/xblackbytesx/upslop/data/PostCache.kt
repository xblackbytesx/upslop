// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.data

import com.xblackbytesx.upslop.reddit.Post

/**
 * Posts already loaded, by fullname, so a post page or the media viewer
 * opens with what the card showed instead of a spinner. Memory only;
 * after process death the screens fetch the post again.
 */
class PostCache(private val max: Int = 600) {
    private val map = object : LinkedHashMap<String, Post>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Post>?) = size > max
    }

    @Synchronized fun put(posts: Collection<Post>) = posts.forEach { map[it.name] = it }
    @Synchronized fun put(post: Post) { map[post.name] = post }
    @Synchronized fun get(name: String): Post? = map[name]
}
