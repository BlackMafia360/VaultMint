package com.example.core.crypto

import kotlinx.serialization.Serializable
import org.bouncycastle.util.encoders.Base64

@Serializable
data class Argon2KdfParams(
    val version: Int = CURRENT_KDF_VERSION,
    val memoryKb: Int = DEFAULT_MEMORY_KB,
    val iterations: Int = DEFAULT_ITERATIONS,
    val parallelism: Int = DEFAULT_PARALLELISM,
    val saltBase64: String
) {
    fun validate() {
        require(version == CURRENT_KDF_VERSION) {
            "Unsupported KDF version: $version"
        }
        require(memoryKb in MIN_MEMORY_KB..MAX_MEMORY_KB) {
            "Argon2id memory parameter out of safe bounds: $memoryKb KB"
        }
        require(iterations in MIN_ITERATIONS..MAX_ITERATIONS) {
            "Argon2id iterations parameter out of safe bounds: $iterations"
        }
        require(parallelism in MIN_PARALLELISM..MAX_PARALLELISM) {
            "Argon2id parallelism parameter out of safe bounds: $parallelism"
        }
        val decodedSalt = try {
            Base64.decode(saltBase64)
        } catch (e: Exception) {
            throw IllegalArgumentException("Malformed KDF salt encoding", e)
        }
        require(decodedSalt.size in MIN_SALT_BYTES..MAX_SALT_BYTES) {
            "Argon2id salt length out of safe bounds: ${decodedSalt.size} bytes"
        }
    }

    fun decodedSalt(): ByteArray {
        validate()
        return Base64.decode(saltBase64)
    }

    companion object {
        const val CURRENT_KDF_VERSION = 1
        const val DEFAULT_MEMORY_KB = 32768 // 32 MiB benchmarked mobile baseline
        const val DEFAULT_ITERATIONS = 3
        const val DEFAULT_PARALLELISM = 1

        const val MIN_MEMORY_KB = 8192
        const val MAX_MEMORY_KB = 262144
        const val MIN_ITERATIONS = 1
        const val MAX_ITERATIONS = 20
        const val MIN_PARALLELISM = 1
        const val MAX_PARALLELISM = 8
        const val MIN_SALT_BYTES = 16
        const val MAX_SALT_BYTES = 64
    }
}
