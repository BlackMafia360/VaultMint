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
import android.text.InputType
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

    internal fun isPasswordInputType(inputType: Int): Boolean {
        val inputClass = inputType and InputType.TYPE_MASK_CLASS
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        return (inputClass == InputType.TYPE_CLASS_TEXT && (
            variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD ||
                variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            )) || (inputClass == InputType.TYPE_CLASS_NUMBER &&
            variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD)
    }

    internal fun isEmailOrUsernameInputType(inputType: Int): Boolean {
        val inputClass = inputType and InputType.TYPE_MASK_CLASS
        val variation = inputType and InputType.TYPE_MASK_VARIATION
        return inputClass == InputType.TYPE_CLASS_TEXT && (
            variation == InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS ||
                variation == InputType.TYPE_TEXT_VARIATION_WEB_EMAIL_ADDRESS
            )
    }

    fun parse(structure: AssistStructure): ParsedAutofillFields {
        var usernameId: AutofillId? = null
        var usernameDomain: String? = null
        var passwordId: AutofillId? = null
        var passwordDomain: String? = null
        var otpId: AutofillId? = null
        var otpDomain: String? = null
        val packageName = structure.activityComponent?.packageName

        for (i in 0 until structure.windowNodeCount) {
            val root = structure.getWindowNodeAt(i).rootViewNode
            traverseNode(root, inheritedWebDomain = null) { node, scopedWebDomain ->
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
                        isPasswordInputType(inputType) ||
                        idEntry.contains("password") ||
                        hintText.contains("password")
                    )

                val isUsername = !isOtp && !isPassword && (
                    hints.any { it.contains("username") || it.contains("email") } ||
                        isEmailOrUsernameInputType(inputType) ||
                        idEntry.contains("user") || idEntry.contains("email") ||
                        hintText.contains("username") || hintText.contains("email")
                    )

                when {
                    isOtp && otpId == null -> {
                        otpId = autofillId
                        otpDomain = scopedWebDomain
                    }
                    isPassword && passwordId == null -> {
                        passwordId = autofillId
                        passwordDomain = scopedWebDomain
                    }
                    isUsername && usernameId == null -> {
                        usernameId = autofillId
                        usernameDomain = scopedWebDomain
                    }
                }
            }
        }

        // Only accept a domain tied to the filled fields' own frame/node hierarchy;
        // if multiple fields report conflicting domains, fail safe to null.
        val distinctFieldDomains = listOfNotNull(passwordDomain, usernameDomain, otpDomain)
            .map { it.trim().lowercase() }
            .filter { it.isNotBlank() }
            .distinct()

        val resolvedWebDomain = when (distinctFieldDomains.size) {
            1 -> distinctFieldDomains.first()
            else -> null
        }

        return ParsedAutofillFields(
            usernameId = usernameId,
            passwordId = passwordId,
            otpId = otpId,
            webDomain = resolvedWebDomain,
            packageName = packageName
        )
    }

    private fun traverseNode(
        node: AssistStructure.ViewNode,
        inheritedWebDomain: String?,
        visitor: (AssistStructure.ViewNode, String?) -> Unit
    ) {
        val nodeDomain = node.webDomain?.trim()?.takeIf { it.isNotBlank() }
        val effectiveDomain = nodeDomain ?: inheritedWebDomain
        visitor(node, effectiveDomain)
        for (i in 0 until node.childCount) {
            traverseNode(node.getChildAt(i), effectiveDomain, visitor)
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

            val userTrustedBrowsers = app.container.preferencesStore.getTrustedBrowserCerts()
            val linkedBindings = app.container.preferencesStore.getLinkedAppBindings()
            val callingCertSha256 = BrowserTrustAllowlist.getPackageSigningCertSha256(
                this@VaultMintAutofillService,
                fields.packageName
            )
            val domainTrusted = !fields.webDomain.isNullOrBlank() &&
                BrowserTrustAllowlist.isTrustedBrowser(
                    context = this@VaultMintAutofillService,
                    packageName = fields.packageName,
                    userTrustedBindings = userTrustedBrowsers
                )
            val trustedWebDomain = if (domainTrusted) fields.webDomain else null

            // Always require authentication before exposing credentials:
            // If locked, return an auth-gated FillResponse pointing to AutofillAuthActivity.
            if (!app.container.sessionManager.isUnlocked()) {
                val authIntent = buildAuthPickerIntent(
                    fields = fields,
                    domainTrusted = domainTrusted,
                    callingCertSha256 = callingCertSha256
                )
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
                val matches = filterMatchingAccounts(
                    items = allItems,
                    trustedWebDomain = trustedWebDomain,
                    packageName = fields.packageName,
                    certSha256 = callingCertSha256,
                    linkedAppBindings = linkedBindings
                )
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
                val matched2Fa = filterMatchingAuthenticators(
                    items = allItems,
                    trustedWebDomain = trustedWebDomain,
                    packageName = fields.packageName,
                    certSha256 = callingCertSha256,
                    linkedAppBindings = linkedBindings
                )

                matched2Fa.take(6).forEach { item ->
                    val auth = item.payload as? VaultSecretPayload.AuthenticatorAccount ?: return@forEach
                    val dataset = buildOtpDataset(item.title, auth, otpAutofillId)
                    if (dataset != null) {
                        responseBuilder.addDataset(dataset)
                        datasetCount++
                    }
                }

                // Offer authenticated VaultMint picker instead of exposing unrelated 2FA codes
                if (all2Fa.isNotEmpty()) {
                    val pickerDataset = buildAuthenticatedPickerDataset(
                        label = "Search VaultMint 2FA codes...",
                        fields = fields,
                        domainTrusted = domainTrusted,
                        callingCertSha256 = callingCertSha256,
                        targetId = otpAutofillId
                    )
                    responseBuilder.addDataset(pickerDataset)
                    datasetCount++
                }
            }

            // If no automatic match was found for a password/username form, still let user
            // open the authenticated VaultMint picker to inspect warnings or link the app.
            if (datasetCount == 0) {
                val fallbackTargetId = fields.passwordId ?: fields.usernameId ?: fields.otpId
                if (fallbackTargetId != null && allItems.isNotEmpty()) {
                    val pickerDataset = buildAuthenticatedPickerDataset(
                        label = "Search VaultMint...",
                        fields = fields,
                        domainTrusted = domainTrusted,
                        callingCertSha256 = callingCertSha256,
                        targetId = fallbackTargetId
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

    private fun buildAuthPickerIntent(
        fields: ParsedAutofillFields,
        domainTrusted: Boolean,
        callingCertSha256: String?
    ): Intent {
        return Intent(this, AutofillAuthActivity::class.java).apply {
            putExtra(AutofillAuthActivity.EXTRA_DOMAIN, fields.webDomain.orEmpty())
            putExtra(AutofillAuthActivity.EXTRA_DOMAIN_TRUSTED, domainTrusted)
            putExtra(AutofillAuthActivity.EXTRA_PACKAGE, fields.packageName.orEmpty())
            putExtra(AutofillAuthActivity.EXTRA_CERT_SHA256, callingCertSha256.orEmpty())
            putExtra(AutofillAuthActivity.EXTRA_USERNAME_ID, fields.usernameId)
            putExtra(AutofillAuthActivity.EXTRA_PASSWORD_ID, fields.passwordId)
            putExtra(AutofillAuthActivity.EXTRA_OTP_ID, fields.otpId)
        }
    }

    private fun buildAuthenticatedPickerDataset(
        label: String,
        fields: ParsedAutofillFields,
        domainTrusted: Boolean,
        callingCertSha256: String?,
        targetId: AutofillId
    ): Dataset {
        val presentation = RemoteViews(packageName, android.R.layout.simple_list_item_1).apply {
            setTextViewText(android.R.id.text1, label)
        }
        val pickerIntent = buildAuthPickerIntent(fields, domainTrusted, callingCertSha256)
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
        private val SECOND_LEVEL_SUFFIXES = setOf(
            "co.uk", "org.uk", "ac.uk", "gov.uk",
            "com.au", "net.au", "org.au",
            "co.jp", "ne.jp", "or.jp",
            "com.bd", "org.bd", "net.bd",
            "co.in", "com.br", "com.mx", "co.kr"
        )

        /**
         * Strict account matching:
         * - Web requests require a verified [trustedWebDomain] and a saved `websiteUrl` whose host
         *   matches `pageHost == savedHost` or `pageHost.endsWith(".$savedHost")` (never reverse).
         *   Items without a valid saved URL are never auto-suggested.
         * - Native app requests require an explicit prior user link for `(packageName, certSha256)`.
         */
        fun filterMatchingAccounts(
            items: List<DecryptedVaultItem>,
            trustedWebDomain: String?,
            packageName: String?,
            certSha256: String? = null,
            linkedAppBindings: Map<String, Set<String>> = emptyMap()
        ): List<DecryptedVaultItem> {
            val pageHost = extractHost(trustedWebDomain.orEmpty())
            val validWebHost = pageHost.isNotBlank() && pageHost.contains('.')
            val bindingKey = if (!packageName.isNullOrBlank() && !certSha256.isNullOrBlank()) {
                BrowserTrustAllowlist.formatBindingKey(packageName, certSha256)
            } else {
                null
            }

            return items.filter { item ->
                val account = item.payload as? VaultSecretPayload.PasswordAccount ?: return@filter false
                val savedHost = extractHost(account.websiteUrl)
                val webMatch = validWebHost &&
                    savedHost.isNotBlank() &&
                    savedHost.contains('.') &&
                    isExactOrSubdomainMatch(pageHost = pageHost, savedHost = savedHost)
                val nativeAppMatch = bindingKey != null &&
                    bindingKey in linkedAppBindings[item.id].orEmpty()
                webMatch || nativeAppMatch
            }
        }

        /**
         * Strict 2FA matching:
         * - Never falls back to unrelated vault authenticators.
         * - Never uses loose substring checks against folder/account names or subdomains.
         * - Matches only when explicitly linked to `(packageName, certSha256)`, when issuer is an
         *   exact/subdomain host match, when issuer equals the registrable domain brand of [trustedWebDomain],
         *   or when an exact-matching [PasswordAccount] for [trustedWebDomain] shares the issuer name.
         */
        fun filterMatchingAuthenticators(
            items: List<DecryptedVaultItem>,
            trustedWebDomain: String?,
            packageName: String?,
            certSha256: String? = null,
            linkedAppBindings: Map<String, Set<String>> = emptyMap()
        ): List<DecryptedVaultItem> {
            val pageHost = extractHost(trustedWebDomain.orEmpty())
            val validWebHost = pageHost.isNotBlank() && pageHost.contains('.')
            val registrableLabel = if (validWebHost) extractRegistrableLabel(pageHost) else ""
            val bindingKey = if (!packageName.isNullOrBlank() && !certSha256.isNullOrBlank()) {
                BrowserTrustAllowlist.formatBindingKey(packageName, certSha256)
            } else {
                null
            }

            val matchedLoginServices = if (validWebHost) {
                filterMatchingAccounts(items, trustedWebDomain, packageName, certSha256, linkedAppBindings)
                    .mapNotNull { (it.payload as? VaultSecretPayload.PasswordAccount)?.serviceName?.trim()?.lowercase() }
                    .filter { it.isNotBlank() }
                    .toSet()
            } else {
                emptySet()
            }

            if (!validWebHost && bindingKey == null) return emptyList()

            return items.filter { item ->
                val auth = item.payload as? VaultSecretPayload.AuthenticatorAccount ?: return@filter false
                val nativeMatch = bindingKey != null && bindingKey in linkedAppBindings[item.id].orEmpty()
                if (nativeMatch) return@filter true
                if (!validWebHost) return@filter false

                val issuerClean = auth.issuer.trim().lowercase()
                if (issuerClean.isBlank()) return@filter false

                val issuerHost = extractHost(issuerClean)
                val hostMatch = issuerHost.contains('.') &&
                    isExactOrSubdomainMatch(pageHost = pageHost, savedHost = issuerHost)

                val exactBrandMatch = registrableLabel.isNotBlank() && issuerClean == registrableLabel
                val linkedPasswordServiceMatch = issuerClean in matchedLoginServices

                hostMatch || exactBrandMatch || linkedPasswordServiceMatch
            }
        }

        internal fun isExactOrSubdomainMatch(pageHost: String, savedHost: String): Boolean {
            return pageHost == savedHost || pageHost.endsWith(".$savedHost")
        }

        internal fun extractRegistrableLabel(host: String): String {
            val parts = host.split('.').filter { it.isNotBlank() }
            if (parts.size < 2) return ""
            val lastTwo = "${parts[parts.size - 2]}.${parts.last()}"
            return if (lastTwo in SECOND_LEVEL_SUFFIXES && parts.size >= 3) {
                parts[parts.size - 3]
            } else {
                parts[parts.size - 2]
            }
        }

        internal fun extractHost(rawUrl: String): String {
            val cleaned = rawUrl.trim().lowercase().trimEnd('.')
            if (cleaned.isBlank() || cleaned.contains(' ')) return ""
            val noScheme = cleaned.substringAfter("://", cleaned)
            val hostPort = noScheme.substringBefore('/').substringBefore('?').substringBefore('#')
            return hostPort.substringAfter('@', hostPort).substringBefore(':').removePrefix("www.")
        }
    }
}
