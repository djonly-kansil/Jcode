package com.example.feature.git

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.Merge
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.model.DiffLineType
import com.example.core.model.GitBranchInfo
import com.example.core.model.GitCommitInfo
import com.example.core.model.GitDiffFile
import com.example.core.model.GitStatusSnapshot
import com.example.ui.theme.JetBrainsMono
import com.example.ui.theme.LocalJCodeColors
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BranchManagerScreen(
    repoDir: File?,
    gitStatus: GitStatusSnapshot,
    gitUiState: GitScreenUiState,
    onBack: () -> Unit,
    onCreateBranch: (File, String, Boolean) -> Unit,
    onRenameBranch: (File, String, String) -> Unit,
    onDeleteBranch: (File, String) -> Unit,
    onCheckoutBranch: (File, String) -> Unit,
    onMergeBranch: (File, String) -> Unit
) {
    var showCreateDialog by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<GitBranchInfo?>(null) }
    var deleteTarget by remember { mutableStateOf<GitBranchInfo?>(null) }
    val hasUncommitted = gitStatus.totalChangesCount > 0

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                title = { Text("Branches") },
                actions = {
                    IconButton(
                        onClick = { showCreateDialog = true },
                        enabled = repoDir != null,
                        modifier = Modifier.testTag("create_branch_btn")
                    ) {
                        Icon(Icons.Default.Add, contentDescription = "Create branch")
                    }
                }
            )
        }
    ) { innerPadding ->
        Column(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            if (gitUiState.isBusy) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
            if (hasUncommitted) {
                Surface(
                    color = LocalJCodeColors.current.modifiedContainer,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(
                        "Uncommitted changes detected (${gitStatus.totalChangesCount}). Branch checkout and merge are guarded until changes are committed or stashed.",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(10.dp)
                    )
                }
            }
            gitUiState.errorMessage?.let { err ->
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Text(err, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(10.dp))
                }
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(gitStatus.branches, key = { it.fullName }) { branch ->
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = if (branch.isCurrent) MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.surfaceContainer
                        )
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(branch.name, style = MaterialTheme.typography.titleSmall)
                                    if (branch.isCurrent) {
                                        Text("CURRENT", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                                    } else if (branch.isRemote) {
                                        Text("REMOTE", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                }
                                if (!branch.isRemote && (branch.aheadCount > 0 || branch.behindCount > 0)) {
                                    Text(
                                        "↑${branch.aheadCount} ↓${branch.behindCount}",
                                        style = MaterialTheme.typography.labelSmall
                                    )
                                }
                            }
                            if (!branch.isCurrent && repoDir != null) {
                                TextButton(onClick = { onCheckoutBranch(repoDir, branch.name) }) {
                                    Text("Checkout")
                                }
                                IconButton(onClick = { onMergeBranch(repoDir, branch.name) }) {
                                    Icon(Icons.Default.Merge, contentDescription = "Merge ${branch.name}")
                                }
                            }
                            if (!branch.isRemote) {
                                IconButton(onClick = { renameTarget = branch }) {
                                    Icon(Icons.Default.DriveFileRenameOutline, contentDescription = "Rename ${branch.name}")
                                }
                                if (!branch.isCurrent) {
                                    IconButton(onClick = { deleteTarget = branch }) {
                                        Icon(Icons.Default.Delete, contentDescription = "Delete ${branch.name}")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreateDialog && repoDir != null) {
        var name by remember { mutableStateOf("") }
        var checkout by remember { mutableStateOf(true) }
        AlertDialog(
            onDismissRequest = { showCreateDialog = false },
            title = { Text("New Branch") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        label = { Text("Branch name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = checkout, onCheckedChange = { checkout = it })
                        Text("Checkout immediately", style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showCreateDialog = false
                        onCreateBranch(repoDir, name, checkout)
                    },
                    enabled = name.isNotBlank()
                ) { Text("Create") }
            },
            dismissButton = {
                TextButton(onClick = { showCreateDialog = false }) { Text("Cancel") }
            }
        )
    }

    renameTarget?.let { target ->
        if (repoDir != null) {
            var newName by remember(target) { mutableStateOf(target.name) }
            AlertDialog(
                onDismissRequest = { renameTarget = null },
                title = { Text("Rename Branch") },
                text = {
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it },
                        label = { Text("New branch name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            renameTarget = null
                            onRenameBranch(repoDir, target.name, newName)
                        },
                        enabled = newName.isNotBlank()
                    ) { Text("Rename") }
                },
                dismissButton = { TextButton(onClick = { renameTarget = null }) { Text("Cancel") } }
            )
        }
    }

    deleteTarget?.let { target ->
        if (repoDir != null) {
            AlertDialog(
                onDismissRequest = { deleteTarget = null },
                title = { Text("Delete '${target.name}'?") },
                text = { Text("Are you sure you want to delete local branch '${target.name}'?") },
                confirmButton = {
                    TextButton(onClick = {
                        deleteTarget = null
                        onDeleteBranch(repoDir, target.name)
                    }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
                },
                dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("Cancel") } }
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GitHistoryScreen(
    repoDir: File?,
    commits: List<GitCommitInfo>,
    isBusy: Boolean,
    onBack: () -> Unit,
    onSelectCommit: (File, GitCommitInfo) -> Unit
) {
    val formatter = remember { SimpleDateFormat("MMM dd, yyyy HH:mm", Locale.getDefault()) }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                title = { Text("Commit History") }
            )
        }
    ) { innerPadding ->
        Column(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            if (isBusy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())

            if (commits.isEmpty() && !isBusy) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text("No commits in repository yet.", style = MaterialTheme.typography.bodyMedium)
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize().padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(commits, key = { it.hash }) { commit ->
                        Card(
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { repoDir?.let { onSelectCommit(it, commit) } }
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = commit.shortHash,
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    Text(
                                        text = formatter.format(Date(commit.timestampMillis)),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Text(
                                    text = commit.message,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium
                                )
                                Text(
                                    text = "${commit.authorName} <${commit.authorEmail}>",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                if (commit.branchRefs.isNotEmpty()) {
                                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        commit.branchRefs.forEach { ref ->
                                            Surface(
                                                color = MaterialTheme.colorScheme.secondaryContainer,
                                                shape = RoundedCornerShape(4.dp)
                                            ) {
                                                Text(
                                                    text = ref,
                                                    style = MaterialTheme.typography.labelSmall,
                                                    modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiffViewerScreen(
    title: String,
    diffFiles: List<GitDiffFile>,
    onBack: () -> Unit
) {
    val semantics = LocalJCodeColors.current
    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                title = { Text(title) }
            )
        }
    ) { innerPadding ->
        BoxWithConstraints(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            val sideBySide = maxWidth >= 720.dp
            if (diffFiles.isEmpty()) {
                Column(
                    modifier = Modifier.fillMaxSize().padding(24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text("No diff changes to display.", style = MaterialTheme.typography.bodyMedium)
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize().padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(diffFiles, key = { it.path }) { file ->
                        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(10.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(file.path, style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        file.changeType,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .horizontalScroll(rememberScrollState())
                                        .padding(bottom = 8.dp)
                                ) {
                                    file.lines.forEach { line ->
                                        val bg = when (line.type) {
                                            DiffLineType.ADDED -> semantics.addedContainer
                                            DiffLineType.DELETED -> semantics.deletedContainer
                                            DiffLineType.HUNK_HEADER -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)
                                            DiffLineType.CONTEXT -> Color.Transparent
                                        }
                                        val fg = when (line.type) {
                                            DiffLineType.ADDED -> semantics.added
                                            DiffLineType.DELETED -> semantics.deleted
                                            DiffLineType.HUNK_HEADER -> MaterialTheme.colorScheme.primary
                                            DiffLineType.CONTEXT -> MaterialTheme.colorScheme.onSurface
                                        }
                                        if (sideBySide && line.type != DiffLineType.HUNK_HEADER) {
                                            Row(modifier = Modifier.fillMaxWidth().background(bg).padding(horizontal = 8.dp, vertical = 2.dp)) {
                                                Text(
                                                    text = (line.oldLineNumber?.toString() ?: "").padStart(4) + "  " +
                                                        if (line.type == DiffLineType.DELETED || line.type == DiffLineType.CONTEXT) line.text else "",
                                                    fontFamily = JetBrainsMono,
                                                    fontSize = 11.sp,
                                                    color = if (line.type == DiffLineType.DELETED) fg else MaterialTheme.colorScheme.onSurfaceVariant,
                                                    modifier = Modifier.width(340.dp)
                                                )
                                                Text(
                                                    text = (line.newLineNumber?.toString() ?: "").padStart(4) + "  " +
                                                        if (line.type == DiffLineType.ADDED || line.type == DiffLineType.CONTEXT) line.text else "",
                                                    fontFamily = JetBrainsMono,
                                                    fontSize = 11.sp,
                                                    color = if (line.type == DiffLineType.ADDED) fg else MaterialTheme.colorScheme.onSurface,
                                                    modifier = Modifier.width(340.dp)
                                                )
                                            }
                                        } else {
                                            val prefix = when (line.type) {
                                                DiffLineType.ADDED -> "+"
                                                DiffLineType.DELETED -> "-"
                                                DiffLineType.HUNK_HEADER -> ""
                                                DiffLineType.CONTEXT -> " "
                                            }
                                            val lineNums = "${line.oldLineNumber?.toString() ?: ""} ${line.newLineNumber?.toString() ?: ""}".trim()
                                            Text(
                                                text = "$lineNums  $prefix${line.text}",
                                                fontFamily = JetBrainsMono,
                                                fontSize = 11.sp,
                                                color = fg,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .background(bg)
                                                    .padding(horizontal = 8.dp, vertical = 2.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
