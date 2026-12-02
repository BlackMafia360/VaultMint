package com.example.features.autofill

import android.app.PendingIntent
import android.app.assist.AssistStructure
import android.content.Intent
import android.os.Build
import android.os.CancellationSignal
import android.service.autofill.AutofillService
import android.service.autofill.Dataset
import android.service.autofill.FillCallback
import android.service.autofill.FillRequest
import android.service.autofill.FillResponse
import android.service.autofill.SaveCallback
import android.service.autofill.SaveRequest
import android.view.View
import android.view.autofill.AutofillId
import android.view.autofill.AutofillValue
import android.widget.RemoteViews
import com.example.R
import com.example.VaultMintApplication
import com.example.data.models.DecryptedVaultItem
import com.example.data.models.VaultSecretPayload
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

data class ParsedAutofillFields(
    val usernameId: AutofillId? = null,
    val passwordId: AutofillId? = null,
    val webDomain: String? = null,
    val packageName: String? = null
)

object AssistStructureParser {
    fun parse(structure: AssistStructure): ParsedAutofillFields {
        var usernameId: AutofillId? = null
        var passwordId: AutofillId? = null
        var webDomain: String? = null
        val packageName = structure.activityComponent?.packageName

        for (i in 0 until structure.windowNodeCount) {
            val root = structure.getWindowNodeAt(i).rootViewNode
            traverseNode(root) { node ->
                if (webDomain == null && !node.webDomain.isNullOrBlank()) {
                    webDomain = node.webDomain
                }
                val hints = node.autofillHints?.map { it.lowercase() }.orEmpty()
                val inputType = node.inputType
                val idEntry = node.idEntry?.lowercase().orEmpty()
                val hintText = node.hint?.lowercase().orEmpty()

                val isPassword = hints.any { it.contains("password") } ||
                    (inputType and android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD) != 0 ||
                    (inputType and android.text.InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD) != 0 ||
                    idEntry.contains("password") ||
                    hintText.contains("password")

                val isUsername = hints.any {
                    it.contains("username") || it.contains("email")
                } || idEntry.contains("user") || idEntry.contains("email") ||
                    hintText.contains("username") || hintText.contains("email")

                if (isPassword && passwordId == null && node.autofillId != null) {
                    passwordId = node.autofillId
                } else if (isUsername && usernameId == null && node.autofillId != null) {
                    usernameId = node.autofillId
                }
            }
        }
        return ParsedAutofillFields(
            usernameId = usernameId,
            passwordId = passwordId,
            webDomain = webDomain,
            packageName = packageName
        )
    }

    private fun traverseNode(
        node: AssistStructure.ViewNode,
        visitor: (AssistStructure.ViewNode) -> Unit
    ) {
        visitor(node)
        for (i in 0 until node.childCount) {
            traverseNode(node.getChildAt(i), visitor)
        }
    }
}

class VaultMintAutofillService : AutofillService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onFillRequest(
        request: FillRequest,
        cancellationSignal: CancellationSignal,
        callback: FillCallback
    ) {
        val structure = request.fillContexts.lastOrNull()?.structure
        if (structure == null) {
            callback.onSuccess(null)
            return
        }

        val fields = AssistStructureParser.parse(structure)
        if (fields.usernameId == null && fields.passwordId == null) {
            callback.onSuccess(null)
            return
        }

        val app = application as? VaultMintApplication
        if (app == null) {
            callback.onSuccess(null)
            return
        }

        serviceScope.launch {
            if (cancellationSignal.isCanceled) return@launch

            val isInitialized = app.container.vaultRepository.isVaultInitialized()
            if (!isInitialized) {
                callback.onSuccess(null)
                return@launch
            }

            // Always require authentication before exposing credentials:
            // If locked, return an auth-gated FillResponse pointing to AutofillAuthActivity.
            // Even when unlocked, only show matching datasets for the domain/package (capped at 10).
            if (!app.container.sessionManager.isUnlocked()) {
                val authIntent = Intent(this@VaultMintAutofillService, AutofillAuthActivity::class.java).apply {
                    putExtra(AutofillAuthActivity.EXTRA_DOMAIN, fields.webDomain.orEmpty())
                    putExtra(AutofillAuthActivity.EXTRA_PACKAGE, fields.packageName.orEmpty())
                    putExtra(AutofillAuthActivity.EXTRA_USERNAME_ID, fields.usernameId)
                    putExtra(AutofillAuthActivity.EXTRA_PASSWORD_ID, fields.passwordId)
                }
                val flags = PendingIntent.FLAG_CANCEL_CURRENT or PendingIntent.FLAG_MUTABLE
                val pendingIntent = PendingIntent.getActivity(
                    this@VaultMintAutofillService,
                    1001,
                    authIntent,
                    flags
                )
                val presentation = RemoteViews(packageName, android.R.layout.simple_list_item_1).apply {
                    setTextViewText(android.R.id.text1, "Unlock VaultMint to fill credentials")
                }
                val autofillIds = listOfNotNull(fields.usernameId, fields.passwordId).toTypedArray()
                val response = FillResponse.Builder()
                    .setAuthentication(autofillIds, pendingIntent.intentSender, presentation)
                    .build()
                callback.onSuccess(response)
                return@launch
            }

            val allItems = app.container.vaultRepository.getAllDecryptedItems()
            val matches = filterMatchingAccounts(allItems, fields.webDomain, fields.packageName)
            if (matches.isEmpty()) {
                callback.onSuccess(null)
                return@launch
            }

            val responseBuilder = FillResponse.Builder()
            matches.take(10).forEach { item ->
                val account = item.payload as? VaultSecretPayload.PasswordAccount ?: return@forEach
                val dataset = buildAuthenticatedOrDirectDataset(item.title, account, fields)
                if (dataset != null) {
                    responseBuilder.addDataset(dataset)
                }
            }
            callback.onSuccess(responseBuilder.build())
        }
    }

    override fun onSaveRequest(request: SaveRequest, callback: SaveCallback) {
        // Explicit vault entry saves occur inside VaultMint so secrets stay cleanly structured
        callback.onSuccess()
    }

    override fun onDestroy() {
        super.onDestroy()
        serviceScope.cancel()
    }

    private fun buildAuthenticatedOrDirectDataset(
        title: String,
        account: VaultSecretPayload.PasswordAccount,
        fields: ParsedAutofillFields
    ): Dataset? {
        val label = "$title (${account.username.ifBlank { account.email }})"
        val presentation = RemoteViews(packageName, android.R.layout.simple_list_item_1).apply {
            setTextViewText(android.R.id.text1, label)
        }
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Dataset.Builder()
        } else {
            @Suppress("DEPRECATION")
            Dataset.Builder(presentation)
        }

        var hasValue = false
        fields.usernameId?.let { id ->
            val userVal = account.username.ifBlank { account.email }
            if (userVal.isNotBlank()) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    builder.setValue(id, AutofillValue.forText(userVal), presentation)
                } else {
                    @Suppress("DEPRECATION")
                    builder.setValue(id, AutofillValue.forText(userVal))
                }
                hasValue = true
            }
        }
        fields.passwordId?.let { id ->
            if (account.password.isNotBlank()) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    builder.setValue(id, AutofillValue.forText(account.password), presentation)
                } else {
                    @Suppress("DEPRECATION")
                    builder.setValue(id, AutofillValue.forText(account.password))
                }
                hasValue = true
            }
        }
        return if (hasValue) builder.build() else null
    }

    companion object {
        private val GENERIC_SUBDOMAINS = setOf("www", "m", "login", "auth", "accounts", "sso", "id", "app")

        fun filterMatchingAccounts(
            items: List<DecryptedVaultItem>,
            webDomain: String?,
            packageName: String?
        ): List<DecryptedVaultItem> {
            val domainNeedle = webDomain?.lowercase()?.removePrefix("www.")?.trim().orEmpty()
            val needleLabels = domainNeedle.split('.')
                .filter { it.length >= 3 && it !in GENERIC_SUBDOMAINS && it !in setOf("com", "org", "net", "io", "co", "app", "test") }
            val pkgTokens = packageName?.lowercase()?.split('.')
                ?.filter { it.length >= 3 && it !in setOf("com", "org", "net", "app", "android") }
                .orEmpty()

            return items.filter { item ->
                val account = item.payload as? VaultSecretPayload.PasswordAccount ?: return@filter false
                if (domainNeedle.isBlank() && pkgTokens.isEmpty()) return@filter false
                val serviceLower = account.serviceName.lowercase().trim()
                val storedHost = extractHost(account.websiteUrl)

                val domainMatch = domainNeedle.isNotBlank() && (
                    (storedHost.isNotBlank() && (
                        domainNeedle == storedHost ||
                            domainNeedle.endsWith(".$storedHost") ||
                            storedHost.endsWith(".$domainNeedle")
                        )) ||
                        (serviceLower.isNotBlank() && needleLabels.any { label ->
                            serviceLower.contains(label)
                        })
                    )
                val pkgMatch = pkgTokens.any { token ->
                    serviceLower.contains(token) || storedHost.contains(token)
                }
                domainMatch || pkgMatch
            }
        }

        private fun extractHost(rawUrl: String): String {
            val cleaned = rawUrl.trim().lowercase()
            if (cleaned.isBlank()) return ""
            val noScheme = cleaned.substringAfter("://", cleaned)
            val hostPort = noScheme.substringBefore('/').substringBefore('?').substringBefore('#')
            return hostPort.substringBefore(':').removePrefix("www.")
        }
    }
}
