package com.example.features.autofill

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.service.autofill.Dataset
import android.view.WindowManager
import android.view.autofill.AutofillId
import android.view.autofill.AutofillManager
import android.view.autofill.AutofillValue
import android.widget.RemoteViews
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.VaultMintApplication
import com.example.data.models.DecryptedVaultItem
import com.example.data.models.VaultSecretPayload
import com.example.features.authenticator.TotpEngine
import com.example.ui.theme.MonoCodeStyle
import com.example.ui.theme.VaultMintTheme
import kotlinx.coroutines.launch

class AutofillAuthActivity : FragmentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        enableEdgeToEdge()

        val app = application as VaultMintApplication
        val domain = intent.getStringExtra(EXTRA_DOMAIN).orEmpty()
        val pkg = intent.getStringExtra(EXTRA_PACKAGE).orEmpty()
        val usernameId: AutofillId? = getAutofillIdExtra(EXTRA_USERNAME_ID)
        val passwordId: AutofillId? = getAutofillIdExtra(EXTRA_PASSWORD_ID)
        val otpId: AutofillId? = getAutofillIdExtra(EXTRA_OTP_ID)

        setContent {
            val prefs by app.container.preferencesStore.securityPreferences
                .collectAsStateWithLifecycle(initialValue = com.example.data.local.AppSecurityPreferences())
            LaunchedEffect(prefs.screenshotProtectionEnabled) {
                if (prefs.screenshotProtectionEnabled) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
                }
            }
            VaultMintTheme(themeMode = prefs.themeMode) {
                AutofillAuthScreen(
                    app = app,
                    domain = domain,
                    pkg = pkg,
                    isOtpRequest = otpId != null && passwordId == null,
                    hasOtpField = otpId != null,
                    hasPasswordOrUserField = usernameId != null || passwordId != null,
                    onCredentialPicked = { item ->
                        deliverAutofillDataset(item, usernameId, passwordId, otpId)
                    },
                    onCancel = {
                        setResult(Activity.RESULT_CANCELED)
                        finish()
                    }
                )
            }
        }
    }

    private fun getAutofillIdExtra(key: String): AutofillId? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(key, AutofillId::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(key)
        }
    }

    private fun deliverAutofillDataset(
        item: DecryptedVaultItem,
        usernameId: AutofillId?,
        passwordId: AutofillId?,
        otpId: AutofillId?
    ) {
        val presentation = RemoteViews(packageName, android.R.layout.simple_list_item_1).apply {
            setTextViewText(android.R.id.text1, item.title)
        }
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Dataset.Builder()
        } else {
            @Suppress("DEPRECATION")
            Dataset.Builder(presentation)
        }

        var filledAny = false
        when (val payload = item.payload) {
            is VaultSecretPayload.PasswordAccount -> {
                usernameId?.let { id ->
                    val value = payload.username.ifBlank { payload.email }
                    if (value.isNotBlank()) {
                        setDatasetText(builder, id, value, presentation)
                        filledAny = true
                    }
                }
                passwordId?.let { id ->
                    if (payload.password.isNotBlank()) {
                        setDatasetText(builder, id, payload.password, presentation)
                        filledAny = true
                    }
                }
            }
            is VaultSecretPayload.AuthenticatorAccount -> {
                otpId?.let { id ->
                    val code = runCatching {
                        TotpEngine.generateCode(
                            secretBase32 = payload.secretBase32,
                            periodSeconds = payload.periodSeconds,
                            digits = payload.digits,
                            algorithm = payload.algorithm
                        ).code
                    }.getOrNull()
                    if (!code.isNullOrBlank()) {
                        setDatasetText(builder, id, code, presentation)
                        filledAny = true
                    }
                }
            }
            else -> Unit
        }

        if (!filledAny) {
            setResult(Activity.RESULT_CANCELED)
            finish()
            return
        }

        val replyIntent = Intent().apply {
            putExtra(AutofillManager.EXTRA_AUTHENTICATION_RESULT, builder.build())
        }
        setResult(Activity.RESULT_OK, replyIntent)
        finish()
    }

    private fun setDatasetText(
        builder: Dataset.Builder,
        id: AutofillId,
        text: String,
        presentation: RemoteViews
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            builder.setValue(id, AutofillValue.forText(text), presentation)
        } else {
            @Suppress("DEPRECATION")
            builder.setValue(id, AutofillValue.forText(text))
        }
    }

    companion object {
        const val EXTRA_DOMAIN = "extra_domain"
        const val EXTRA_PACKAGE = "extra_package"
        const val EXTRA_USERNAME_ID = "extra_username_id"
        const val EXTRA_PASSWORD_ID = "extra_password_id"
        const val EXTRA_OTP_ID = "extra_otp_id"
    }
}

@Composable
private fun AutofillAuthScreen(
    app: VaultMintApplication,
    domain: String,
    pkg: String,
    isOtpRequest: Boolean,
    hasOtpField: Boolean,
    hasPasswordOrUserField: Boolean,
    onCredentialPicked: (DecryptedVaultItem) -> Unit,
    onCancel: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var password by remember { mutableStateOf("") }
    var searchQuery by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var unlockedMatches by remember { mutableStateOf<List<DecryptedVaultItem>?>(null) }

    suspend fun loadCandidateMatches(): List<DecryptedVaultItem> {
        val all = app.container.vaultRepository.getAllDecryptedItems()
        val result = mutableListOf<DecryptedVaultItem>()
        if (hasOtpField) {
            val matched2Fa = VaultMintAutofillService.filterMatchingAuthenticators(all, domain, pkg)
            val all2Fa = all.filter { it.payload is VaultSecretPayload.AuthenticatorAccount }
            result.addAll((matched2Fa + all2Fa).distinctBy { it.id })
        }
        if (hasPasswordOrUserField) {
            val matchedPw = VaultMintAutofillService.filterMatchingAccounts(all, domain, pkg)
            val allPw = all.filter { it.payload is VaultSecretPayload.PasswordAccount }
            result.addAll((matchedPw + allPw).distinctBy { it.id })
        }
        return result.distinctBy { it.id }
    }

    LaunchedEffect(Unit) {
        if (app.container.sessionManager.isUnlocked()) {
            unlockedMatches = loadCandidateMatches()
        }
    }

    Scaffold { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text(
                text = if (isOtpRequest) "VaultMint 2FA Autofill" else "VaultMint Autofill",
                style = MaterialTheme.typography.headlineMedium
            )
            Text(
                text = "Target: ${domain.ifBlank { pkg.ifBlank { "App Form" } }}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            val matches = unlockedMatches
            if (matches == null) {
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it; error = null },
                    label = { Text("Master Password") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                error?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedButton(onClick = onCancel, modifier = Modifier.weight(1f)) {
                        Text("Cancel")
                    }
                    Button(
                        onClick = {
                            scope.launch {
                                val chars = password.toCharArray()
                                password = ""
                                val ok = app.container.vaultRepository.unlockWithMasterPassword(chars)
                                if (ok) {
                                    unlockedMatches = loadCandidateMatches()
                                } else {
                                    error = "Incorrect Master Password."
                                }
                            }
                        },
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Unlock & Match")
                    }
                }
            } else {
                if (matches.size > 4) {
                    OutlinedTextField(
                        value = searchQuery,
                        onValueChange = { searchQuery = it },
                        label = { Text("Search account, folder, or service") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }

                val q = searchQuery.trim().lowercase()
                val visibleMatches = remember(matches, q) {
                    if (q.isEmpty()) matches
                    else matches.filter { item ->
                        val folder = (item.payload as? VaultSecretPayload.AuthenticatorAccount)?.folderName.orEmpty()
                        item.title.lowercase().contains(q) ||
                            item.subtitle.lowercase().contains(q) ||
                            folder.lowercase().contains(q)
                    }
                }

                if (visibleMatches.isEmpty()) {
                    Text("No matching saved accounts found.", style = MaterialTheme.typography.bodyMedium)
                    OutlinedButton(onClick = onCancel) { Text("Close") }
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(visibleMatches, key = { it.id }) { item ->
                            val authPayload = item.payload as? VaultSecretPayload.AuthenticatorAccount
                            Card(
                                onClick = { onCredentialPicked(item) },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(16.dp)) {
                                    Text(item.title, style = MaterialTheme.typography.titleMedium)
                                    Spacer(Modifier.height(4.dp))
                                    val sub = buildString {
                                        append(item.subtitle.ifBlank { "Account" })
                                        if (authPayload != null && authPayload.folderName.isNotBlank()) {
                                            append(" • ${authPayload.folderName}")
                                        }
                                    }
                                    Text(
                                        text = sub,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                    if (authPayload != null) {
                                        val code = runCatching {
                                            TotpEngine.generateCode(
                                                secretBase32 = authPayload.secretBase32,
                                                periodSeconds = authPayload.periodSeconds,
                                                digits = authPayload.digits,
                                                algorithm = authPayload.algorithm
                                            ).code
                                        }.getOrNull()
                                        if (code != null) {
                                            Spacer(Modifier.height(6.dp))
                                            Text(
                                                text = code,
                                                style = MonoCodeStyle,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
