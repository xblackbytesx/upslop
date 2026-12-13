// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.data

import com.xblackbytesx.upslop.reddit.ClientConfig
import com.xblackbytesx.upslop.reddit.RedditApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Where the Connect screen is in a sign-in, across the trip to the browser and back. */
class SignInFlow(private val auth: Auth, private val api: RedditApi, private val following: Following) {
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

    /** The URL to open. */
    fun start(config: ClientConfig): String {
        val url = auth.begin(config)
        _step.value = Step.InBrowser
        return url
    }

    suspend fun finish(uri: String) {
        val before = _step.value
        _step.value = Step.Finishing
        when (val r = auth.complete(uri) { api.me().name }) {
            is Auth.Completion.Done -> {
                _step.value = Step.Idle
                // The feed needs the list; a failure here shows on the feed, with a retry.
                runCatching { following.refresh() }.onFailure { /* shown by the feed */ }
            }
            is Auth.Completion.Failed -> _step.value = Step.Failed(r.message)
            Auth.Completion.Ignored -> _step.value = before
        }
    }

    fun dismissError() {
        _step.value = Step.Idle
    }
}
