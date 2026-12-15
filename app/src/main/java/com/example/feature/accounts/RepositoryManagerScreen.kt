package com.example.feature.accounts

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SdStorage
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import com.example.core.common.LocalAppStrings
import com.example.core.model.CloneDestinationMode
import com.example.core.model.GitAccount
import com.example.core.model.GitProvider
import com.example.core.model.RemoteRepoInfo
import com.example.core.model.WorkspaceStorageMode
import com.example.network.GitProviderClient
import com.example.ui.theme.JetBrainsMono

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RepositoryManagerScreen(
    uiState: AccountsAndReposUiState,
    accounts: List<GitAccount>,
    activeRemoteUrl: String?,
    activeBranch: String?,
    onBack: () -> Unit,
    onSelectAccount: (GitAccount) -> Unit,
    onLoadRepos: (GitAccount) -> Unit,
    onCreateRemoteRepo: (GitAccount, String, String, Boolean) -> Unit,
    onOpenCloneScreen: (String?, String?) -> Unit,
    onLoadWorkflows: (GitAccount, String) -> Unit,
    onDispatchWorkflow: (GitAccount, String, Long, String) -> Unit,
    onNavigateAccounts: () -> Unit,
    onClearMessages: () -> Unit
) {
    val strings = LocalAppStrings.current
    var showCreateRepoDialog by remember { mutableStateOf(false) }

    val selectedAccount = accounts.firstOrNull { it.id == uiState.selectedAccountId }
        ?: accounts.firstOrNull { it.isDefault }
        ?: accounts.firstOrNull()

    LaunchedEffect(selectedAccount?.id) {
        if (selectedAccount != null && uiState.remoteRepos.isEmpty()) {
            onLoadRepos(selectedAccount)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = strings.back)
                    }
                },
                title = { Text(strings.repositoryManager) },
                actions = {
                    IconButton(onClick = { onOpenCloneScreen(null, selectedAccount?.id) }, modifier = Modifier.testTag("open_clone_btn")) {
                        Icon(Icons.Default.CloudDownload, contentDescription = strings.cloneTitle)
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
            if (uiState.isBusy) {
                item {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text(uiState.busyMessage, style = MaterialTheme.typography.labelSmall)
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

            // GitHub Actions Section for current GitHub remote
            val githubOwnerRepo = activeRemoteUrl?.let { GitProviderClient.extractGitHubOwnerRepo(it) }
            val githubAccount = accounts.firstOrNull { it.provider == GitProvider.GITHUB }
            if (githubOwnerRepo != null && githubAccount != null) {
                item {
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                        Column(modifier = Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("GitHub Actions ($githubOwnerRepo)", style = MaterialTheme.typography.titleSmall)
                                OutlinedButton(onClick = { onLoadWorkflows(githubAccount, githubOwnerRepo) }) {
                                    Text("Load Workflows")
                                }
                            }
                            uiState.workflows.forEach { wf ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(wf.name, style = MaterialTheme.typography.bodyMedium)
                                        Text(
                                            "Last run: ${wf.latestRunConclusion ?: wf.latestRunStatus ?: wf.state}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                    TextButton(onClick = {
                                        onDispatchWorkflow(
                                            githubAccount,
                                            githubOwnerRepo,
                                            wf.id,
                                            activeBranch?.takeIf { it.isNotBlank() } ?: "main"
                                        )
                                    }) {
                                        Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Text("Run")
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Provider Remote Repositories
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Remote Repositories", style = MaterialTheme.typography.titleSmall)
                    Row {
                        if (selectedAccount != null && selectedAccount.provider != GitProvider.GENERIC_HTTPS) {
                            IconButton(onClick = { showCreateRepoDialog = true }) {
                                Icon(Icons.Default.Add, contentDescription = "Create remote repository")
                            }
                            IconButton(onClick = { onLoadRepos(selectedAccount) }) {
                                Icon(Icons.Default.Refresh, contentDescription = "Refresh repositories")
                            }
                        }
                    }
                }
            }

            if (accounts.isEmpty()) {
                item {
                    OutlinedButton(onClick = onNavigateAccounts, modifier = Modifier.fillMaxWidth()) {
                        Text("Add GitHub / GitLab / Bitbucket Account")
                    }
                }
            } else {
                item {
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        accounts.forEach { acc ->
                            FilterChip(
                                selected = acc.id == selectedAccount?.id,
                                onClick = {
                                    onSelectAccount(acc)
                                    onLoadRepos(acc)
                                },
                                label = { Text(acc.label) }
                            )
                        }
                    }
                }
                items(uiState.remoteRepos, key = { it.id }) { repo ->
                    RemoteRepoCard(
                        repo = repo,
                        onClone = { onOpenCloneScreen(repo.cloneUrl, selectedAccount?.id) }
                    )
                }
            }
        }
    }

    if (showCreateRepoDialog && selectedAccount != null) {
        CreateRemoteRepoDialog(
            providerName = selectedAccount.provider.displayName,
            onDismiss = { showCreateRepoDialog = false },
            onCreate = { name, desc, isPriv ->
                showCreateRepoDialog = false
                onCreateRemoteRepo(selectedAccount, name, desc, isPriv)
            }
        )
    }
}

@Composable
private fun RemoteRepoCard(
    repo: RemoteRepoInfo,
    onClone: () -> Unit
) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(repo.fullName, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (repo.description.isNotBlank()) {
                    Text(repo.description, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2)
                }
                Text(
                    "${if (repo.isPrivate) "Private" else "Public"} · ${repo.defaultBranch}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Spacer(modifier = Modifier.width(8.dp))
            OutlinedButton(onClick = onClone) {
                Text("Clone")
            }
        }
    }
}

@Composable
private fun CreateRemoteRepoDialog(
    providerName: String,
    onDismiss: () -> Unit,
    onCreate: (String, String, Boolean) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var desc by remember { mutableStateOf("") }
    var isPrivate by remember { mutableStateOf(true) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Create $providerName Repository") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Repository name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = desc,
                    onValueChange = { desc = it },
                    label = { Text("Description (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = isPrivate, onCheckedChange = { isPrivate = it })
                    Text("Private repository", style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onCreate(name, desc, isPrivate) },
                enabled = name.isNotBlank()
            ) { Text("Create") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CloneRepositoryScreen(
    initialUrl: String,
    initialAccountId: String?,
    defaultWorkspaceSubdir: String,
    initialStorageMode: WorkspaceStorageMode,
    externalAppDataAvailable: Boolean,
    hasAllFilesAccess: Boolean = false,
    allFilesAccessIntent: Intent? = null,
    onRefreshStorageAccess: () -> Unit = {},
    getRootPathPreview: (CloneDestinationMode, String) -> String,
    accounts: List<GitAccount>,
    uiState: AccountsAndReposUiState,
    onBack: () -> Unit,
    onClone: (
        url: String,
        folderName: String,
        accountId: String?,
        destinationMode: CloneDestinationMode,
        customSubdir: String,
        customDirectPath: String,
        safTreeUriString: String?,
        createSafSubfolder: Boolean
    ) -> Unit,
    onConfirmOverwriteClone: () -> Unit = {},
    onDismissOverwriteClone: () -> Unit = {},
    onCancelClone: () -> Unit,
    onOpenAccounts: () -> Unit
) {
    val strings = LocalAppStrings.current
    val context = LocalContext.current
    var repoUrl by remember(initialUrl) { mutableStateOf(initialUrl) }
    var folderName by remember(initialUrl) {
        mutableStateOf(
            initialUrl.substringAfterLast('/').removeSuffix(".git")
        )
    }
    var selectedAccountId by remember(initialAccountId) { mutableStateOf(initialAccountId) }

    val initialDestMode = remember(initialStorageMode, externalAppDataAvailable) {
        when (initialStorageMode) {
            WorkspaceStorageMode.EXTERNAL_APP_DATA ->
                if (externalAppDataAvailable) CloneDestinationMode.EXTERNAL_APP_DATA else CloneDestinationMode.INTERNAL
            WorkspaceStorageMode.EXTERNAL_SAF -> CloneDestinationMode.EXTERNAL_SAF
            WorkspaceStorageMode.INTERNAL -> CloneDestinationMode.INTERNAL
        }
    }
    var destinationMode by remember { mutableStateOf(initialDestMode) }
    var customSubdir by remember(defaultWorkspaceSubdir) { mutableStateOf(defaultWorkspaceSubdir) }
    var customDirectPath by remember { mutableStateOf("/sdcard/Projects") }
    var selectedSafUri by remember { mutableStateOf<Uri?>(null) }
    var selectedSafFolderName by remember { mutableStateOf("") }
    var createSafSubfolder by remember { mutableStateOf(true) }

    val allFilesAccessLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        onRefreshStorageAccess()
    }

    val safFolderPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
            selectedSafUri = treeUri
            selectedSafFolderName = DocumentFile.fromTreeUri(context, treeUri)?.name
                ?: treeUri.lastPathSegment
                ?: "External Folder"
            destinationMode = CloneDestinationMode.EXTERNAL_SAF
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = strings.back)
                    }
                },
                title = { Text(strings.cloneTitle) }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            OutlinedTextField(
                value = repoUrl,
                onValueChange = {
                    repoUrl = it
                    if (folderName.isBlank()) {
                        folderName = it.substringAfterLast('/').removeSuffix(".git")
                    }
                },
                label = { Text("HTTPS Repository URL (no tokens in URL)") },
                placeholder = { Text("https://github.com/owner/repo.git") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("clone_url_input")
            )

            OutlinedTextField(
                value = folderName,
                onValueChange = { folderName = it },
                label = { Text("Repository folder name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("clone_folder_input")
            )

            // Workspace & Folder Choice Section
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(strings.cloneWorkspaceChoiceLabel, style = MaterialTheme.typography.titleSmall)

                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = destinationMode == CloneDestinationMode.INTERNAL,
                            onClick = { destinationMode = CloneDestinationMode.INTERNAL },
                            leadingIcon = {
                                Icon(Icons.Default.PhoneAndroid, contentDescription = null, modifier = Modifier.size(16.dp))
                            },
                            label = { Text(strings.cloneInternalOption) },
                            modifier = Modifier.testTag("clone_dest_internal")
                        )
                        FilterChip(
                            selected = destinationMode == CloneDestinationMode.EXTERNAL_APP_DATA,
                            onClick = { destinationMode = CloneDestinationMode.EXTERNAL_APP_DATA },
                            enabled = externalAppDataAvailable,
                            leadingIcon = {
                                Icon(Icons.Default.SdStorage, contentDescription = null, modifier = Modifier.size(16.dp))
                            },
                            label = { Text(strings.cloneExternalAppDataOption) },
                            modifier = Modifier.testTag("clone_dest_android_data")
                        )
                        FilterChip(
                            selected = destinationMode == CloneDestinationMode.EXTERNAL_SAF,
                            onClick = { destinationMode = CloneDestinationMode.EXTERNAL_SAF },
                            leadingIcon = {
                                Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                            },
                            label = { Text(strings.cloneExternalSafOption) },
                            modifier = Modifier.testTag("clone_dest_saf")
                        )
                        FilterChip(
                            selected = destinationMode == CloneDestinationMode.CUSTOM_PATH,
                            onClick = { destinationMode = CloneDestinationMode.CUSTOM_PATH },
                            leadingIcon = {
                                Icon(Icons.Default.SdStorage, contentDescription = null, modifier = Modifier.size(16.dp))
                            },
                            label = { Text("Custom Path") },
                            modifier = Modifier.testTag("clone_dest_custom_path")
                        )
                    }

                    Text(
                        text = when (destinationMode) {
                            CloneDestinationMode.INTERNAL -> strings.cloneInternalDesc
                            CloneDestinationMode.EXTERNAL_APP_DATA -> strings.cloneExternalAppDataDesc
                            CloneDestinationMode.EXTERNAL_SAF -> strings.cloneExternalSafDesc
                            CloneDestinationMode.CUSTOM_PATH -> "Clone directly to an explicit filesystem path (e.g. /sdcard/Projects or ~/projects). Requires All Files Access for /sdcard."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    when (destinationMode) {
                        CloneDestinationMode.INTERNAL,
                        CloneDestinationMode.EXTERNAL_APP_DATA -> {
                            OutlinedTextField(
                                value = customSubdir,
                                onValueChange = { customSubdir = it },
                                label = { Text(strings.cloneParentSubfolderLabel) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth().testTag("clone_custom_subdir_input")
                            )
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                listOf("workspaces", "projects", "repos", "workspaces/git").forEach { preset ->
                                    FilterChip(
                                        selected = customSubdir == preset,
                                        onClick = { customSubdir = preset },
                                        label = { Text(preset) }
                                    )
                                }
                            }
                        }
                        CloneDestinationMode.CUSTOM_PATH -> {
                            OutlinedTextField(
                                value = customDirectPath,
                                onValueChange = { customDirectPath = it },
                                label = { Text("Target parent directory path") },
                                placeholder = { Text("/sdcard/Projects") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth().testTag("clone_custom_path_input")
                            )
                            Row(
                                modifier = Modifier.horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                listOf("/sdcard/Projects", "/sdcard/Download", "~/projects").forEach { preset ->
                                    FilterChip(
                                        selected = customDirectPath == preset,
                                        onClick = { customDirectPath = preset },
                                        label = { Text(preset) }
                                    )
                                }
                            }
                            if (!hasAllFilesAccess) {
                                Surface(
                                    color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f),
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(10.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Text(
                                            text = "All Files Access (/sdcard) is not granted yet. External paths under /sdcard require MANAGE_EXTERNAL_STORAGE.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onErrorContainer
                                        )
                                        if (allFilesAccessIntent != null) {
                                            OutlinedButton(
                                                onClick = { allFilesAccessLauncher.launch(allFilesAccessIntent) },
                                                modifier = Modifier.testTag("clone_grant_all_files_btn")
                                            ) {
                                                Text(strings.grantAllFilesAccessBtn)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        CloneDestinationMode.EXTERNAL_SAF -> {
                            OutlinedButton(
                                onClick = { safFolderPickerLauncher.launch(null) },
                                modifier = Modifier.fillMaxWidth().testTag("clone_pick_saf_folder_btn")
                            ) {
                                Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    if (selectedSafUri == null) strings.clonePickSafFolderBtn
                                    else strings.cloneChangeSafFolderBtn
                                )
                            }
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(
                                    text = if (selectedSafUri == null) {
                                        strings.cloneNoSafFolderSelected
                                    } else {
                                        "${strings.cloneSelectedSafFolderPrefix}: $selectedSafFolderName"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    fontFamily = JetBrainsMono,
                                    color = if (selectedSafUri == null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.padding(10.dp)
                                )
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.clickable { createSafSubfolder = !createSafSubfolder }
                            ) {
                                Checkbox(checked = createSafSubfolder, onCheckedChange = { createSafSubfolder = it })
                                Text(strings.cloneCreateSubfolderInSaf, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }

                    val repoSegment = folderName.trim().ifBlank { "<repo>" }
                    val destPreview = when (destinationMode) {
                        CloneDestinationMode.EXTERNAL_SAF -> {
                            val base = selectedSafFolderName.ifBlank { "<pick folder>" }
                            if (createSafSubfolder) "SAF://$base/$repoSegment" else "SAF://$base"
                        }
                        CloneDestinationMode.CUSTOM_PATH -> {
                            val base = customDirectPath.trim().trimEnd('/').ifBlank { "<enter path>" }
                            "$base/$repoSegment"
                        }
                        CloneDestinationMode.INTERNAL,
                        CloneDestinationMode.EXTERNAL_APP_DATA -> {
                            "${getRootPathPreview(destinationMode, customSubdir)}/$repoSegment"
                        }
                    }
                    Text(
                        text = "${strings.cloneDestinationPreviewLabel}: $destPreview",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = JetBrainsMono,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Authentication Account", style = MaterialTheme.typography.titleSmall)
                TextButton(onClick = onOpenAccounts) { Text("Accounts") }
            }

            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = selectedAccountId == null,
                    onClick = { selectedAccountId = null },
                    label = { Text("Public / Anonymous") }
                )
                accounts.forEach { acc ->
                    FilterChip(
                        selected = selectedAccountId == acc.id,
                        onClick = { selectedAccountId = acc.id },
                        label = { Text(acc.label) }
                    )
                }
            }

            val canClone = repoUrl.isNotBlank() &&
                (destinationMode != CloneDestinationMode.EXTERNAL_SAF || selectedSafUri != null) &&
                (destinationMode != CloneDestinationMode.CUSTOM_PATH || customDirectPath.isNotBlank())

            if (uiState.isCloning) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text(uiState.cloneProgressText.ifBlank { "Cloning..." }, style = MaterialTheme.typography.labelSmall)
                OutlinedButton(onClick = onCancelClone, modifier = Modifier.fillMaxWidth()) {
                    Text("Cancel Clone")
                }
            } else {
                Button(
                    onClick = {
                        onClone(
                            repoUrl,
                            folderName,
                            selectedAccountId,
                            destinationMode,
                            customSubdir,
                            customDirectPath,
                            selectedSafUri?.toString(),
                            createSafSubfolder
                        )
                    },
                    enabled = canClone,
                    modifier = Modifier.fillMaxWidth().testTag("execute_clone_btn")
                ) {
                    Icon(Icons.Default.CloudDownload, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(strings.cloneTitle)
                }
            }

            uiState.errorMessage?.let { err ->
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(err, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(12.dp))
                }
            }
        }
    }

    uiState.pendingOverwriteConfirm?.let { pending ->
        AlertDialog(
            onDismissRequest = onDismissOverwriteClone,
            title = { Text("Destination Folder Not Empty") },
            text = {
                Text(
                    "The destination '${pending.targetDisplayPath}' already contains files.\n\n" +
                        "Replace existing files and clone '${pending.folderName}' here?"
                )
            },
            confirmButton = {
                TextButton(
                    onClick = onConfirmOverwriteClone,
                    modifier = Modifier.testTag("clone_overwrite_confirm_btn")
                ) {
                    Text("Overwrite & Clone", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(
                    onClick = onDismissOverwriteClone,
                    modifier = Modifier.testTag("clone_overwrite_cancel_btn")
                ) {
                    Text(strings.cancel)
                }
            }
        )
    }
}
