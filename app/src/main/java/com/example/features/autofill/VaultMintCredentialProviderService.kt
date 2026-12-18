package com.example.features.autofill

import android.app.ActivityOptions
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.OutcomeReceiver
import androidx.annotation.RequiresApi
import androidx.credentials.exceptions.ClearCredentialException
import androidx.credentials.exceptions.CreateCredentialException
import androidx.credentials.exceptions.CreateCredentialUnknownException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import androidx.credentials.provider.AuthenticationAction
import androidx.credentials.provider.BeginCreateCredentialRequest
import androidx.credentials.provider.BeginCreateCredentialResponse
import androidx.credentials.provider.BeginCreatePublicKeyCredentialRequest
import androidx.credentials.provider.BeginGetCredentialRequest
import androidx.credentials.provider.BeginGetCredentialResponse
import androidx.credentials.provider.BeginGetPasswordOption
import androidx.credentials.provider.BeginGetPublicKeyCredentialOption
import androidx.credentials.provider.CreateEntry
import androidx.credentials.provider.CredentialProviderService
import androidx.credentials.provider.PasswordCredentialEntry
import androidx.credentials.provider.ProviderClearCredentialStateRequest
import androidx.credentials.provider.PublicKeyCredentialEntry
import com.example.VaultMintApplication
import com.example.data.models.DecryptedVaultItem
import com.example.data.models.VaultCategory
import com.example.data.models.VaultSecretPayload
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicInteger

@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
class VaultMintCredentialProviderService : CredentialProviderService() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onBeginCreateCredentialRequest(
        request: BeginCreateCredentialRequest,
        cancellationSignal: CancellationSignal,
        callback: OutcomeReceiver<BeginCreateCredentialResponse, CreateCredentialException>
    ) {
        val app = application as? VaultMintApplication
        if (app == null) {
            callback.onError(CreateCredentialUnknownException("VaultMint application unavailable"))
            return
        }

        if (request !is BeginCreatePublicKeyCredentialRequest) {
            callback.onError(CreateCredentialUnknownException("Unsupported credential creation type"))
            return
        }

        serviceScope.launch {
            if (!app.container.vaultRepository.isVaultInitialized()) {
                callback.onError(CreateCredentialUnknownException("Initialize VaultMint first"))
                return@launch
            }
            val parsedInfo = parseCreatePasskeyMeta(request.requestJson)
            val intent = Intent(this@VaultMintCredentialProviderService, CredentialProviderActivity::class.java).apply {
                action = ACTION_CREATE_PASSKEY
                putExtra(EXTRA_RP_ID, parsedInfo.first)
                putExtra(EXTRA_USER_NAME, parsedInfo.second)
            }
            val pendingIntent = PendingIntent.getActivity(
                this@VaultMintCredentialProviderService,
                nextRequestCode.getAndIncrement(),
                intent,
                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_CANCEL_CURRENT,
                creatorBalOptionsBundle()
            )
            val entry = CreateEntry.Builder(
                accountName = parsedInfo.second.ifBlank { "VaultMint Passkey" },
                pendingIntent = pendingIntent
            )
                .setDescription("Encrypted FIDO2 Passkey (${parsedInfo.first.ifBlank { "VaultMint" }})")
                .build()

            callback.onResult(
                BeginCreateCredentialResponse.Builder()
                    .setCreateEntries(listOf(entry))
                    .build()
            )
        }
    }

    override fun onBeginGetCredentialRequest(
        request: BeginGetCredentialRequest,
        cancellationSignal: CancellationSignal,
        callback: OutcomeReceiver<BeginGetCredentialResponse, GetCredentialException>
    ) {
        val app = application as? VaultMintApplication
        if (app == null) {
            callback.onError(NoCredentialException("VaultMint application unavailable"))
            return
        }

        serviceScope.launch {
            if (!app.container.vaultRepository.isVaultInitialized()) {
                callback.onError(NoCredentialException("VaultMint is not initialized"))
                return@launch
            }

            if (!app.container.sessionManager.isUnlocked()) {
                val unlockIntent = Intent(
                    this@VaultMintCredentialProviderService,
                    CredentialProviderActivity::class.java
                ).apply {
                    action = ACTION_UNLOCK_GET_CREDENTIALS
                }
                val pendingIntent = PendingIntent.getActivity(
                    this@VaultMintCredentialProviderService,
                    nextRequestCode.getAndIncrement(),
                    unlockIntent,
                    PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_CANCEL_CURRENT,
                    creatorBalOptionsBundle()
                )
                val authAction = AuthenticationAction(
                    title = "Unlock VaultMint",
                    pendingIntent = pendingIntent
                )
                callback.onResult(
                    BeginGetCredentialResponse.Builder()
                        .setAuthenticationActions(listOf(authAction))
                        .build()
                )
                return@launch
            }

            val allItems = app.container.vaultRepository.getAllDecryptedItems()
            val linkedAppBindings = app.container.preferencesStore.getLinkedAppBindings()
            val response = buildBeginGetResponse(
                context = this@VaultMintCredentialProviderService,
                request = request,
                allItems = allItems,
                linkedAppBindings = linkedAppBindings
            )
            callback.onResult(response)
        }
    }

    override fun onClearCredentialStateRequest(
        request: ProviderClearCredentialStateRequest,
        cancellationSignal: CancellationSignal,
        callback: OutcomeReceiver<Void?, ClearCredentialException>
    ) {
        callback.onResult(null)
    }

    override fun onDestroy() {
        super.onDestroy()
        serviceScope.cancel()
    }

    private fun parseCreatePasskeyMeta(requestJson: String): Pair<String, String> {
        return runCatching {
            val obj = JSONObject(requestJson)
            val rpId = obj.optJSONObject("rp")?.optString("id").orEmpty()
            val userObj = obj.optJSONObject("user")
            val userName = userObj?.optString("name").orEmpty()
                .ifBlank { userObj?.optString("displayName").orEmpty() }
            rpId to userName
        }.getOrDefault("" to "")
    }

    companion object {
        const val ACTION_CREATE_PASSKEY = "com.example.autofill.action.CREATE_PASSKEY"
        const val ACTION_GET_PASSKEY = "com.example.autofill.action.GET_PASSKEY"
        const val ACTION_GET_PASSWORD = "com.example.autofill.action.GET_PASSWORD"
        const val ACTION_UNLOCK_GET_CREDENTIALS = "com.example.autofill.action.UNLOCK_GET_CREDENTIALS"
        const val EXTRA_ITEM_ID = "extra_cred_item_id"
        const val EXTRA_RP_ID = "extra_cred_rp_id"
        const val EXTRA_USER_NAME = "extra_cred_user_name"

        private val nextRequestCode = AtomicInteger(4100)

        private fun creatorBalOptionsBundle(): Bundle {
            return ActivityOptions.makeBasic().apply {
                setPendingIntentCreatorBackgroundActivityStartMode(
                    ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                )
            }.toBundle()
        }

        fun buildBeginGetResponse(
            context: android.content.Context,
            request: BeginGetCredentialRequest,
            allItems: List<DecryptedVaultItem>,
            linkedAppBindings: Map<String, Set<String>> = emptyMap()
        ): BeginGetCredentialResponse {
            val responseBuilder = BeginGetCredentialResponse.Builder()
            val passkeys = allItems.filter { it.category == VaultCategory.PASSKEY }
            val passwords = allItems.filter { it.category == VaultCategory.PASSWORD }

            request.beginGetCredentialOptions.forEach { option ->
                when (option) {
                    is BeginGetPublicKeyCredentialOption -> {
                        val rpId = runCatching { JSONObject(option.requestJson).optString("rpId") }
                            .getOrDefault("").trim().lowercase()
                        val matching = passkeys.filter { item ->
                            val pk = item.payload as? VaultSecretPayload.PasskeyCredential ?: return@filter false
                            rpId.isBlank() ||
                                VaultMintAutofillService.isExactOrSubdomainMatch(
                                    pageHost = rpId,
                                    savedHost = pk.relyingPartyId.trim().lowercase()
                                ) ||
                                VaultMintAutofillService.isExactOrSubdomainMatch(
                                    pageHost = pk.relyingPartyId.trim().lowercase(),
                                    savedHost = rpId
                                )
                        }
                        matching.forEach { item ->
                            val pk = item.payload as VaultSecretPayload.PasskeyCredential
                            val intent = Intent(context, CredentialProviderActivity::class.java).apply {
                                action = ACTION_GET_PASSKEY
                                putExtra(EXTRA_ITEM_ID, item.id)
                            }
                            val pendingIntent = PendingIntent.getActivity(
                                context,
                                nextRequestCode.getAndIncrement(),
                                intent,
                                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_CANCEL_CURRENT,
                                creatorBalOptionsBundle()
                            )
                            val entry = PublicKeyCredentialEntry.Builder(
                                context = context,
                                username = pk.userName.ifBlank { pk.relyingPartyId },
                                pendingIntent = pendingIntent,
                                beginGetPublicKeyCredentialOption = option
                            )
                                .setDisplayName(pk.userDisplayName.ifBlank { pk.relyingPartyName.ifBlank { pk.relyingPartyId } })
                                .build()
                            responseBuilder.addCredentialEntry(entry)
                        }
                    }

                    is BeginGetPasswordOption -> {
                        val appInfo = request.callingAppInfo
                        val callingOriginHost = resolveCallingOriginHost(appInfo)
                        val callingPkg = appInfo?.packageName
                        val callingCertSha256 = BrowserTrustAllowlist.getPackageSigningCertSha256(context, callingPkg)
                        val bindingKey = if (!callingPkg.isNullOrBlank() && !callingCertSha256.isNullOrBlank()) {
                            BrowserTrustAllowlist.formatBindingKey(callingPkg, callingCertSha256)
                        } else {
                            null
                        }
                        val matching = passwords.filter { item ->
                            val pw = item.payload as? VaultSecretPayload.PasswordAccount ?: return@filter false
                            val host = VaultMintAutofillService.extractHost(pw.websiteUrl)
                            val webMatch = callingOriginHost.contains('.') &&
                                host.contains('.') &&
                                VaultMintAutofillService.isExactOrSubdomainMatch(callingOriginHost, host)
                            val nativeMatch = bindingKey != null && bindingKey in linkedAppBindings[item.id].orEmpty()
                            webMatch || nativeMatch
                        }.ifEmpty {
                            if (callingOriginHost.isBlank() && callingPkg.isNullOrBlank()) passwords.take(5) else emptyList()
                        }
                        matching.forEach { item ->
                            val pw = item.payload as VaultSecretPayload.PasswordAccount
                            val userLabel = pw.username.ifBlank { pw.email }.ifBlank { item.title }
                            val intent = Intent(context, CredentialProviderActivity::class.java).apply {
                                action = ACTION_GET_PASSWORD
                                putExtra(EXTRA_ITEM_ID, item.id)
                            }
                            val pendingIntent = PendingIntent.getActivity(
                                context,
                                nextRequestCode.getAndIncrement(),
                                intent,
                                PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_CANCEL_CURRENT,
                                creatorBalOptionsBundle()
                            )
                            val entry = PasswordCredentialEntry.Builder(
                                context = context,
                                username = userLabel,
                                pendingIntent = pendingIntent,
                                beginGetPasswordOption = option
                            )
                                .setDisplayName(pw.serviceName.ifBlank { userLabel })
                                .build()
                            responseBuilder.addCredentialEntry(entry)
                        }
                    }
                }
            }

            return responseBuilder.build()
        }

        internal fun resolveCallingOriginHost(appInfo: androidx.credentials.provider.CallingAppInfo?): String {
            if (appInfo == null) return ""
            val origin = runCatching {
                appInfo.getOrigin(CredentialProviderActivity.PRIVILEGED_BROWSERS_JSON)
            }.getOrNull().orEmpty()
            return VaultMintAutofillService.extractHost(origin)
        }
    }
}
