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
import com.xblackbytesx.upslop.security.SecretUnavailable
import java.io.File
import java.io.IOException
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable

/**
 * One Reddit account on this phone (decision 38): the app's client id it
 * was granted to, its name, and its refresh token sealed under the
 * Keystore, bound to [id] (decision 9). The client id is stored plainly:
 * for an installed app it is an identifier, printed in every sign-in URL.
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
    val signedIn: Boolean get() = sealedRefresh != null && username != null
    override fun toString() = "StoredAccount(id=$id, clientId=$clientId, username=$username, refresh=${if (sealedRefresh != null) "sealed" else "none"})"
}

/** accounts.json: every account and which one is shown. */
@Serializable
data class StoredAccounts(val accounts: List<StoredAccount> = emptyList(), val active: String? = null)

/**
 * A sign-in we started: the state nonce we expect back. Single use, ten
 * minutes. [accountId] is the account it is for; [adding] when it adds one
 * beside the account in use.
 */
@Serializable
data class PendingSignIn(
    val state: String,
    val clientId: String,
    val redirectUri: String,
    val startedAt: Long,
    val accountId: String? = null,
    val adding: Boolean = false,
)

sealed interface AuthState {
    /** No Reddit app yet: the Connect screen. */
    data object NoApp : AuthState
    /** An app, not signed in (or signed out, or the grant was revoked). */
    data class Ready(val config: ClientConfig, val problem: String? = null) : AuthState
    data class SignedIn(val config: ClientConfig, val username: String, val accountId: String) : AuthState
}

/** An account as the switcher shows it. */
data class AccountInfo(val id: String, val username: String?, val signedIn: Boolean, val active: Boolean)

/**
 * Sign-in, tokens, sign-out and switching between accounts (decisions 2,
 * 3, 9, 38). Access tokens live in memory only, one per account, each
 * refreshed under the lock, so parallel requests that all see it expire
 * cause one refresh, not ten.
 */
class Auth(
    private val dir: File,
    private val secrets: SecretCodec,
    private val tokenApi: TokenApi,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val file = File(dir, "accounts.json")
    private val pendingFile = File(dir, "pending-sign-in.json")
    private val lock = Mutex()
    private val access = ConcurrentHashMap<String, Tokens>()

    @Volatile private var stored: StoredAccounts = read()
    private val _state = MutableStateFlow(stateOf(stored))
    val state: StateFlow<AuthState> = _state.asStateFlow()
    private val _accounts = MutableStateFlow(infoOf(stored))
    val accounts: StateFlow<List<AccountInfo>> = _accounts.asStateFlow()

    val username: String? get() = (state.value as? AuthState.SignedIn)?.username

    /** The account shown: its data folder and its requests (decision 38). Null before any app is set. */
    val activeId: String? get() = stored.active

    private val active: StoredAccount? get() = stored.accounts.firstOrNull { it.id == stored.active }

    /**
     * Saves [config] and returns the URL to open in the browser. [adding]
     * signs in a further account beside the one in use, which stays shown
     * until Reddit sends the new one back.
     */
    fun begin(config: ClientConfig, adding: Boolean = false): String {
        val current = active
        val target = when {
            adding -> null
            // A different app: the old grant belongs to the old app.
            current == null || current.clientId != config.clientId || current.redirectUri != config.redirectUri -> {
                val fresh = StoredAccount(UUID.randomUUID().toString(), config.clientId, config.redirectUri)
                change { s -> s.copy(accounts = s.accounts.filterNot { it.id == current?.id && !it.signedIn } + fresh, active = fresh.id) }
                fresh.id
            }
            else -> current.id
        }
        val state = OAuth.newState()
        val pending = PendingSignIn(state, config.clientId, config.redirectUri, clock(), target, adding)
        AtomicFile.write(pendingFile, Wire.json.encodeToString(PendingSignIn.serializer(), pending))
        return OAuth.authorizeUrl(config, state)
    }

    /** Keeps the app's client id without signing in (config import on the Connect screen). */
    fun setApp(config: ClientConfig) {
        val current = active
        if (current?.clientId == config.clientId && current.redirectUri == config.redirectUri) return
        if (current?.signedIn == true) return
        val fresh = StoredAccount(UUID.randomUUID().toString(), config.clientId, config.redirectUri)
        change { s -> s.copy(accounts = s.accounts.filterNot { it.id == current?.id } + fresh, active = fresh.id) }
    }

    sealed interface Completion {
        /** Signed in as [username]; [again] when that account was already on this phone. */
        data class Done(val username: String, val adding: Boolean, val again: Boolean) : Completion
        data class Failed(val message: String, val adding: Boolean) : Completion
        /** Not ours: ignore without a word (decision 9). */
        data object Ignored : Completion
    }

    /**
     * Finishes the sign-in Reddit redirected back from. [fetchName] asks
     * Reddit who signed in, with that sign-in's own token.
     */
    suspend fun complete(uri: String, fetchName: suspend (TokenSource) -> String): Completion {
        val pending = readPending() ?: return Completion.Ignored
        val config = runCatching { ClientConfig(pending.clientId, pending.redirectUri) }.getOrNull() ?: return Completion.Ignored
        val result = OAuth.parseCallback(uri, pending.state, config)
        if (result is OAuth.Callback.Foreign) return Completion.Ignored
        pendingFile.delete()
        val adding = pending.adding
        if (clock() - pending.startedAt > PENDING_TTL) return Completion.Failed("That sign-in took too long. Try again.", adding)
        return when (result) {
            is OAuth.Callback.Refused -> Completion.Failed(
                if (result.error == "access_denied") "You declined on Reddit, so that account is not connected." else "Reddit refused the sign-in (${result.error}).",
                adding,
            )
            is OAuth.Callback.Code -> try {
                val tokens = tokenApi.exchange(config, result.code)
                val refresh = tokens.refreshToken ?: return Completion.Failed("Reddit gave no lasting sign-in. Try again.", adding)
                val name = fetchName { tokens.accessToken }
                lock.withLock {
                    // The same Reddit account signed in again takes its old place, data and all.
                    val same = stored.accounts.firstOrNull { it.username.equals(name, ignoreCase = true) && it.clientId == config.clientId }
                    val base = same
                        ?: stored.accounts.firstOrNull { it.id == pending.accountId && it.clientId == config.clientId && !it.signedIn }
                        ?: StoredAccount(UUID.randomUUID().toString(), config.clientId, config.redirectUri)
                    val acct = base.copy(username = name, sealedRefresh = seal(refresh, base.id), redirectUri = config.redirectUri)
                    access[acct.id] = tokens
                    // A record made for this sign-in that turned out to be another account goes.
                    change { s ->
                        val rest = s.accounts.filterNot { it.id == acct.id || (it.id == pending.accountId && !it.signedIn) }
                        StoredAccounts(rest + acct, acct.id)
                    }
                    Completion.Done(name, adding, again = adding && same?.signedIn == true)
                }
            } catch (e: RedditException) {
                Completion.Failed(e.message ?: "Sign-in failed.", adding)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // No connection, or the Keystore refused to seal the token: say so, never leave the screen signing in.
                Completion.Failed(if (e is IOException) "Can't reach Reddit. Check your connection." else "Sign-in failed (${e.javaClass.simpleName}).", adding)
            }
            OAuth.Callback.Foreign -> Completion.Ignored
        }
    }

    /** Shows [id]'s content from now on (decision 38). */
    fun switchTo(id: String) {
        if (stored.accounts.none { it.id == id } || stored.active == id) return
        change { it.copy(active = id) }
    }

    /**
     * Requests for account [id] only, never another's: a request started
     * before a switch keeps the token it began with (decision 38).
     */
    fun tokens(id: String): TokenSource = TokenSource { force -> accessToken(id, force) }

    private suspend fun accessToken(id: String, forceRefresh: Boolean): String = lock.withLock {
        val cached = access[id]
        if (!forceRefresh && cached != null && cached.expiresAt > clock()) return cached.accessToken
        val acct = stored.accounts.firstOrNull { it.id == id } ?: throw SignInRequired("Not signed in.")
        val sealed = acct.sealedRefresh ?: throw SignInRequired("Not signed in.")
        val (refresh, old) = try {
            secrets.openWithVersion(Base64.getDecoder().decode(sealed), acct.id)
        } catch (e: SecretUnavailable) {
            if (!e.permanent) {
                // Locked phone or a Keystore hiccup (decision 37): the sign-in is fine, only not readable now.
                throw RedditException(0, "Unlock your phone to reach Reddit.")
            }
            // The Keystore key is gone (e.g. lock screen removed): ask again, never fall back to plaintext.
            signedOut(acct.id, "Sign in again: this phone's key for your Reddit sign-in is gone.")
            throw SignInRequired("Keystore key missing")
        }
        val token = refresh.decodeToString()
        try {
            val fresh = tokenApi.refresh(acct.config, token)
            // Signed out meanwhile: the answer is nobody's.
            if (stored.accounts.none { it.id == id && it.sealedRefresh == sealed }) throw SignInRequired("Not signed in.")
            access[id] = fresh
            val next = fresh.refreshToken ?: token
            // A new refresh token, or one still sealed under the old key (decision 37): seal it now,
            // unless you signed out while Reddit was answering.
            // Not sealed (a locked phone)? This request can still go ahead; the next refresh tries again.
            if (next != token || old) {
                runCatching { seal(next, acct.id) }.onSuccess { new ->
                    change { s -> s.with(id) { a -> if (a.sealedRefresh == sealed) a.copy(sealedRefresh = new) else a } }
                }
            }
            fresh.accessToken
        } catch (e: SignInRequired) {
            if (stored.accounts.any { it.id == id && it.sealedRefresh == sealed }) signedOut(acct.id, "Reddit no longer accepts the sign-in of u/${acct.username}. Connect again.")
            throw e
        }
    }

    /**
     * Signs [id] out (and tells Reddit, best effort). Another signed-in
     * account takes its place; with none left the client id stays for
     * next time. [forget] deletes that account's data; it runs before
     * Reddit is told, which may take a while.
     */
    suspend fun signOut(id: String? = stored.active, forget: suspend (String) -> Unit = {}) {
        val acct = stored.accounts.firstOrNull { it.id == id } ?: return
        val refresh = acct.sealedRefresh?.let { runCatching { secrets.open(Base64.getDecoder().decode(it), acct.id).decodeToString() }.getOrNull() }
        access.remove(acct.id)
        change { s ->
            val others = s.accounts.filter { it.id != acct.id }
            when {
                others.isEmpty() -> StoredAccounts(listOf(acct.copy(sealedRefresh = null, username = null)), acct.id)
                s.active == acct.id -> StoredAccounts(others, (others.firstOrNull { it.signedIn } ?: others.first()).id)
                else -> s.copy(accounts = others)
            }
        }
        forget(acct.id)
        // Offline is fine: the token is already gone from this phone.
        if (refresh != null) runCatching { tokenApi.revoke(acct.config, refresh) }
    }

    /** Reddit or the Keystore ended [id]'s sign-in: it stays listed, to sign in again. */
    private fun signedOut(id: String, problem: String) {
        access.remove(id)
        val acct = stored.accounts.firstOrNull { it.id == id } ?: return
        change { it.with(id) { a -> a.copy(sealedRefresh = null) } }
        if (stored.active == id) _state.value = AuthState.Ready(acct.config, problem)
    }

    private fun seal(token: String, aad: String): String = Base64.getEncoder().encodeToString(secrets.seal(token.encodeToByteArray(), aad))

    private fun StoredAccounts.with(id: String, f: (StoredAccount) -> StoredAccount) =
        copy(accounts = accounts.map { if (it.id == id) f(it) else it })

    /** Every change goes through here, one at a time: a token refresh in the background may meet a switch or a sign-out. */
    @Synchronized
    private fun change(f: (StoredAccounts) -> StoredAccounts) {
        val s = f(stored)
        stored = s
        AtomicFile.write(file, Wire.json.encodeToString(StoredAccounts.serializer(), s))
        _state.value = stateOf(s)
        _accounts.value = infoOf(s)
    }

    private fun stateOf(s: StoredAccounts): AuthState {
        val a = s.accounts.firstOrNull { it.id == s.active } ?: return AuthState.NoApp
        val config = runCatching { a.config }.getOrNull() ?: return AuthState.NoApp
        return if (a.signedIn) AuthState.SignedIn(config, a.username!!, a.id) else AuthState.Ready(config)
    }

    private fun infoOf(s: StoredAccounts): List<AccountInfo> =
        s.accounts.filter { it.username != null }.map { AccountInfo(it.id, it.username, it.signedIn, it.id == s.active) }

    /** accounts.json, or the single account.json of 0.5.0 and before (decision 38). */
    private fun read(): StoredAccounts {
        runCatching { if (file.exists()) return Wire.json.decodeFromString(StoredAccounts.serializer(), file.readText()) }
        val legacy = File(dir, LEGACY_FILE)
        val one = runCatching { if (legacy.exists()) Wire.json.decodeFromString(StoredAccount.serializer(), legacy.readText()) else null }.getOrNull()
            ?: return StoredAccounts()
        val s = StoredAccounts(listOf(one), one.id)
        AtomicFile.write(file, Wire.json.encodeToString(StoredAccounts.serializer(), s))
        legacy.delete()
        return s
    }

    private fun readPending(): PendingSignIn? = runCatching {
        if (pendingFile.exists()) Wire.json.decodeFromString(PendingSignIn.serializer(), pendingFile.readText()) else null
    }.getOrNull()

    /** The current app, for the config backup. */
    val app: ClientConfig? get() = active?.let { runCatching { it.config }.getOrNull() }

    companion object {
        const val PENDING_TTL = 10 * 60_000L

        /** Where 0.5.0 and before kept the one account. */
        const val LEGACY_FILE = "account.json"
    }
}
