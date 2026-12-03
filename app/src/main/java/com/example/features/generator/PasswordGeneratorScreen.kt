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
import androidx.compose.material3.FilterChip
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

private enum class GeneratorMode {
    PASSWORD,
    PASSPHRASE
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PasswordGeneratorScreen(
    onCopyPassword: (String) -> Unit,
    onBack: () -> Unit
) {
    var mode by remember { mutableStateOf(GeneratorMode.PASSWORD) }
    var passwordOptions by remember { mutableStateOf(PasswordOptions()) }
    var passphraseOptions by remember { mutableStateOf(PassphraseOptions()) }

    var generatedPassword by remember { mutableStateOf(PasswordGenerator.generate(passwordOptions)) }
    var generatedPassphrase by remember {
        mutableStateOf(PasswordGenerator.generatePassphrase(passphraseOptions))
    }

    val activeOutput = if (mode == GeneratorMode.PASSWORD) generatedPassword else generatedPassphrase
    val strength = remember(mode, activeOutput, passphraseOptions) {
        if (mode == GeneratorMode.PASSWORD) {
            PasswordGenerator.estimateStrength(generatedPassword)
        } else {
            PasswordGenerator.estimatePassphraseStrength(passphraseOptions)
        }
    }

    fun regeneratePassword(nextOptions: PasswordOptions) {
        if (!nextOptions.includeUppercase && !nextOptions.includeLowercase &&
            !nextOptions.includeNumbers && !nextOptions.includeSymbols
        ) {
            return
        }
        passwordOptions = nextOptions
        generatedPassword = PasswordGenerator.generate(nextOptions)
    }

    fun regeneratePassphrase(nextOptions: PassphraseOptions) {
        passphraseOptions = nextOptions
        generatedPassphrase = PasswordGenerator.generatePassphrase(nextOptions)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Secret Generator") },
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
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = mode == GeneratorMode.PASSWORD,
                    onClick = { mode = GeneratorMode.PASSWORD },
                    label = { Text("Random Password") },
                    modifier = Modifier.weight(1f).testTag("generator_mode_password")
                )
                FilterChip(
                    selected = mode == GeneratorMode.PASSPHRASE,
                    onClick = { mode = GeneratorMode.PASSPHRASE },
                    label = { Text("Passphrase") },
                    modifier = Modifier.weight(1f).testTag("generator_mode_passphrase")
                )
            }

            VaultCard(modifier = Modifier.fillMaxWidth()) {
                Text(
                    text = if (mode == GeneratorMode.PASSWORD) "Generated Password" else "Generated Passphrase",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(10.dp))
                Text(
                    text = activeOutput,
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
                        onClick = {
                            if (mode == GeneratorMode.PASSWORD) {
                                regeneratePassword(passwordOptions)
                            } else {
                                regeneratePassphrase(passphraseOptions)
                            }
                        },
                        modifier = Modifier.weight(1f).height(48.dp).testTag("generator_refresh_button")
                    ) {
                        Icon(Icons.Outlined.Refresh, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Generate")
                    }
                    FilledTonalButton(
                        onClick = { onCopyPassword(activeOutput) },
                        modifier = Modifier.weight(1f).height(48.dp).testTag("generator_copy_button")
                    ) {
                        Icon(Icons.Outlined.ContentCopy, contentDescription = null)
                        Spacer(Modifier.width(8.dp))
                        Text("Copy")
                    }
                }
            }

            if (mode == GeneratorMode.PASSWORD) {
                VaultCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Length", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "${passwordOptions.length} characters",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Slider(
                        value = passwordOptions.length.toFloat(),
                        onValueChange = { regeneratePassword(passwordOptions.copy(length = it.roundToInt())) },
                        valueRange = 8f..64f,
                        modifier = Modifier.testTag("generator_length_slider")
                    )

                    OptionToggleRow("Uppercase (A-Z)", passwordOptions.includeUppercase) {
                        regeneratePassword(passwordOptions.copy(includeUppercase = it))
                    }
                    OptionToggleRow("Lowercase (a-z)", passwordOptions.includeLowercase) {
                        regeneratePassword(passwordOptions.copy(includeLowercase = it))
                    }
                    OptionToggleRow("Numbers (0-9)", passwordOptions.includeNumbers) {
                        regeneratePassword(passwordOptions.copy(includeNumbers = it))
                    }
                    OptionToggleRow("Symbols (!@#$...)", passwordOptions.includeSymbols) {
                        regeneratePassword(passwordOptions.copy(includeSymbols = it))
                    }
                }
            } else {
                VaultCard(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Word Count", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "${passphraseOptions.wordCount} words",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Slider(
                        value = passphraseOptions.wordCount.toFloat(),
                        onValueChange = { regeneratePassphrase(passphraseOptions.copy(wordCount = it.roundToInt())) },
                        valueRange = 3f..10f,
                        modifier = Modifier.testTag("generator_word_count_slider")
                    )

                    Text("Word Separator", style = MaterialTheme.typography.titleSmall)
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        listOf(
                            "-" to "Hyphen (-)",
                            "_" to "Underscore (_)",
                            "." to "Period (.)",
                            " " to "Space"
                        ).forEach { (sep, label) ->
                            FilterChip(
                                selected = passphraseOptions.separator == sep,
                                onClick = { regeneratePassphrase(passphraseOptions.copy(separator = sep)) },
                                label = { Text(label) }
                            )
                        }
                    }

                    Spacer(Modifier.height(8.dp))
                    OptionToggleRow("Capitalize Words", passphraseOptions.capitalize) {
                        regeneratePassphrase(passphraseOptions.copy(capitalize = it))
                    }
                    OptionToggleRow("Include Random Digit", passphraseOptions.includeNumber) {
                        regeneratePassphrase(passphraseOptions.copy(includeNumber = it))
                    }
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
