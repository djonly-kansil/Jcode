package com.example.feature.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.core.model.ProjectWorkspace
import com.example.storage.InternalWorkspaceManager
import com.example.storage.ZipBackupManager
import kotlinx.coroutines.launch
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupRestoreScreen(
    activeProject: ProjectWorkspace?,
    workspaceRootDir: File,
    zipBackupManager: ZipBackupManager,
    onProjectRestored: (ProjectWorkspace) -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var isBusy by remember { mutableStateOf(false) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var restoreFolderName by remember { mutableStateOf("restored-project") }
    var pendingRestoreUri by remember { mutableStateOf<Uri?>(null) }

    val exportLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        if (uri == null || activeProject == null || activeProject.isExternalSaf) return@rememberLauncherForActivityResult
        scope.launch {
            isBusy = true
            errorMessage = null
            statusMessage = null
            val out = context.contentResolver.openOutputStream(uri)
            if (out == null) {
                isBusy = false
                errorMessage = "Unable to open destination file."
                return@launch
            }
            out.use { stream ->
                zipBackupManager.exportProjectToZip(File(activeProject.rootPathOrUri), stream)
            }.onSuccess { summary ->
                statusMessage = "Exported ${summary.filesProcessed} file(s) to ZIP (${summary.excludedEntries} credential/key entries excluded)."
            }.onFailure { err ->
                errorMessage = err.message ?: "Export failed."
            }
            isBusy = false
        }
    }

    val importLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            pendingRestoreUri = uri
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                title = { Text("Backup & Restore") }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (isBusy) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }

            (errorMessage ?: statusMessage)?.let { msg ->
                val isErr = errorMessage != null
                Surface(
                    color = if (isErr) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(msg, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(12.dp))
                }
            }

            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Security, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        "Project backups preserve directory structure and Git history while excluding all authentication tokens, credentials, and keystores.",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }

            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Export Project Backup", style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = if (activeProject != null && !activeProject.isExternalSaf) {
                            "Active project: ${activeProject.name}"
                        } else {
                            "Select an internal project to export as a ZIP archive."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Button(
                        onClick = {
                            val defaultName = "${activeProject?.name ?: "jcode-project"}-backup.zip"
                            exportLauncher.launch(defaultName)
                        },
                        enabled = activeProject != null && !activeProject.isExternalSaf && !isBusy,
                        modifier = Modifier.fillMaxWidth().testTag("export_zip_btn")
                    ) {
                        Icon(Icons.Default.Archive, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Export Project as ZIP")
                    }
                }
            }

            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Import / Restore Project from ZIP", style = MaterialTheme.typography.titleMedium)
                    OutlinedTextField(
                        value = restoreFolderName,
                        onValueChange = { restoreFolderName = it },
                        label = { Text("Destination folder name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedButton(
                        onClick = { importLauncher.launch(arrayOf("application/zip", "application/x-zip-compressed")) },
                        enabled = restoreFolderName.isNotBlank() && !isBusy,
                        modifier = Modifier.fillMaxWidth().testTag("import_zip_btn")
                    ) {
                        Icon(Icons.Default.Unarchive, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Choose ZIP Archive to Restore")
                    }
                }
            }
        }
    }

    pendingRestoreUri?.let { uri ->
        val safeName = restoreFolderName.trim().replace(Regex("[^A-Za-z0-9._-]"), "-")
        val targetDir = File(workspaceRootDir, safeName)
        AlertDialog(
            onDismissRequest = { pendingRestoreUri = null },
            title = { Text("Restore Backup?") },
            text = { Text("Extract archive into workspace folder '$safeName'?") },
            confirmButton = {
                TextButton(onClick = {
                    pendingRestoreUri = null
                    scope.launch {
                        isBusy = true
                        errorMessage = null
                        statusMessage = null
                        val input = context.contentResolver.openInputStream(uri)
                        if (input == null) {
                            isBusy = false
                            errorMessage = "Unable to read ZIP file."
                            return@launch
                        }
                        input.use { stream ->
                            zipBackupManager.restoreProjectFromZip(stream, targetDir)
                        }.onSuccess { summary ->
                            val restored = ProjectWorkspace(
                                id = targetDir.absolutePath,
                                name = targetDir.name,
                                rootPathOrUri = targetDir.absolutePath,
                                isExternalSaf = false,
                                isGitRepo = File(targetDir, ".git").exists()
                            )
                            statusMessage = "Restored ${summary.filesProcessed} file(s) into '${targetDir.name}'."
                            onProjectRestored(restored)
                        }.onFailure { err ->
                            errorMessage = err.message ?: "Restore failed."
                        }
                        isBusy = false
                    }
                }) { Text("Restore") }
            },
            dismissButton = {
                TextButton(onClick = { pendingRestoreUri = null }) { Text("Cancel") }
            }
        )
    }
}
