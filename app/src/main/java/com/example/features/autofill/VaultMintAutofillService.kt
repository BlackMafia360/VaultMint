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
import android.view.autofill.AutofillId
import android.view.autofill.AutofillValue
import android.widget.RemoteViews
import com.example.VaultMintApplication
import com.example.data.models.DecryptedVaultItem
import com.example.data.models.VaultSecretPayload
import com.example.features.authenticator.TotpEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

data class ParsedAutofillFields(
    val usernameId: AutofillId? = null,
    val passwordId: AutofillId? = null,
    val otpId: AutofillId? = null,
    val webDomain: String? = null,
    val packageName: String? = null
)

object AssistStructureParser {
    private val OTP_KEYWORDS = listOf(
        "smsotp", "otp", "totp", "2fa", "mfa", "one-time-code", "onetimecode",
        "verification code", "verification_code", "verificationcode",
        "authenticator", "auth_code", "authcode", "security_code", "security code",
        "passcode", "6-digit", "6 digit"
    )

    fun parse(structure: AssistStructure): ParsedAutofillFields {
        var usernameId: AutofillId? = null
        var passwordId: AutofillId? = null
        var otpId: AutofillId? = null
        var webDomain: String? = null
        val packageName = structure.activityComponent?.packageName

        for (i in 0 until structure.windowNodeCount) {
            val root = structure.getWindowNodeAt(i).rootViewNode
            traverseNode(root) { node ->
                if (webDomain == null && !node.webDomain.isNullOrBlank()) {
                    webDomain = node.webDomain
                }
                val autofillId = node.autofillId ?: return@traverseNode
                val hints = node.autofillHints?.map { it.lowercase() }.orEmpty()
                val inputType = node.inputType
                val idEntry = node.idEntry?.lowercase().orEmpty()
                val hintText = node.hint?.lowercase().orEmpty()
                val htmlAttrs = node.htmlInfo?.attributes
                    ?.joinToString(" ") { "${it.first.lowercase()}=${it.second.lowercase()}" }
                    .orEmpty()

                val isOtp = hints.any { h -> OTP_KEYWORDS.any { k -> h.contains(k) } } ||
                    OTP_KEYWORDS.any { k ->
                        idEntry.contains(k) || hintText.contains(k) || htmlAttrs.contains(k)
                    }

                val isPassword = !isOtp && (
                    hints.any { it.contains("password") } ||
                        (inputType and android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD) != 0 ||
                        (inputType and android.text.InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD) != 0 ||
                        idEntry.contains("password") ||
                        hintText.contains("password")
                    )

                val isUsername = !isOtp && !isPassword && (
                    hints.any { it.contains("username") || it.contains("email") } ||
                        idEntry.contains("user") || idEntry.contains("email") ||
                        hintText.contains("username") || hintText.contains("email")
                    )

                when {
                    isOtp && otpId == null -> otpId = autofillId
                    isPassword && passwordId == null -> passwordId = autofillId
                    isUsername && usernameId == null -> usernameId = autofillId
                }
            }
        }
        return ParsedAutofillFields(
            usernameId = usernameId,
            passwordId = passwordId,
            otpId = otpId,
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
        if (fields.usernameId == null && fields.passwordId == null && fields.otpId == null) {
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
            if (!app.container.sessionManager.isUnlocked()) {
                val authIntent = buildAuthPickerIntent(fields)
                val flags = PendingIntent.FLAG_CANCEL_CURRENT or PendingIntent.FLAG_MUTABLE
                val pendingIntent = PendingIntent.getActivity(
                    this@VaultMintAutofillService,
                    1001,
                    authIntent,
                    flags
                )
                val promptLabel = if (fields.otpId != null && fields.passwordId == null) {
                    "Unlock VaultMint to fill 2FA code"
                } else {
                    "Unlock VaultMint to fill credentials"
                }
                val presentation = RemoteViews(packageName, android.R.layout.simple_list_item_1).apply {
                    setTextViewText(android.R.id.text1, promptLabel)
                }
                val autofillIds = listOfNotNull(fields.usernameId, fields.passwordId, fields.otpId).toTypedArray()
                val response = FillResponse.Builder()
                    .setAuthentication(autofillIds, pendingIntent.intentSender, presentation)
                    .build()
                callback.onSuccess(response)
                return@launch
            }

            val allItems = app.container.vaultRepository.getAllDecryptedItems()
            val responseBuilder = FillResponse.Builder()
            var datasetCount = 0

            if (fields.usernameId != null || fields.passwordId != null) {
                val matches = filterMatchingAccounts(allItems, fields.webDomain, fields.packageName)
                matches.take(8).forEach { item ->
                    val account = item.payload as? VaultSecretPayload.PasswordAccount ?: return@forEach
                    val dataset = buildPasswordDataset(item.title, account, fields)
                    if (dataset != null) {
                        responseBuilder.addDataset(dataset)
                        datasetCount++
                    }
                }
            }

            fields.otpId?.let { otpAutofillId ->
                val all2Fa = allItems.filter { it.payload is VaultSecretPayload.AuthenticatorAccount }
                val matched2Fa = filterMatchingAuthenticators(allItems, fields.webDomain, fields.packageName)
                val directList = matched2Fa.ifEmpty { all2Fa }.take(6)

                directList.forEach { item ->
                    val auth = item.payload as? VaultSecretPayload.AuthenticatorAccount ?: return@forEach
                    val dataset = buildOtpDataset(item.title, auth, otpAutofillId)
                    if (dataset != null) {
                        responseBuilder.addDataset(dataset)
                        datasetCount++
                    }
                }

                // Offer searchable VaultMint 2FA picker if there are multiple 2FA entries (e.g. 20 ChatGPT keys)
                if (all2Fa.size > 1) {
                    val pickerDataset = buildAuthenticatedPickerDataset(
                        label = "Search all ${all2Fa.size} 2FA codes in VaultMint...",
                        fields = fields,
                        targetId = otpAutofillId
                    )
                    responseBuilder.addDataset(pickerDataset)
                    datasetCount++
                }
            }

            if (datasetCount == 0) {
                callback.onSuccess(null)
            } else {
                callback.onSuccess(responseBuilder.build())
            }
        }
    }

    override fun onSaveRequest(request: SaveRequest, callback: SaveCallback) {
        callback.onSuccess()
    }

    override fun onDestroy() {
        super.onDestroy()
        serviceScope.cancel()
    }

    private fun buildAuthPickerIntent(fields: ParsedAutofillFields): Intent {
        return Intent(this, AutofillAuthActivity::class.java).apply {
            putExtra(AutofillAuthActivity.EXTRA_DOMAIN, fields.webDomain.orEmpty())
            putExtra(AutofillAuthActivity.EXTRA_PACKAGE, fields.packageName.orEmpty())
            putExtra(AutofillAuthActivity.EXTRA_USERNAME_ID, fields.usernameId)
            putExtra(AutofillAuthActivity.EXTRA_PASSWORD_ID, fields.passwordId)
            putExtra(AutofillAuthActivity.EXTRA_OTP_ID, fields.otpId)
        }
    }

    private fun buildAuthenticatedPickerDataset(
        label: String,
        fields: ParsedAutofillFields,
        targetId: AutofillId
    ): Dataset {
        val presentation = RemoteViews(packageName, android.R.layout.simple_list_item_1).apply {
            setTextViewText(android.R.id.text1, label)
        }
        val pickerIntent = buildAuthPickerIntent(fields)
        val flags = PendingIntent.FLAG_CANCEL_CURRENT or PendingIntent.FLAG_MUTABLE
        val pendingIntent = PendingIntent.getActivity(this, 1002, pickerIntent, flags)

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Dataset.Builder()
        } else {
            @Suppress("DEPRECATION")
            Dataset.Builder(presentation)
        }
        builder.setAuthentication(pendingIntent.intentSender)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            builder.setValue(targetId, AutofillValue.forText(""), presentation)
        } else {
            @Suppress("DEPRECATION")
            builder.setValue(targetId, AutofillValue.forText(""))
        }
        return builder.build()
    }

    private fun buildOtpDataset(
        title: String,
        account: VaultSecretPayload.AuthenticatorAccount,
        otpId: AutofillId
    ): Dataset? {
        val codeResult = runCatching {
            TotpEngine.generateCode(
                secretBase32 = account.secretBase32,
                periodSeconds = account.periodSeconds,
                digits = account.digits,
                algorithm = account.algorithm
            )
        }.getOrNull() ?: return null

        val issuerLabel = account.issuer.ifBlank { title }
        val accountSuffix = if (account.accountName.isNotBlank() && account.accountName != issuerLabel) {
            " (${account.accountName})"
        } else {
            ""
        }
        val presentation = RemoteViews(packageName, android.R.layout.simple_list_item_1).apply {
            setTextViewText(android.R.id.text1, "2FA: $issuerLabel$accountSuffix • ${codeResult.code}")
        }
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Dataset.Builder()
        } else {
            @Suppress("DEPRECATION")
            Dataset.Builder(presentation)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            builder.setValue(otpId, AutofillValue.forText(codeResult.code), presentation)
        } else {
            @Suppress("DEPRECATION")
            builder.setValue(otpId, AutofillValue.forText(codeResult.code))
        }
        return builder.build()
    }

    private fun buildPasswordDataset(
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
        private val SERVICE_ALIASES = mapOf(
            "openai" to listOf("chatgpt", "openai"),
            "chatgpt" to listOf("openai", "chatgpt"),
            "google" to listOf("google", "gmail", "youtube"),
            "microsoft" to listOf("microsoft", "live", "outlook", "azure"),
            "meta" to listOf("facebook", "instagram", "meta")
        )

        fun filterMatchingAccounts(
            items: List<DecryptedVaultItem>,
            webDomain: String?,
            packageName: String?
        ): List<DecryptedVaultItem> {
            val (domainNeedle, needleLabels, pkgTokens) = extractTokens(webDomain, packageName)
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

        fun filterMatchingAuthenticators(
            items: List<DecryptedVaultItem>,
            webDomain: String?,
            packageName: String?
        ): List<DecryptedVaultItem> {
            val (domainNeedle, needleLabels, pkgTokens) = extractTokens(webDomain, packageName)
            val expandedTokens = (needleLabels + pkgTokens)
                .flatMap { token -> SERVICE_ALIASES[token] ?: listOf(token) }
                .distinct()

            if (domainNeedle.isBlank() && expandedTokens.isEmpty()) return emptyList()

            return items.filter { item ->
                val auth = item.payload as? VaultSecretPayload.AuthenticatorAccount ?: return@filter false
                val haystack = "${auth.issuer} ${auth.accountName} ${auth.folderName} ${item.title}".lowercase()
                expandedTokens.any { token -> haystack.contains(token) }
            }
        }

        private fun extractTokens(
            webDomain: String?,
            packageName: String?
        ): Triple<String, List<String>, List<String>> {
            val domainNeedle = webDomain?.lowercase()?.removePrefix("www.")?.trim().orEmpty()
            val needleLabels = domainNeedle.split('.')
                .filter { it.length >= 3 && it !in GENERIC_SUBDOMAINS && it !in setOf("com", "org", "net", "io", "co", "app", "test") }
            val pkgTokens = packageName?.lowercase()?.split('.')
                ?.filter { it.length >= 3 && it !in setOf("com", "org", "net", "app", "android") }
                .orEmpty()
            return Triple(domainNeedle, needleLabels, pkgTokens)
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
