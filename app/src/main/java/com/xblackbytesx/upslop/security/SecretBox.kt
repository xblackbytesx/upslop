// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyPermanentlyInvalidatedException
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Seals and opens secrets bound to an owner id. */
interface SecretCodec {
    fun seal(plain: ByteArray, aad: String): ByteArray
    fun open(sealed: ByteArray, aad: String): ByteArray

    /** Opens [sealed]; the flag is true when it was sealed under an older key and should be sealed again. */
    fun openWithVersion(sealed: ByteArray, aad: String): Pair<ByteArray, Boolean> = open(sealed, aad) to false
}

/**
 * Seals secrets (the Reddit refresh tokens) with AES-256-GCM under a key that never leaves
 * this phone's Keystore (decision 9):
 *
 * - StrongBox when the phone has one, the TEE otherwise.
 * - Usable from the first unlock after a restart, like the app's own
 *   files, also while the screen is locked (decision 37): the inbox check
 *   runs in your pocket. Version 1 keys needed the phone unlocked at that
 *   moment; their secrets still open while unlocked and are sealed again
 *   under the version 2 key.
 * - Each secret is bound to its owner with associated data ([aad], the
 *   account id), so a sealed key copied onto another account does not open.
 *
 * Wire format: version byte, 12-byte IV, ciphertext + 16-byte tag.
 */
class SecretBox(private val alias: String = "upslop.secrets.v2", private val oldAlias: String = "upslop.secrets.v1") : SecretCodec {

    override fun seal(plain: ByteArray, aad: String): ByteArray {
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        cipher.updateAAD(aad.toByteArray())
        val iv = cipher.iv
        check(iv.size == IV_BYTES)
        val sealed = cipher.doFinal(plain)
        return byteArrayOf(VERSION) + iv + sealed
    }

    override fun open(sealed: ByteArray, aad: String): ByteArray = openWithVersion(sealed, aad).first

    /**
     * Throws [SecretUnavailable]: permanent when the key is gone (Keystore
     * cleared, lock screen removed) or the data was tampered with; not
     * permanent when the Keystore only refuses for now (a version 1 key
     * while the phone is locked, a Keystore hiccup). Only a permanent one
     * may end a sign-in (decision 37).
     */
    override fun openWithVersion(sealed: ByteArray, aad: String): Pair<ByteArray, Boolean> {
        if (sealed.size < 1 + IV_BYTES + 16) throw SecretUnavailable("unknown format", permanent = true)
        val old = when (sealed[0]) {
            VERSION -> false
            OLD_VERSION -> true
            else -> throw SecretUnavailable("unknown format", permanent = true)
        }
        return try {
            val key = existingKey(if (old) oldAlias else alias) ?: throw SecretUnavailable("key missing", permanent = true)
            val cipher = Cipher.getInstance(TRANSFORM)
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, sealed, 1, IV_BYTES))
            cipher.updateAAD(aad.toByteArray())
            cipher.doFinal(sealed, 1 + IV_BYTES, sealed.size - 1 - IV_BYTES) to old
        } catch (e: KeyPermanentlyInvalidatedException) {
            throw SecretUnavailable(e.javaClass.simpleName, permanent = true)
        } catch (e: AEADBadTagException) {
            throw SecretUnavailable(e.javaClass.simpleName, permanent = true)
        } catch (e: GeneralSecurityException) {
            throw SecretUnavailable(e.javaClass.simpleName, permanent = false)
        } catch (e: ProviderException) {
            throw SecretUnavailable(e.javaClass.simpleName, permanent = false)
        }
    }

    private fun keyStore() = KeyStore.getInstance(KEYSTORE).apply { load(null) }

    private fun existingKey(name: String): SecretKey? = (keyStore().getEntry(name, null) as? KeyStore.SecretKeyEntry)?.secretKey

    @Synchronized
    private fun key(): SecretKey = existingKey(alias) ?: generate(strongBox = true)

    private fun generate(strongBox: Boolean): SecretKey {
        val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .setIsStrongBoxBacked(strongBox)
            .build()
        return try {
            KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).run {
                init(spec)
                generateKey()
            }
        } catch (e: StrongBoxUnavailableException) {
            if (!strongBox) throw e
            generate(strongBox = false)
        }
    }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val TRANSFORM = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val VERSION: Byte = 2
        const val OLD_VERSION: Byte = 1
    }
}

/** [permanent]: the secret will never open again; otherwise it may open later (decision 37). */
class SecretUnavailable(reason: String, val permanent: Boolean = true) : Exception(reason)
