package com.example.features.autofill

import android.app.assist.AssistStructure
import android.service.autofill.FillContext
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

    fun extractSubmissionFromContexts(contexts: List<FillContext>): ExtractedSaveSubmission {
        var resolvedUsername = ""
        var resolvedPassword = ""
        var resolvedDomain: String? = null
        var resolvedPackage: String? = null

        for (ctx in contexts.asReversed()) {
            val structure = ctx.structure ?: continue
            val parsed = AssistStructureParser.parse(structure)
            val sub = extractSubmission(structure, parsed)
            if (resolvedPassword.isEmpty() && sub.password.isNotEmpty()) {
                resolvedPassword = sub.password
            }
            if (resolvedUsername.isEmpty() && sub.username.isNotBlank()) {
                resolvedUsername = sub.username
            }
            if (resolvedDomain.isNullOrBlank() && !sub.webDomain.isNullOrBlank()) {
                resolvedDomain = sub.webDomain
            }
            if (resolvedPackage.isNullOrBlank() && !sub.packageName.isNullOrBlank()) {
                resolvedPackage = sub.packageName
            }
            if (resolvedPassword.isNotEmpty() && resolvedUsername.isNotBlank() &&
                !resolvedDomain.isNullOrBlank() && !resolvedPackage.isNullOrBlank()
            ) {
                break
            }
        }

        return ExtractedSaveSubmission(
            username = resolvedUsername.trim(),
            password = resolvedPassword,
            webDomain = resolvedDomain,
            packageName = resolvedPackage
        )
    }

    fun extractSubmission(
        structure: AssistStructure,
        fields: ParsedAutofillFields
    ): ExtractedSaveSubmission {
        var usernameText = ""
        val passwordValuesById = LinkedHashMap<AutofillId, String>()
        val targetPasswordIds = fields.effectivePasswordIds().toSet()

        fun findValues(node: AssistStructure.ViewNode) {
            val id = node.autofillId
            val valueText = node.autofillValue?.let {
                if (it.isText) it.textValue?.toString().orEmpty() else ""
            }.orEmpty().ifBlank { node.text?.toString().orEmpty() }

            if (id != null && valueText.isNotEmpty()) {
                when {
                    id in targetPasswordIds -> {
                        if (!passwordValuesById.containsKey(id)) {
                            passwordValuesById[id] = valueText
                        }
                    }
                    id == fields.usernameId -> {
                        if (usernameText.isEmpty()) usernameText = valueText
                    }
                }
            }
            for (i in 0 until node.childCount) {
                findValues(node.getChildAt(i))
            }
        }

        for (i in 0 until structure.windowNodeCount) {
            findValues(structure.getWindowNodeAt(i).rootViewNode)
        }

        val orderedPasswords = fields.effectivePasswordIds().mapNotNull { passwordValuesById[it] }
        val passwordText = selectSubmittedPassword(orderedPasswords)

        return ExtractedSaveSubmission(
            username = usernameText.trim(),
            password = passwordText,
            webDomain = fields.webDomain,
            packageName = fields.packageName
        )
    }

    internal fun selectSubmittedPassword(orderedValues: List<String>): String {
        val nonBlank = orderedValues.filter { it.isNotEmpty() }
        if (nonBlank.isEmpty()) return ""
        if (nonBlank.size == 1) return nonBlank.first()
        // If two fields match (e.g. "new password" + "confirm password"), prefer the confirmed value;
        // otherwise on a 2-field current+new form, prefer the latest non-blank password.
        val confirmedMatch = nonBlank.groupingBy { it }.eachCount()
            .entries.firstOrNull { it.value >= 2 }?.key
        return confirmedMatch ?: nonBlank.last()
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
