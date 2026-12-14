package com.example.feature.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import com.example.core.model.IdeSettings
import com.example.ui.theme.AppThemeMode
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    settings: IdeSettings,
    onUpdateSettings: ((IdeSettings) -> IdeSettings) -> Unit,
    onNavigateAccounts: () -> Unit,
    onNavigateLsp: () -> Unit,
    onNavigateLinux: () -> Unit,
    onNavigateBackup: () -> Unit,
    onBack: () -> Unit
) {
    var gitName by remember(settings.gitUserName) { mutableStateOf(settings.gitUserName) }
    var gitEmail by remember(settings.gitUserEmail) { mutableStateOf(settings.gitUserEmail) }
    var workspaceSubdir by remember(settings.defaultWorkspaceSubdir) { mutableStateOf(settings.defaultWorkspaceSubdir) }
    var oauthClientId by remember(settings.githubOAuthClientId) { mutableStateOf(settings.githubOAuthClientId) }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                title = { Text("Settings") }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Theme
            item {
                SettingsGroupCard("Appearance") {
                    Text("Theme", style = MaterialTheme.typography.labelLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AppThemeMode.entries.forEach { mode ->
                            FilterChip(
                                selected = settings.themeMode == mode,
                                onClick = { onUpdateSettings { it.copy(themeMode = mode) } },
                                label = { Text(mode.name.lowercase().replaceFirstChar { c -> c.uppercase() }) }
                            )
                        }
                    }
                    ToggleRow(
                        title = "Material You Dynamic Colors",
                        subtitle = "Use Android 12+ wallpaper palette accents",
                        checked = settings.useDynamicColors,
                        onCheckedChange = { checked -> onUpdateSettings { it.copy(useDynamicColors = checked) } }
                    )
                }
            }

            // Code Editor
            item {
                SettingsGroupCard("Code Editor (CodeMirror 6)") {
                    Text("Editor Font Size: ${settings.fontSizeSp} sp", style = MaterialTheme.typography.labelLarge)
                    Slider(
                        value = settings.fontSizeSp.toFloat(),
                        onValueChange = { v -> onUpdateSettings { it.copy(fontSizeSp = v.roundToInt()) } },
                        valueRange = 10f..24f
                    )
                    Text("Editor Font Family", style = MaterialTheme.typography.labelLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("JetBrains Mono", "monospace", "Roboto Mono").forEach { fam ->
                            FilterChip(
                                selected = settings.fontFamily == fam,
                                onClick = { onUpdateSettings { it.copy(fontFamily = fam) } },
                                label = { Text(fam) }
                            )
                        }
                    }
                    Text("Tab Size", style = MaterialTheme.typography.labelLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(2, 4).forEach { size ->
                            FilterChip(
                                selected = settings.tabSize == size,
                                onClick = { onUpdateSettings { it.copy(tabSize = size) } },
                                label = { Text("$size spaces") }
                            )
                        }
                    }
                    ToggleRow(
                        title = "Word Wrap",
                        subtitle = "Wrap long lines within viewport width",
                        checked = settings.wordWrap,
                        onCheckedChange = { c -> onUpdateSettings { it.copy(wordWrap = c) } }
                    )
                    ToggleRow(
                        title = "Line Numbers",
                        subtitle = "Display gutter line numbers and folding",
                        checked = settings.lineNumbers,
                        onCheckedChange = { c -> onUpdateSettings { it.copy(lineNumbers = c) } }
                    )
                    ToggleRow(
                        title = "Minimap",
                        subtitle = "Disable on low-memory Android 12 devices",
                        checked = settings.minimapEnabled,
                        onCheckedChange = { c -> onUpdateSettings { it.copy(minimapEnabled = c) } }
                    )
                    ToggleRow(
                        title = "Auto-Save",
                        subtitle = "Automatically write edits after a short pause",
                        checked = settings.autoSaveEnabled,
                        onCheckedChange = { c -> onUpdateSettings { it.copy(autoSaveEnabled = c) } }
                    )
                    ToggleRow(
                        title = "Auto-Close Brackets",
                        subtitle = "Automatically insert closing (), {}, [], and quotes",
                        checked = settings.autoCloseBrackets,
                        onCheckedChange = { c -> onUpdateSettings { it.copy(autoCloseBrackets = c) } }
                    )
                    ToggleRow(
                        title = "Local Autocomplete & Snippets",
                        subtitle = "Provide offline keyword and snippet suggestions",
                        checked = settings.autocompleteEnabled,
                        onCheckedChange = { c -> onUpdateSettings { it.copy(autocompleteEnabled = c) } }
                    )
                }
            }

            // Terminal & Preview
            item {
                SettingsGroupCard("Terminal & Web Preview") {
                    Text("Terminal Font Size: ${settings.terminalFontSizeSp} sp", style = MaterialTheme.typography.labelLarge)
                    Slider(
                        value = settings.terminalFontSizeSp.toFloat(),
                        onValueChange = { v -> onUpdateSettings { it.copy(terminalFontSizeSp = v.roundToInt()) } },
                        valueRange = 10f..18f
                    )
                    ToggleRow(
                        title = "Enable JavaScript in Web Preview",
                        subtitle = "Allow JS execution inside isolated project preview",
                        checked = settings.previewJavaScriptEnabled,
                        onCheckedChange = { c -> onUpdateSettings { it.copy(previewJavaScriptEnabled = c) } }
                    )
                    ToggleRow(
                        title = "Refresh Preview After Saving",
                        subtitle = "Automatically reload HTML preview when saving files",
                        checked = settings.previewAutoReloadOnSave,
                        onCheckedChange = { c -> onUpdateSettings { it.copy(previewAutoReloadOnSave = c) } }
                    )
                }
            }

            // Git Identity & Workspace Directory
            item {
                SettingsGroupCard("Git Identity & Workspace") {
                    Text(
                        "Configured independently from GitHub/GitLab/Bitbucket credentials.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedTextField(
                        value = gitName,
                        onValueChange = {
                            gitName = it
                            onUpdateSettings { s -> s.copy(gitUserName = it) }
                        },
                        label = { Text("git user.name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("settings_git_name_input")
                    )
                    OutlinedTextField(
                        value = gitEmail,
                        onValueChange = {
                            gitEmail = it
                            onUpdateSettings { s -> s.copy(gitUserEmail = it) }
                        },
                        label = { Text("git user.email") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("settings_git_email_input")
                    )
                    OutlinedTextField(
                        value = workspaceSubdir,
                        onValueChange = {
                            workspaceSubdir = it
                            onUpdateSettings { s -> s.copy(defaultWorkspaceSubdir = it) }
                        },
                        label = { Text("Default internal project directory") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = oauthClientId,
                        onValueChange = {
                            oauthClientId = it
                            onUpdateSettings { s -> s.copy(githubOAuthClientId = it) }
                        },
                        label = { Text("GitHub OAuth Device Flow Client ID (optional)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            // Integrations & Optional Modules
            item {
                SettingsGroupCard("Accounts, Modules & Backup") {
                    NavigationRow("Git Accounts & Credentials", "Manage GitHub, GitLab, Bitbucket & HTTPS tokens", onNavigateAccounts)
                    HorizontalDivider()
                    NavigationRow("Language Services (LSP)", "Configure optional external language servers", onNavigateLsp)
                    HorizontalDivider()
                    NavigationRow("Optional Linux Runtime", "Manage on-demand shell module & storage", onNavigateLinux)
                    HorizontalDivider()
                    NavigationRow("Backup & Restore", "Export or restore projects as ZIP (excludes tokens)", onNavigateBackup)
                }
            }

            // App Info
            item {
                SettingsGroupCard("Application Information") {
                    Text("JCode Mobile IDE v1.0.0", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "Native Kotlin + Jetpack Compose · Android 12+ (API 31+) · Offline CodeMirror 6 · Eclipse JGit",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            item { Spacer(modifier = Modifier.height(16.dp)) }
        }
    }
}

@Composable
private fun SettingsGroupCard(
    title: String,
    content: @Composable () -> Unit
) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            content()
        }
    }
}

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun NavigationRow(
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null)
    }
}
