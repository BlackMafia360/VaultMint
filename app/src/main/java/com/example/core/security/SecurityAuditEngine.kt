package com.example.core.security

import com.example.data.models.DecryptedVaultItem
import com.example.data.models.VaultSecretPayload
import com.example.features.autofill.VaultMintAutofillService
import com.example.features.generator.PasswordGenerator
import com.example.features.generator.PasswordStrengthLabel

data class SecurityAuditReport(
    val totalPasswordItems: Int,
    val score: Int,
    val breachedItems: List<DecryptedVaultItem>,
    val reusedItems: List<DecryptedVaultItem>,
    val weakItems: List<DecryptedVaultItem>,
    val oldPasswordItems: List<DecryptedVaultItem>,
    val missing2faItems: List<DecryptedVaultItem>
) {
    val totalIssueCount: Int
        get() = breachedItems.size + reusedItems.size + weakItems.size + oldPasswordItems.size + missing2faItems.size
}

object SecurityAuditEngine {

    const val OLD_PASSWORD_THRESHOLD_MILLIS: Long = 180L * 24L * 60L * 60L * 1000L

    fun analyze(
        items: List<DecryptedVaultItem>,
        breachedItemIds: Set<String> = emptySet(),
        linkedAppBindings: Map<String, Set<String>> = emptyMap(),
        linkedWebBindings: Map<String, Set<String>> = emptyMap(),
        nowMillis: Long = System.currentTimeMillis()
    ): SecurityAuditReport {
        val passwordItems = items.filter { it.payload is VaultSecretPayload.PasswordAccount }
        if (passwordItems.isEmpty()) {
            return SecurityAuditReport(
                totalPasswordItems = 0,
                score = 100,
                breachedItems = emptyList(),
                reusedItems = emptyList(),
                weakItems = emptyList(),
                oldPasswordItems = emptyList(),
                missing2faItems = emptyList()
            )
        }

        val breached = passwordItems.filter { it.id in breachedItemIds }

        val pwFrequency = passwordItems
            .map { (it.payload as VaultSecretPayload.PasswordAccount).password }
            .filter { it.isNotEmpty() }
            .groupingBy { it }
            .eachCount()

        val reused = passwordItems.filter {
            val pw = (it.payload as VaultSecretPayload.PasswordAccount).password
            pw.isNotEmpty() && (pwFrequency[pw] ?: 0) > 1
        }

        val weak = passwordItems.filter {
            val pw = (it.payload as VaultSecretPayload.PasswordAccount).password
            if (pw.isEmpty()) {
                false
            } else {
                val label = PasswordGenerator.estimateStrength(pw).label
                label == PasswordStrengthLabel.WEAK || label == PasswordStrengthLabel.FAIR
            }
        }

        val old = passwordItems.filter { item ->
            val p = item.payload as VaultSecretPayload.PasswordAccount
            val refTs = p.passwordUpdatedAt.takeIf { it > 0L } ?: item.updatedAt
            refTs > 0L && (nowMillis - refTs) > OLD_PASSWORD_THRESHOLD_MILLIS
        }

        val authenticators = items.filter { it.payload is VaultSecretPayload.AuthenticatorAccount }
        val missing2fa = passwordItems.filter { item ->
            val p = item.payload as VaultSecretPayload.PasswordAccount
            val host = VaultMintAutofillService.extractHost(p.websiteUrl)
            if (host.isBlank() || !host.contains('.')) {
                false
            } else {
                val supportsKnown2fa = VaultMintAutofillService.OFFICIAL_DOMAIN_ISSUERS.keys.any { officialDomain ->
                    VaultMintAutofillService.isExactOrSubdomainMatch(pageHost = host, savedHost = officialDomain)
                }
                if (!supportsKnown2fa) {
                    false
                } else {
                    val hasMatching2fa = VaultMintAutofillService.filterMatchingAuthenticators(
                        items = authenticators,
                        trustedWebDomain = host,
                        packageName = null,
                        certSha256 = null,
                        linkedAppBindings = linkedAppBindings,
                        linkedWebBindings = linkedWebBindings
                    ).isNotEmpty()
                    !hasMatching2fa
                }
            }
        }

        var score = 100
        score -= (breached.size * 20).coerceAtMost(45)
        score -= (weak.size * 12).coerceAtMost(30)
        score -= (reused.size * 10).coerceAtMost(25)
        score -= (old.size * 4).coerceAtMost(12)
        score -= (missing2fa.size * 5).coerceAtMost(15)

        return SecurityAuditReport(
            totalPasswordItems = passwordItems.size,
            score = score.coerceIn(0, 100),
            breachedItems = breached,
            reusedItems = reused,
            weakItems = weak,
            oldPasswordItems = old,
            missing2faItems = missing2fa
        )
    }
}
