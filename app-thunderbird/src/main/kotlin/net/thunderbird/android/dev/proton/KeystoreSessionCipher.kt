package net.thunderbird.android.dev.proton

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.IOException
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.ProviderException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import net.pmclient.backend.proton.SessionCipher
import net.pmclient.backend.proton.SessionCipherException

private const val ANDROID_KEYSTORE = "AndroidKeyStore"
private const val KEY_ALIAS = "pmclient.proton.session.v1"
private const val TRANSFORMATION = "AES/GCM/NoPadding"
private const val KEY_SIZE_BITS = 256
private const val IV_SIZE_BYTES = 12
private const val TAG_SIZE_BITS = 128
private const val TAG_SIZE_BYTES = TAG_SIZE_BITS / 8

/**
 * AES-256-GCM with a non-exportable Android Keystore key shared by all accounts. The output is
 * the 12-byte IV followed by ciphertext and tag. [associatedData] (the account id) is
 * authenticated, so a value copied from one account's storage to another does not decrypt.
 *
 * Nothing here is logged or put into an exception message: no key, IV, plaintext or ciphertext.
 */
class KeystoreSessionCipher(private val associatedData: ByteArray) : SessionCipher {
    override fun encrypt(plaintext: ByteArray): ByteArray {
        return wrapFailures(ENCRYPT_FAILED) {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            cipher.updateAAD(associatedData)
            cipher.iv + cipher.doFinal(plaintext)
        }
    }

    override fun decrypt(ciphertext: ByteArray): ByteArray {
        if (ciphertext.size < IV_SIZE_BYTES + TAG_SIZE_BYTES) {
            throw SessionCipherException(DECRYPT_FAILED)
        }
        return wrapFailures(DECRYPT_FAILED) {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                getExistingKey(),
                GCMParameterSpec(TAG_SIZE_BITS, ciphertext, 0, IV_SIZE_BYTES),
            )
            cipher.updateAAD(associatedData)
            cipher.doFinal(ciphertext, IV_SIZE_BYTES, ciphertext.size - IV_SIZE_BYTES)
        }
    }

    /**
     * Keystore access fails with checked ([GeneralSecurityException], [IOException]) and runtime
     * ([ProviderException]) exceptions alike; the contract allows only [SessionCipherException].
     * The cause is attached, the message never carries secret material.
     */
    @Suppress("ThrowsCount") // Each failure type maps to its own exception.
    private inline fun <T> wrapFailures(message: String, block: () -> T): T {
        try {
            return block()
        } catch (e: GeneralSecurityException) {
            throw SessionCipherException(message, e)
        } catch (e: IOException) {
            throw SessionCipherException(message, e)
        } catch (e: ProviderException) {
            throw SessionCipherException(message, e)
        }
    }

    private companion object {
        const val ENCRYPT_FAILED = "Proton session could not be encrypted"
        const val DECRYPT_FAILED = "Stored Proton session could not be decrypted"

        val keyLock = Any()

        fun loadKeyStore(): KeyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

        /** Encryption only: creates the key when the alias has none. */
        fun getOrCreateKey(): SecretKey = synchronized(keyLock) {
            (loadKeyStore().getKey(KEY_ALIAS, null) as SecretKey?) ?: generateKey()
        }

        /**
         * Decryption must never create a key: a spurious null for an existing alias would
         * otherwise replace the key and orphan every stored session.
         */
        fun getExistingKey(): SecretKey = synchronized(keyLock) {
            (loadKeyStore().getKey(KEY_ALIAS, null) as SecretKey?) ?: throw SessionCipherException(DECRYPT_FAILED)
        }

        fun generateKey(): SecretKey {
            val spec = KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(KEY_SIZE_BITS)
                .build()
            return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
                .apply { init(spec) }
                .generateKey()
        }
    }
}
