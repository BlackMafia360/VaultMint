package com.example.core.security

import java.util.Locale

data class PasswordPolicyResult(
    val isValid: Boolean,
    val errorMessage: String? = null
)

/**
 * Password complexity policy enforced ONLY on newly created or changed Master Passwords.
 * Existing vaults with shorter legacy passwords remain unlockable.
 */
object MasterPasswordPolicy {

    const val MIN_LENGTH = 12

    private val COMMON_PASSWORDS: Set<String> = setOf(
        "password1234",
        "password12345",
        "password123456",
        "123456789012",
        "1234567890123",
        "qwertyuiopas",
        "qwerty123456",
        "letmein12345",
        "admin1234567",
        "welcome12345",
        "iloveyou1234",
        "monkey123456",
        "dragon123456",
        "vaultmint123",
        "vaultmint1234",
        "masterpassword"
    )

    private val KEYBOARD_ROWS: List<String> = listOf(
        "qwertyuiop",
        "poiuytrewq",
        "asdfghjkl",
        "lkjhgfdsa",
        "zxcvbnm",
        "mnbvcxz",
        "1234567890",
        "0987654321"
    )

    fun validateNewPassword(password: String): PasswordPolicyResult {
        if (password.length < MIN_LENGTH) {
            return PasswordPolicyResult(
                isValid = false,
                errorMessage = "Master Password must be at least $MIN_LENGTH characters."
            )
        }
        val trimmed = password.trim()
        if (trimmed.isEmpty() || password.toSet().size < 4) {
            return PasswordPolicyResult(
                isValid = false,
                errorMessage = "Master Password has too few unique characters."
            )
        }
        if (hasRepeatedRun(password, runLength = 4)) {
            return PasswordPolicyResult(
                isValid = false,
                errorMessage = "Avoid 4 or more identical characters in a row."
            )
        }
        val lower = password.lowercase(Locale.US)
        if (lower in COMMON_PASSWORDS) {
            return PasswordPolicyResult(
                isValid = false,
                errorMessage = "Choose a stronger Master Password that is not commonly guessed."
            )
        }
        if (hasSequentialRun(lower, runLength = 5) || hasKeyboardRowRun(lower, runLength = 5)) {
            return PasswordPolicyResult(
                isValid = false,
                errorMessage = "Avoid long sequential or keyboard pattern runs like 12345, abcde, or qwerty."
            )
        }
        return PasswordPolicyResult(isValid = true)
    }

    private fun hasRepeatedRun(input: String, runLength: Int): Boolean {
        if (input.length < runLength) return false
        var streak = 1
        for (i in 1 until input.length) {
            if (input[i] == input[i - 1]) {
                streak++
                if (streak >= runLength) return true
            } else {
                streak = 1
            }
        }
        return false
    }

    private fun hasSequentialRun(lower: String, runLength: Int): Boolean {
        if (lower.length < runLength) return false
        var ascStreak = 1
        var descStreak = 1
        for (i in 1 until lower.length) {
            val prev = lower[i - 1]
            val curr = lower[i]
            val bothAlphaOrDigit = (prev.isDigit() && curr.isDigit()) || (prev in 'a'..'z' && curr in 'a'..'z')
            if (bothAlphaOrDigit && curr.code - prev.code == 1) {
                ascStreak++
                descStreak = 1
            } else if (bothAlphaOrDigit && prev.code - curr.code == 1) {
                descStreak++
                ascStreak = 1
            } else {
                ascStreak = 1
                descStreak = 1
            }
            if (ascStreak >= runLength || descStreak >= runLength) return true
        }
        return false
    }

    private fun hasKeyboardRowRun(lower: String, runLength: Int): Boolean {
        if (lower.length < runLength) return false
        for (row in KEYBOARD_ROWS) {
            for (start in 0..(row.length - runLength)) {
                val sub = row.substring(start, start + runLength)
                if (lower.contains(sub)) return true
            }
        }
        return false
    }
}
