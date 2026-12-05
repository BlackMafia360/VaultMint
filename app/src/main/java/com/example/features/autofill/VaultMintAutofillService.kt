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

internal data class UnlockedFillPlan(
    val matchedAccounts: List<DecryptedVaultItem>,
    val passwordPickerTargetId: AutofillId?,
    val passwordPickerRequestCode: Int,
    val matchedAuthenticators: List<DecryptedVaultItem>,
    val includeOtpPicker: Boolean,
    val otpPickerRequestCode: Int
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

    private val IGNORED_HTML_TYPES = setOf(
        "hidden", "submit", "button", "checkbox", "radio", "reset", "file", "image", "search"
    )

    private fun containsEmailToken(value: String): Boolean =
        value.contains("email") || value.contains("e-mail")

    internal data class NodeClassification(
        val isOtp: Boolean,
        val isPassword: Boolean,
        val isUsername: Boolean
    )

    internal fun classifyNode(
        hints: List<String>,
        inputType: Int,
        idEntry: String,
        hintText: String,
        htmlTag: String?,
        htmlAttributes: List<Pair<String, String>>
    ): NodeClassification {
        val normHints = hints.map { it.lowercase() }
        val normId = idEntry.lowercase()
        val normHint = hintText.lowercase()
        val normHtmlTag = htmlTag?.lowercase().orEmpty()
        val htmlPairs = htmlAttributes.associate { it.first.lowercase() to it.second.lowercase() }
        val htmlAttrs = htmlPairs.entries.joinToString(" ") { "${it.key}=${it.value}" }
        val htmlType = htmlPairs["type"].orEmpty()
        if (htmlType in IGNORED_HTML_TYPES) {
            return NodeClassification(isOtp = false, isPassword = false, isUsername = false)
        }

        // Only inspect HTML metadata on <input> elements (or native Views with no htmlTag)
        // so wrapper <div>/<form>/<label> elements do not capture field AutofillIds.
        val isHtmlInput = normHtmlTag.isEmpty() || normHtmlTag == "input"
        val htmlAutocomplete = htmlPairs["autocomplete"].orEmpty()
        val htmlName = htmlPairs["name"].orEmpty()
        val htmlId = htmlPairs["id"].orEmpty()
        val htmlPlaceholder = htmlPairs["placeholder"].orEmpty()

        val isOtp = normHints.any { h -> OTP_KEYWORDS.any { k -> h.contains(k) } } ||
            OTP_KEYWORDS.any { k ->
                normId.contains(k) || normHint.contains(k) || (isHtmlInput && htmlAttrs.contains(k))
            }

        val isPassword = !isOtp && (
            normHints.any { it.contains("password") } ||
                isPasswordInputType(inputType) ||
                normId.contains("password") ||
                normHint.contains("password") ||
                (isHtmlInput && (
                    htmlType == "password" ||
                        htmlAutocomplete.contains("password") ||
                        htmlName.contains("password") ||
                        htmlId.contains("password") ||
                        htmlPlaceholder.contains("password")
                    ))
            )

        val isUsername = !isOtp && !isPassword && (
            normHints.any { it.contains("username") || containsEmailToken(it) } ||
                isEmailOrUsernameInputType(inputType) ||
                normId.contains("user") || containsEmailToken(normId) ||
                normHint.contains("username") || containsEmailToken(normHint) ||
                (isHtmlInput && (
                    htmlType == "email" ||
                        htmlAutocomplete.contains("username") ||
                        containsEmailToken(htmlAutocomplete) ||
                        htmlName.contains("user") || containsEmailToken(htmlName) || htmlName == "login" ||
                        htmlId.contains("user") || containsEmailToken(htmlId) || htmlId == "login" ||
                        htmlPlaceholder.contains("username") || containsEmailToken(htmlPlaceholder)
                    ))
            )

        return NodeClassification(isOtp = isOtp, isPassword = isPassword, isUsername = isUsername)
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
                val htmlAttrsList = node.htmlInfo?.attributes
                    ?.map { it.first to it.second }
                    .orEmpty()
                val cls = classifyNode(
                    hints = node.autofillHints?.toList().orEmpty(),
                    inputType = node.inputType,
                    idEntry = node.idEntry.orEmpty(),
                    hintText = node.hint?.toString().orEmpty(),
                    htmlTag = node.htmlInfo?.tag,
                    htmlAttributes = htmlAttrsList
                )

                when {
                    cls.isOtp && otpId == null -> {
                        otpId = autofillId
                        otpDomain = scopedWebDomain
                    }
                    cls.isPassword && passwordId == null -> {
                        passwordId = autofillId
                        passwordDomain = scopedWebDomain
                    }
                    cls.isUsername && usernameId == null -> {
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
            val linkedWebBindings = app.container.preferencesStore.getLinkedWebBindings()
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
            // If locked, return a FillResponse-level auth prompt pointing to AutofillAuthActivity.
            if (!app.container.sessionManager.isUnlocked()) {
                val authIntent = buildAuthPickerIntent(
                    fields = fields,
                    domainTrusted = domainTrusted,
                    callingCertSha256 = callingCertSha256,
                    returnFillResponse = true
                )
                val flags = PendingIntent.FLAG_CANCEL_CURRENT or PendingIntent.FLAG_MUTABLE
                val pendingIntent = PendingIntent.getActivity(
                    this@VaultMintAutofillService,
                    REQUEST_CODE_LOCKED_AUTH,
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
            val plan = computeUnlockedFillPlan(
                allItems = allItems,
                fields = fields,
                trustedWebDomain = trustedWebDomain,
                callingCertSha256 = callingCertSha256,
                linkedAppBindings = linkedBindings,
                linkedWebBindings = linkedWebBindings
            )
            val responseBuilder = FillResponse.Builder()
            var datasetCount = 0

            plan.matchedAccounts.forEach { item ->
                val account = item.payload as? VaultSecretPayload.PasswordAccount ?: return@forEach
                val dataset = buildPasswordDataset(item.title, account, fields)
                if (dataset != null) {
                    responseBuilder.addDataset(dataset)
                    datasetCount++
                }
            }

            if (plan.passwordPickerTargetId != null) {
                val pickerDataset = buildAuthenticatedPickerDataset(
                    label = "Search VaultMint...",
                    fields = fields,
                    domainTrusted = domainTrusted,
                    callingCertSha256 = callingCertSha256,
                    targetId = plan.passwordPickerTargetId,
                    requestCode = plan.passwordPickerRequestCode
                )
                responseBuilder.addDataset(pickerDataset)
                datasetCount++
            }

            fields.otpId?.let { otpAutofillId ->
                plan.matchedAuthenticators.forEach { item ->
                    val auth = item.payload as? VaultSecretPayload.AuthenticatorAccount ?: return@forEach
                    val dataset = buildOtpDataset(item.title, auth, otpAutofillId)
                    if (dataset != null) {
                        responseBuilder.addDataset(dataset)
                        datasetCount++
                    }
                }

                if (plan.includeOtpPicker) {
                    val pickerDataset = buildAuthenticatedPickerDataset(
                        label = "Search VaultMint 2FA codes...",
                        fields = fields,
                        domainTrusted = domainTrusted,
                        callingCertSha256 = callingCertSha256,
                        targetId = otpAutofillId,
                        requestCode = plan.otpPickerRequestCode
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

    internal fun buildAuthPickerIntent(
        fields: ParsedAutofillFields,
        domainTrusted: Boolean,
        callingCertSha256: String?,
        returnFillResponse: Boolean
    ): Intent {
        return Intent(this, AutofillAuthActivity::class.java).apply {
            putExtra(AutofillAuthActivity.EXTRA_DOMAIN, fields.webDomain.orEmpty())
            putExtra(AutofillAuthActivity.EXTRA_DOMAIN_TRUSTED, domainTrusted)
            putExtra(AutofillAuthActivity.EXTRA_PACKAGE, fields.packageName.orEmpty())
            putExtra(AutofillAuthActivity.EXTRA_CERT_SHA256, callingCertSha256.orEmpty())
            putExtra(AutofillAuthActivity.EXTRA_RETURN_FILL_RESPONSE, returnFillResponse)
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
        targetId: AutofillId,
        requestCode: Int
    ): Dataset {
        val presentation = RemoteViews(packageName, android.R.layout.simple_list_item_1).apply {
            setTextViewText(android.R.id.text1, label)
        }
        val pickerIntent = buildAuthPickerIntent(
            fields = fields,
            domainTrusted = domainTrusted,
            callingCertSha256 = callingCertSha256,
            returnFillResponse = false
        )
        val flags = PendingIntent.FLAG_CANCEL_CURRENT or PendingIntent.FLAG_MUTABLE
        val pendingIntent = PendingIntent.getActivity(this, requestCode, pickerIntent, flags)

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
        internal const val REQUEST_CODE_LOCKED_AUTH = 1001
        internal const val REQUEST_CODE_PICKER_PASSWORD = 1002
        internal const val REQUEST_CODE_PICKER_OTP = 1003

        internal fun computeUnlockedFillPlan(
            allItems: List<DecryptedVaultItem>,
            fields: ParsedAutofillFields,
            trustedWebDomain: String?,
            callingCertSha256: String?,
            linkedAppBindings: Map<String, Set<String>> = emptyMap(),
            linkedWebBindings: Map<String, Set<String>> = emptyMap()
        ): UnlockedFillPlan {
            val hasPasswordOrUserField = fields.usernameId != null || fields.passwordId != null
            val matchedAccounts = if (hasPasswordOrUserField) {
                filterMatchingAccounts(
                    items = allItems,
                    trustedWebDomain = trustedWebDomain,
                    packageName = fields.packageName,
                    certSha256 = callingCertSha256,
                    linkedAppBindings = linkedAppBindings
                ).take(8)
            } else {
                emptyList()
            }

            // Always offer "Search VaultMint..." picker when username/password fields exist and vault has items,
            // even if automatic matches already exist.
            val passwordPickerTargetId = if (hasPasswordOrUserField && allItems.isNotEmpty()) {
                fields.passwordId ?: fields.usernameId
            } else {
                null
            }

            val all2Fa = allItems.filter { it.payload is VaultSecretPayload.AuthenticatorAccount }
            val matchedAuthenticators = if (fields.otpId != null) {
                filterMatchingAuthenticators(
                    items = allItems,
                    trustedWebDomain = trustedWebDomain,
                    packageName = fields.packageName,
                    certSha256 = callingCertSha256,
                    linkedAppBindings = linkedAppBindings,
                    linkedWebBindings = linkedWebBindings
                ).take(6)
            } else {
                emptyList()
            }

            return UnlockedFillPlan(
                matchedAccounts = matchedAccounts,
                passwordPickerTargetId = passwordPickerTargetId,
                passwordPickerRequestCode = REQUEST_CODE_PICKER_PASSWORD,
                matchedAuthenticators = matchedAuthenticators,
                includeOtpPicker = fields.otpId != null && all2Fa.isNotEmpty(),
                otpPickerRequestCode = REQUEST_CODE_PICKER_OTP
            )
        }

        internal val OFFICIAL_DOMAIN_ISSUERS: Map<String, Set<String>> = mapOf(
            "paypal.com" to setOf("paypal"),
            "github.com" to setOf("github"),
            "google.com" to setOf("google", "gmail", "google workspace", "youtube"),
            "openai.com" to setOf("openai", "chatgpt"),
            "chatgpt.com" to setOf("openai", "chatgpt"),
            "microsoft.com" to setOf("microsoft", "azure", "outlook", "office 365", "microsoft 365"),
            "live.com" to setOf("microsoft", "outlook", "hotmail"),
            "apple.com" to setOf("apple", "icloud"),
            "amazon.com" to setOf("amazon", "aws"),
            "aws.amazon.com" to setOf("aws", "amazon web services", "amazon"),
            "cloudflare.com" to setOf("cloudflare"),
            "discord.com" to setOf("discord"),
            "gitlab.com" to setOf("gitlab"),
            "bitbucket.org" to setOf("bitbucket"),
            "dropbox.com" to setOf("dropbox"),
            "facebook.com" to setOf("facebook", "meta"),
            "instagram.com" to setOf("instagram"),
            "x.com" to setOf("x", "twitter"),
            "twitter.com" to setOf("x", "twitter"),
            "linkedin.com" to setOf("linkedin"),
            "reddit.com" to setOf("reddit"),
            "stripe.com" to setOf("stripe"),
            "digitalocean.com" to setOf("digitalocean"),
            "proton.me" to setOf("proton", "protonmail", "proton mail"),
            "protonmail.com" to setOf("proton", "protonmail", "proton mail"),
            "npmjs.com" to setOf("npm", "npmjs"),
            "twitch.tv" to setOf("twitch"),
            "steampowered.com" to setOf("steam"),
            "epicgames.com" to setOf("epic games", "epicgames")
        )

        /**
         * Strict account matching:
         * - Web requests require a verified [trustedWebDomain] and a saved `websiteUrl` whose HTTP/HTTPS
         *   host matches `pageHost == savedHost` or `pageHost.endsWith(".$savedHost")` (never reverse).
         *   App identifiers (`android://...`, `androidapp://...`) and blank URLs never auto-match websites.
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
         * - Never uses registrable-label (`paypal.xyz` -> `paypal`) or substring/folder guessing.
         * - Auto-matches ONLY:
         *   1. Native app `(packageName, certSha256)` explicitly linked by user,
         *   2. Explicit official-domain allowlist in [OFFICIAL_DOMAIN_ISSUERS],
         *   3. An issuer that is itself a matching host (`pageHost == issuerHost || pageHost.endsWith(".$issuerHost")`),
         *   4. A website host explicitly confirmed and linked by the user in [linkedWebBindings].
         */
        fun filterMatchingAuthenticators(
            items: List<DecryptedVaultItem>,
            trustedWebDomain: String?,
            packageName: String?,
            certSha256: String? = null,
            linkedAppBindings: Map<String, Set<String>> = emptyMap(),
            linkedWebBindings: Map<String, Set<String>> = emptyMap()
        ): List<DecryptedVaultItem> {
            val pageHost = extractHost(trustedWebDomain.orEmpty())
            val validWebHost = pageHost.isNotBlank() && pageHost.contains('.')
            val bindingKey = if (!packageName.isNullOrBlank() && !certSha256.isNullOrBlank()) {
                BrowserTrustAllowlist.formatBindingKey(packageName, certSha256)
            } else {
                null
            }

            if (!validWebHost && bindingKey == null) return emptyList()

            return items.filter { item ->
                val auth = item.payload as? VaultSecretPayload.AuthenticatorAccount ?: return@filter false
                val nativeMatch = bindingKey != null && bindingKey in linkedAppBindings[item.id].orEmpty()
                if (nativeMatch) return@filter true
                if (!validWebHost) return@filter false

                val userConfirmedWebMatch = pageHost in linkedWebBindings[item.id].orEmpty()
                if (userConfirmedWebMatch) return@filter true

                val issuerClean = auth.issuer.trim().lowercase()
                if (issuerClean.isBlank()) return@filter false

                val officialTableMatch = OFFICIAL_DOMAIN_ISSUERS.any { (officialDomain, allowedIssuers) ->
                    isExactOrSubdomainMatch(pageHost = pageHost, savedHost = officialDomain) &&
                        issuerClean in allowedIssuers
                }

                val issuerHost = extractHost(issuerClean)
                val issuerIsMatchingHost = issuerHost.contains('.') &&
                    isExactOrSubdomainMatch(pageHost = pageHost, savedHost = issuerHost)

                officialTableMatch || issuerIsMatchingHost
            }
        }

        internal fun isExactOrSubdomainMatch(pageHost: String, savedHost: String): Boolean {
            return pageHost == savedHost || pageHost.endsWith(".$savedHost")
        }

        internal fun extractHost(rawUrl: String): String {
            val cleaned = rawUrl.trim().lowercase().trimEnd('.')
            if (cleaned.isBlank() || cleaned.contains(' ')) return ""
            val schemeIdx = cleaned.indexOf("://")
            val noScheme = if (schemeIdx >= 0) {
                val scheme = cleaned.substring(0, schemeIdx)
                if (scheme != "http" && scheme != "https") return ""
                cleaned.substring(schemeIdx + 3)
            } else {
                val beforeSlash = cleaned.substringBefore('/')
                val colonIdx = beforeSlash.indexOf(':')
                if (colonIdx >= 0) {
                    val afterColon = beforeSlash.substring(colonIdx + 1)
                    if (afterColon.isEmpty() || !afterColon.all { it.isDigit() }) return ""
                }
                cleaned
            }
            val hostPort = noScheme.substringBefore('/').substringBefore('?').substringBefore('#')
            return hostPort.substringAfter('@', hostPort).substringBefore(':').removePrefix("www.")
        }

        internal fun extractAndroidPackageName(rawUrl: String): String? {
            val cleaned = rawUrl.trim().lowercase()
            val schemeIdx = cleaned.indexOf("://")
            if (schemeIdx <= 0) return null
            val scheme = cleaned.substring(0, schemeIdx)
            if (scheme != "android" && scheme != "androidapp") return null
            val authority = cleaned.substring(schemeIdx + 3)
                .substringBefore('/')
                .substringBefore('?')
                .substringBefore('#')
            val pkg = authority.substringAfter('@', authority).trim().trimEnd('.')
            return pkg.takeIf { it.contains('.') && !it.contains(' ') }
        }
    }
}
