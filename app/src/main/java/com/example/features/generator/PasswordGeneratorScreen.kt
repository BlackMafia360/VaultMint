package com.example.features.generator

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.ui.components.VaultCard
import com.example.ui.theme.MonoSecretStyle
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PasswordGeneratorScreen(
    onCopyPassword: (String) -> Unit,
    onBack: () -> Unit
) {
    var options by remember { mutableStateOf(PasswordOptions()) }
    var generatedPassword by remember { mutableStateOf(PasswordGenerator.generate(options)) }
    val strength = remember(generatedPassword) { PasswordGenerator.estimateStrength(generatedPassword) }

    fun regenerate(nextOptions: PasswordOptions) {
        if (!nextOptions.includeUppercase && !nextOptions.includeLowercase &&
            !nextOptions.includeNumbers && !nextOptions.includeSymbols
        ) {
            return
        }
        options = nextOptions
        generatedPassword = PasswordGenerator.generate(nextOptions)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Password Generator") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "Back")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            VaultCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = "Generated Password",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = generatedPassword,
                    style = MonoSecretStyle.copy(fontSize = MaterialTheme.typography.titleLarge.fontSize),
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.testTag("generated_password_text")
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = "${strength.label.label} • ~${strength.entropyBits.roundToInt()} bits entropy (SecureRandom)",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(14.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = { regenerate(options) },
                        modifier = Modifier.weight(1f).height(48.dp).testTag("generator_refresh_button")
                    ) {
                        Icon(Icons.Outlined.Refresh, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Generate")
                    }
                    FilledTonalButton(
                        onClick = { onCopyPassword(generatedPassword) },
                        modifier = Modifier.weight(1f).height(48.dp).testTag("generator_copy_button")
                    ) {
                        Icon(Icons.Outlined.ContentCopy, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Copy")
                    }
                }
            }

            VaultCard(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Length", style = MaterialTheme.typography.titleSmall)
                    Text("${options.length} characters", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                }
                Slider(
                    value = options.length.toFloat(),
                    onValueChange = { regenerate(options.copy(length = it.roundToInt())) },
                    valueRange = 8f..64f,
                    modifier = Modifier.testTag("generator_length_slider")
                )

                OptionToggleRow("Uppercase (A-Z)", options.includeUppercase) {
                    regenerate(options.copy(includeUppercase = it))
                }
                OptionToggleRow("Lowercase (a-z)", options.includeLowercase) {
                    regenerate(options.copy(includeLowercase = it))
                }
                OptionToggleRow("Numbers (0-9)", options.includeNumbers) {
                    regenerate(options.copy(includeNumbers = it))
                }
                OptionToggleRow("Symbols (!@#$...)", options.includeSymbols) {
                    regenerate(options.copy(includeSymbols = it))
                }
            }
        }
    }
}

@Composable
private fun OptionToggleRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
