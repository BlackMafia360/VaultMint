package com.example.core.crypto

import kotlinx.serialization.Serializable
import org.bouncycastle.crypto.generators.Argon2BytesGenerator
import org.bouncycastle.util.encoders.Base64
import org.bouncycastle.crypto.params.Argon2Parameters
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

@Serializable
data class EncryptedBlob(
    val ciphertextBase64: String,
    val nonceBase64: String
)

object VaultCryptoEngine {

    private const val AES_GCM_TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128
    const val AES_KEY_BYTES = 32
    const val GCM_NONCE_BYTES = 12
    const val SALT_BYTES = 16

    private val secureRandom = SecureRandom()

    fun generateRandomBytes(length: Int): ByteArray {
        require(length > 0) { "Byte length must be positive" }
        return ByteArray(length).also { secureRandom.nextBytes(it) }
    }

    fun createKdfParams(
        memoryKb: Int = Argon2KdfParams.DEFAULT_MEMORY_KB,
        iterations: Int = Argon2KdfParams.DEFAULT_ITERATIONS,
        parallelism: Int = Argon2KdfParams.DEFAULT_PARALLELISM
    ): Argon2KdfParams {
        val salt = generateRandomBytes(SALT_BYTES)
        return Argon2KdfParams(
            version = Argon2KdfParams.CURRENT_KDF_VERSION,
            memoryKb = memoryKb,
            iterations = iterations,
            parallelism = parallelism,
            saltBase64 = Base64.toBase64String(salt)
        ).also { it.validate() }
    }

    fun deriveKeyArgon2id(password: CharArray, params: Argon2KdfParams): ByteArray {
        require(password.isNotEmpty()) { "Password must not be empty" }
        params.validate()
        val salt = params.decodedSalt()
        val passwordBytes = charsToUtf8Bytes(password)
        return try {
            val argonParams = Argon2Parameters.Builder(Argon2Parameters.ARGON2_id)
                .withVersion(Argon2Parameters.ARGON2_VERSION_13)
                .withSalt(salt)
                .withMemoryAsKB(params.memoryKb)
                .withIterations(params.iterations)
                .withParallelism(params.parallelism)
                .build()

            val generator = Argon2BytesGenerator()
            generator.init(argonParams)
            val output = ByteArray(AES_KEY_BYTES)
            generator.generateBytes(passwordBytes, output, 0, output.size)
            output
        } finally {
            zeroize(passwordBytes, salt)
        }
    }

    fun encryptAesGcm(
        plaintext: ByteArray,
        key: ByteArray,
        associatedData: ByteArray? = null
    ): EncryptedBlob {
        require(key.size == AES_KEY_BYTES) { "AES-256 key must be 32 bytes" }
        val nonce = generateRandomBytes(GCM_NONCE_BYTES)
        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        val keySpec = SecretKeySpec(key, "AES")
        val gcmSpec = GCMParameterSpec(GCM_TAG_BITS, nonce)
        cipher.init(Cipher.ENCRYPT_MODE, keySpec, gcmSpec)
        if (associatedData != null && associatedData.isNotEmpty()) {
            cipher.updateAAD(associatedData)
        }
        val ciphertext = cipher.doFinal(plaintext)
        return EncryptedBlob(
            ciphertextBase64 = Base64.toBase64String(ciphertext),
            nonceBase64 = Base64.toBase64String(nonce)
        )
    }

    fun decryptAesGcm(
        blob: EncryptedBlob,
        key: ByteArray,
        associatedData: ByteArray? = null
    ): ByteArray {
        require(key.size == AES_KEY_BYTES) { "AES-256 key must be 32 bytes" }
        val nonce = Base64.decode(blob.nonceBase64)
        require(nonce.size == GCM_NONCE_BYTES) { "GCM nonce must be 12 bytes" }
        val ciphertext = Base64.decode(blob.ciphertextBase64)
        require(ciphertext.size >= 16) { "Ciphertext truncated or missing authentication tag" }

        val cipher = Cipher.getInstance(AES_GCM_TRANSFORMATION)
        val keySpec = SecretKeySpec(key, "AES")
        val gcmSpec = GCMParameterSpec(GCM_TAG_BITS, nonce)
        cipher.init(Cipher.DECRYPT_MODE, keySpec, gcmSpec)
        if (associatedData != null && associatedData.isNotEmpty()) {
            cipher.updateAAD(associatedData)
        }
        return cipher.doFinal(ciphertext)
    }

    fun wrapKeyWithMasterPassword(
        dek: ByteArray,
        masterPassword: CharArray,
        params: Argon2KdfParams,
        aad: ByteArray = "vaultmint-dek-v1".toByteArray(StandardCharsets.UTF_8)
    ): EncryptedBlob {
        val kek = deriveKeyArgon2id(masterPassword, params)
        return try {
            encryptAesGcm(dek, kek, aad)
        } finally {
            zeroize(kek)
        }
    }

    fun unwrapKeyWithMasterPassword(
        wrappedDek: EncryptedBlob,
        masterPassword: CharArray,
        params: Argon2KdfParams,
        aad: ByteArray = "vaultmint-dek-v1".toByteArray(StandardCharsets.UTF_8)
    ): ByteArray {
        val kek = deriveKeyArgon2id(masterPassword, params)
        return try {
            decryptAesGcm(wrappedDek, kek, aad)
        } finally {
            zeroize(kek)
        }
    }

    fun zeroize(vararg arrays: ByteArray?) {
        arrays.forEach { it?.fill(0) }
    }

    fun zeroizeChars(chars: CharArray?) {
        chars?.fill('\u0000')
    }

    private fun charsToUtf8Bytes(chars: CharArray): ByteArray {
        val charBuffer = CharBuffer.wrap(chars)
        val byteBuffer: ByteBuffer = StandardCharsets.UTF_8.encode(charBuffer)
        val bytes = ByteArray(byteBuffer.remaining())
        byteBuffer.get(bytes)
        if (byteBuffer.hasArray()) {
            byteBuffer.array().fill(0)
        }
        return bytes
    }
}
