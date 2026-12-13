package com.example.features.autofill

import android.app.assist.AssistStructure
import android.view.autofill.AutofillId
import com.example.data.models.DecryptedVaultItem
import com.example.data.models.VaultSecretPayload
import java.util.Locale

data class ExtractedSaveSubmission(
    val username: String,
    val password: String,
    val webDomain: String?,
    val packageName: String?
)

sealed interface AutofillSaveDecision {
    data object IgnoreBlankPassword : AutofillSaveDecision
    data object AlreadyUpToDate : AutofillSaveDecision
    data class CreateNew(
        val payload: VaultSecretPayload.PasswordAccount,
        val linkNativeApp: Boolean
    ) : AutofillSaveDecision
    data class UpdateExisting(
        val existingId: String,
        val payload: VaultSecretPayload.PasswordAccount,
        val isFavorite: Boolean,
        val linkNativeApp: Boolean
    ) : AutofillSaveDecision
}

object AutofillSavePlanner {

    fun extractSubmission(
        structure: AssistStructure,
        fields: ParsedAutofillFields
    ): ExtractedSaveSubmission {
        var usernameText = ""
        var passwordText = ""

        fun findValues(node: AssistStructure.ViewNode) {
            val id = node.autofillId
            val valueText = node.autofillValue?.let {
                if (it.isText) it.textValue?.toString().orEmpty() else ""
            }.orEmpty().ifBlank { node.text?.toString().orEmpty() }

            if (id != null && valueText.isNotEmpty()) {
                when (id) {
                    fields.passwordId -> if (passwordText.isEmpty()) passwordText = valueText
                    fields.usernameId -> if (usernameText.isEmpty()) usernameText = valueText
                }
            }
            for (i in 0 until node.childCount) {
                findValues(node.getChildAt(i))
            }
        }

        for (i in 0 until structure.windowNodeCount) {
            findValues(structure.getWindowNodeAt(i).rootViewNode)
        }

        return ExtractedSaveSubmission(
            username = usernameText.trim(),
            password = passwordText,
            webDomain = fields.webDomain,
            packageName = fields.packageName
        )
    }

    fun planSaveDecision(
        existingItems: List<DecryptedVaultItem>,
        submission: ExtractedSaveSubmission,
        domainTrusted: Boolean,
        callingCertSha256: String?,
        linkedAppBindings: Map<String, Set<String>>,
        preferredServiceName: String? = null
    ): AutofillSaveDecision {
        if (submission.password.isEmpty()) {
            return AutofillSaveDecision.IgnoreBlankPassword
        }

        val trustedHost = if (domainTrusted) {
            VaultMintAutofillService.extractHost(submission.webDomain.orEmpty())
        } else {
            ""
        }
        val cleanPkg = submission.packageName?.trim().orEmpty()
        val hasAppContext = trustedHost.isBlank() && cleanPkg.isNotBlank() && !callingCertSha256.isNullOrBlank()

        val candidates = VaultMintAutofillService.filterMatchingAccounts(
            items = existingItems,
            trustedWebDomain = if (domainTrusted) submission.webDomain else null,
            packageName = submission.packageName,
            certSha256 = callingCertSha256,
            linkedAppBindings = linkedAppBindings
        )

        val normUser = submission.username.trim().lowercase(Locale.US)
        val matchedItem = candidates.firstOrNull { item ->
            val p = item.payload as? VaultSecretPayload.PasswordAccount ?: return@firstOrNull false
            val existingUser = p.username.trim().lowercase(Locale.US)
            val existingEmail = p.email.trim().lowercase(Locale.US)
            if (normUser.isBlank()) {
                true
            } else {
                existingUser == normUser || existingEmail == normUser || (existingUser.isBlank() && existingEmail.isBlank())
            }
        } ?: if (normUser.isBlank()) candidates.firstOrNull() else null

        if (matchedItem != null) {
            val existing = matchedItem.payload as VaultSecretPayload.PasswordAccount
            val effectiveUser = submission.username.trim()
            val shouldUpdateUser = effectiveUser.isNotBlank() &&
                existing.username.isBlank() &&
                existing.email.isBlank()
            val samePassword = existing.password == submission.password
            if (samePassword && !shouldUpdateUser) {
                return AutofillSaveDecision.AlreadyUpToDate
            }
            val (updatedUser, updatedEmail) = if (shouldUpdateUser) {
                splitUsernameEmail(effectiveUser)
            } else {
                existing.username to existing.email
            }
            return AutofillSaveDecision.UpdateExisting(
                existingId = matchedItem.id,
                payload = existing.copy(
                    username = updatedUser,
                    email = updatedEmail,
                    password = submission.password,
                    websiteUrl = existing.websiteUrl.ifBlank {
                        if (trustedHost.contains('.')) "https://$trustedHost" else ""
                    }
                ),
                isFavorite = matchedItem.isFavorite,
                linkNativeApp = hasAppContext
            )
        }

        val derivedName = preferredServiceName?.trim()?.takeIf { it.isNotBlank() }
            ?: trustedHost.takeIf { it.isNotBlank() }
                ?.substringBefore('.')
                ?.replaceFirstChar { it.uppercase() }
            ?: cleanPkg.substringAfterLast('.').takeIf { it.isNotBlank() }
                ?.replaceFirstChar { it.uppercase() }
            ?: "Saved Login"

        val (username, email) = splitUsernameEmail(submission.username.trim())
        val websiteUrl = when {
            trustedHost.contains('.') -> "https://$trustedHost"
            cleanPkg.isNotBlank() -> "androidapp://$cleanPkg"
            else -> ""
        }

        return AutofillSaveDecision.CreateNew(
            payload = VaultSecretPayload.PasswordAccount(
                serviceName = derivedName,
                username = username,
                email = email,
                password = submission.password,
                websiteUrl = websiteUrl,
                categoryLabel = "Autofill"
            ),
            linkNativeApp = hasAppContext
        )
    }

    private fun splitUsernameEmail(input: String): Pair<String, String> {
        if (input.isBlank()) return "" to ""
        return if (input.contains('@') && !input.contains(' ')) {
            "" to input
        } else {
            input to ""
        }
    }
}
