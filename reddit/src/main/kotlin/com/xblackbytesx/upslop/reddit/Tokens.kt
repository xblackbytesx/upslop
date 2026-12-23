// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.reddit

import com.xblackbytesx.upslop.reddit.Wire.await
import java.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request

/** What Reddit's token endpoint gives back. [toString] never shows a token. */
data class Tokens(
    val accessToken: String,
    val refreshToken: String?,
    /** Epoch millis after which the access token must not be used. */
    val expiresAt: Long,
) {
    override fun toString() = "Tokens(access=***, refresh=${if (refreshToken != null) "***" else "none"}, expiresAt=$expiresAt)"
}

/**
 * Reddit's token endpoint for installed apps: HTTP Basic with the client id
 * and an empty secret (decision 9). Only ever talks to www.reddit.com.
 */
class TokenApi(
    private val http: OkHttpClient,
    private val userAgent: () -> String,
    private val tokenUrl: String = OAuth.TOKEN,
    private val revokeUrl: String = OAuth.REVOKE,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun exchange(config: ClientConfig, code: String): Tokens = post(
        config,
        FormBody.Builder()
            .add("grant_type", "authorization_code")
            .add("code", code)
            .add("redirect_uri", config.redirectUri)
            .build(),
    )

    /** Keeps the old refresh token when Reddit does not send a new one. */
    suspend fun refresh(config: ClientConfig, refreshToken: String): Tokens {
        val t = post(config, FormBody.Builder().add("grant_type", "refresh_token").add("refresh_token", refreshToken).build())
        return if (t.refreshToken == null) t.copy(refreshToken = refreshToken) else t
    }

    /** Best effort: signing out must work offline too, so failures are ignored by the caller. */
    suspend fun revoke(config: ClientConfig, refreshToken: String) {
        val request = Request.Builder().url(revokeUrl)
            .header("Authorization", basic(config))
            .header("User-Agent", userAgent())
            .post(FormBody.Builder().add("token", refreshToken).add("token_type_hint", "refresh_token").build())
            .build()
        http.await(request).close()
    }

    private suspend fun post(config: ClientConfig, form: FormBody): Tokens {
        val request = Request.Builder().url(tokenUrl)
            .header("Authorization", basic(config))
            .header("User-Agent", userAgent())
            .post(form)
            .build()
        val started = clock()
        http.await(request).use { response ->
            val text = withContext(Dispatchers.IO) { response.body.string() }
            if (response.code == 401 || response.code == 403) {
                throw RedditException(response.code, "Reddit did not accept this client id. Check that it is an installed app.")
            }
            val body = runCatching { Wire.json.parseToJsonElement(text).jsonObject }.getOrNull()
                ?: throw RedditException(response.code, "Reddit sent an unexpected answer (HTTP ${response.code}).")
            body.str("error")?.let { err ->
                if (err == "invalid_grant") throw SignInRequired("Reddit no longer accepts this sign-in.")
                throw RedditException(response.code, "Reddit refused the sign-in: $err")
            }
            if (!response.isSuccessful) throw RedditException(response.code, "Reddit sign-in failed (HTTP ${response.code}).")
            val access = body.str("access_token") ?: throw RedditException(response.code, "Reddit sent no access token.")
            val seconds = body.long("expires_in") ?: 3600
            return Tokens(
                accessToken = access,
                refreshToken = body.str("refresh_token"),
                // A minute early, so a token never expires in flight.
                expiresAt = started + (seconds - 60).coerceAtLeast(30) * 1000,
            )
        }
    }

    private fun basic(config: ClientConfig): String =
        "Basic " + Base64.getEncoder().encodeToString("${config.clientId}:".toByteArray())
}

internal fun JsonObject.str(key: String): String? =
    (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

internal fun JsonObject.long(key: String): Long? =
    (this[key] as? JsonPrimitive)?.takeIf { !it.isString }?.content?.toDoubleOrNull()?.toLong()
