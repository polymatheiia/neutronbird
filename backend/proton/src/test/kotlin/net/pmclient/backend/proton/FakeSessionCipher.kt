package net.pmclient.backend.proton

class FakeSessionCipher : SessionCipher {
    var failDecrypt = false
    var failEncrypt = false

    override fun encrypt(plaintext: ByteArray): ByteArray {
        if (failEncrypt) throw SessionCipherException("fake encrypt failure")
        return PREFIX + plaintext
    }

    override fun decrypt(ciphertext: ByteArray): ByteArray {
        if (failDecrypt || !ciphertext.startsWith(PREFIX)) throw SessionCipherException("fake decrypt failure")
        return ciphertext.copyOfRange(PREFIX.size, ciphertext.size)
    }

    private fun ByteArray.startsWith(prefix: ByteArray) =
        size >= prefix.size && prefix.indices.all { this[it] == prefix[it] }

    private companion object {
        val PREFIX = "enc:".encodeToByteArray()
    }
}
