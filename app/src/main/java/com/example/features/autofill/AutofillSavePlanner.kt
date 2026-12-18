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
    val packageName: String?,
    val hasPasswordField: Boolean = false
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

    private val MASK_PLACEHOLDER_CHARS = setOf('•', '*', '●', '◦', '▪')

    internal fun isMaskedPlaceholder(value: String): Boolean {
        val trimmed = value.trim()
        return trimmed.isNotEmpty() && trimmed.all { it in MASK_PLACEHOLDER_CHARS }
    }

    fun extractSubmissionFromContexts(
        contexts: List<FillContext>,
        trackedUsernameId: AutofillId? = null,
        trackedPasswordIds: List<AutofillId> = emptyList(),
        trackedWebDomain: String? = null
    ): ExtractedSaveSubmission {
        var resolvedUsername = ""
        var resolvedPassword = ""
        var resolvedDomain: String? = trackedWebDomain?.trim()?.takeIf { it.isNotBlank() }
        var resolvedPackage: String? = null
        var anyPasswordField = trackedPasswordIds.isNotEmpty()

        for (ctx in contexts.asReversed()) {
            val structure = ctx.structure ?: continue
            val parsed = AssistStructureParser.parse(structure)
            if (parsed.effectivePasswordIds().isNotEmpty()) {
                anyPasswordField = true
            }
            val sub = extractSubmission(
                structure = structure,
                fields = parsed,
                trackedUsernameId = trackedUsernameId,
                trackedPasswordIds = trackedPasswordIds,
                trackedWebDomain = trackedWebDomain
            )
            if (sub.hasPasswordField) {
                anyPasswordField = true
            }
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
            packageName = resolvedPackage,
            hasPasswordField = anyPasswordField
        )
    }

    fun extractSubmission(
        structure: AssistStructure,
        fields: ParsedAutofillFields,
        trackedUsernameId: AutofillId? = null,
        trackedPasswordIds: List<AutofillId> = emptyList(),
        trackedWebDomain: String? = null
    ): ExtractedSaveSubmission {
        var usernameText = ""
        var fallbackUsernameText = ""
        val passwordValuesById = LinkedHashMap<AutofillId, String>()
        val combinedPasswordIds = (fields.effectivePasswordIds() + trackedPasswordIds).distinct()
        val targetPasswordIds = combinedPasswordIds.toSet()
        val targetUsernameId = fields.usernameId ?: trackedUsernameId

        fun findValues(node: AssistStructure.ViewNode) {
            val id = node.autofillId
            val autofillText = node.autofillValue?.let {
                if (it.isText) it.textValue?.toString().orEmpty() else ""
            }.orEmpty()
            val viewText = node.text?.toString().orEmpty()
            val valueText = when {
                autofillText.isNotEmpty() && !isMaskedPlaceholder(autofillText) -> autofillText
                viewText.isNotEmpty() && !isMaskedPlaceholder(viewText) -> viewText
                else -> ""
            }

            if (valueText.isNotEmpty()) {
                when {
                    id != null && id in targetPasswordIds -> {
                        if (!passwordValuesById.containsKey(id)) {
                            passwordValuesById[id] = valueText
                        }
                    }
                    id != null && id == targetUsernameId -> {
                        if (usernameText.isEmpty()) usernameText = valueText
                    }
                    fallbackUsernameText.isEmpty() -> {
                        val htmlAttrsList = node.htmlInfo?.attributes
                            ?.map { it.first to it.second }
                            .orEmpty()
                        val cls = AssistStructureParser.classifyNode(
                            hints = node.autofillHints?.toList().orEmpty(),
                            inputType = node.inputType,
                            idEntry = node.idEntry.orEmpty(),
                            hintText = node.hint?.toString().orEmpty(),
                            htmlTag = node.htmlInfo?.tag,
                            htmlAttributes = htmlAttrsList
                        )
                        if (cls.isUsername) {
                            fallbackUsernameText = valueText
                        }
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

        val orderedPasswords = combinedPasswordIds.mapNotNull { passwordValuesById[it] }
        val passwordText = selectSubmittedPassword(orderedPasswords)
        val finalUsername = usernameText.ifBlank { fallbackUsernameText }.trim()

        return ExtractedSaveSubmission(
            username = finalUsername,
            password = passwordText,
            webDomain = fields.webDomain ?: trackedWebDomain?.trim()?.takeIf { it.isNotBlank() },
            packageName = fields.packageName,
            hasPasswordField = combinedPasswordIds.isNotEmpty()
        )
    }

    internal fun selectSubmittedPassword(orderedValues: List<String>): String {
        val nonBlank = orderedValues.filter { it.isNotEmpty() && !isMaskedPlaceholder(it) }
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
        preferredServiceName: String? = null,
        overrideWebsiteUrl: String? = null
    ): AutofillSaveDecision {
        if (submission.password.isEmpty()) {
            return AutofillSaveDecision.IgnoreBlankPassword
        }

        val overrideUrlClean = overrideWebsiteUrl?.trim().orEmpty()
        val overrideHost = if (overrideUrlClean.isNotBlank()) {
            VaultMintAutofillService.extractHost(overrideUrlClean)
        } else {
            ""
        }

        val trustedHost = when {
            overrideHost.contains('.') -> overrideHost
            domainTrusted -> VaultMintAutofillService.extractHost(submission.webDomain.orEmpty())
            else -> ""
        }
        val cleanPkg = submission.packageName?.trim().orEmpty()
        val hasAppContext = trustedHost.isBlank() &&
            overrideUrlClean.isBlank() &&
            cleanPkg.isNotBlank() &&
            !callingCertSha256.isNullOrBlank()

        val matchDomain = when {
            overrideHost.contains('.') -> overrideHost
            domainTrusted -> submission.webDomain
            else -> null
        }

        val candidates = VaultMintAutofillService.filterMatchingAccounts(
            items = existingItems,
            trustedWebDomain = matchDomain,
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
                existingUser.isBlank() && existingEmail.isBlank()
            } else {
                existingUser == normUser || existingEmail == normUser || (existingUser.isBlank() && existingEmail.isBlank())
            }
        }

        val resolvedWebsiteUrl = when {
            overrideUrlClean.isNotBlank() -> {
                if (overrideHost.contains('.') && !overrideUrlClean.contains("://")) {
                    "https://$overrideHost"
                } else {
                    overrideUrlClean
                }
            }
            trustedHost.contains('.') -> "https://$trustedHost"
            cleanPkg.isNotBlank() -> "androidapp://$cleanPkg"
            else -> ""
        }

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
                    websiteUrl = existing.websiteUrl.ifBlank { resolvedWebsiteUrl }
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

        return AutofillSaveDecision.CreateNew(
            payload = VaultSecretPayload.PasswordAccount(
                serviceName = derivedName,
                username = username,
                email = email,
                password = submission.password,
                websiteUrl = resolvedWebsiteUrl,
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
