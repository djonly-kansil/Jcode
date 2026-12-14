package com.example.feature.accounts

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.DriveFileMove
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.SdStorage
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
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
import com.example.core.model.ProjectWorkspace
import com.example.core.model.WorkspaceStorageMode
import com.example.ui.theme.JetBrainsMono

@Composable
fun LocalWorkspaceProjectCard(
    proj: ProjectWorkspace,
    isCurrent: Boolean,
    displayPath: String,
    onSwitch: () -> Unit,
    onCopyPath: () -> Unit,
    onRequestRename: () -> Unit,
    onRequestRelocate: () -> Unit,
    onRemoveFromList: () -> Unit,
    onRequestDeletePermanently: () -> Unit
) {
    val strings = LocalAppStrings.current
    var menuExpanded by remember { mutableStateOf(false) }
    val storageLabel = when {
        proj.isExternalSaf -> "External SAF"
        proj.storageMode == WorkspaceStorageMode.EXTERNAL_APP_DATA -> "Android/data"
        else -> "Internal"
    }

    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (isCurrent) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onSwitch)
            .testTag("local_project_card_${proj.name}")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(start = 12.dp, top = 10.dp, bottom = 10.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Default.Folder, contentDescription = null, modifier = Modifier.size(20.dp))
            Spacer(modifier = Modifier.width(10.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = proj.name,
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (isCurrent) {
                        Text("ACTIVE", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                }
                Text(
                    text = (if (proj.isGitRepo) "Git · " else "") + storageLabel,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = displayPath,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = JetBrainsMono,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Box {
                IconButton(
                    onClick = { menuExpanded = true },
                    modifier = Modifier.testTag("project_menu_btn_${proj.name}")
                ) {
                    Icon(Icons.Default.MoreVert, contentDescription = strings.projectManageTitle)
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false }
                ) {
                    DropdownMenuItem(
                        text = { Text(strings.open) },
                        leadingIcon = { Icon(Icons.Default.FolderOpen, contentDescription = null) },
                        onClick = {
                            menuExpanded = false
                            onSwitch()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(strings.projectOpenFolderBtn) },
                        leadingIcon = { Icon(Icons.Default.ContentCopy, contentDescription = null) },
                        onClick = {
                            menuExpanded = false
                            onCopyPath()
                        }
                    )
                    DropdownMenuItem(
                        text = { Text(strings.projectRenameBtn) },
                        leadingIcon = { Icon(Icons.Default.Edit, contentDescription = null) },
                        onClick = {
                            menuExpanded = false
                            onRequestRename()
                        },
                        modifier = Modifier.testTag("project_rename_${proj.name}")
                    )
                    DropdownMenuItem(
                        text = { Text(strings.projectRelocateBtn) },
                        leadingIcon = { Icon(Icons.Default.DriveFileMove, contentDescription = null) },
                        onClick = {
                            menuExpanded = false
                            onRequestRelocate()
                        },
                        modifier = Modifier.testTag("project_relocate_${proj.name}")
                    )
                    DropdownMenuItem(
                        text = { Text(strings.projectRemoveFromListBtn) },
                        leadingIcon = { Icon(Icons.Default.VisibilityOff, contentDescription = null) },
                        onClick = {
                            menuExpanded = false
                            onRemoveFromList()
                        },
                        modifier = Modifier.testTag("project_remove_list_${proj.name}")
                    )
                    DropdownMenuItem(
                        text = { Text(strings.projectDeletePermanentlyBtn, color = MaterialTheme.colorScheme.error) },
                        leadingIcon = {
                            Icon(Icons.Default.DeleteForever, contentDescription = null, tint = MaterialTheme.colorScheme.error)
                        },
                        onClick = {
                            menuExpanded = false
                            onRequestDeletePermanently()
                        },
                        modifier = Modifier.testTag("project_delete_perm_${proj.name}")
                    )
                }
            }
        }
    }
}

@Composable
fun RenameProjectDialog(
    project: ProjectWorkspace,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    val strings = LocalAppStrings.current
    var name by remember(project) { mutableStateOf(project.name) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${strings.projectRenameBtn}: ${project.name}") },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(strings.projectRenameBtn) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("rename_project_input")
            )
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(name) },
                enabled = name.isNotBlank(),
                modifier = Modifier.testTag("rename_project_confirm")
            ) { Text(strings.save) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(strings.cancel) } }
    )
}

@Composable
fun RelocateProjectDialog(
    project: ProjectWorkspace,
    externalAppDataAvailable: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (WorkspaceStorageMode, Uri?, Boolean) -> Unit
) {
    val strings = LocalAppStrings.current
    val context = LocalContext.current
    var targetMode by remember(project) { mutableStateOf(project.storageMode) }
    var safTreeUri by remember { mutableStateOf<Uri?>(null) }
    var safFolderLabel by remember { mutableStateOf("") }
    var createSubfolder by remember { mutableStateOf(true) }

    val safPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
            safTreeUri = treeUri
            safFolderLabel = DocumentFile.fromTreeUri(context, treeUri)?.name
                ?: treeUri.lastPathSegment
                ?: "External Folder"
            targetMode = WorkspaceStorageMode.EXTERNAL_SAF
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("${strings.projectRelocateTitle}: ${project.name}") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = targetMode == WorkspaceStorageMode.INTERNAL,
                        onClick = { targetMode = WorkspaceStorageMode.INTERNAL },
                        leadingIcon = { Icon(Icons.Default.PhoneAndroid, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text(strings.cloneInternalOption) }
                    )
                    FilterChip(
                        selected = targetMode == WorkspaceStorageMode.EXTERNAL_APP_DATA,
                        onClick = { targetMode = WorkspaceStorageMode.EXTERNAL_APP_DATA },
                        enabled = externalAppDataAvailable,
                        leadingIcon = { Icon(Icons.Default.SdStorage, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text(strings.cloneExternalAppDataOption) }
                    )
                    FilterChip(
                        selected = targetMode == WorkspaceStorageMode.EXTERNAL_SAF,
                        onClick = { targetMode = WorkspaceStorageMode.EXTERNAL_SAF },
                        leadingIcon = { Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp)) },
                        label = { Text(strings.cloneExternalSafOption) }
                    )
                }

                if (targetMode == WorkspaceStorageMode.EXTERNAL_SAF) {
                    OutlinedButton(
                        onClick = { safPicker.launch(null) },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(if (safTreeUri == null) strings.clonePickSafFolderBtn else strings.cloneChangeSafFolderBtn)
                    }
                    if (safFolderLabel.isNotBlank()) {
                        Text(
                            text = "${strings.cloneSelectedSafFolderPrefix}: $safFolderLabel",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = JetBrainsMono,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.clickable { createSubfolder = !createSubfolder }
                    ) {
                        Checkbox(checked = createSubfolder, onCheckedChange = { createSubfolder = it })
                        Text(strings.cloneCreateSubfolderInSaf, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(targetMode, safTreeUri, createSubfolder) },
                enabled = targetMode != WorkspaceStorageMode.EXTERNAL_SAF || safTreeUri != null,
                modifier = Modifier.testTag("relocate_project_confirm")
            ) { Text(strings.confirm) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(strings.cancel) } }
    )
}

@Composable
fun PermanentDeleteProjectDialog(
    project: ProjectWorkspace,
    exactLocation: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    val strings = LocalAppStrings.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(strings.projectDeleteConfirmTitle) },
        text = {
            Text(
                text = String.format(strings.projectDeleteConfirmBody, project.name, exactLocation),
                style = MaterialTheme.typography.bodySmall
            )
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                modifier = Modifier.testTag("permanent_delete_confirm_btn")
            ) { Text(strings.projectDeletePermanentlyBtn) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(strings.cancel) } }
    )
}
