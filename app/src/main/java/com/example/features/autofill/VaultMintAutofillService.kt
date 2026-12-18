package com.example.features.autofill

import android.app.ActivityOptions
import android.app.PendingIntent
import android.app.assist.AssistStructure
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Handler
import android.os.Looper
import android.service.autofill.AutofillService
import android.service.autofill.Dataset
import android.service.autofill.Field
import android.service.autofill.FillCallback
import android.service.autofill.FillRequest
import android.service.autofill.FillResponse
import android.service.autofill.InlinePresentation
import android.service.autofill.Presentations
import android.service.autofill.SaveCallback
import android.service.autofill.SaveInfo
import android.service.autofill.SaveRequest
import android.text.InputType
import android.view.autofill.AutofillId
import android.view.autofill.AutofillValue
import android.view.inputmethod.InlineSuggestionsRequest
import android.widget.RemoteViews
import android.widget.Toast
import androidx.annotation.RequiresApi
import androidx.autofill.inline.UiVersions
import androidx.autofill.inline.v1.InlineSuggestionUi
import com.example.MainActivity
import com.example.VaultMintApplication
import com.example.core.backup.AutoBackupTrigger
import com.example.data.models.DecryptedVaultItem
import com.example.data.models.VaultSecretPayload
import com.example.features.authenticator.TotpEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.min

data class ParsedAutofillFields(
    val usernameId: AutofillId? = null,
    val passwordId: AutofillId? = null,
    val otpId: AutofillId? = null,
    val webDomain: String? = null,
    val packageName: String? = null,
    val passwordIds: List<AutofillId> = listOfNotNull(passwordId)
) {
    fun effectivePasswordIds(): List<AutofillId> =
        passwordIds.ifEmpty { listOfNotNull(passwordId) }
}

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

    private val TOKEN_SPLIT_REGEX = Regex("[^a-z0-9]+")
    private val PASSWORD_TOKENS = setOf("pw", "pwd", "passwd", "pass", "userpass", "loginpass", "passphrase")
    private val BROWSER_URL_BAR_IDS = setOf("url_bar", "location_bar_edit_text", "url_bar_text")

    private fun containsEmailToken(value: String): Boolean =
        value.contains("email") || value.contains("e-mail")

    private fun containsPasswordToken(value: String): Boolean {
        if (value.isEmpty()) return false
        if (value.contains("password") || value.contains("passwd")) return true
        return value.split(TOKEN_SPLIT_REGEX).any { it in PASSWORD_TOKENS }
    }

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
            normHints.any { containsPasswordToken(it) } ||
                isPasswordInputType(inputType) ||
                containsPasswordToken(normId) ||
                containsPasswordToken(normHint) ||
                (isHtmlInput && (
                    htmlType == "password" ||
                        containsPasswordToken(htmlAutocomplete) ||
                        containsPasswordToken(htmlName) ||
                        containsPasswordToken(htmlId) ||
                        containsPasswordToken(htmlPlaceholder)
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
                        htmlName.contains("user") || containsEmailToken(htmlName) ||
                        htmlName.contains("login") || htmlName.contains("identifier") ||
                        htmlId.contains("user") || containsEmailToken(htmlId) ||
                        htmlId.contains("login") || htmlId.contains("identifier") ||
                        htmlPlaceholder.contains("username") || containsEmailToken(htmlPlaceholder)
                    ))
            )

        return NodeClassification(isOtp = isOtp, isPassword = isPassword, isUsername = isUsername)
    }

    fun parse(structure: AssistStructure): ParsedAutofillFields {
        var usernameId: AutofillId? = null
        var usernameDomain: String? = null
        val passwordIds = mutableListOf<AutofillId>()
        val passwordDomains = mutableListOf<String?>()
        var otpId: AutofillId? = null
        var otpDomain: String? = null
        var browserBarDomain: String? = null
        val packageName = structure.activityComponent?.packageName

        for (i in 0 until structure.windowNodeCount) {
            val root = structure.getWindowNodeAt(i).rootViewNode
            traverseNode(root, inheritedWebDomain = null) { node, scopedWebDomain ->
                if (browserBarDomain == null) {
                    val normIdEntry = node.idEntry?.lowercase().orEmpty()
                    if (normIdEntry in BROWSER_URL_BAR_IDS) {
                        val urlText = node.text?.toString().orEmpty().trim()
                        val host = VaultMintAutofillService.extractHost(urlText)
                        if (host.contains('.') && !host.contains(' ')) {
                            browserBarDomain = host
                        }
                    }
                }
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
                    cls.isPassword -> {
                        if (autofillId !in passwordIds) {
                            passwordIds += autofillId
                            passwordDomains += scopedWebDomain
                        }
                    }
                    cls.isUsername && usernameId == null -> {
                        usernameId = autofillId
                        usernameDomain = scopedWebDomain
                    }
                }
            }
        }

        // Prefer the domain of password fields so unrelated SSO/captcha iframes on other nodes
        // do not discard the login form's domain; fall back to distinct field domains or browser bar.
        val distinctPasswordDomains = passwordDomains
            .filterNotNull()
            .map { it.trim().lowercase() }
            .filter { it.isNotBlank() }
            .distinct()
        val distinctFieldDomains = (passwordDomains + listOf(usernameDomain, otpDomain))
            .filterNotNull()
            .map { it.trim().lowercase() }
            .filter { it.isNotBlank() }
            .distinct()

        val resolvedWebDomain = when {
            distinctPasswordDomains.size == 1 -> distinctPasswordDomains.first()
            distinctFieldDomains.size == 1 -> distinctFieldDomains.first()
            distinctPasswordDomains.isEmpty() && distinctFieldDomains.isEmpty() -> browserBarDomain
            else -> null
        }

        return ParsedAutofillFields(
            usernameId = usernameId,
            passwordId = passwordIds.firstOrNull(),
            otpId = otpId,
            webDomain = resolvedWebDomain,
            packageName = packageName,
            passwordIds = passwordIds.toList()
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

        val parsedFields = AssistStructureParser.parse(structure)
        if (parsedFields.usernameId == null && parsedFields.passwordId == null && parsedFields.otpId == null) {
            callback.onSuccess(null)
            return
        }
        val priorClientDomain = request.clientState?.getString(EXTRA_STATE_WEB_DOMAIN)
            ?.trim()?.takeIf { it.isNotBlank() }
        val fields = if (parsedFields.webDomain.isNullOrBlank() && priorClientDomain != null) {
            parsedFields.copy(webDomain = priorClientDomain)
        } else {
            parsedFields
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

            val inlineRequest = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                request.inlineSuggestionsRequest
            } else {
                null
            }
            var inlineIndex = 0
            val balOptions = creatorBalOptionsBundle()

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
                    nextRequestCode.getAndIncrement(),
                    authIntent,
                    flags,
                    balOptions
                )
                val promptLabel = if (fields.otpId != null && fields.passwordId == null) {
                    "Unlock VaultMint 2FA"
                } else {
                    "Unlock VaultMint"
                }
                val presentation = RemoteViews(packageName, android.R.layout.simple_list_item_1).apply {
                    setTextViewText(android.R.id.text1, promptLabel)
                }
                val inlinePres = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && inlineRequest != null) {
                    buildInlinePresentation(
                        inlineRequest = inlineRequest,
                        index = inlineIndex++,
                        title = promptLabel,
                        subtitle = fields.webDomain ?: fields.packageName,
                        attributionIntent = pendingIntent,
                        isPinned = true
                    )
                } else {
                    null
                }
                val autofillIds = (listOfNotNull(fields.usernameId, fields.otpId) + fields.effectivePasswordIds())
                    .distinct()
                    .toTypedArray()
                val lockedResponseBuilder = FillResponse.Builder()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && inlinePres != null) {
                    @Suppress("DEPRECATION")
                    lockedResponseBuilder.setAuthentication(
                        autofillIds,
                        pendingIntent.intentSender,
                        presentation,
                        inlinePres
                    )
                } else {
                    lockedResponseBuilder.setAuthentication(autofillIds, pendingIntent.intentSender, presentation)
                }
                // Still register SaveInfo while locked so creating/submitting a new login on Chrome/apps
                // triggers Android's Save prompt and delegates to AutofillSaveActivity for unlock + save.
                attachSaveInfoIfApplicable(lockedResponseBuilder, fields)
                lockedResponseBuilder.setClientState(buildClientStateBundle(fields, request.clientState))
                callback.onSuccess(lockedResponseBuilder.build())
                return@launch
            }

            val allItems = app.container.vaultRepository.getAllDecryptedItems()
            val autoCopy2fa = app.container.preferencesStore.getAutoCopy2faOnAutofill()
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

            val attributionIntent = PendingIntent.getActivity(
                this@VaultMintAutofillService,
                REQUEST_CODE_INLINE_ATTRIBUTION,
                Intent(this@VaultMintAutofillService, MainActivity::class.java),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )

            plan.matchedAccounts.forEach { item ->
                val account = item.payload as? VaultSecretPayload.PasswordAccount ?: return@forEach
                val matchingTotp = shouldInterceptDatasetFor2faAutoCopy(
                    autoCopy2faEnabled = autoCopy2fa,
                    passwordItem = item,
                    allItems = allItems,
                    trustedWebDomain = trustedWebDomain,
                    packageName = fields.packageName,
                    certSha256 = callingCertSha256,
                    linkedAppBindings = linkedBindings,
                    linkedWebBindings = linkedWebBindings
                )
                val direct2faPending = if (matchingTotp != null) {
                    PendingIntent.getActivity(
                        this@VaultMintAutofillService,
                        nextRequestCode.getAndIncrement(),
                        buildDirect2faAuthIntent(
                            itemId = item.id,
                            fields = fields,
                            domainTrusted = domainTrusted,
                            callingCertSha256 = callingCertSha256
                        ),
                        PendingIntent.FLAG_CANCEL_CURRENT or PendingIntent.FLAG_MUTABLE,
                        balOptions
                    )
                } else {
                    null
                }
                val inlinePres = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && inlineRequest != null) {
                    buildInlinePresentation(
                        inlineRequest = inlineRequest,
                        index = inlineIndex++,
                        title = item.title,
                        subtitle = if (matchingTotp != null) {
                            "${account.username.ifBlank { account.email }} • Copies 2FA".trimStart(' ', '•', ' ')
                        } else {
                            account.username.ifBlank { account.email }.ifBlank { null }
                        },
                        attributionIntent = direct2faPending ?: attributionIntent,
                        isPinned = false
                    )
                } else {
                    null
                }
                val dataset = buildPasswordDataset(
                    title = item.title,
                    account = account,
                    fields = fields,
                    inlinePresentation = inlinePres,
                    authPendingIntent = direct2faPending
                )
                if (dataset != null) {
                    responseBuilder.addDataset(dataset)
                    datasetCount++
                }
            }

            if (plan.passwordPickerTargetId != null) {
                val pickerPending = PendingIntent.getActivity(
                    this@VaultMintAutofillService,
                    nextRequestCode.getAndIncrement(),
                    buildAuthPickerIntent(
                        fields = fields,
                        domainTrusted = domainTrusted,
                        callingCertSha256 = callingCertSha256,
                        returnFillResponse = false
                    ),
                    PendingIntent.FLAG_CANCEL_CURRENT or PendingIntent.FLAG_MUTABLE,
                    balOptions
                )
                val inlinePres = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && inlineRequest != null) {
                    buildInlinePresentation(
                        inlineRequest = inlineRequest,
                        index = inlineIndex++,
                        title = "VaultMint",
                        subtitle = "Search passwords",
                        attributionIntent = pickerPending,
                        isPinned = true
                    )
                } else {
                    null
                }
                val pickerDataset = buildAuthenticatedPickerDataset(
                    label = "Search VaultMint...",
                    targetId = plan.passwordPickerTargetId,
                    pendingIntent = pickerPending,
                    inlinePresentation = inlinePres
                )
                responseBuilder.addDataset(pickerDataset)
                datasetCount++
            }

            fields.otpId?.let { otpAutofillId ->
                plan.matchedAuthenticators.forEach { item ->
                    val auth = item.payload as? VaultSecretPayload.AuthenticatorAccount ?: return@forEach
                    val codeResult = runCatching {
                        TotpEngine.generateCode(
                            secretBase32 = auth.secretBase32,
                            periodSeconds = auth.periodSeconds,
                            digits = auth.digits,
                            algorithm = auth.algorithm
                        )
                    }.getOrNull()
                    val inlinePres = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                        inlineRequest != null &&
                        codeResult != null
                    ) {
                        buildInlinePresentation(
                            inlineRequest = inlineRequest,
                            index = inlineIndex++,
                            title = codeResult.code,
                            subtitle = auth.issuer.ifBlank { item.title },
                            attributionIntent = attributionIntent,
                            isPinned = false
                        )
                    } else {
                        null
                    }
                    val dataset = buildOtpDataset(item.title, auth, otpAutofillId, inlinePres)
                    if (dataset != null) {
                        responseBuilder.addDataset(dataset)
                        datasetCount++
                    }
                }

                if (plan.includeOtpPicker) {
                    val otpPickerPending = PendingIntent.getActivity(
                        this@VaultMintAutofillService,
                        nextRequestCode.getAndIncrement(),
                        buildAuthPickerIntent(
                            fields = fields,
                            domainTrusted = domainTrusted,
                            callingCertSha256 = callingCertSha256,
                            returnFillResponse = false
                        ),
                        PendingIntent.FLAG_CANCEL_CURRENT or PendingIntent.FLAG_MUTABLE,
                        balOptions
                    )
                    val inlinePres = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && inlineRequest != null) {
                        buildInlinePresentation(
                            inlineRequest = inlineRequest,
                            index = inlineIndex++,
                            title = "VaultMint 2FA",
                            subtitle = "Pick code",
                            attributionIntent = otpPickerPending,
                            isPinned = true
                        )
                    } else {
                        null
                    }
                    val pickerDataset = buildAuthenticatedPickerDataset(
                        label = "Search VaultMint 2FA codes...",
                        targetId = otpAutofillId,
                        pendingIntent = otpPickerPending,
                        inlinePresentation = inlinePres
                    )
                    responseBuilder.addDataset(pickerDataset)
                    datasetCount++
                }
            }

            val hasSaveInfo = attachSaveInfoIfApplicable(responseBuilder, fields)
            if (datasetCount == 0 && !hasSaveInfo) {
                callback.onSuccess(null)
            } else {
                if (hasSaveInfo) {
                    responseBuilder.setClientState(buildClientStateBundle(fields, request.clientState))
                }
                callback.onSuccess(responseBuilder.build())
            }
        }
    }

    override fun onSaveRequest(request: SaveRequest, callback: SaveCallback) {
        val contexts = request.fillContexts
        val app = application as? VaultMintApplication
        if (contexts.isEmpty() || app == null) {
            callback.onSuccess()
            return
        }

        val clientState = request.clientState
        val trackedUsernameId = clientState?.getAutofillIdExtra(EXTRA_STATE_USERNAME_ID)
        val trackedPasswordIds = clientState?.getAutofillIdListExtra(EXTRA_STATE_PASSWORD_IDS).orEmpty()
        val trackedWebDomain = clientState?.getString(EXTRA_STATE_WEB_DOMAIN)

        val submission = AutofillSavePlanner.extractSubmissionFromContexts(
            contexts = contexts,
            trackedUsernameId = trackedUsernameId,
            trackedPasswordIds = trackedPasswordIds,
            trackedWebDomain = trackedWebDomain
        )

        serviceScope.launch {
            try {
                val isInitialized = app.container.vaultRepository.isVaultInitialized()
                if (!isInitialized) {
                    postToast("Set up VaultMint before saving logins")
                    callback.onSuccess()
                    return@launch
                }

                val userTrustedBrowsers = app.container.preferencesStore.getTrustedBrowserCerts()
                val domainTrusted = !submission.webDomain.isNullOrBlank() &&
                    BrowserTrustAllowlist.isTrustedBrowser(
                        context = this@VaultMintAutofillService,
                        packageName = submission.packageName,
                        userTrustedBindings = userTrustedBrowsers
                    )
                val callingCertSha256 = BrowserTrustAllowlist.getPackageSigningCertSha256(
                    this@VaultMintAutofillService,
                    submission.packageName
                )

                // Always route to AutofillSaveActivity when:
                // - Vault is locked, OR
                // - Browser stripped/masked the password in compatibility mode or navigated before submit, OR
                // - A web domain is present from an untrusted/unreviewed browser certificate
                val needsInteractiveConfirm = !app.container.sessionManager.isUnlocked() ||
                    submission.password.isBlank() ||
                    (!domainTrusted && !submission.webDomain.isNullOrBlank())

                if (needsInteractiveConfirm) {
                    launchSaveActivity(
                        callback = callback,
                        submission = submission,
                        domainTrusted = domainTrusted,
                        callingCertSha256 = callingCertSha256
                    )
                    return@launch
                }

                val existingItems = app.container.vaultRepository.getAllDecryptedItems()
                val linkedBindings = app.container.preferencesStore.getLinkedAppBindings()
                val decision = AutofillSavePlanner.planSaveDecision(
                    existingItems = existingItems,
                    submission = submission,
                    domainTrusted = domainTrusted,
                    callingCertSha256 = callingCertSha256,
                    linkedAppBindings = linkedBindings
                )

                when (decision) {
                    is AutofillSaveDecision.CreateNew -> {
                        val savedId = app.container.vaultRepository.saveItem(
                            id = null,
                            payload = decision.payload,
                            isFavorite = false
                        )
                        if (decision.linkNativeApp &&
                            !submission.packageName.isNullOrBlank() &&
                            !callingCertSha256.isNullOrBlank()
                        ) {
                            app.container.preferencesStore.addLinkedAppBinding(
                                itemId = savedId,
                                packageName = submission.packageName,
                                certSha256 = callingCertSha256
                            )
                        }
                        AutoBackupTrigger.scheduleIfEnabled(app)
                        postToast("Saved ${decision.payload.serviceName} to VaultMint")
                        callback.onSuccess()
                    }
                    is AutofillSaveDecision.UpdateExisting -> {
                        app.container.vaultRepository.saveItem(
                            id = decision.existingId,
                            payload = decision.payload,
                            isFavorite = decision.isFavorite
                        )
                        if (decision.linkNativeApp &&
                            !submission.packageName.isNullOrBlank() &&
                            !callingCertSha256.isNullOrBlank()
                        ) {
                            app.container.preferencesStore.addLinkedAppBinding(
                                itemId = decision.existingId,
                                packageName = submission.packageName,
                                certSha256 = callingCertSha256
                            )
                        }
                        AutoBackupTrigger.scheduleIfEnabled(app)
                        postToast("Updated password for ${decision.payload.serviceName}")
                        callback.onSuccess()
                    }
                    AutofillSaveDecision.AlreadyUpToDate -> {
                        postToast("Already saved in VaultMint")
                        callback.onSuccess()
                    }
                    AutofillSaveDecision.IgnoreBlankPassword -> {
                        launchSaveActivity(
                            callback = callback,
                            submission = submission,
                            domainTrusted = domainTrusted,
                            callingCertSha256 = callingCertSha256
                        )
                    }
                }
            } catch (_: Throwable) {
                val callingCertSha256 = BrowserTrustAllowlist.getPackageSigningCertSha256(
                    this@VaultMintAutofillService,
                    submission.packageName
                )
                launchSaveActivity(
                    callback = callback,
                    submission = submission,
                    domainTrusted = false,
                    callingCertSha256 = callingCertSha256
                )
            }
        }
    }

    private fun launchSaveActivity(
        callback: SaveCallback,
        submission: ExtractedSaveSubmission,
        domainTrusted: Boolean,
        callingCertSha256: String?
    ) {
        val saveIntent = Intent(this@VaultMintAutofillService, AutofillSaveActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(AutofillSaveActivity.EXTRA_USERNAME, submission.username)
            putExtra(AutofillSaveActivity.EXTRA_PASSWORD, submission.password)
            putExtra(AutofillSaveActivity.EXTRA_DOMAIN, submission.webDomain.orEmpty())
            putExtra(AutofillSaveActivity.EXTRA_DOMAIN_TRUSTED, domainTrusted)
            putExtra(AutofillSaveActivity.EXTRA_PACKAGE, submission.packageName.orEmpty())
            putExtra(AutofillSaveActivity.EXTRA_CERT_SHA256, callingCertSha256.orEmpty())
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val flags = PendingIntent.FLAG_CANCEL_CURRENT or PendingIntent.FLAG_IMMUTABLE
            val pendingIntent = PendingIntent.getActivity(
                this@VaultMintAutofillService,
                nextRequestCode.getAndIncrement(),
                saveIntent,
                flags,
                creatorBalOptionsBundle()
            )
            callback.onSuccess(pendingIntent.intentSender)
        } else {
            runCatching { startActivity(saveIntent) }
            callback.onSuccess()
        }
    }

    private fun creatorBalOptionsBundle(): Bundle? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ActivityOptions.makeBasic().apply {
                setPendingIntentCreatorBackgroundActivityStartMode(
                    ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                )
            }.toBundle()
        } else {
            null
        }
    }

    private fun postToast(message: String) {
        Handler(Looper.getMainLooper()).post {
            Toast.makeText(applicationContext, message, Toast.LENGTH_SHORT).show()
        }
    }

    private fun attachSaveInfoIfApplicable(
        responseBuilder: FillResponse.Builder,
        fields: ParsedAutofillFields
    ): Boolean {
        val saveInfo = buildSaveInfo(fields) ?: return false
        responseBuilder.setSaveInfo(saveInfo)
        return true
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun buildInlinePresentation(
        inlineRequest: InlineSuggestionsRequest,
        index: Int,
        title: String,
        subtitle: String?,
        attributionIntent: PendingIntent,
        isPinned: Boolean
    ): InlinePresentation? {
        if (index >= inlineRequest.maxSuggestionCount) return null
        val specs = inlineRequest.inlinePresentationSpecs
        if (specs.isEmpty()) return null
        val spec = specs[min(index, specs.size - 1)]
        val supported = UiVersions.getVersions(spec.style)
        if (!supported.contains(UiVersions.INLINE_UI_VERSION_1)) return null

        val contentBuilder = InlineSuggestionUi.newContentBuilder(attributionIntent)
            .setTitle(title)
        if (!subtitle.isNullOrBlank()) {
            contentBuilder.setSubtitle(subtitle)
        }
        return InlinePresentation(contentBuilder.build().slice, spec, isPinned)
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

    internal fun buildDirect2faAuthIntent(
        itemId: String,
        fields: ParsedAutofillFields,
        domainTrusted: Boolean,
        callingCertSha256: String?
    ): Intent {
        return buildAuthPickerIntent(
            fields = fields,
            domainTrusted = domainTrusted,
            callingCertSha256 = callingCertSha256,
            returnFillResponse = false
        ).apply {
            action = AutofillAuthActivity.ACTION_AUTOFILL_DIRECT_WITH_2FA
            putExtra(AutofillAuthActivity.EXTRA_ITEM_ID, itemId)
        }
    }

    private fun buildAuthenticatedPickerDataset(
        label: String,
        targetId: AutofillId,
        pendingIntent: PendingIntent,
        inlinePresentation: InlinePresentation?
    ): Dataset {
        val presentation = RemoteViews(packageName, android.R.layout.simple_list_item_1).apply {
            setTextViewText(android.R.id.text1, label)
        }
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Dataset.Builder()
        } else {
            @Suppress("DEPRECATION")
            Dataset.Builder(presentation)
        }
        builder.setAuthentication(pendingIntent.intentSender)
        attachTextOrEmptyField(builder, targetId, AutofillValue.forText(""), presentation, inlinePresentation)
        return builder.build()
    }

    private fun buildOtpDataset(
        title: String,
        account: VaultSecretPayload.AuthenticatorAccount,
        otpId: AutofillId,
        inlinePresentation: InlinePresentation?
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
        attachTextOrEmptyField(
            builder = builder,
            targetId = otpId,
            value = AutofillValue.forText(codeResult.code),
            menuPresentation = presentation,
            inlinePresentation = inlinePresentation
        )
        return builder.build()
    }

    private fun buildPasswordDataset(
        title: String,
        account: VaultSecretPayload.PasswordAccount,
        fields: ParsedAutofillFields,
        inlinePresentation: InlinePresentation?,
        authPendingIntent: PendingIntent? = null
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
        authPendingIntent?.let { builder.setAuthentication(it.intentSender) }

        var hasValue = false
        fields.usernameId?.let { id ->
            val userVal = account.username.ifBlank { account.email }
            if (userVal.isNotBlank()) {
                attachTextOrEmptyField(
                    builder = builder,
                    targetId = id,
                    value = AutofillValue.forText(userVal),
                    menuPresentation = presentation,
                    inlinePresentation = inlinePresentation
                )
                hasValue = true
            }
        }
        fields.passwordId?.let { id ->
            if (account.password.isNotBlank()) {
                attachTextOrEmptyField(
                    builder = builder,
                    targetId = id,
                    value = AutofillValue.forText(account.password),
                    menuPresentation = presentation,
                    inlinePresentation = inlinePresentation
                )
                hasValue = true
            }
        }
        return if (hasValue) builder.build() else null
    }

    private fun attachTextOrEmptyField(
        builder: Dataset.Builder,
        targetId: AutofillId,
        value: AutofillValue,
        menuPresentation: RemoteViews,
        inlinePresentation: InlinePresentation?
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val presBuilder = Presentations.Builder()
                .setMenuPresentation(menuPresentation)
            if (inlinePresentation != null) {
                presBuilder.setInlinePresentation(inlinePresentation)
            }
            val field = Field.Builder()
                .setValue(value)
                .setPresentations(presBuilder.build())
                .build()
            builder.setField(targetId, field)
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && inlinePresentation != null) {
            @Suppress("DEPRECATION")
            builder.setValue(targetId, value, menuPresentation, inlinePresentation)
        } else {
            @Suppress("DEPRECATION")
            builder.setValue(targetId, value)
        }
    }

    companion object {
        internal const val REQUEST_CODE_LOCKED_AUTH = 1001
        internal const val REQUEST_CODE_PICKER_PASSWORD = 1002
        internal const val REQUEST_CODE_PICKER_OTP = 1003
        internal const val REQUEST_CODE_INLINE_ATTRIBUTION = 1004
        internal const val REQUEST_CODE_SAVE_CONFIRM = 1005
        internal const val EXTRA_STATE_USERNAME_ID = "client_state_username_id"
        internal const val EXTRA_STATE_PASSWORD_IDS = "client_state_password_ids"
        internal const val EXTRA_STATE_WEB_DOMAIN = "client_state_web_domain"
        private val nextRequestCode = AtomicInteger(2000)

        internal fun shouldInterceptDatasetFor2faAutoCopy(
            autoCopy2faEnabled: Boolean,
            passwordItem: DecryptedVaultItem,
            allItems: List<DecryptedVaultItem>,
            trustedWebDomain: String?,
            packageName: String?,
            certSha256: String?,
            linkedAppBindings: Map<String, Set<String>>,
            linkedWebBindings: Map<String, Set<String>>
        ): DecryptedVaultItem? {
            if (!autoCopy2faEnabled) return null
            return AutofillAuthActivity.findMatchingTotpForPasswordItem(
                passwordItem = passwordItem,
                allItems = allItems,
                trustedWebDomain = trustedWebDomain,
                packageName = packageName,
                certSha256 = certSha256,
                linkedAppBindings = linkedAppBindings,
                linkedWebBindings = linkedWebBindings
            )
        }

        internal fun buildClientStateBundle(
            fields: ParsedAutofillFields,
            priorClientState: Bundle? = null
        ): Bundle {
            val priorUserId = priorClientState?.getAutofillIdExtra(EXTRA_STATE_USERNAME_ID)
            val priorPwIds = priorClientState?.getAutofillIdListExtra(EXTRA_STATE_PASSWORD_IDS).orEmpty()
            val priorDomain = priorClientState?.getString(EXTRA_STATE_WEB_DOMAIN)
                ?.trim()?.takeIf { it.isNotBlank() }

            val mergedUserId = fields.usernameId ?: priorUserId
            val mergedPwIds = (priorPwIds + fields.effectivePasswordIds()).distinct()
            val mergedDomain = fields.webDomain?.trim()?.takeIf { it.isNotBlank() } ?: priorDomain

            return Bundle().apply {
                mergedUserId?.let { putParcelable(EXTRA_STATE_USERNAME_ID, it) }
                if (mergedPwIds.isNotEmpty()) {
                    putParcelableArrayList(EXTRA_STATE_PASSWORD_IDS, ArrayList(mergedPwIds))
                }
                mergedDomain?.let { putString(EXTRA_STATE_WEB_DOMAIN, it) }
            }
        }

        private fun Bundle.getAutofillIdExtra(key: String): AutofillId? {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                getParcelable(key, AutofillId::class.java)
            } else {
                @Suppress("DEPRECATION")
                getParcelable(key)
            }
        }

        private fun Bundle.getAutofillIdListExtra(key: String): List<AutofillId> {
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                getParcelableArrayList(key, AutofillId::class.java).orEmpty()
            } else {
                @Suppress("DEPRECATION")
                getParcelableArrayList<AutofillId>(key).orEmpty()
            }
        }

        internal fun buildSaveInfo(
            fields: ParsedAutofillFields,
            sdkInt: Int = Build.VERSION.SDK_INT
        ): SaveInfo? {
            val passwordIds = fields.effectivePasswordIds()
            if (passwordIds.isNotEmpty()) {
                val primaryPasswordId = passwordIds.first()
                val saveType = if (fields.usernameId != null) {
                    SaveInfo.SAVE_DATA_TYPE_PASSWORD or SaveInfo.SAVE_DATA_TYPE_USERNAME
                } else {
                    SaveInfo.SAVE_DATA_TYPE_PASSWORD
                }
                val saveBuilder = SaveInfo.Builder(saveType, arrayOf(primaryPasswordId))
                val optionalIds = (listOfNotNull(fields.usernameId) + passwordIds.drop(1))
                    .distinct()
                    .toTypedArray()
                if (optionalIds.isNotEmpty()) {
                    saveBuilder.setOptionalIds(optionalIds)
                }
                if (sdkInt >= Build.VERSION_CODES.P) {
                    // Crucial for browsers/WebViews where virtual HTML nodes disappear on submit without commit()
                    saveBuilder.setFlags(SaveInfo.FLAG_SAVE_ON_ALL_VIEWS_INVISIBLE)
                }
                return saveBuilder.build()
            }

            // Step-1 of a 2-step login/signup (email/username only): keep context alive until Step-2 password
            val usernameId = fields.usernameId ?: return null
            if (sdkInt >= Build.VERSION_CODES.Q) {
                val delayedBuilder = SaveInfo.Builder(
                    SaveInfo.SAVE_DATA_TYPE_GENERIC,
                    arrayOf(usernameId)
                )
                delayedBuilder.setFlags(
                    SaveInfo.FLAG_DELAY_SAVE or SaveInfo.FLAG_SAVE_ON_ALL_VIEWS_INVISIBLE
                )
                return delayedBuilder.build()
            }
            return null
        }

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
