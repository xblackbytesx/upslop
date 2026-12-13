// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.data

import com.xblackbytesx.upslop.reddit.ClientConfig
import com.xblackbytesx.upslop.reddit.OAuth
import com.xblackbytesx.upslop.reddit.RedditException
import com.xblackbytesx.upslop.reddit.SignInRequired
import com.xblackbytesx.upslop.reddit.TokenApi
import com.xblackbytesx.upslop.reddit.TokenSource
import com.xblackbytesx.upslop.reddit.Tokens
import com.xblackbytesx.upslop.reddit.Wire
import com.xblackbytesx.upslop.security.SecretCodec
import java.io.File
import java.util.Base64
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable

/**
 * What is stored about your Reddit app and account, in account.json in
 * noBackupFilesDir (decision 9). The client id is stored plainly: for an
 * installed app it is an identifier, printed in every sign-in URL. The
 * refresh token is sealed under the Keystore, bound to [id].
 */
@Serializable
data class StoredAccount(
    val id: String,
    val clientId: String,
    val redirectUri: String = OAuth.DEFAULT_REDIRECT,
    val username: String? = null,
    val sealedRefresh: String? = null,
) {
    val config: ClientConfig get() = ClientConfig(clientId, redirectUri)
    override fun toString() = "StoredAccount(id=$id, clientId=$clientId, username=$username, refresh=${if (sealedRefresh != null) "sealed" else "none"})"
}

/** A sign-in we started: the state nonce we expect back. Single use, ten minutes. */
@Serializable
data class PendingSignIn(val state: String, val clientId: String, val redirectUri: String, val startedAt: Long)

sealed interface AuthState {
    /** No Reddit app yet: the Connect screen. */
    data object NoApp : AuthState
    /** An app, not signed in (or signed out, or the grant was revoked). */
    data class Ready(val config: ClientConfig, val problem: String? = null) : AuthState
    data class SignedIn(val config: ClientConfig, val username: String) : AuthState
}

/**
 * Sign-in, tokens and sign-out (decisions 2, 3, 9). The access token lives
 * in memory only and is refreshed under a lock, so parallel requests that
 * all see it expire cause one refresh, not ten.
 */
class Auth(
    private val dir: File,
    private val secrets: SecretCodec,
    private val tokenApi: TokenApi,
    private val clock: () -> Long = System::currentTimeMillis,
) : TokenSource {
    private val accountFile = File(dir, "account.json")
    private val pendingFile = File(dir, "pending-sign-in.json")
    private val lock = Mutex()

    @Volatile private var access: Tokens? = null

    private var account: StoredAccount? = readAccount()
    private val _state = MutableStateFlow(stateOf(account))
    val state: StateFlow<AuthState> = _state.asStateFlow()

    val username: String? get() = (state.value as? AuthState.SignedIn)?.username

    /** Saves [config] and returns the URL to open in the browser. */
    fun begin(config: ClientConfig): String {
        val current = account
        if (current == null || current.clientId != config.clientId || current.redirectUri != config.redirectUri) {
            // A different app: the old grant belongs to the old app.
            setAccount(StoredAccount(UUID.randomUUID().toString(), config.clientId, config.redirectUri))
        }
        val state = OAuth.newState()
        AtomicFile.write(pendingFile, Wire.json.encodeToString(PendingSignIn.serializer(), PendingSignIn(state, config.clientId, config.redirectUri, clock())))
        return OAuth.authorizeUrl(config, state)
    }

    /** Keeps the app's client id without signing in (config import on the Connect screen). */
    fun setApp(config: ClientConfig) {
        val current = account
        if (current?.clientId == config.clientId && current.redirectUri == config.redirectUri) return
        setAccount(StoredAccount(UUID.randomUUID().toString(), config.clientId, config.redirectUri))
    }

    sealed interface Completion {
        data class Done(val username: String) : Completion
        data class Failed(val message: String) : Completion
        /** Not ours: ignore without a word (decision 9). */
        data object Ignored : Completion
    }

    /**
     * Finishes the sign-in Reddit redirected back from. [fetchName] asks
     * Reddit who we are with the new token.
     */
    suspend fun complete(uri: String, fetchName: suspend () -> String): Completion {
        val pending = readPending() ?: return Completion.Ignored
        val config = runCatching { ClientConfig(pending.clientId, pending.redirectUri) }.getOrNull() ?: return Completion.Ignored
        val result = OAuth.parseCallback(uri, pending.state, config)
        if (result is OAuth.Callback.Foreign) return Completion.Ignored
        pendingFile.delete()
        if (clock() - pending.startedAt > PENDING_TTL) return Completion.Failed("That sign-in took too long. Try again.")
        return when (result) {
            is OAuth.Callback.Refused -> Completion.Failed(
                if (result.error == "access_denied") "You declined on Reddit, so UpSlop is not connected." else "Reddit refused the sign-in (${result.error}).",
            )
            is OAuth.Callback.Code -> try {
                val tokens = tokenApi.exchange(config, result.code)
                val refresh = tokens.refreshToken ?: return Completion.Failed("Reddit gave no lasting sign-in. Try again.")
                val acct = account?.takeIf { it.clientId == config.clientId } ?: StoredAccount(UUID.randomUUID().toString(), config.clientId, config.redirectUri)
                lock.withLock { access = tokens }
                setAccount(acct.copy(sealedRefresh = seal(refresh, acct.id), username = null), publish = false)
                val name = fetchName()
                setAccount(account!!.copy(username = name))
                Completion.Done(name)
            } catch (e: RedditException) {
                lock.withLock { access = null }
                Completion.Failed(e.message ?: "Sign-in failed.")
            }
            OAuth.Callback.Foreign -> Completion.Ignored
        }
    }

    override suspend fun accessToken(forceRefresh: Boolean): String = lock.withLock {
        val cached = access
        if (!forceRefresh && cached != null && cached.expiresAt > clock()) return cached.accessToken
        val acct = account ?: throw SignInRequired("Not signed in.")
        val sealed = acct.sealedRefresh ?: throw SignInRequired("Not signed in.")
        val refresh = try {
            secrets.open(Base64.getDecoder().decode(sealed), acct.id).decodeToString()
        } catch (e: Exception) {
            // The Keystore key is gone (e.g. lock screen removed): ask again, never fall back to plaintext.
            signedOut("Sign in again: this phone's key for your Reddit sign-in is gone.")
            throw SignInRequired("Keystore key missing")
        }
        try {
            val fresh = tokenApi.refresh(acct.config, refresh)
            access = fresh
            if (fresh.refreshToken != null && fresh.refreshToken != refresh) {
                setAccount(acct.copy(sealedRefresh = seal(fresh.refreshToken!!, acct.id)), publish = false)
            }
            fresh.accessToken
        } catch (e: SignInRequired) {
            signedOut("Reddit no longer accepts your sign-in. Connect again.")
            throw e
        }
    }

    /** Forgets the tokens (and tells Reddit, best effort); the client id stays for next time. */
    suspend fun signOut() {
        val acct = account ?: return
        val refresh = acct.sealedRefresh?.let { runCatching { secrets.open(Base64.getDecoder().decode(it), acct.id).decodeToString() }.getOrNull() }
        lock.withLock { access = null }
        setAccount(acct.copy(sealedRefresh = null, username = null))
        // Offline is fine: the token is already gone from this phone.
        if (refresh != null) runCatching { tokenApi.revoke(acct.config, refresh) }.onFailure { }
    }

    /** Forgets everything, the app's client id included. */
    suspend fun forgetApp() {
        signOut()
        accountFile.delete()
        pendingFile.delete()
        account = null
        _state.value = AuthState.NoApp
    }

    private suspend fun signedOut(problem: String) {
        access = null
        val acct = account ?: return
        setAccount(acct.copy(sealedRefresh = null, username = null))
        _state.value = AuthState.Ready(acct.config, problem)
    }

    private fun seal(token: String, aad: String): String = Base64.getEncoder().encodeToString(secrets.seal(token.encodeToByteArray(), aad))

    private fun setAccount(a: StoredAccount, publish: Boolean = true) {
        account = a
        AtomicFile.write(accountFile, Wire.json.encodeToString(StoredAccount.serializer(), a))
        if (publish) _state.value = stateOf(a)
    }

    private fun stateOf(a: StoredAccount?): AuthState {
        if (a == null) return AuthState.NoApp
        val config = runCatching { a.config }.getOrNull() ?: return AuthState.NoApp
        return if (a.sealedRefresh != null && a.username != null) AuthState.SignedIn(config, a.username) else AuthState.Ready(config)
    }

    private fun readAccount(): StoredAccount? = runCatching {
        if (accountFile.exists()) Wire.json.decodeFromString(StoredAccount.serializer(), accountFile.readText()) else null
    }.getOrNull()

    private fun readPending(): PendingSignIn? = runCatching {
        if (pendingFile.exists()) Wire.json.decodeFromString(PendingSignIn.serializer(), pendingFile.readText()) else null
    }.getOrNull()

    /** The current app, for the config backup. */
    val app: ClientConfig? get() = account?.let { runCatching { it.config }.getOrNull() }

    companion object {
        const val PENDING_TTL = 10 * 60_000L
    }
}
