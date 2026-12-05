package net.thunderbird.android.dev.proton

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.GeneralSecurityException
import java.security.KeyStore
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
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key())
            cipher.updateAAD(associatedData)
            cipher.iv + cipher.doFinal(plaintext)
        } catch (e: GeneralSecurityException) {
            throw SessionCipherException("Proton session could not be encrypted", e)
        }
    }

    override fun decrypt(ciphertext: ByteArray): ByteArray {
        if (ciphertext.size < IV_SIZE_BYTES + TAG_SIZE_BYTES) {
            throw SessionCipherException("Stored Proton session could not be decrypted")
        }
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_SIZE_BITS, ciphertext, 0, IV_SIZE_BYTES))
            cipher.updateAAD(associatedData)
            cipher.doFinal(ciphertext, IV_SIZE_BYTES, ciphertext.size - IV_SIZE_BYTES)
        } catch (e: GeneralSecurityException) {
            throw SessionCipherException("Stored Proton session could not be decrypted", e)
        }
    }

    private fun key(): SecretKey = getOrCreateKey()

    private companion object {
        val keyLock = Any()

        fun getOrCreateKey(): SecretKey = synchronized(keyLock) {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            (keyStore.getKey(KEY_ALIAS, null) as SecretKey?) ?: generateKey()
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
