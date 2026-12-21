// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.data

import com.xblackbytesx.upslop.AppGraph
import com.xblackbytesx.upslop.reddit.ClientConfig
import com.xblackbytesx.upslop.reddit.RedditApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Where a sign-in is, across the trip to the browser and back: on the
 * Connect screen ([step]), or, when adding an account while one is shown,
 * as a [notice] on home (decision 38).
 */
class SignInFlow(private val graph: AppGraph) {
    sealed interface Step {
        data object Idle : Step
        /** The browser is open on Reddit's consent page. */
        data object InBrowser : Step
        /** Reddit sent us back; exchanging the code and asking who you are. */
        data object Finishing : Step
        data class Failed(val message: String) : Step
    }

    private val _step = MutableStateFlow<Step>(Step.Idle)
    val step: StateFlow<Step> = _step.asStateFlow()

    /** What came of adding an account, for home to say once. */
    private val _notice = MutableStateFlow<String?>(null)
    val notice: StateFlow<String?> = _notice.asStateFlow()

    /** The URL to open. [adding] keeps the shown account until the new one is back. */
    fun start(config: ClientConfig, adding: Boolean = false): String {
        val url = graph.auth.begin(config, adding)
        if (!adding) _step.value = Step.InBrowser
        return url
    }

    suspend fun finish(uri: String) {
        val before = _step.value
        if (before == Step.InBrowser) _step.value = Step.Finishing
        when (val r = graph.auth.complete(uri) { tokens -> RedditApi(graph.clientFor(tokens)).me().name }) {
            is Auth.Completion.Done -> {
                _step.value = Step.Idle
                if (r.adding) {
                    _notice.value = if (r.again) {
                        "That was u/${r.username}, already here. To add your other account, sign out of Reddit in the browser first, then add it again."
                    } else {
                        "Signed in as u/${r.username}."
                    }
                }
                // The feed needs the list; a failure here shows on the feed, with a retry.
                runCatching { graph.following.refresh() }.onFailure { /* shown by the feed */ }
            }
            is Auth.Completion.Failed -> if (r.adding) _notice.value = r.message else _step.value = Step.Failed(r.message)
            Auth.Completion.Ignored -> _step.value = before
        }
    }

    fun dismissError() {
        _step.value = Step.Idle
    }

    fun noticeShown() {
        _notice.value = null
    }
}
