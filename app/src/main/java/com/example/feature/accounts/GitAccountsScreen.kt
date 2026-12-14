package com.example.feature.accounts

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.VerifiedUser
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.core.model.GitAccount
import com.example.core.model.GitProvider
import com.example.ui.theme.JetBrainsMono
import com.example.ui.theme.LocalJCodeColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GitAccountsScreen(
    uiState: AccountsAndReposUiState,
    accounts: List<GitAccount>,
    defaultGithubClientId: String,
    activeRemoteUrl: String?,
    remoteBindings: Map<String, String>,
    onBack: () -> Unit,
    onSaveAccount: (
        existingId: String?,
        provider: GitProvider,
        label: String,
        username: String,
        token: String,
        apiBaseUrl: String,
        genericVerifyUrl: String,
        setAsDefault: Boolean
    ) -> Unit,
    onStartDeviceFlow: (String, String) -> Unit,
    onCancelDeviceFlow: () -> Unit,
    onVerifyAccount: (GitAccount) -> Unit,
    onSetDefault: (String) -> Unit,
    onRemoveAccount: (String) -> Unit,
    onBindActiveRemote: (String, String) -> Unit,
    onClearMessages: () -> Unit
) {
    val context = LocalContext.current
    var showEditorDialog by remember { mutableStateOf(false) }
    var editingAccount by remember { mutableStateOf<GitAccount?>(null) }
    var deleteConfirmAccount by remember { mutableStateOf<GitAccount?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                title = { Text("Git Accounts & Credentials") },
                actions = {
                    IconButton(
                        onClick = {
                            editingAccount = null
                            showEditorDialog = true
                        },
                        modifier = Modifier.testTag("add_git_account_btn")
                    ) {
                        Icon(Icons.Default.Add, contentDescription = "Add Git account")
                    }
                }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (uiState.isBusy || uiState.isPollingDeviceFlow) {
                item {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text(
                        text = if (uiState.isPollingDeviceFlow) "Waiting for GitHub Device Flow authorization..." else uiState.busyMessage,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            (uiState.errorMessage ?: uiState.feedbackMessage)?.let { msg ->
                item {
                    val isErr = uiState.errorMessage != null
                    Surface(
                        color = if (isErr) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(msg, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                            TextButton(onClick = onClearMessages) { Text("OK") }
                        }
                    }
                }
            }

            uiState.deviceFlowCode?.let { flow ->
                item {
                    val clipboard = LocalClipboardManager.current
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer)) {
                        Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("GitHub Device Authorization", style = MaterialTheme.typography.titleMedium)
                            Text("1. Copy your one-time code below.\n2. Open GitHub in your browser and authorize JCode.", style = MaterialTheme.typography.bodySmall)
                            Text(
                                text = flow.userCode,
                                fontFamily = JetBrainsMono,
                                style = MaterialTheme.typography.headlineSmall,
                                fontWeight = FontWeight.Bold
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = {
                                    clipboard.setText(AnnotatedString(flow.userCode))
                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(flow.verificationUri)))
                                }) {
                                    Text("Copy & Open GitHub")
                                }
                                OutlinedButton(onClick = onCancelDeviceFlow) {
                                    Text("Cancel")
                                }
                            }
                        }
                    }
                }
            }

            item {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.VerifiedUser, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            "Tokens are encrypted with Android Keystore AES-256-GCM and never written to remote URLs, logs, or ZIP backups.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }

            if (!activeRemoteUrl.isNullOrBlank() && accounts.isNotEmpty()) {
                item {
                    val boundId = remoteBindings[activeRemoteUrl.trim().lowercase()]
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                        Column(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Active Repository Remote Binding", style = MaterialTheme.typography.titleSmall)
                            Text(activeRemoteUrl, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                accounts.forEach { acc ->
                                    FilterChip(
                                        selected = acc.id == boundId,
                                        onClick = { onBindActiveRemote(activeRemoteUrl, acc.id) },
                                        label = { Text(acc.label) }
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (accounts.isEmpty()) {
                item {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(Icons.Default.Key, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(44.dp))
                        Text("No Git Accounts Connected", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Add a GitHub, GitLab, Bitbucket, or Generic HTTPS account to clone, fetch, pull, push, and browse repositories.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Button(onClick = {
                            editingAccount = null
                            showEditorDialog = true
                        }) {
                            Text("Add Git Account")
                        }
                    }
                }
            } else {
                items(accounts, key = { it.id }) { account ->
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                        Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(account.label, style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        "${account.provider.displayName} · @${account.username}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                IconButton(onClick = { onSetDefault(account.id) }) {
                                    Icon(
                                        imageVector = if (account.isDefault) Icons.Default.Star else Icons.Default.StarBorder,
                                        contentDescription = if (account.isDefault) "Default account" else "Set as default",
                                        tint = if (account.isDefault) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Icon(
                                    Icons.Default.CheckCircle,
                                    contentDescription = null,
                                    modifier = Modifier.size(14.dp),
                                    tint = if (account.verifiedAtMillis != null) LocalJCodeColors.current.added else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(account.statusMessage, style = MaterialTheme.typography.labelSmall)
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { onVerifyAccount(account) }) {
                                    Text("Verify")
                                }
                                OutlinedButton(onClick = {
                                    editingAccount = account
                                    showEditorDialog = true
                                }) {
                                    Icon(Icons.Default.Edit, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("Edit")
                                }
                                IconButton(onClick = { deleteConfirmAccount = account }) {
                                    Icon(Icons.Default.Delete, contentDescription = "Remove ${account.label}", tint = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showEditorDialog) {
        AccountEditorDialog(
            existing = editingAccount,
            defaultGithubClientId = defaultGithubClientId,
            onDismiss = { showEditorDialog = false },
            onOpenTokenPage = { url ->
                runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            },
            onStartDeviceFlow = { clientId, label ->
                showEditorDialog = false
                onStartDeviceFlow(clientId, label)
            },
            onSave = { provider, label, username, token, apiUrl, verifyUrl, isDefault ->
                showEditorDialog = false
                onSaveAccount(editingAccount?.id, provider, label, username, token, apiUrl, verifyUrl, isDefault)
            }
        )
    }

    deleteConfirmAccount?.let { acc ->
        AlertDialog(
            onDismissRequest = { deleteConfirmAccount = null },
            title = { Text("Remove ${acc.label}?") },
            text = { Text("This deletes the encrypted token and revokes local access for this account.") },
            confirmButton = {
                TextButton(onClick = {
                    deleteConfirmAccount = null
                    onRemoveAccount(acc.id)
                }) { Text("Remove", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { deleteConfirmAccount = null }) { Text("Cancel") } }
        )
    }
}

@Composable
private fun AccountEditorDialog(
    existing: GitAccount?,
    defaultGithubClientId: String,
    onDismiss: () -> Unit,
    onOpenTokenPage: (String) -> Unit,
    onStartDeviceFlow: (String, String) -> Unit,
    onSave: (GitProvider, String, String, String, String, String, Boolean) -> Unit
) {
    var provider by remember(existing) { mutableStateOf(existing?.provider ?: GitProvider.GITHUB) }
    var label by remember(existing) { mutableStateOf(existing?.label.orEmpty()) }
    var username by remember(existing) { mutableStateOf(existing?.username.orEmpty()) }
    var token by remember { mutableStateOf("") }
    var apiBaseUrl by remember(existing) { mutableStateOf(existing?.apiBaseUrl ?: provider.defaultApiBaseUrl) }
    var genericVerifyUrl by remember { mutableStateOf("") }
    var clientId by remember { mutableStateOf(defaultGithubClientId) }
    var setAsDefault by remember(existing) { mutableStateOf(existing?.isDefault ?: true) }
    var useDeviceFlow by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (existing == null) "Add Git Account" else "Edit Git Account") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    GitProvider.entries.forEach { p ->
                        FilterChip(
                            selected = provider == p,
                            onClick = {
                                provider = p
                                apiBaseUrl = p.defaultApiBaseUrl
                                if (p != GitProvider.GITHUB) useDeviceFlow = false
                            },
                            label = { Text(p.displayName) }
                        )
                    }
                }

                // Get Access Token guide + browser action for every provider
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(provider.tokenGuide, style = MaterialTheme.typography.bodySmall)
                        OutlinedButton(
                            onClick = { onOpenTokenPage(provider.tokenHelpUrl) },
                            modifier = Modifier.testTag("get_access_token_btn")
                        ) {
                            Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Get Access Token")
                        }
                    }
                }

                if (provider == GitProvider.GITHUB && existing == null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = !useDeviceFlow,
                            onClick = { useDeviceFlow = false },
                            label = { Text("Personal Access Token") }
                        )
                        FilterChip(
                            selected = useDeviceFlow,
                            onClick = { useDeviceFlow = true },
                            label = { Text("OAuth Device Flow") }
                        )
                    }
                }

                OutlinedTextField(
                    value = label,
                    onValueChange = { label = it },
                    label = { Text("Account label (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                if (useDeviceFlow && provider == GitProvider.GITHUB) {
                    OutlinedTextField(
                        value = clientId,
                        onValueChange = { clientId = it },
                        label = { Text("GitHub OAuth App Client ID") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                } else {
                    if (provider == GitProvider.BITBUCKET || provider == GitProvider.GENERIC_HTTPS) {
                        OutlinedTextField(
                            value = username,
                            onValueChange = { username = it },
                            label = { Text("Username") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    OutlinedTextField(
                        value = token,
                        onValueChange = { token = it },
                        label = { Text(if (existing == null) "Access Token / App Password" else "New Token (leave blank to keep)") },
                        visualTransformation = PasswordVisualTransformation(),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("git_token_input")
                    )
                    if (provider != GitProvider.GENERIC_HTTPS) {
                        OutlinedTextField(
                            value = apiBaseUrl,
                            onValueChange = { apiBaseUrl = it },
                            label = { Text("API Base URL") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        OutlinedTextField(
                            value = genericVerifyUrl,
                            onValueChange = { genericVerifyUrl = it },
                            label = { Text("HTTPS Repository URL to verify") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth().clickable { setAsDefault = !setAsDefault },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(checked = setAsDefault, onCheckedChange = { setAsDefault = it })
                        Text("Set as default account", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        },
        confirmButton = {
            if (useDeviceFlow && provider == GitProvider.GITHUB) {
                TextButton(
                    onClick = { onStartDeviceFlow(clientId, label) },
                    enabled = clientId.isNotBlank()
                ) { Text("Start Device Flow") }
            } else {
                TextButton(
                    onClick = { onSave(provider, label, username, token, apiBaseUrl, genericVerifyUrl, setAsDefault) },
                    enabled = existing != null || token.isNotBlank(),
                    modifier = Modifier.testTag("verify_save_account_btn")
                ) { Text("Verify & Save") }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}
