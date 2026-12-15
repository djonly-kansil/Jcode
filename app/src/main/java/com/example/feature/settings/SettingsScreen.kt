package com.example.feature.settings

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Language
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import com.example.core.common.LocalAppStrings
import com.example.core.model.AppLanguage
import com.example.core.model.IdeSettings
import com.example.core.model.ProjectWorkspace
import com.example.core.model.WorkspaceStorageMode
import com.example.ui.theme.AppThemeMode
import com.example.ui.theme.JetBrainsMono
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    settings: IdeSettings,
    activeProject: ProjectWorkspace?,
    allFilesAccessGranted: Boolean = false,
    linkedSafCount: Int = 0,
    storageSymlinksCount: Int = 0,
    allFilesAccessIntent: Intent? = null,
    onRefreshStorageAccess: () -> Unit = {},
    onLinkSafFolder: () -> Unit = {},
    onUpdateSettings: ((IdeSettings) -> IdeSettings) -> Unit,
    onOpenWorkspacePicker: () -> Unit,
    onNavigateAccounts: () -> Unit,
    onNavigateLsp: () -> Unit,
    onNavigateLinux: () -> Unit,
    onNavigateBackup: () -> Unit,
    onBack: () -> Unit
) {
    val strings = LocalAppStrings.current
    var gitName by remember(settings.gitUserName) { mutableStateOf(settings.gitUserName) }
    var gitEmail by remember(settings.gitUserEmail) { mutableStateOf(settings.gitUserEmail) }
    var workspaceSubdir by remember(settings.defaultWorkspaceSubdir) { mutableStateOf(settings.defaultWorkspaceSubdir) }
    var oauthClientId by remember(settings.githubOAuthClientId) { mutableStateOf(settings.githubOAuthClientId) }

    val allFilesAccessLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        onRefreshStorageAccess()
    }

    val workspaceModeLabel = when (activeProject?.storageMode ?: settings.workspaceStorageMode) {
        WorkspaceStorageMode.INTERNAL -> strings.workspaceInternalLabel
        WorkspaceStorageMode.EXTERNAL_APP_DATA -> strings.workspaceAndroidDataLabel
        WorkspaceStorageMode.EXTERNAL_SAF -> strings.workspaceSafLabel
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = strings.back)
                    }
                },
                title = { Text(strings.settings) }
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
            // Appearance & Language
            item {
                SettingsGroupCard(strings.appearanceSection) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Language, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(strings.appLanguageLabel, style = MaterialTheme.typography.labelLarge)
                    }
                    Text(
                        strings.appLanguageSubtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AppLanguage.entries.forEach { lang ->
                            FilterChip(
                                selected = settings.appLanguage == lang,
                                onClick = { onUpdateSettings { it.copy(appLanguage = lang) } },
                                label = { Text(lang.displayLabel) },
                                modifier = Modifier.testTag("settings_lang_${lang.code}")
                            )
                        }
                    }

                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

                    Text(strings.themeLabel, style = MaterialTheme.typography.labelLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        AppThemeMode.entries.forEach { mode ->
                            val label = when (mode) {
                                AppThemeMode.DARK -> strings.themeDark
                                AppThemeMode.LIGHT -> strings.themeLight
                                AppThemeMode.SYSTEM -> strings.themeSystem
                            }
                            FilterChip(
                                selected = settings.themeMode == mode,
                                onClick = { onUpdateSettings { it.copy(themeMode = mode) } },
                                label = { Text(label) }
                            )
                        }
                    }
                    ToggleRow(
                        title = strings.dynamicColorsTitle,
                        subtitle = strings.dynamicColorsSubtitle,
                        checked = settings.useDynamicColors,
                        onCheckedChange = { checked -> onUpdateSettings { it.copy(useDynamicColors = checked) } }
                    )
                }
            }

            // Workspace Storage Picker (Internal / External -> Android/data or Manual SAF)
            item {
                SettingsGroupCard(strings.workspaceStorageSection) {
                    Text(
                        "${strings.currentWorkspaceLocation}: ${activeProject?.name ?: "-"} ($workspaceModeLabel)",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    if (activeProject != null) {
                        Text(
                            activeProject.rootPathOrUri,
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = JetBrainsMono,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Button(
                        onClick = onOpenWorkspacePicker,
                        modifier = Modifier.fillMaxWidth().testTag("settings_choose_workspace_btn")
                    ) {
                        Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(strings.chooseWorkspaceBtn)
                    }
                }
            }

            // Shared Storage & Permissions (MANAGE_EXTERNAL_STORAGE + SAF fallback)
            item {
                SettingsGroupCard(strings.storageAccessSection) {
                    Text(
                        text = strings.allFilesAccessTitle,
                        style = MaterialTheme.typography.labelLarge
                    )
                    Text(
                        text = if (allFilesAccessGranted) {
                            strings.allFilesAccessGrantedDesc
                        } else {
                            strings.allFilesAccessMissingDesc
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (allFilesAccessGranted) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.error
                        }
                    )
                    Text(
                        text = "~/storage/* symlinks: $storageSymlinksCount/6 · ${strings.linkedSafRootsLabel}: $linkedSafCount",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = JetBrainsMono,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (allFilesAccessIntent != null && !allFilesAccessGranted) {
                            Button(
                                onClick = { allFilesAccessLauncher.launch(allFilesAccessIntent) },
                                modifier = Modifier.weight(1f).testTag("settings_grant_all_files_btn")
                            ) {
                                Text(strings.grantAllFilesAccessBtn)
                            }
                        }
                        OutlinedButton(
                            onClick = onLinkSafFolder,
                            modifier = Modifier.weight(1f).testTag("settings_link_saf_btn")
                        ) {
                            Text(strings.linkSafFolderBtn)
                        }
                    }
                }
            }

            // Code Editor
            item {
                SettingsGroupCard(strings.codeEditorSection) {
                    Text("${strings.editorFontSize}: ${settings.fontSizeSp} sp", style = MaterialTheme.typography.labelLarge)
                    Slider(
                        value = settings.fontSizeSp.toFloat(),
                        onValueChange = { v -> onUpdateSettings { it.copy(fontSizeSp = v.roundToInt()) } },
                        valueRange = 10f..24f
                    )
                    Text(strings.editorFontFamily, style = MaterialTheme.typography.labelLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("JetBrains Mono", "monospace", "Roboto Mono").forEach { fam ->
                            FilterChip(
                                selected = settings.fontFamily == fam,
                                onClick = { onUpdateSettings { it.copy(fontFamily = fam) } },
                                label = { Text(fam) }
                            )
                        }
                    }
                    Text(strings.tabSizeLabel, style = MaterialTheme.typography.labelLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(2, 4).forEach { size ->
                            FilterChip(
                                selected = settings.tabSize == size,
                                onClick = { onUpdateSettings { it.copy(tabSize = size) } },
                                label = { Text("$size ${strings.spacesSuffix}") }
                            )
                        }
                    }
                    ToggleRow(
                        title = strings.wordWrapTitle,
                        subtitle = strings.wordWrapSubtitle,
                        checked = settings.wordWrap,
                        onCheckedChange = { c -> onUpdateSettings { it.copy(wordWrap = c) } }
                    )
                    ToggleRow(
                        title = strings.lineNumbersTitle,
                        subtitle = strings.lineNumbersSubtitle,
                        checked = settings.lineNumbers,
                        onCheckedChange = { c -> onUpdateSettings { it.copy(lineNumbers = c) } }
                    )
                    ToggleRow(
                        title = strings.minimapTitle,
                        subtitle = strings.minimapSubtitle,
                        checked = settings.minimapEnabled,
                        onCheckedChange = { c -> onUpdateSettings { it.copy(minimapEnabled = c) } }
                    )
                    ToggleRow(
                        title = strings.autoSaveTitle,
                        subtitle = strings.autoSaveSubtitle,
                        checked = settings.autoSaveEnabled,
                        onCheckedChange = { c -> onUpdateSettings { it.copy(autoSaveEnabled = c) } }
                    )
                    ToggleRow(
                        title = strings.autoCloseBracketsTitle,
                        subtitle = strings.autoCloseBracketsSubtitle,
                        checked = settings.autoCloseBrackets,
                        onCheckedChange = { c -> onUpdateSettings { it.copy(autoCloseBrackets = c) } }
                    )
                    ToggleRow(
                        title = strings.autocompleteTitle,
                        subtitle = strings.autocompleteSubtitle,
                        checked = settings.autocompleteEnabled,
                        onCheckedChange = { c -> onUpdateSettings { it.copy(autocompleteEnabled = c) } }
                    )
                }
            }

            // Terminal & Preview
            item {
                SettingsGroupCard(strings.terminalPreviewSection) {
                    Text("${strings.terminalFontSize}: ${settings.terminalFontSizeSp} sp", style = MaterialTheme.typography.labelLarge)
                    Slider(
                        value = settings.terminalFontSizeSp.toFloat(),
                        onValueChange = { v -> onUpdateSettings { it.copy(terminalFontSizeSp = v.roundToInt()) } },
                        valueRange = 10f..18f
                    )
                    ToggleRow(
                        title = strings.previewJsTitle,
                        subtitle = strings.previewJsSubtitle,
                        checked = settings.previewJavaScriptEnabled,
                        onCheckedChange = { c -> onUpdateSettings { it.copy(previewJavaScriptEnabled = c) } }
                    )
                    ToggleRow(
                        title = strings.previewReloadTitle,
                        subtitle = strings.previewReloadSubtitle,
                        checked = settings.previewAutoReloadOnSave,
                        onCheckedChange = { c -> onUpdateSettings { it.copy(previewAutoReloadOnSave = c) } }
                    )
                }
            }

            // Git Identity & Workspace Directory
            item {
                SettingsGroupCard(strings.gitIdentitySection) {
                    Text(
                        strings.gitIdentityHint,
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
                        label = { Text(strings.defaultSubdirLabel) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = oauthClientId,
                        onValueChange = {
                            oauthClientId = it
                            onUpdateSettings { s -> s.copy(githubOAuthClientId = it) }
                        },
                        label = { Text(strings.githubClientIdLabel) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            // Integrations & Optional Modules
            item {
                SettingsGroupCard(strings.accountsModulesSection) {
                    NavigationRow(strings.gitAccountsCredentials, strings.accountsRowSubtitle, onNavigateAccounts)
                    HorizontalDivider()
                    NavigationRow(strings.languageServicesLsp, strings.lspRowSubtitle, onNavigateLsp)
                    HorizontalDivider()
                    NavigationRow(strings.optionalLinuxRuntime, strings.linuxRowSubtitle, onNavigateLinux)
                    HorizontalDivider()
                    NavigationRow(strings.backupRestore, strings.backupRowSubtitle, onNavigateBackup)
                }
            }

            // App Info
            item {
                SettingsGroupCard(strings.appInfoSection) {
                    Text("JCode Mobile IDE v1.0.0", style = MaterialTheme.typography.titleSmall)
                    Text(
                        strings.appInfoSubtitle,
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
