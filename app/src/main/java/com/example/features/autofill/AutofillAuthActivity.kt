package com.example.features.autofill

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.service.autofill.Dataset
import android.service.autofill.FillResponse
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
        val usernameId: AutofillId? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(EXTRA_USERNAME_ID, AutofillId::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(EXTRA_USERNAME_ID)
        }
        val passwordId: AutofillId? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(EXTRA_PASSWORD_ID, AutofillId::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(EXTRA_PASSWORD_ID)
        }

        setContent {
            val prefs by app.container.preferencesStore.securityPreferences
                .collectAsStateWithLifecycle(initialValue = com.example.data.local.AppSecurityPreferences())
            VaultMintTheme(themeMode = prefs.themeMode) {
                AutofillAuthScreen(
                    app = app,
                    domain = domain,
                    pkg = pkg,
                    onCredentialPicked = { item ->
                        deliverAutofillDataset(item, usernameId, passwordId)
                    },
                    onCancel = {
                        setResult(Activity.RESULT_CANCELED)
                        finish()
                    }
                )
            }
        }
    }

    private fun deliverAutofillDataset(
        item: DecryptedVaultItem,
        usernameId: AutofillId?,
        passwordId: AutofillId?
    ) {
        val account = item.payload as? VaultSecretPayload.PasswordAccount ?: run {
            setResult(Activity.RESULT_CANCELED)
            finish()
            return
        }
        val presentation = RemoteViews(packageName, android.R.layout.simple_list_item_1).apply {
            setTextViewText(android.R.id.text1, item.title)
        }
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Dataset.Builder()
        } else {
            @Suppress("DEPRECATION")
            Dataset.Builder(presentation)
        }
        usernameId?.let { id ->
            val value = account.username.ifBlank { account.email }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                builder.setValue(id, AutofillValue.forText(value), presentation)
            } else {
                @Suppress("DEPRECATION")
                builder.setValue(id, AutofillValue.forText(value))
            }
        }
        passwordId?.let { id ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                builder.setValue(id, AutofillValue.forText(account.password), presentation)
            } else {
                @Suppress("DEPRECATION")
                builder.setValue(id, AutofillValue.forText(account.password))
            }
        }
        val replyIntent = Intent().apply {
            putExtra(AutofillManager.EXTRA_AUTHENTICATION_RESULT, builder.build())
        }
        setResult(Activity.RESULT_OK, replyIntent)
        finish()
    }

    companion object {
        const val EXTRA_DOMAIN = "extra_domain"
        const val EXTRA_PACKAGE = "extra_package"
        const val EXTRA_USERNAME_ID = "extra_username_id"
        const val EXTRA_PASSWORD_ID = "extra_password_id"
    }
}

@Composable
private fun AutofillAuthScreen(
    app: VaultMintApplication,
    domain: String,
    pkg: String,
    onCredentialPicked: (DecryptedVaultItem) -> Unit,
    onCancel: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var password by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var unlockedMatches by remember { mutableStateOf<List<DecryptedVaultItem>?>(null) }

    Scaffold { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text("VaultMint Autofill", style = MaterialTheme.typography.headlineMedium)
            Text(
                text = "Target: ${domain.ifBlank { pkg.ifBlank { "App Login" } }}",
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
                                    val all = app.container.vaultRepository.getAllDecryptedItems()
                                    val filtered = VaultMintAutofillService.filterMatchingAccounts(all, domain, pkg)
                                    unlockedMatches = filtered.ifEmpty {
                                        all.filter { it.payload is VaultSecretPayload.PasswordAccount }
                                    }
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
                if (matches.isEmpty()) {
                    Text("No saved password accounts matched.", style = MaterialTheme.typography.bodyMedium)
                    OutlinedButton(onClick = onCancel) { Text("Close") }
                } else {
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(matches, key = { it.id }) { item ->
                            Card(
                                onClick = { onCredentialPicked(item) },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(16.dp)) {
                                    Text(item.title, style = MaterialTheme.typography.titleMedium)
                                    Spacer(Modifier.height(4.dp))
                                    Text(
                                        item.subtitle.ifBlank { "Account" },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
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
