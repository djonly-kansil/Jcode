package com.example.feature.workspace

import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CheckBox
import androidx.compose.material.icons.filled.CheckBoxOutlineBlank
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.NoteAdd
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SdStorage
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.common.CodeLanguage
import com.example.core.common.LocalAppStrings
import com.example.core.model.FileNode
import com.example.core.model.GitFileChangeKind
import com.example.core.model.GitStatusSnapshot
import com.example.core.model.ProjectWorkspace
import com.example.core.model.WorkspaceStorageMode
import com.example.feature.accounts.LocalWorkspaceProjectCard
import com.example.feature.accounts.PermanentDeleteProjectDialog
import com.example.feature.accounts.RelocateProjectDialog
import com.example.feature.accounts.RenameProjectDialog
import com.example.storage.InternalWorkspaceManager
import com.example.ui.theme.LocalJCodeColors
import java.io.File

@Composable
fun ProjectExplorerDrawerContent(
    uiState: IdeWorkspaceUiState,
    gitStatus: GitStatusSnapshot,
    recentFiles: List<String>,
    externalAppDataAvailable: Boolean,
    getProjectDisplayPath: (ProjectWorkspace) -> String,
    onSetSidebarSystemMode: (WorkspaceStorageMode) -> Unit,
    onSelectProject: (ProjectWorkspace) -> Unit,
    onCreateProject: (String, InternalWorkspaceManager.ProjectTemplate, WorkspaceStorageMode) -> Unit,
    onRenameProject: (ProjectWorkspace, String) -> Unit,
    onRelocateProject: (ProjectWorkspace, WorkspaceStorageMode, Uri?, Boolean) -> Unit,
    onRemoveProjectFromList: (ProjectWorkspace) -> Unit,
    onDeleteProjectPermanently: (ProjectWorkspace) -> Unit,
    onCopyProjectPath: (String) -> Unit,
    onOpenSafFolderPicker: () -> Unit,
    onOpenWorkspacePicker: () -> Unit,
    onToggleFolder: (FileNode) -> Unit,
    onOpenFile: (FileNode) -> Unit,
    onOpenRecentPath: (String) -> Unit,
    onCreateFile: (String, String) -> Unit,
    onCreateFolder: (String, String) -> Unit,
    onRenameNode: (FileNode, String) -> Unit,
    onDeleteNodes: (List<FileNode>) -> Unit,
    onSetClipboard: (FileNode, Boolean) -> Unit,
    onPasteInto: (String) -> Unit,
    onToggleMultiSelect: (FileNode?) -> Unit,
    onToggleNodeSelect: (String) -> Unit,
    onSearchChange: (String) -> Unit,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalAppStrings.current
    val clipboard = LocalClipboardManager.current
    var showProjectSwitcher by remember { mutableStateOf(false) }
    var showNewProjectDialog by remember { mutableStateOf(false) }
    var renameProjectTarget by remember { mutableStateOf<ProjectWorkspace?>(null) }
    var relocateProjectTarget by remember { mutableStateOf<ProjectWorkspace?>(null) }
    var deleteProjectTarget by remember { mutableStateOf<ProjectWorkspace?>(null) }
    var createFileTargetDir by remember { mutableStateOf<String?>(null) }
    var createFolderTargetDir by remember { mutableStateOf<String?>(null) }
    var renameTarget by remember { mutableStateOf<FileNode?>(null) }
    var deleteConfirmTargets by remember { mutableStateOf<List<FileNode>?>(null) }

    val activeProject = uiState.activeProject
    val gitStatusByPath = remember(gitStatus) {
        buildMap {
            gitStatus.stagedFiles.forEach { put(it.path, it.kind) }
            gitStatus.unstagedFiles.forEach { put(it.path, it.kind) }
            gitStatus.untrackedFiles.forEach { put(it.path, it.kind) }
            gitStatus.conflictedFiles.forEach { put(it.path, it.kind) }
        }
    }

    val flattenedTree = remember(
        activeProject,
        uiState.expandedFolders,
        uiState.folderChildren,
        uiState.fileSearchQuery,
        uiState.fileSearchResults
    ) {
        if (uiState.fileSearchQuery.isNotBlank()) {
            uiState.fileSearchResults
        } else if (activeProject == null) {
            emptyList()
        } else {
            buildList {
                fun appendChildren(dirPath: String, depth: Int) {
                    val children = uiState.folderChildren[dirPath].orEmpty()
                    children.forEach { node ->
                        add(node.copy(depth = depth))
                        if (node.isDirectory && node.pathOrUri in uiState.expandedFolders) {
                            appendChildren(node.pathOrUri, depth + 1)
                        }
                    }
                }
                appendChildren(activeProject.rootPathOrUri, 0)
            }
        }
    }

    ModalDrawerSheet(
        drawerContainerColor = MaterialTheme.colorScheme.surface,
        modifier = modifier
            .width(316.dp)
            .fillMaxHeight()
    ) {
        Column(
            modifier = Modifier
                .fillMaxHeight()
                .statusBarsPadding()
        ) {
            // Project Header & Switcher
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { showProjectSwitcher = !showProjectSwitcher }
                    .padding(horizontal = 16.dp, vertical = 12.dp)
                    .testTag("project_switcher_header"),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.FolderOpen,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = activeProject?.name ?: "No Project",
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = when {
                            activeProject?.storageMode == WorkspaceStorageMode.EXTERNAL_SAF -> strings.workspaceSafLabel
                            activeProject?.storageMode == WorkspaceStorageMode.EXTERNAL_APP_DATA -> strings.workspaceAndroidDataLabel
                            gitStatus.isGitRepo -> "Git (${gitStatus.currentBranch})"
                            else -> strings.workspaceInternalLabel
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Icon(
                    imageVector = if (showProjectSwitcher) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = strings.switchWorkspace
                )
            }

            if (showProjectSwitcher) {
                val filteredProjects = remember(uiState.projects, uiState.sidebarSystemMode) {
                    uiState.projects.filter { it.storageMode == uiState.sidebarSystemMode }
                }
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "${strings.projectManageTitle} (${filteredProjects.size})",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Text(
                                text = strings.systemFilterLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }

                        // 3-Mode System Filter (does NOT mutate open workspace)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            FilterChip(
                                selected = uiState.sidebarSystemMode == WorkspaceStorageMode.INTERNAL,
                                onClick = { onSetSidebarSystemMode(WorkspaceStorageMode.INTERNAL) },
                                leadingIcon = {
                                    Icon(Icons.Default.PhoneAndroid, contentDescription = null, modifier = Modifier.size(15.dp))
                                },
                                label = { Text(strings.systemInternalTab, maxLines = 1) },
                                modifier = Modifier.testTag("sidebar_system_internal")
                            )
                            FilterChip(
                                selected = uiState.sidebarSystemMode == WorkspaceStorageMode.EXTERNAL_APP_DATA,
                                onClick = { onSetSidebarSystemMode(WorkspaceStorageMode.EXTERNAL_APP_DATA) },
                                enabled = externalAppDataAvailable,
                                leadingIcon = {
                                    Icon(Icons.Default.SdStorage, contentDescription = null, modifier = Modifier.size(15.dp))
                                },
                                label = { Text(strings.systemExternalTab, maxLines = 1) },
                                modifier = Modifier.testTag("sidebar_system_external")
                            )
                            FilterChip(
                                selected = uiState.sidebarSystemMode == WorkspaceStorageMode.EXTERNAL_SAF,
                                onClick = { onSetSidebarSystemMode(WorkspaceStorageMode.EXTERNAL_SAF) },
                                leadingIcon = {
                                    Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(15.dp))
                                },
                                label = { Text(strings.systemCustomTab, maxLines = 1) },
                                modifier = Modifier.testTag("sidebar_system_custom")
                            )
                        }

                        if (filteredProjects.isEmpty()) {
                            Text(
                                text = strings.noProjectsInSystemMode,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(vertical = 6.dp)
                            )
                        } else {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 240.dp)
                                    .verticalScroll(rememberScrollState()),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                filteredProjects.forEach { proj ->
                                    val isCurrent = proj.id == activeProject?.id
                                    val exactPath = getProjectDisplayPath(proj)
                                    LocalWorkspaceProjectCard(
                                        proj = proj,
                                        isCurrent = isCurrent,
                                        displayPath = exactPath,
                                        onSwitch = {
                                            showProjectSwitcher = false
                                            onSelectProject(proj)
                                        },
                                        onCopyPath = {
                                            clipboard.setText(AnnotatedString(exactPath))
                                            onCopyProjectPath("${strings.projectPathCopiedMsg}: $exactPath")
                                        },
                                        onRequestRename = { renameProjectTarget = proj },
                                        onRequestRelocate = { relocateProjectTarget = proj },
                                        onRemoveFromList = { onRemoveProjectFromList(proj) },
                                        onRequestDeletePermanently = { deleteProjectTarget = proj }
                                    )
                                }
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (uiState.sidebarSystemMode == WorkspaceStorageMode.EXTERNAL_SAF) {
                                OutlinedButton(
                                    onClick = onOpenSafFolderPicker,
                                    modifier = Modifier.weight(1f).testTag("open_saf_folder_btn")
                                ) {
                                    Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(strings.addCustomFolderBtn, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            } else {
                                OutlinedButton(
                                    onClick = { showNewProjectDialog = true },
                                    modifier = Modifier.weight(1f).testTag("new_project_btn")
                                ) {
                                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(strings.newProject, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            IconButton(
                                onClick = {
                                    showProjectSwitcher = false
                                    onOpenWorkspacePicker()
                                },
                                modifier = Modifier.minimumInteractiveComponentSize().testTag("drawer_choose_workspace_btn")
                            ) {
                                Icon(Icons.Default.Folder, contentDescription = strings.switchWorkspace)
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // Search + Quick Explorer Actions
            OutlinedTextField(
                value = uiState.fileSearchQuery,
                onValueChange = onSearchChange,
                placeholder = { Text(strings.searchFilesHint) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, modifier = Modifier.size(18.dp)) },
                trailingIcon = {
                    if (uiState.fileSearchQuery.isNotEmpty()) {
                        IconButton(onClick = { onSearchChange("") }) {
                            Icon(Icons.Default.Close, contentDescription = strings.cancel, modifier = Modifier.size(16.dp))
                        }
                    }
                },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp)
                    .testTag("explorer_search_input")
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row {
                    IconButton(
                        onClick = { activeProject?.let { createFileTargetDir = it.rootPathOrUri } },
                        modifier = Modifier.minimumInteractiveComponentSize().testTag("explorer_new_file_btn")
                    ) {
                        Icon(Icons.Default.NoteAdd, contentDescription = "New file")
                    }
                    IconButton(
                        onClick = { activeProject?.let { createFolderTargetDir = it.rootPathOrUri } },
                        modifier = Modifier.minimumInteractiveComponentSize().testTag("explorer_new_folder_btn")
                    ) {
                        Icon(Icons.Default.CreateNewFolder, contentDescription = "New folder")
                    }
                    IconButton(
                        onClick = { onToggleMultiSelect(null) },
                        modifier = Modifier.minimumInteractiveComponentSize()
                    ) {
                        Icon(
                            Icons.Default.SelectAll,
                            contentDescription = "Multi-select",
                            tint = if (uiState.isMultiSelectMode) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    IconButton(
                        onClick = onRefresh,
                        modifier = Modifier.minimumInteractiveComponentSize()
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = "Refresh explorer")
                    }
                }
                if (uiState.clipboardOp != null && activeProject != null) {
                    TextButton(onClick = { onPasteInto(activeProject.rootPathOrUri) }) {
                        Icon(Icons.Default.ContentPaste, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Paste")
                    }
                }
            }

            if (uiState.isMultiSelectMode && uiState.multiSelectPaths.isNotEmpty()) {
                Surface(
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("${uiState.multiSelectPaths.size} selected", style = MaterialTheme.typography.labelLarge)
                        TextButton(onClick = {
                            val selected = flattenedTree.filter { it.pathOrUri in uiState.multiSelectPaths }
                            deleteConfirmTargets = selected
                        }) {
                            Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Delete")
                        }
                    }
                }
            }

            if (recentFiles.isNotEmpty() && uiState.fileSearchQuery.isBlank()) {
                LazyRow(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(recentFiles.take(6)) { recentPath ->
                        val leafName = recentPath.substringAfterLast('/').substringAfterLast("%2F")
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(6.dp),
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { onOpenRecentPath(recentPath) }
                        ) {
                            Text(
                                text = leafName,
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                                maxLines = 1
                            )
                        }
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            // File Tree List
            LazyColumn(modifier = Modifier.weight(1f)) {
                if (flattenedTree.isEmpty()) {
                    item {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(24.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Icon(
                                Icons.Default.FolderOpen,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(36.dp)
                            )
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = if (uiState.fileSearchQuery.isNotBlank()) "No matching files" else "Folder is empty",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                } else {
                    items(flattenedTree, key = { it.pathOrUri }) { node ->
                        val isExpanded = node.pathOrUri in uiState.expandedFolders
                        val relPath = if (activeProject != null && !activeProject.isExternalSaf) {
                            File(node.pathOrUri).relativeToOrNull(File(activeProject.rootPathOrUri))?.invariantSeparatorsPath ?: node.name
                        } else node.name
                        val gitKind = gitStatusByPath[relPath] ?: GitFileChangeKind.UNMODIFIED

                        ExplorerTreeRow(
                            node = node,
                            isExpanded = isExpanded,
                            isMultiSelectMode = uiState.isMultiSelectMode,
                            isSelected = node.pathOrUri in uiState.multiSelectPaths,
                            gitKind = gitKind,
                            hasClipboard = uiState.clipboardOp != null,
                            onClick = {
                                if (uiState.isMultiSelectMode) {
                                    onToggleNodeSelect(node.pathOrUri)
                                } else if (node.isDirectory) {
                                    onToggleFolder(node)
                                } else {
                                    onOpenFile(node)
                                }
                            },
                            onNewFileHere = { createFileTargetDir = node.pathOrUri },
                            onNewFolderHere = { createFolderTargetDir = node.pathOrUri },
                            onRename = { renameTarget = node },
                            onCopy = { onSetClipboard(node, false) },
                            onMove = { onSetClipboard(node, true) },
                            onPasteHere = { onPasteInto(node.pathOrUri) },
                            onDelete = { deleteConfirmTargets = listOf(node) }
                        )
                    }
                }
            }
        }
    }

    if (showNewProjectDialog) {
        val targetCreateMode = if (uiState.sidebarSystemMode == WorkspaceStorageMode.EXTERNAL_SAF) {
            WorkspaceStorageMode.INTERNAL
        } else {
            uiState.sidebarSystemMode
        }
        NewProjectDialog(
            onDismiss = { showNewProjectDialog = false },
            onCreate = { name, template ->
                showNewProjectDialog = false
                onCreateProject(name, template, targetCreateMode)
            }
        )
    }

    renameProjectTarget?.let { target ->
        RenameProjectDialog(
            project = target,
            onDismiss = { renameProjectTarget = null },
            onConfirm = { newName ->
                renameProjectTarget = null
                onRenameProject(target, newName)
            }
        )
    }

    relocateProjectTarget?.let { target ->
        RelocateProjectDialog(
            project = target,
            externalAppDataAvailable = externalAppDataAvailable,
            onDismiss = { relocateProjectTarget = null },
            onConfirm = { mode, safUri, createSub ->
                relocateProjectTarget = null
                onRelocateProject(target, mode, safUri, createSub)
            }
        )
    }

    deleteProjectTarget?.let { target ->
        PermanentDeleteProjectDialog(
            project = target,
            exactLocation = getProjectDisplayPath(target),
            onDismiss = { deleteProjectTarget = null },
            onConfirm = {
                deleteProjectTarget = null
                onDeleteProjectPermanently(target)
            }
        )
    }

    createFileTargetDir?.let { parentDir ->
        TextInputDialog(
            title = "New File",
            label = "File name (e.g. script.js)",
            initialValue = "",
            confirmLabel = "Create",
            onDismiss = { createFileTargetDir = null },
            onConfirm = { name ->
                createFileTargetDir = null
                onCreateFile(parentDir, name)
            }
        )
    }

    createFolderTargetDir?.let { parentDir ->
        TextInputDialog(
            title = "New Folder",
            label = "Folder name",
            initialValue = "",
            confirmLabel = "Create",
            onDismiss = { createFolderTargetDir = null },
            onConfirm = { name ->
                createFolderTargetDir = null
                onCreateFolder(parentDir, name)
            }
        )
    }

    renameTarget?.let { node ->
        TextInputDialog(
            title = "Rename",
            label = "New name",
            initialValue = node.name,
            confirmLabel = "Rename",
            onDismiss = { renameTarget = null },
            onConfirm = { newName ->
                renameTarget = null
                onRenameNode(node, newName)
            }
        )
    }

    deleteConfirmTargets?.let { targets ->
        AlertDialog(
            onDismissRequest = { deleteConfirmTargets = null },
            title = { Text("Delete ${targets.size} item(s)?") },
            text = {
                val preview = targets.take(3).joinToString(", ") { it.name }
                Text("This permanently removes $preview${if (targets.size > 3) "..." else ""}.")
            },
            confirmButton = {
                TextButton(onClick = {
                    deleteConfirmTargets = null
                    onDeleteNodes(targets)
                }) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteConfirmTargets = null }) {
                    Text("Cancel")
                }
            }
        )
    }
}

@Composable
private fun ExplorerTreeRow(
    node: FileNode,
    isExpanded: Boolean,
    isMultiSelectMode: Boolean,
    isSelected: Boolean,
    gitKind: GitFileChangeKind,
    hasClipboard: Boolean,
    onClick: () -> Unit,
    onNewFileHere: () -> Unit,
    onNewFolderHere: () -> Unit,
    onRename: () -> Unit,
    onCopy: () -> Unit,
    onMove: () -> Unit,
    onPasteHere: () -> Unit,
    onDelete: () -> Unit
) {
    var menuOpen by remember { mutableStateOf(false) }
    val semantics = LocalJCodeColors.current
    val nameColor = when (gitKind) {
        GitFileChangeKind.MODIFIED -> semantics.modified
        GitFileChangeKind.ADDED, GitFileChangeKind.UNTRACKED -> semantics.added
        GitFileChangeKind.DELETED, GitFileChangeKind.CONFLICTED -> semantics.deleted
        GitFileChangeKind.UNMODIFIED -> MaterialTheme.colorScheme.onSurface
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .minimumInteractiveComponentSize()
            .clickable(onClick = onClick)
            .padding(start = (12 + node.depth * 14).dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (isMultiSelectMode) {
            Icon(
                imageVector = if (isSelected) Icons.Default.CheckBox else Icons.Default.CheckBoxOutlineBlank,
                contentDescription = "Select ${node.name}",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(6.dp))
        }
        Icon(
            imageVector = when {
                node.isDirectory && isExpanded -> Icons.Default.FolderOpen
                node.isDirectory -> Icons.Default.Folder
                CodeLanguage.fromFileName(node.name) != CodeLanguage.PLAINTEXT -> Icons.Default.Code
                else -> Icons.Default.Description
            },
            contentDescription = null,
            tint = if (node.isDirectory) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp)
        )
        Spacer(modifier = Modifier.width(8.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = node.name,
                style = MaterialTheme.typography.bodyMedium,
                color = nameColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (!node.isDirectory) {
                Text(
                    text = formatBytes(node.sizeBytes),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        if (gitKind != GitFileChangeKind.UNMODIFIED) {
            Text(
                text = when (gitKind) {
                    GitFileChangeKind.MODIFIED -> "M"
                    GitFileChangeKind.ADDED -> "A"
                    GitFileChangeKind.UNTRACKED -> "U"
                    GitFileChangeKind.DELETED -> "D"
                    GitFileChangeKind.CONFLICTED -> "!"
                    GitFileChangeKind.UNMODIFIED -> ""
                },
                style = MaterialTheme.typography.labelMedium,
                color = nameColor,
                modifier = Modifier.padding(horizontal = 4.dp)
            )
        }
        Box {
            IconButton(
                onClick = { menuOpen = true },
                modifier = Modifier.size(36.dp)
            ) {
                Icon(Icons.Default.MoreVert, contentDescription = "Actions for ${node.name}", modifier = Modifier.size(18.dp))
            }
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                if (node.isDirectory) {
                    DropdownMenuItem(text = { Text("New File Here") }, onClick = { menuOpen = false; onNewFileHere() })
                    DropdownMenuItem(text = { Text("New Folder Here") }, onClick = { menuOpen = false; onNewFolderHere() })
                    if (hasClipboard) {
                        DropdownMenuItem(text = { Text("Paste Here") }, onClick = { menuOpen = false; onPasteHere() })
                    }
                }
                DropdownMenuItem(text = { Text("Rename") }, onClick = { menuOpen = false; onRename() })
                if (!node.isExternalSaf) {
                    DropdownMenuItem(text = { Text("Copy") }, onClick = { menuOpen = false; onCopy() })
                    DropdownMenuItem(text = { Text("Move / Cut") }, onClick = { menuOpen = false; onMove() })
                }
                DropdownMenuItem(
                    text = { Text("Delete", color = MaterialTheme.colorScheme.error) },
                    onClick = { menuOpen = false; onDelete() }
                )
            }
        }
    }
}

@Composable
private fun NewProjectDialog(
    onDismiss: () -> Unit,
    onCreate: (String, InternalWorkspaceManager.ProjectTemplate) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var template by remember { mutableStateOf(InternalWorkspaceManager.ProjectTemplate.WEB_STARTER) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Create New Project") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Project folder name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("new_project_name_input")
                )
                Text("Template", style = MaterialTheme.typography.labelLarge)
                InternalWorkspaceManager.ProjectTemplate.entries.forEach { item ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { template = item }
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = template == item, onClick = { template = item })
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(item.label, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { if (name.isNotBlank()) onCreate(name, template) },
                enabled = name.isNotBlank()
            ) {
                Text("Create")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

@Composable
fun TextInputDialog(
    title: String,
    label: String,
    initialValue: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var text by remember(initialValue) { mutableStateOf(initialValue) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                label = { Text(label) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TextButton(
                onClick = { if (text.isNotBlank()) onConfirm(text) },
                enabled = text.isNotBlank()
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancel") }
        }
    )
}

private fun formatBytes(bytes: Long): String = when {
    bytes < 1024L -> "$bytes B"
    bytes < 1024L * 1024L -> "${bytes / 1024L} KB"
    else -> String.format("%.1f MB", bytes / (1024f * 1024f))
}
