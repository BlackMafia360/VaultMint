package com.example.features.generator

import java.security.SecureRandom
import kotlin.math.log2

data class PasswordOptions(
    val length: Int = 20,
    val includeUppercase: Boolean = true,
    val includeLowercase: Boolean = true,
    val includeNumbers: Boolean = true,
    val includeSymbols: Boolean = true
)

enum class PasswordStrengthLabel(val label: String) {
    WEAK("Weak"),
    FAIR("Fair"),
    STRONG("Strong"),
    VERY_STRONG("Very Strong")
}

data class PasswordStrengthEstimate(
    val entropyBits: Double,
    val label: PasswordStrengthLabel
)

object PasswordGenerator {

    private const val UPPER = "ABCDEFGHIJKLMNOPQRSTUVWXYZ"
    private const val LOWER = "abcdefghijklmnopqrstuvwxyz"
    private const val NUMBERS = "0123456789"
    private const val SYMBOLS = "!@#$%^&*()-_=+[]{};:,.<>?"

    private val secureRandom = SecureRandom()

    fun generate(options: PasswordOptions): String {
        val pools = buildList {
            if (options.includeUppercase) add(UPPER)
            if (options.includeLowercase) add(LOWER)
            if (options.includeNumbers) add(NUMBERS)
            if (options.includeSymbols) add(SYMBOLS)
        }
        require(pools.isNotEmpty()) { "Select at least one character type" }
        val targetLength = options.length.coerceIn(8, 64)

        val chars = ArrayList<Char>(targetLength)
        pools.take(targetLength).forEach { pool ->
            chars.add(pool[secureRandom.nextInt(pool.length)])
        }

        val combinedPool = pools.joinToString(separator = "")
        while (chars.size < targetLength) {
            chars.add(combinedPool[secureRandom.nextInt(combinedPool.length)])
        }

        // Fisher-Yates shuffle using SecureRandom
        for (i in chars.lastIndex downTo 1) {
            val j = secureRandom.nextInt(i + 1)
            val tmp = chars[i]
            chars[i] = chars[j]
            chars[j] = tmp
        }

        return String(chars.toCharArray())
    }

    fun estimateStrength(password: String): PasswordStrengthEstimate {
        if (password.isEmpty()) {
            return PasswordStrengthEstimate(0.0, PasswordStrengthLabel.WEAK)
        }
        var poolSize = 0
        if (password.any { it in UPPER }) poolSize += UPPER.length
        if (password.any { it in LOWER }) poolSize += LOWER.length
        if (password.any { it in NUMBERS }) poolSize += NUMBERS.length
        if (password.any { it in SYMBOLS || !it.isLetterOrDigit() }) poolSize += SYMBOLS.length
        if (poolSize == 0) poolSize = 26

        val entropy = password.length * log2(poolSize.toDouble())
        val label = when {
            entropy < 45.0 -> PasswordStrengthLabel.WEAK
            entropy < 65.0 -> PasswordStrengthLabel.FAIR
            entropy < 90.0 -> PasswordStrengthLabel.STRONG
            else -> PasswordStrengthLabel.VERY_STRONG
        }
        return PasswordStrengthEstimate(entropyBits = entropy, label = label)
    }
}
