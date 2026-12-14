package com.example.feature.git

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
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.CompareArrows
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.SettingsEthernet
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.model.GitFileChangeKind
import com.example.core.model.GitFileStatusItem
import com.example.core.model.GitStatusSnapshot
import com.example.core.model.ProjectWorkspace
import com.example.git.ConflictStrategy
import com.example.ui.theme.LocalJCodeColors
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SourceControlScreen(
    activeProject: ProjectWorkspace?,
    gitStatus: GitStatusSnapshot,
    gitUiState: GitScreenUiState,
    onBack: () -> Unit,
    onRefreshStatus: () -> Unit,
    onInitRepo: (File) -> Unit,
    onImportSafToInternal: () -> Unit,
    onStageFile: (File, String) -> Unit,
    onUnstageFile: (File, String) -> Unit,
    onStageAll: (File) -> Unit,
    onUnstageAll: (File) -> Unit,
    onViewFileDiff: (File, String, Boolean) -> Unit,
    onOpenFileInEditor: (String) -> Unit,
    onResolveConflict: (File, String, ConflictStrategy) -> Unit,
    onStashSave: (File) -> Unit,
    onStashPop: (File) -> Unit,
    onSaveRemote: (File, String, String) -> Unit,
    onRemoveRemote: (File, String) -> Unit,
    onCreateTag: (File, String, String) -> Unit,
    onNavigateCommit: () -> Unit,
    onNavigatePush: () -> Unit,
    onNavigatePull: () -> Unit,
    onNavigateBranches: () -> Unit,
    onNavigateHistory: () -> Unit,
    onClearFeedback: () -> Unit
) {
    var conflictTarget by remember { mutableStateOf<String?>(null) }
    var showRemoteDialog by remember { mutableStateOf(false) }
    var showTagDialog by remember { mutableStateOf(false) }
    val repoDir = activeProject?.takeIf { !it.isExternalSaf }?.let { File(it.rootPathOrUri) }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack, modifier = Modifier.testTag("sc_back_btn")) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                title = { Text("Source Control") },
                actions = {
                    IconButton(onClick = onRefreshStatus, modifier = Modifier.testTag("sc_refresh_btn")) {
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh Git status")
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            if (gitUiState.isBusy) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                Text(
                    text = gitUiState.busyLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                )
            }

            (gitUiState.errorMessage ?: gitUiState.feedbackMessage)?.let { msg ->
                val isErr = gitUiState.errorMessage != null
                Surface(
                    color = if (isErr) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    shape = RoundedCornerShape(10.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = onClearFeedback) { Text("Dismiss") }
                    }
                }
            }

            if (activeProject == null) {
                BoxEmptyMessage("No active project selected.")
                return@Scaffold
            }

            if (activeProject.isExternalSaf) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text("External SAF Folder", style = MaterialTheme.typography.titleLarge)
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        "Android Storage Access Framework folders do not expose direct POSIX paths for JGit. Import this folder into JCode's internal workspace to enable full Git tracking.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Button(onClick = onImportSafToInternal) {
                        Text("Import to Internal Git Workspace")
                    }
                }
                return@Scaffold
            }

            if (!gitStatus.isGitRepo && repoDir != null) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        Icons.Default.AccountTree,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(48.dp)
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Text("Not a Git Repository", style = MaterialTheme.typography.titleLarge)
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        "Initialize Git in '${activeProject.name}' to track changes, create commits, manage branches, and sync remotes.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Button(
                        onClick = { onInitRepo(repoDir) },
                        modifier = Modifier.testTag("init_git_repo_btn")
                    ) {
                        Text("Initialize Git Repository")
                    }
                }
                return@Scaffold
            }

            if (repoDir == null) return@Scaffold

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                // Repository Overview Card
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(gitStatus.repoName, style = MaterialTheme.typography.titleMedium)
                                Surface(
                                    color = MaterialTheme.colorScheme.primaryContainer,
                                    shape = RoundedCornerShape(6.dp)
                                ) {
                                    Text(
                                        text = gitStatus.currentBranch,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                    )
                                }
                            }
                            Text(
                                text = "Remote: ${gitStatus.currentRemote ?: "none"}" +
                                    (gitStatus.remoteUrl?.let { " ($it)" } ?: ""),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = "Outgoing: ${gitStatus.aheadCount}  ·  Incoming: ${gitStatus.behindCount}  ·  Stashes: ${gitStatus.stashEntries.size}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }

                // Primary Action Strip
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = onNavigateCommit,
                            modifier = Modifier.testTag("sc_commit_screen_btn")
                        ) {
                            Icon(Icons.Default.Check, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Commit (${gitStatus.stagedFiles.size})")
                        }
                        OutlinedButton(onClick = onNavigatePull, modifier = Modifier.testTag("sc_pull_btn")) {
                            Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Pull / Fetch")
                        }
                        OutlinedButton(onClick = onNavigatePush, modifier = Modifier.testTag("sc_push_btn")) {
                            Icon(Icons.Default.CloudUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Push")
                        }
                        OutlinedButton(onClick = onNavigateBranches, modifier = Modifier.testTag("sc_branches_btn")) {
                            Icon(Icons.Default.AccountTree, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Branches")
                        }
                        OutlinedButton(onClick = onNavigateHistory, modifier = Modifier.testTag("sc_history_btn")) {
                            Icon(Icons.Default.History, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("History")
                        }
                    }
                }

                // Secondary Actions (Diff / Stash / Remotes / Tags)
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AssistChip(
                            onClick = { onViewFileDiff(repoDir, "", false) },
                            label = { Text("Working Diff") },
                            leadingIcon = { Icon(Icons.Default.CompareArrows, contentDescription = null, modifier = Modifier.size(16.dp)) }
                        )
                        AssistChip(
                            onClick = { onStashSave(repoDir) },
                            label = { Text("Stash") },
                            leadingIcon = { Icon(Icons.Default.Inventory2, contentDescription = null, modifier = Modifier.size(16.dp)) }
                        )
                        if (gitStatus.stashEntries.isNotEmpty()) {
                            AssistChip(
                                onClick = { onStashPop(repoDir) },
                                label = { Text("Stash Pop (${gitStatus.stashEntries.size})") }
                            )
                        }
                        AssistChip(
                            onClick = { showRemoteDialog = true },
                            label = { Text("Remotes (${gitStatus.remotes.size})") },
                            leadingIcon = { Icon(Icons.Default.SettingsEthernet, contentDescription = null, modifier = Modifier.size(16.dp)) }
                        )
                        AssistChip(
                            onClick = { showTagDialog = true },
                            label = { Text("Tags (${gitStatus.tags.size})") }
                        )
                    }
                }

                // Conflicted Files
                if (gitStatus.conflictedFiles.isNotEmpty()) {
                    item {
                        SectionHeader("Conflicts (${gitStatus.conflictedFiles.size})")
                    }
                    items(gitStatus.conflictedFiles, key = { "conflict_${it.path}" }) { item ->
                        Surface(
                            color = LocalJCodeColors.current.deletedContainer,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(Icons.Default.Warning, contentDescription = null, tint = LocalJCodeColors.current.deleted)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(item.path, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                                TextButton(onClick = { conflictTarget = item.path }) {
                                    Text("Resolve")
                                }
                            }
                        }
                    }
                }

                // Staged Files
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SectionHeader("Staged Changes (${gitStatus.stagedFiles.size})")
                        if (gitStatus.stagedFiles.isNotEmpty()) {
                            TextButton(onClick = { onUnstageAll(repoDir) }) { Text("Unstage All") }
                        }
                    }
                }
                if (gitStatus.stagedFiles.isEmpty()) {
                    item {
                        Text(
                            "No staged changes.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp)
                        )
                    }
                } else {
                    items(gitStatus.stagedFiles, key = { "staged_${it.path}" }) { item ->
                        GitStatusFileRow(
                            item = item,
                            onPrimaryAction = { onUnstageFile(repoDir, item.path) },
                            primaryIcon = Icons.Default.Remove,
                            primaryCd = "Unstage ${item.path}",
                            onClickRow = { onViewFileDiff(repoDir, item.path, true) }
                        )
                    }
                }

                // Unstaged & Untracked Files
                val unstagedCombined = gitStatus.unstagedFiles + gitStatus.untrackedFiles
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        SectionHeader("Changes & Untracked (${unstagedCombined.size})")
                        if (unstagedCombined.isNotEmpty()) {
                            TextButton(
                                onClick = { onStageAll(repoDir) },
                                modifier = Modifier.testTag("sc_stage_all_btn")
                            ) {
                                Text("Stage All")
                            }
                        }
                    }
                }
                if (unstagedCombined.isEmpty()) {
                    item {
                        Text(
                            "Working tree clean.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                        )
                    }
                } else {
                    items(unstagedCombined, key = { "unstaged_${it.path}_${it.kind}" }) { item ->
                        GitStatusFileRow(
                            item = item,
                            onPrimaryAction = { onStageFile(repoDir, item.path) },
                            primaryIcon = Icons.Default.Add,
                            primaryCd = "Stage ${item.path}",
                            onClickRow = {
                                if (item.kind == GitFileChangeKind.UNTRACKED) {
                                    onOpenFileInEditor(item.path)
                                } else {
                                    onViewFileDiff(repoDir, item.path, false)
                                }
                            }
                        )
                    }
                }

                item { Spacer(modifier = Modifier.height(24.dp)) }
            }
        }
    }

    conflictTarget?.let { path ->
        if (repoDir != null) {
            AlertDialog(
                onDismissRequest = { conflictTarget = null },
                title = { Text("Resolve Conflict") },
                text = { Text("Choose how to resolve '$path'. Never silently discarding edits.") },
                confirmButton = {
                    Row {
                        TextButton(onClick = {
                            conflictTarget = null
                            onResolveConflict(repoDir, path, ConflictStrategy.MINE)
                        }) { Text("Keep Ours") }
                        TextButton(onClick = {
                            conflictTarget = null
                            onResolveConflict(repoDir, path, ConflictStrategy.THEIRS)
                        }) { Text("Use Theirs") }
                    }
                },
                dismissButton = {
                    TextButton(onClick = {
                        conflictTarget = null
                        onOpenFileInEditor(path)
                    }) { Text("Edit Manually") }
                }
            )
        }
    }

    if (showRemoteDialog && repoDir != null) {
        RemoteManagementDialog(
            remotes = gitStatus.remotes,
            onDismiss = { showRemoteDialog = false },
            onSaveRemote = { name, url -> onSaveRemote(repoDir, name, url) },
            onRemoveRemote = { name -> onRemoveRemote(repoDir, name) }
        )
    }

    if (showTagDialog && repoDir != null) {
        TagManagementDialog(
            tags = gitStatus.tags,
            onDismiss = { showTagDialog = false },
            onCreateTag = { name, msg -> onCreateTag(repoDir, name, msg) }
        )
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 6.dp)
    )
}

@Composable
private fun GitStatusFileRow(
    item: GitFileStatusItem,
    onPrimaryAction: () -> Unit,
    primaryIcon: androidx.compose.ui.graphics.vector.ImageVector,
    primaryCd: String,
    onClickRow: () -> Unit
) {
    val semantics = LocalJCodeColors.current
    val (badgeText, badgeColor) = when (item.kind) {
        GitFileChangeKind.ADDED -> "A" to semantics.added
        GitFileChangeKind.MODIFIED -> "M" to semantics.modified
        GitFileChangeKind.DELETED -> "D" to semantics.deleted
        GitFileChangeKind.UNTRACKED -> "U" to semantics.added
        GitFileChangeKind.CONFLICTED -> "!" to semantics.deleted
        GitFileChangeKind.UNMODIFIED -> "" to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClickRow)
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = badgeText,
            style = MaterialTheme.typography.labelMedium,
            color = badgeColor,
            modifier = Modifier.width(22.dp)
        )
        Text(
            text = item.path,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
        IconButton(onClick = onPrimaryAction) {
            Icon(primaryIcon, contentDescription = primaryCd, modifier = Modifier.size(18.dp))
        }
    }
}

@Composable
private fun BoxEmptyMessage(msg: String) {
    Column(
        modifier = Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(msg, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun RemoteManagementDialog(
    remotes: List<com.example.core.model.GitRemoteInfo>,
    onDismiss: () -> Unit,
    onSaveRemote: (String, String) -> Unit,
    onRemoveRemote: (String) -> Unit
) {
    var name by remember { mutableStateOf("origin") }
    var url by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Manage Remotes") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                remotes.forEach { r ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(r.name, style = MaterialTheme.typography.labelLarge)
                            Text(r.fetchUrl, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        IconButton(onClick = { onRemoveRemote(r.name) }) {
                            Icon(Icons.Default.Delete, contentDescription = "Remove ${r.name}")
                        }
                    }
                }
                HorizontalDivider()
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Remote name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("HTTPS repository URL (no tokens)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (name.isNotBlank() && url.isNotBlank()) {
                        onSaveRemote(name, url)
                        url = ""
                    }
                },
                enabled = name.isNotBlank() && url.isNotBlank()
            ) { Text("Save Remote") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}

@Composable
private fun TagManagementDialog(
    tags: List<com.example.core.model.GitTagInfo>,
    onDismiss: () -> Unit,
    onCreateTag: (String, String) -> Unit
) {
    var tagName by remember { mutableStateOf("") }
    var tagMessage by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Tags (${tags.size})") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (tags.isEmpty()) {
                    Text("No tags yet.", style = MaterialTheme.typography.bodySmall)
                } else {
                    tags.take(6).forEach { tag ->
                        Text("${tag.name} (${tag.targetCommitShort})", style = MaterialTheme.typography.labelMedium)
                    }
                }
                HorizontalDivider()
                OutlinedTextField(
                    value = tagName,
                    onValueChange = { tagName = it },
                    label = { Text("New tag (e.g. v1.0.0)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = tagMessage,
                    onValueChange = { tagMessage = it },
                    label = { Text("Tag message (optional)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (tagName.isNotBlank()) {
                        onCreateTag(tagName, tagMessage)
                        tagName = ""
                        tagMessage = ""
                    }
                },
                enabled = tagName.isNotBlank()
            ) { Text("Create Tag") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        }
    )
}
