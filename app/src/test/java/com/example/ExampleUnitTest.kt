package com.example

import com.example.features.generator.PassphraseOptions
import com.example.features.generator.PasswordGenerator
import com.example.features.generator.PasswordOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExampleUnitTest {

    @Test
    fun `passphrase wordlist has at least 500 unique words and generates formatted passphrases`() {
        assertTrue(PasswordGenerator.PASSPHRASE_WORDS.size >= 500)
        assertEquals(
            PasswordGenerator.PASSPHRASE_WORDS.size,
            PasswordGenerator.PASSPHRASE_WORDS.toSet().size
        )

        val phrase = PasswordGenerator.generatePassphrase(
            PassphraseOptions(
                wordCount = 6,
                separator = "-",
                capitalize = true,
                includeNumber = true
            )
        )
        val parts = phrase.split("-")
        assertEquals(6, parts.size)
        assertTrue(parts.all { it.first().isUpperCase() })
        assertTrue(phrase.any { it.isDigit() })

        val est = PasswordGenerator.estimatePassphraseStrength(PassphraseOptions(wordCount = 6, includeNumber = true))
        assertTrue(est.entropyBits >= 50.0)
    }

    @Test
    fun `password generator honors length and character classes`() {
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
    }
}
