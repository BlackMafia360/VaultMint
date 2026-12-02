package com.example

import com.example.core.crypto.Argon2KdfParams
import com.example.core.crypto.VaultCryptoEngine
import com.example.features.generator.PasswordGenerator
import com.example.features.generator.PasswordOptions
import org.bouncycastle.util.encoders.Base64
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets
import java.security.GeneralSecurityException

class VaultCryptoEngineTest {

    private val fastTestParams = VaultCryptoEngine.createKdfParams(
        memoryKb = Argon2KdfParams.MIN_MEMORY_KB,
        iterations = 1,
        parallelism = 1
    )

    @Test
    fun `wrap and unwrap DEK with correct and incorrect master password`() {
        val dek = VaultCryptoEngine.generateRandomBytes(32)
        val wrapped = VaultCryptoEngine.wrapKeyWithMasterPassword(
            dek = dek,
            masterPassword = "CorrectHorseBatteryStaple!".toCharArray(),
            params = fastTestParams
        )

        val unwrapped = VaultCryptoEngine.unwrapKeyWithMasterPassword(
            wrappedDek = wrapped,
            masterPassword = "CorrectHorseBatteryStaple!".toCharArray(),
            params = fastTestParams
        )
        assertArrayEquals(dek, unwrapped)

        assertThrows(GeneralSecurityException::class.java) {
            VaultCryptoEngine.unwrapKeyWithMasterPassword(
                wrappedDek = wrapped,
                masterPassword = "WrongPassword123".toCharArray(),
                params = fastTestParams
            )
        }
    }

    @Test
    fun `aes gcm rejects tampered ciphertext wrong key and mismatched AAD`() {
        val key = VaultCryptoEngine.generateRandomBytes(32)
        val wrongKey = VaultCryptoEngine.generateRandomBytes(32)
        val plaintext = "synthetic-secret-token-value".toByteArray(StandardCharsets.UTF_8)
        val aad = "item-1:API_KEY".toByteArray(StandardCharsets.UTF_8)

        val blob = VaultCryptoEngine.encryptAesGcm(plaintext, key, aad)
        val decrypted = VaultCryptoEngine.decryptAesGcm(blob, key, aad)
        assertArrayEquals(plaintext, decrypted)

        assertThrows(GeneralSecurityException::class.java) {
            VaultCryptoEngine.decryptAesGcm(blob, wrongKey, aad)
        }

        assertThrows(GeneralSecurityException::class.java) {
            VaultCryptoEngine.decryptAesGcm(blob, key, "item-2:API_KEY".toByteArray(StandardCharsets.UTF_8))
        }

        val rawCipher = Base64.decode(blob.ciphertextBase64)
        rawCipher[0] = (rawCipher[0].toInt() xor 0xFF).toByte()
        val tampered = blob.copy(ciphertextBase64 = Base64.toBase64String(rawCipher))
        assertThrows(GeneralSecurityException::class.java) {
            VaultCryptoEngine.decryptAesGcm(tampered, key, aad)
        }
    }

    @Test
    fun `unique nonces generated per encryption`() {
        val key = VaultCryptoEngine.generateRandomBytes(32)
        val data = "nonce-check".toByteArray(StandardCharsets.UTF_8)
        val nonces = (1..25).map { VaultCryptoEngine.encryptAesGcm(data, key).nonceBase64 }.toSet()
        assertEquals(25, nonces.size)
    }

    @Test
    fun `kdf parameter validation rejects unsafe bounds`() {
        val validSalt = fastTestParams.saltBase64
        assertThrows(IllegalArgumentException::class.java) {
            Argon2KdfParams(version = 99, saltBase64 = validSalt).validate()
        }
        assertThrows(IllegalArgumentException::class.java) {
            Argon2KdfParams(memoryKb = 1024, saltBase64 = validSalt).validate()
        }
        assertThrows(IllegalArgumentException::class.java) {
            Argon2KdfParams(iterations = 0, saltBase64 = validSalt).validate()
        }
        assertThrows(IllegalArgumentException::class.java) {
            Argon2KdfParams(parallelism = 64, saltBase64 = validSalt).validate()
        }
    }

    @Test
    fun `password rewrapping preserves DEK`() {
        val dek = VaultCryptoEngine.generateRandomBytes(32)
        val oldParams = fastTestParams
        val oldWrapped = VaultCryptoEngine.wrapKeyWithMasterPassword(dek, "InitialPass123!".toCharArray(), oldParams)
        val recoveredDek = VaultCryptoEngine.unwrapKeyWithMasterPassword(oldWrapped, "InitialPass123!".toCharArray(), oldParams)

        val newParams = VaultCryptoEngine.createKdfParams(Argon2KdfParams.MIN_MEMORY_KB, 1, 1)
        val newWrapped = VaultCryptoEngine.wrapKeyWithMasterPassword(recoveredDek, "RotatedPass456!".toCharArray(), newParams)
        assertNotEquals(oldWrapped.ciphertextBase64, newWrapped.ciphertextBase64)

        val finalDek = VaultCryptoEngine.unwrapKeyWithMasterPassword(newWrapped, "RotatedPass456!".toCharArray(), newParams)
        assertArrayEquals(dek, finalDek)
    }

    @Test
    fun `password generator obeys length and character constraints`() {
        val pw = PasswordGenerator.generate(
            PasswordOptions(
                length = 24,
                includeUppercase = true,
                includeLowercase = true,
                includeNumbers = true,
                includeSymbols = true
            )
        )
        assertEquals(24, pw.length)
        assertTrue(pw.any { it.isUpperCase() })
        assertTrue(pw.any { it.isLowerCase() })
        assertTrue(pw.any { it.isDigit() })
        assertTrue(pw.any { !it.isLetterOrDigit() })
    }
}
