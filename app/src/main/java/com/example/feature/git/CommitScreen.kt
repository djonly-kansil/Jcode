package com.example.feature.git

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.unit.dp
import com.example.core.model.GitStatusSnapshot
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CommitScreen(
    repoDir: File?,
    gitStatus: GitStatusSnapshot,
    gitUiState: GitScreenUiState,
    onBack: () -> Unit,
    onMessageChange: (String) -> Unit,
    onStageFile: (File, String) -> Unit,
    onUnstageFile: (File, String) -> Unit,
    onStageAll: (File) -> Unit,
    onUnstageAll: (File) -> Unit,
    onViewDiff: (File, String, Boolean) -> Unit,
    onCommitConfirmed: (File) -> Unit
) {
    var showConfirmDialog by remember { mutableStateOf(false) }
    val canCommit = repoDir != null &&
        gitStatus.stagedFiles.isNotEmpty() &&
        gitUiState.commitMessage.isNotBlank() &&
        gitStatus.conflictedFiles.isEmpty() &&
        !gitUiState.isBusy

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                title = { Text("Commit Changes") }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            if (gitUiState.isBusy) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            OutlinedTextField(
                value = gitUiState.commitMessage,
                onValueChange = onMessageChange,
                label = { Text("Commit message") },
                placeholder = { Text("Describe your changes...") },
                minLines = 3,
                maxLines = 5,
                modifier = Modifier.fillMaxWidth().testTag("commit_message_input")
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = { repoDir?.let(onStageAll) },
                    enabled = repoDir != null,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Stage All")
                }
                OutlinedButton(
                    onClick = { repoDir?.let(onUnstageAll) },
                    enabled = repoDir != null && gitStatus.stagedFiles.isNotEmpty(),
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Unstage All")
                }
            }

            Button(
                onClick = { showConfirmDialog = true },
                enabled = canCommit,
                modifier = Modifier.fillMaxWidth().testTag("confirm_commit_btn")
            ) {
                Icon(Icons.Default.Check, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Commit ${gitStatus.stagedFiles.size} Staged File(s)")
            }

            if (gitStatus.stagedFiles.isEmpty()) {
                Text(
                    "Commit is disabled until at least one file is staged.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            HorizontalDivider()

            LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                item {
                    Text(
                        "Staged (${gitStatus.stagedFiles.size})",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                items(gitStatus.stagedFiles, key = { "c_staged_${it.path}" }) { item ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { repoDir?.let { onViewDiff(it, item.path, true) } }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(item.path, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        TextButton(onClick = { repoDir?.let { onViewDiff(it, item.path, true) } }) {
                            Text("Diff")
                        }
                        IconButton(onClick = { repoDir?.let { onUnstageFile(it, item.path) } }) {
                            Icon(Icons.Default.Remove, contentDescription = "Unstage ${item.path}")
                        }
                    }
                }

                val unstaged = gitStatus.unstagedFiles + gitStatus.untrackedFiles
                item {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        "Unstaged & Untracked (${unstaged.size})",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                items(unstaged, key = { "c_unstaged_${it.path}_${it.kind}" }) { item ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { repoDir?.let { onViewDiff(it, item.path, false) } }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(item.path, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                        IconButton(onClick = { repoDir?.let { onStageFile(it, item.path) } }) {
                            Icon(Icons.Default.Add, contentDescription = "Stage ${item.path}")
                        }
                    }
                }
            }
        }
    }

    if (showConfirmDialog && repoDir != null) {
        AlertDialog(
            onDismissRequest = { showConfirmDialog = false },
            title = { Text("Confirm Commit") },
            text = {
                Text("Commit ${gitStatus.stagedFiles.size} staged file(s) to branch '${gitStatus.currentBranch}'?")
            },
            confirmButton = {
                TextButton(onClick = {
                    showConfirmDialog = false
                    onCommitConfirmed(repoDir)
                }) { Text("Commit") }
            },
            dismissButton = {
                TextButton(onClick = { showConfirmDialog = false }) { Text("Cancel") }
            }
        )
    }
}
