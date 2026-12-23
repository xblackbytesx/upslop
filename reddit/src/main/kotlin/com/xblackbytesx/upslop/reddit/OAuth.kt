// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.reddit

import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * Your own Reddit app (decision 2): the client id of an "installed app"
 * from reddit.com/prefs/apps and the redirect URI registered with it.
 * Installed apps have no secret; the client id appears in every
 * authorization URL, so it is an identifier, not a credential (decision 9).
 */
data class ClientConfig(val clientId: String, val redirectUri: String = OAuth.DEFAULT_REDIRECT) {
    init {
        require(isValidClientId(clientId)) { "not a Reddit client id" }
        require(isValidRedirect(redirectUri)) { "redirect must start with ${OAuth.SCHEME}://" }
    }

    companion object {
        private val ID = Regex("^[A-Za-z0-9_-]{10,40}$")

        fun isValidClientId(id: String) = ID.matches(id)

        /** Only our own scheme can come back to us; the host and path are whatever you registered. */
        fun isValidRedirect(uri: String): Boolean {
            val parsed = runCatching { URI(uri) }.getOrNull() ?: return false
            return parsed.scheme == OAuth.SCHEME && !parsed.host.isNullOrBlank() &&
                parsed.rawQuery == null && parsed.rawFragment == null
        }
    }
}

object OAuth {
    const val SCHEME = "upslop"
    const val DEFAULT_REDIRECT = "upslop://auth"
    const val AUTHORIZE = "https://www.reddit.com/api/v1/authorize.compact"
    const val TOKEN = "https://www.reddit.com/api/v1/access_token"
    const val REVOKE = "https://www.reddit.com/api/v1/revoke_token"

    /**
     * Every scope the roadmap needs through M3, asked for once so a later
     * milestone does not send you back through the consent screen
     * (decision 3). "privatemessages" is the inbox and replies to messages (decisions 33 and 34).
     * Nothing here edits your account settings.
     */
    val SCOPES = listOf(
        "identity", "read", "mysubreddits", "vote", "save", "history",
        "subscribe", "submit", "edit", "privatemessages", "report",
    )

    /** A fresh CSRF nonce for one sign-in. 32 random bytes, URL-safe. */
    fun newState(random: SecureRandom = SecureRandom()): String =
        Base64.getUrlEncoder().withoutPadding().encodeToString(ByteArray(32).also(random::nextBytes))

    fun authorizeUrl(config: ClientConfig, state: String): String = buildString {
        append(AUTHORIZE)
        append("?client_id=").append(enc(config.clientId))
        append("&response_type=code")
        append("&state=").append(enc(state))
        append("&redirect_uri=").append(enc(config.redirectUri))
        append("&duration=permanent")
        append("&scope=").append(enc(SCOPES.joinToString(" ")))
    }

    sealed interface Callback {
        data class Code(val code: String) : Callback {
            override fun toString() = "Code(***)"
        }
        /** You pressed "Decline", or Reddit refused the app. */
        data class Refused(val error: String) : Callback
        /** Not the answer to the sign-in we started: ignored (decision 9). */
        data object Foreign : Callback
    }

    /**
     * Reads the redirect Reddit sent back. Anything that does not carry the
     * exact state we generated, in constant time, is [Callback.Foreign].
     */
    fun parseCallback(uri: String, expectedState: String, config: ClientConfig): Callback {
        val parsed = runCatching { URI(uri) }.getOrNull() ?: return Callback.Foreign
        val expected = runCatching { URI(config.redirectUri) }.getOrNull() ?: return Callback.Foreign
        if (parsed.scheme != expected.scheme || parsed.host != expected.host ||
            (parsed.path ?: "").trimEnd('/') != (expected.path ?: "").trimEnd('/')
        ) return Callback.Foreign
        val q = query(parsed.rawQuery)
        val state = q["state"] ?: return Callback.Foreign
        if (!MessageDigest.isEqual(state.toByteArray(), expectedState.toByteArray())) return Callback.Foreign
        q["error"]?.let { return Callback.Refused(it) }
        val code = q["code"]?.takeIf { it.isNotBlank() } ?: return Callback.Foreign
        return Callback.Code(code)
    }

    /** Decoded query parameters of a URL. */
    fun query(raw: String?): Map<String, String> {
        if (raw.isNullOrEmpty()) return emptyMap()
        return raw.split('&').mapNotNull { part ->
            val k = part.substringBefore('=')
            if (k.isEmpty()) null else dec(k) to dec(part.substringAfter('=', ""))
        }.toMap()
    }

    private fun enc(s: String) = URLEncoder.encode(s, Charsets.UTF_8).replace("+", "%20")
    private fun dec(s: String) = URLDecoder.decode(s, Charsets.UTF_8)
}
