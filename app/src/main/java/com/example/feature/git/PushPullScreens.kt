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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.core.model.GitAccount
import com.example.core.model.GitStatusSnapshot
import com.example.git.ConflictStrategy
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PushScreen(
    repoDir: File?,
    gitStatus: GitStatusSnapshot,
    gitUiState: GitScreenUiState,
    accounts: List<GitAccount>,
    onBack: () -> Unit,
    onSelectAccount: (String?) -> Unit,
    onPush: (File) -> Unit,
    onOpenAccounts: () -> Unit,
    onClearFeedback: () -> Unit
) {
    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                title = { Text("Push to Remote") }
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
                Text(gitUiState.busyLabel, style = MaterialTheme.typography.labelSmall)
            }

            (gitUiState.errorMessage ?: gitUiState.feedbackMessage)?.let { msg ->
                val isErr = gitUiState.errorMessage != null
                Surface(
                    color = if (isErr) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(msg, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                        TextButton(onClick = onClearFeedback) { Text("OK") }
                    }
                }
            }

            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Local Branch: ${gitStatus.currentBranch}", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "Remote Target: ${gitStatus.currentRemote ?: "origin"}/${gitStatus.currentBranch}",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        "Outgoing commits: ${gitStatus.aheadCount}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            AccountPickerSection(
                accounts = accounts,
                selectedId = gitUiState.selectedAccountIdOverride,
                onSelect = onSelectAccount,
                onOpenAccounts = onOpenAccounts
            )

            Button(
                onClick = { repoDir?.let(onPush) },
                enabled = repoDir != null && gitStatus.currentRemote != null && !gitUiState.isBusy,
                modifier = Modifier.fillMaxWidth().testTag("execute_push_btn")
            ) {
                Icon(Icons.Default.CloudUpload, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Push Branch")
            }
            if (gitStatus.currentRemote == null) {
                Text(
                    "No Git remote configured. Add an 'origin' remote in Source Control first.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PullFetchScreen(
    repoDir: File?,
    gitStatus: GitStatusSnapshot,
    gitUiState: GitScreenUiState,
    accounts: List<GitAccount>,
    onBack: () -> Unit,
    onSelectAccount: (String?) -> Unit,
    onFetch: (File) -> Unit,
    onPull: (File) -> Unit,
    onResolveConflict: (File, String, ConflictStrategy) -> Unit,
    onOpenAccounts: () -> Unit,
    onClearFeedback: () -> Unit
) {
    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                title = { Text("Fetch & Pull") }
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
            if (gitUiState.isBusy) {
                item {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    Text(gitUiState.busyLabel, style = MaterialTheme.typography.labelSmall)
                }
            }

            (gitUiState.errorMessage ?: gitUiState.feedbackMessage)?.let { msg ->
                item {
                    val isErr = gitUiState.errorMessage != null
                    Surface(
                        color = if (isErr) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(msg, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                            TextButton(onClick = onClearFeedback) { Text("OK") }
                        }
                    }
                }
            }

            item {
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                    Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Branch: ${gitStatus.currentBranch}", style = MaterialTheme.typography.titleSmall)
                        Text("Remote: ${gitStatus.currentRemote ?: "none"}", style = MaterialTheme.typography.bodySmall)
                        Text("Incoming commits behind: ${gitStatus.behindCount}", style = MaterialTheme.typography.labelMedium)
                    }
                }
            }

            item {
                AccountPickerSection(
                    accounts = accounts,
                    selectedId = gitUiState.selectedAccountIdOverride,
                    onSelect = onSelectAccount,
                    onOpenAccounts = onOpenAccounts
                )
            }

            item {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton(
                        onClick = { repoDir?.let(onFetch) },
                        enabled = repoDir != null && gitStatus.currentRemote != null && !gitUiState.isBusy,
                        modifier = Modifier.weight(1f).testTag("execute_fetch_btn")
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Fetch")
                    }
                    Button(
                        onClick = { repoDir?.let(onPull) },
                        enabled = repoDir != null && gitStatus.currentRemote != null && !gitUiState.isBusy,
                        modifier = Modifier.weight(1f).testTag("execute_pull_btn")
                    ) {
                        Icon(Icons.Default.CloudDownload, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Pull")
                    }
                }
            }

            gitUiState.fetchSummary?.let { summary ->
                item {
                    Text(
                        "Incoming Commits (${summary.incomingCommits.size})",
                        style = MaterialTheme.typography.titleSmall
                    )
                }
                items(summary.incomingCommits, key = { it.hash }) { c ->
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
                        Column(modifier = Modifier.fillMaxWidth().padding(10.dp)) {
                            Text("${c.shortHash} · ${c.authorName}", style = MaterialTheme.typography.labelMedium)
                            Text(c.message, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }

            if (gitUiState.conflictedFiles.isNotEmpty() && repoDir != null) {
                item {
                    Text(
                        "Merge Conflicts (${gitUiState.conflictedFiles.size})",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                items(gitUiState.conflictedFiles, key = { "pull_conflict_$it" }) { path ->
                    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer)) {
                        Column(modifier = Modifier.fillMaxWidth().padding(12.dp)) {
                            Text(path, style = MaterialTheme.typography.bodyMedium)
                            Spacer(modifier = Modifier.height(6.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = { onResolveConflict(repoDir, path, ConflictStrategy.MINE) }) {
                                    Text("Keep Ours")
                                }
                                OutlinedButton(onClick = { onResolveConflict(repoDir, path, ConflictStrategy.THEIRS) }) {
                                    Text("Use Theirs")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AccountPickerSection(
    accounts: List<GitAccount>,
    selectedId: String?,
    onSelect: (String?) -> Unit,
    onOpenAccounts: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Authentication Account", style = MaterialTheme.typography.titleSmall)
            TextButton(onClick = onOpenAccounts) { Text("Manage Accounts") }
        }
        Row(
            modifier = Modifier.fillMaxWidth().clickable { onSelect(null) }.padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            RadioButton(selected = selectedId == null, onClick = { onSelect(null) })
            Text("Auto-select matching/default account", style = MaterialTheme.typography.bodySmall)
        }
        accounts.forEach { acc ->
            Row(
                modifier = Modifier.fillMaxWidth().clickable { onSelect(acc.id) }.padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                RadioButton(selected = selectedId == acc.id, onClick = { onSelect(acc.id) })
                Text("${acc.label} (${acc.provider.displayName})", style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}
