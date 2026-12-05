package net.pmclient.backend.proton

/**
 * Encrypts the stored Proton session. The key lives outside the account storage, so a copy of
 * the storage alone does not reveal the session.
 */
interface SessionCipher {
    fun encrypt(plaintext: ByteArray): ByteArray

    /** @throws SessionCipherException on any failure (wrong key, corrupt or truncated input). */
    fun decrypt(ciphertext: ByteArray): ByteArray
}

/** Thrown by [SessionCipher.decrypt]. The message never contains key or data material. */
class SessionCipherException(message: String, cause: Throwable? = null) : Exception(message, cause)
