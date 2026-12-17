package com.example.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.ui.DeskDiveViewModel
import com.example.ui.theme.LocalDeskDiveColors

@Composable
fun RoutingScreen(
    viewModel: DeskDiveViewModel,
    modifier: Modifier = Modifier
) {
    val config by viewModel.routingConfig.collectAsStateWithLifecycle()
    val tomlText by viewModel.tomlText.collectAsStateWithLifecycle()
    val parseError by viewModel.parseError.collectAsStateWithLifecycle()
    val storedKeys by viewModel.storedKeys.collectAsStateWithLifecycle()
    val hudColors = LocalDeskDiveColors.current

    var selectedEnv by remember { mutableStateOf("DEEPSEEK_API_KEY") }
    var secretDraft by remember { mutableStateOf("") }
    var vaultMessage by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Text(
            text = "4-Stage Model Routing",
            style = MaterialTheme.typography.headlineSmall
        )
        Text(
            text = "Swap Speech, Brain, Motor, and Verification profiles independently. Local Ollama, Whisper, and OS checks require zero API keys.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )

        // Presets Row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            viewModel.presets.forEach { preset ->
                Surface(
                    onClick = { viewModel.applyPreset(preset) },
                    shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surface,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
                    modifier = Modifier
                        .width(210.dp)
                        .heightIn(min = 48.dp)
                        .testTag("preset_${preset.id}")
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(
                            text = preset.costTag,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Text(
                            text = preset.title,
                            style = MaterialTheme.typography.titleSmall
                        )
                        Text(
                            text = preset.subtitle,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        // Active Pipeline Role Selectors
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Filled.Tune, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                    Text("Active [routing] Pipeline", style = MaterialTheme.typography.titleMedium)
                }

                val profileNames = config.profiles.keys.toList()
                RoleDropdown(
                    role = "speech",
                    current = config.routing.speech,
                    options = (listOf("disabled", "passthrough") + profileNames).distinct(),
                    onSelect = { viewModel.updateRoute("speech", it) }
                )
                RoleDropdown(
                    role = "brain",
                    current = config.routing.brain,
                    options = (listOf("disabled") + profileNames).distinct(),
                    onSelect = { viewModel.updateRoute("brain", it) }
                )
                RoleDropdown(
                    role = "motor",
                    current = config.routing.motor,
                    options = (listOf("direct") + profileNames).distinct(),
                    onSelect = { viewModel.updateRoute("motor", it) }
                )
                RoleDropdown(
                    role = "verify",
                    current = config.routing.verify,
                    options = (listOf("os", "disabled") + profileNames).distinct(),
                    onSelect = { viewModel.updateRoute("verify", it) }
                )
            }
        }

        // Android Keystore Credential Vault (Redacted)
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Filled.Lock, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                    Text("Local Keystore Credential Vault", style = MaterialTheme.typography.titleMedium)
                }
                Text(
                    text = "Keys are encrypted with Android KeyStore AES-256-GCM, excluded from TOML & logs ([REDACTED]), and never sent to localhost/LAN endpoints.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    listOf("DEEPSEEK_API_KEY", "GEMINI_API_KEY", "OPENAI_API_KEY", "ANTHROPIC_API_KEY", "DESKDIVE_ROUTER_KEY").forEach { env ->
                        val isSet = env in storedKeys
                        OutlinedButton(
                            onClick = { selectedEnv = env },
                            modifier = Modifier.heightIn(min = 48.dp),
                            border = BorderStroke(
                                width = if (selectedEnv == env) 1.5.dp else 1.dp,
                                color = if (selectedEnv == env) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                            )
                        ) {
                            Icon(
                                imageVector = if (isSet) Icons.Filled.Check else Icons.Filled.Key,
                                contentDescription = null,
                                tint = if (isSet) hudColors.runningOrb else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(env, style = MaterialTheme.typography.labelSmall)
                        }
                    }
                }

                OutlinedTextField(
                    value = secretDraft,
                    onValueChange = { secretDraft = it },
                    label = { Text("$selectedEnv (optional)") },
                    placeholder = { Text("Paste key or leave blank to clear") },
                    visualTransformation = PasswordVisualTransformation(),
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("vault_secret_input")
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = vaultMessage ?: if (selectedEnv in storedKeys) "$selectedEnv stored ([REDACTED])" else "$selectedEnv not set",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (selectedEnv in storedKeys) hudColors.runningOrb else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(
                        onClick = {
                            viewModel.saveCredential(selectedEnv, secretDraft)
                            vaultMessage = if (secretDraft.isBlank()) "Cleared $selectedEnv" else "Saved $selectedEnv ([REDACTED])"
                            secretDraft = ""
                        },
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("vault_save_button")
                    ) {
                        Text(if (secretDraft.isBlank()) "Clear Key" else "Save Key")
                    }
                }
            }
        }

        // TOML Config Editor (deskdive.example.toml compatible)
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = hudColors.codeSurface,
            border = BorderStroke(1.dp, hudColors.hudRim),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "routing.toml",
                        style = MaterialTheme.typography.labelMedium.copy(color = hudColors.codeInk)
                    )
                    Text(
                        text = if (parseError == null) "Valid (${config.profiles.size} profiles)" else "Syntax error",
                        style = MaterialTheme.typography.labelSmall.copy(
                            color = if (parseError == null) hudColors.runningOrb else hudColors.stopCrimson
                        )
                    )
                }
                if (parseError != null) {
                    Text(
                        text = parseError.orEmpty(),
                        style = MaterialTheme.typography.bodySmall.copy(color = hudColors.stopCrimson)
                    )
                }
                OutlinedTextField(
                    value = tomlText,
                    onValueChange = viewModel::updateToml,
                    textStyle = MaterialTheme.typography.labelSmall.copy(color = hudColors.codeInk),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 220.dp)
                        .testTag("toml_editor")
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RoleDropdown(
    role: String,
    current: String,
    options: List<String>,
    onSelect: (String) -> Unit
) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = { expanded = !expanded }
    ) {
        OutlinedTextField(
            value = current,
            onValueChange = {},
            readOnly = true,
            label = { Text(role.replaceFirstChar { it.uppercase() }) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = expanded) },
            modifier = Modifier
                .fillMaxWidth()
                .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                .testTag("route_dropdown_$role")
        )
        ExposedDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false }
        ) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(option, style = MaterialTheme.typography.bodyMedium) },
                    onClick = {
                        expanded = false
                        onSelect(option)
                    }
                )
            }
        }
    }
}
