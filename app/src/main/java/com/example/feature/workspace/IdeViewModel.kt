package com.example.feature.workspace

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.core.common.AppContainer
import com.example.core.common.CodeLanguage
import com.example.core.model.EditorTab
import com.example.core.model.FileNode
import com.example.core.model.GitStatusSnapshot
import com.example.core.model.IdeSettings
import com.example.core.model.LinuxModuleState
import com.example.core.model.LspDiagnostic
import com.example.core.model.LspServerConfig
import com.example.core.model.PreviewConsoleEntry
import com.example.core.model.ProjectWorkspace
import com.example.core.model.SystemTerminalWindowMode
import com.example.core.model.TerminalEntry
import com.example.core.model.TerminalLineKind
import com.example.core.model.WorkspaceStorageMode
import com.example.storage.InternalWorkspaceManager
import com.example.terminal.TabCompletionResult
import com.example.terminal.TerminalScopeMode
import com.example.terminal.TerminalSessionKind
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

enum class BottomPanelTab(val title: String) {
    TERMINAL("Terminal"),
    CONSOLE("Console"),
    PROBLEMS("Problems")
}

data class ClipboardFileOp(
    val sourceNode: FileNode,
    val isMove: Boolean
)

data class IdeWorkspaceUiState(
    val isInitializing: Boolean = true,
    val activeProject: ProjectWorkspace? = null,
    val projects: List<ProjectWorkspace> = emptyList(),
    val sidebarSystemMode: WorkspaceStorageMode = WorkspaceStorageMode.INTERNAL,
    val expandedFolders: Set<String> = emptySet(),
    val folderChildren: Map<String, List<FileNode>> = emptyMap(),
    val fileSearchQuery: String = "",
    val fileSearchResults: List<FileNode> = emptyList(),
    val multiSelectPaths: Set<String> = emptySet(),
    val isMultiSelectMode: Boolean = false,
    val clipboardOp: ClipboardFileOp? = null,
    val openTabs: List<EditorTab> = emptyList(),
    val activeTabId: String? = null,
    val findBarOpen: Boolean = false,
    val findQuery: String = "",
    val replaceQuery: String = "",
    val findCaseSensitive: Boolean = false,
    val isBottomPanelOpen: Boolean = false,
    val activeBottomTab: BottomPanelTab = BottomPanelTab.TERMINAL,
    val bottomPanelHeightDp: Float = 260f,
    val terminalLines: List<TerminalEntry> = listOf(
        TerminalEntry(
            id = "welcome",
            text = "JCode Project Terminal — type 'help' for project & Git commands.",
            kind = TerminalLineKind.INFO
        )
    ),
    val terminalCwdPath: String = "",
    val isTerminalRunning: Boolean = false,
    val selectedTerminalLineIds: Set<String> = emptySet(),
    val terminalCommandHistory: List<String> = emptyList(),
    val isSystemTerminalOpen: Boolean = false,
    val isSystemTerminalMinimized: Boolean = false,
    val hasActiveSystemTerminalSession: Boolean = false,
    val systemTerminalWindowMode: SystemTerminalWindowMode = SystemTerminalWindowMode.FULLSCREEN,
    val systemTerminalLines: List<TerminalEntry> = listOf(
        TerminalEntry(
            id = "termux_welcome",
            text = "JCode Bionic Shell — \$HOME & shared \$PREFIX ready. Type 'help', 'pkg list-installed', or 'jcode-setup-storage'.",
            kind = TerminalLineKind.INFO
        )
    ),
    val systemTerminalCwdPath: String = "",
    val isSystemTerminalRunning: Boolean = false,
    val selectedSystemTerminalLineIds: Set<String> = emptySet(),
    val systemTerminalCommandHistory: List<String> = emptyList(),
    val pendingSafStorageSetup: Boolean = false,
    val allFilesAccessGranted: Boolean = false,
    val linkedSafRootsCount: Int = 0,
    val storageSymlinksCount: Int = 0,
    val previewConsoleEntries: List<PreviewConsoleEntry> = emptyList(),
    val previewEntryFilePath: String? = null,
    val statusBanner: String? = null,
    val errorBanner: String? = null
) {
    val activeTab: EditorTab?
        get() = openTabs.firstOrNull { it.tabId == activeTabId }
}

class IdeWorkspaceViewModel(
    private val container: AppContainer
) : ViewModel() {

    private val _uiState = MutableStateFlow(IdeWorkspaceUiState())
    val uiState: StateFlow<IdeWorkspaceUiState> = _uiState.asStateFlow()

    val settings: StateFlow<IdeSettings> = container.settingsRepository.settingsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), IdeSettings())

    val recentFiles: StateFlow<List<String>> = container.settingsRepository.recentFilesFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val lspConfigs: StateFlow<List<LspServerConfig>> = container.lspManager.configsFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val lspInstallingProgress: StateFlow<Map<String, Float>> = container.lspManager.installingProgress
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    val activeDiagnostics: StateFlow<List<LspDiagnostic>> = combine(_uiState, lspConfigs) { state, configs ->
        val tab = state.activeTab ?: return@combine emptyList()
        container.lspManager.getDiagnosticsForContent(
            filePath = tab.relativePath,
            fileName = tab.fileName,
            content = tab.content,
            configs = configs
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val linuxModuleState: StateFlow<LinuxModuleState> = container.linuxRuntimeManager.stateFlow
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), LinuxModuleState())

    private val _gitStatus = MutableStateFlow(GitStatusSnapshot())
    val gitStatus: StateFlow<GitStatusSnapshot> = _gitStatus.asStateFlow()

    private var statusDebounceJob: Job? = null
    private var autoSaveJob: Job? = null
    private var searchJob: Job? = null
    private var terminalJob: Job? = null
    private var systemTerminalJob: Job? = null

    init {
        viewModelScope.launch {
            container.settingsRepository.sharedStorageUrisFlow.collect { uris ->
                container.sharedStorageResolver.updateLinkedSafUris(uris)
                refreshStorageStatus()
            }
        }
        viewModelScope.launch {
            container.credentialStore.load()
            container.termuxEnvironmentInitializer.ensureInitialized()
            val homePath = container.termuxHomeDir.canonicalPath
            val prefixPath = container.pkgManager.getPrefixPath()
            val currentSettings = container.settingsRepository.settingsFlow.first()
            container.commandEngine.getOrCreateSystemSession(
                fallbackRoot = container.termuxHomeDir,
                gitAuthorName = currentSettings.gitUserName,
                gitAuthorEmail = currentSettings.gitUserEmail
            )
            val starter = container.internalWorkspaceManager.ensureStarterProject(currentSettings.defaultWorkspaceSubdir)
            val savedActiveId = container.settingsRepository.activeProjectIdFlow.first()
            val allProjects = loadAllProjects(currentSettings.defaultWorkspaceSubdir)
            val chosen = allProjects.firstOrNull { it.id == savedActiveId } ?: starter
            switchProject(chosen, openDefaultFile = true)
            refreshStorageStatus()
            val initialWorkDir = container.workspaceBridge.getWorkingDirectory(chosen).canonicalPath
            _uiState.update {
                it.copy(
                    isInitializing = false,
                    projects = allProjects,
                    sidebarSystemMode = chosen.storageMode,
                    systemTerminalCwdPath = initialWorkDir,
                    systemTerminalLines = listOf(
                        TerminalEntry(
                            id = "termux_welcome",
                            text = "Welcome to JCode Bionic Shell (com.jcode.editor)\nHOME=$homePath\nPREFIX=$prefixPath\nType 'help', 'pkg list-installed', or 'jcode-setup-storage'. Missing native binaries return exit code 127.",
                            kind = TerminalLineKind.INFO
                        )
                    )
                )
            }
        }
    }

    fun refreshStorageStatus() {
        val status = container.sharedStorageResolver.getStoragePermissionStatus()
        _uiState.update {
            it.copy(
                allFilesAccessGranted = status.hasAllFilesAccess,
                linkedSafRootsCount = status.linkedSafCount,
                storageSymlinksCount = status.symlinksActiveCount
            )
        }
    }

    fun setSidebarSystemMode(mode: WorkspaceStorageMode) {
        _uiState.update { it.copy(sidebarSystemMode = mode) }
    }

    private suspend fun loadAllProjects(subdir: String): List<ProjectWorkspace> {
        val hiddenIds = container.settingsRepository.hiddenProjectIdsFlow.first()
        val internal = container.internalWorkspaceManager.listProjects(subdir).map { proj ->
            val dir = File(proj.rootPathOrUri)
            proj.copy(
                displayPath = proj.rootPathOrUri,
                isGitRepo = container.jgitEngine.findGitRepoRoot(dir) != null || proj.isGitRepo
            )
        }
        val seenPaths = internal.mapNotNull { runCatching { File(it.rootPathOrUri).canonicalPath }.getOrNull() }.toMutableSet()
        val customPaths = container.settingsRepository.customProjectPathsFlow.first()
        val extRootParent = runCatching {
            if (container.internalWorkspaceManager.isExternalAppDataAvailable()) {
                container.internalWorkspaceManager.getWorkspacesRoot(subdir, WorkspaceStorageMode.EXTERNAL_APP_DATA).parentFile?.canonicalPath
            } else null
        }.getOrNull()
        val customProjects = customPaths.mapNotNull { rawPath ->
            val dir = File(rawPath)
            val canon = runCatching { dir.canonicalPath }.getOrNull() ?: return@mapNotNull null
            if (!dir.isDirectory || canon in seenPaths) return@mapNotNull null
            seenPaths += canon
            val mode = if (!extRootParent.isNullOrBlank() && canon.startsWith(extRootParent + File.separator)) {
                WorkspaceStorageMode.EXTERNAL_APP_DATA
            } else {
                WorkspaceStorageMode.INTERNAL
            }
            ProjectWorkspace(
                id = dir.absolutePath,
                name = dir.name,
                rootPathOrUri = dir.absolutePath,
                isExternalSaf = false,
                isGitRepo = container.jgitEngine.findGitRepoRoot(dir) != null,
                lastOpenedMillis = dir.lastModified(),
                storageMode = mode,
                displayPath = dir.absolutePath
            )
        }
        val safUris = container.settingsRepository.safWorkspaceUrisFlow.first()
        val safProjects = safUris.mapNotNull { uriStr ->
            val uri = Uri.parse(uriStr)
            if (container.safWorkspaceManager.hasPersistedPermission(uri)) {
                container.safWorkspaceManager.getWorkspaceForTreeUri(uri)?.let { base ->
                    base.copy(
                        isGitRepo = base.isGitRepo || container.workspaceBridge.hasGitRepoInBridge(uriStr),
                        displayPath = container.workspaceBridge.formatSafDisplayPath(uri, base.name)
                    )
                }
            } else {
                null
            }
        }
        return (internal + customProjects + safProjects).filterNot { it.id in hiddenIds }
    }

    fun refreshProjects() {
        viewModelScope.launch {
            val subdir = settings.value.defaultWorkspaceSubdir
            val list = loadAllProjects(subdir)
            _uiState.update { it.copy(projects = list) }
        }
    }

    fun getStorageDisplayPath(mode: WorkspaceStorageMode): String {
        val subdir = settings.value.defaultWorkspaceSubdir
        return container.internalWorkspaceManager.getDisplayPath(subdir, mode)
    }

    fun isExternalAppDataAvailable(): Boolean =
        container.internalWorkspaceManager.isExternalAppDataAvailable()

    fun switchWorkspaceStorageMode(mode: WorkspaceStorageMode) {
        if (mode == WorkspaceStorageMode.EXTERNAL_SAF) return
        viewModelScope.launch {
            val subdir = settings.value.defaultWorkspaceSubdir
            if (mode == WorkspaceStorageMode.EXTERNAL_APP_DATA && !container.internalWorkspaceManager.isExternalAppDataAvailable()) {
                postError("External Android/data storage is unavailable on this device.")
                return@launch
            }
            container.settingsRepository.updateSettings { it.copy(workspaceStorageMode = mode) }
            val existing = container.internalWorkspaceManager.listProjects(subdir, mode)
            val target = existing.firstOrNull()
                ?: container.internalWorkspaceManager.ensureStarterProject(subdir, mode)
            refreshProjects()
            switchProject(target, openDefaultFile = true)
            postStatus(
                if (mode == WorkspaceStorageMode.EXTERNAL_APP_DATA) {
                    "Switched to Android/data workspace: ${target.name}"
                } else {
                    "Switched to internal workspace: ${target.name}"
                }
            )
        }
    }

    fun switchProject(project: ProjectWorkspace, openDefaultFile: Boolean = true) {
        viewModelScope.launch {
            container.settingsRepository.unhideProjectId(project.id)
            container.settingsRepository.setActiveProjectId(project.id)
            container.settingsRepository.updateSettings { it.copy(workspaceStorageMode = project.storageMode) }
            val resolvedProject = project.copy(
                displayPath = container.workspaceBridge.getDisplayPath(project),
                isGitRepo = if (project.isExternalSaf) {
                    project.isGitRepo || container.workspaceBridge.hasGitRepoInBridge(project.rootPathOrUri)
                } else {
                    container.jgitEngine.findGitRepoRoot(File(project.rootPathOrUri)) != null
                }
            )
            val workDir = container.workspaceBridge.getWorkingDirectory(resolvedProject)
            _uiState.update {
                it.copy(
                    activeProject = resolvedProject,
                    expandedFolders = setOf(resolvedProject.rootPathOrUri),
                    folderChildren = emptyMap(),
                    openTabs = emptyList(),
                    activeTabId = null,
                    multiSelectPaths = emptySet(),
                    isMultiSelectMode = false,
                    terminalCwdPath = workDir.absolutePath,
                    previewEntryFilePath = null
                )
            }
            if (resolvedProject.isExternalSaf) {
                container.workspaceBridge.syncSafToBridge(resolvedProject)
            }
            loadFolderChildren(resolvedProject.rootPathOrUri, 0)
            refreshGitStatusDebounced(immediate = true)
            refreshProjects()

            if (openDefaultFile) {
                val rootChildren = if (resolvedProject.isExternalSaf) {
                    container.safWorkspaceManager.listChildren(resolvedProject.rootPathOrUri)
                } else {
                    container.internalWorkspaceManager.listChildren(resolvedProject.rootPathOrUri, resolvedProject.rootPathOrUri)
                }
                val entry = rootChildren.firstOrNull { !it.isDirectory && it.name.equals("index.html", true) }
                    ?: rootChildren.firstOrNull { !it.isDirectory }
                if (entry != null) {
                    openFileNode(entry)
                }
            }
        }
    }

    fun createProject(
        name: String,
        template: InternalWorkspaceManager.ProjectTemplate,
        mode: WorkspaceStorageMode = settings.value.workspaceStorageMode.let {
            if (it == WorkspaceStorageMode.EXTERNAL_SAF) WorkspaceStorageMode.INTERNAL else it
        }
    ) {
        viewModelScope.launch {
            val subdir = settings.value.defaultWorkspaceSubdir
            container.internalWorkspaceManager.createProject(name, template, subdir, mode)
                .onSuccess { workspace ->
                    container.settingsRepository.unhideProjectId(workspace.id)
                    refreshProjects()
                    switchProject(workspace, openDefaultFile = true)
                    postStatus("Created project '${workspace.name}'.")
                }
                .onFailure { err -> postError(err.message ?: "Unable to create project.") }
        }
    }

    fun attachSafWorkspace(treeUri: Uri) {
        viewModelScope.launch {
            container.safWorkspaceManager.takePersistablePermission(treeUri)
            val uriStr = treeUri.toString()
            container.settingsRepository.addSafWorkspaceUri(uriStr)
            container.settingsRepository.unhideProjectId(uriStr)
            val workspace = container.safWorkspaceManager.getWorkspaceForTreeUri(treeUri)
            if (workspace != null) {
                val bridged = workspace.copy(
                    isGitRepo = container.workspaceBridge.hasGitRepoInBridge(uriStr),
                    displayPath = container.workspaceBridge.formatSafDisplayPath(treeUri, workspace.name)
                )
                refreshProjects()
                switchProject(bridged, openDefaultFile = true)
                postStatus("Opened external folder '${bridged.name}' (${bridged.displayPath}).")
            } else {
                postError("Unable to read selected folder.")
            }
        }
    }

    fun renameProject(project: ProjectWorkspace, newName: String) {
        viewModelScope.launch {
            val subdir = settings.value.defaultWorkspaceSubdir
            container.workspaceBridge.renameProject(project, newName, subdir)
                .onSuccess { updated ->
                    refreshProjects()
                    if (_uiState.value.activeProject?.id == project.id) {
                        switchProject(updated, openDefaultFile = false)
                    }
                    postStatus("Renamed project to '${updated.name}'.")
                }
                .onFailure { err -> postError(err.message ?: "Unable to rename project.") }
        }
    }

    fun relocateProject(
        project: ProjectWorkspace,
        targetMode: WorkspaceStorageMode,
        safTreeUri: Uri? = null,
        createSafSubfolder: Boolean = true
    ) {
        viewModelScope.launch {
            val subdir = settings.value.defaultWorkspaceSubdir
            container.workspaceBridge.relocateProject(project, targetMode, subdir, safTreeUri, createSafSubfolder)
                .onSuccess { relocated ->
                    refreshProjects()
                    switchProject(relocated, openDefaultFile = true)
                    postStatus("Moved '${relocated.name}' to ${container.workspaceBridge.getDisplayPath(relocated)}.")
                }
                .onFailure { err -> postError(err.message ?: "Unable to move project.") }
        }
    }

    fun removeProjectFromList(project: ProjectWorkspace) {
        viewModelScope.launch {
            container.workspaceBridge.removeFromListOnly(project)
                .onSuccess {
                    val remaining = loadAllProjects(settings.value.defaultWorkspaceSubdir)
                    _uiState.update { it.copy(projects = remaining) }
                    if (_uiState.value.activeProject?.id == project.id) {
                        val fallback = remaining.firstOrNull()
                            ?: container.internalWorkspaceManager.ensureStarterProject(settings.value.defaultWorkspaceSubdir)
                        switchProject(fallback, openDefaultFile = true)
                    }
                    postStatus("Removed '${project.name}' from recent list (files preserved on disk).")
                }
                .onFailure { err -> postError(err.message ?: "Unable to remove project from list.") }
        }
    }

    fun deleteProjectPermanently(project: ProjectWorkspace) {
        viewModelScope.launch {
            val subdir = settings.value.defaultWorkspaceSubdir
            container.workspaceBridge.deleteProjectPermanently(project, subdir)
                .onSuccess {
                    val remaining = loadAllProjects(subdir)
                    _uiState.update { it.copy(projects = remaining) }
                    if (_uiState.value.activeProject?.id == project.id) {
                        val fallback = remaining.firstOrNull()
                            ?: container.internalWorkspaceManager.ensureStarterProject(subdir)
                        switchProject(fallback, openDefaultFile = true)
                    }
                    postStatus("Permanently deleted '${project.name}' and its files.")
                }
                .onFailure { err -> postError(err.message ?: "Unable to permanently delete project.") }
        }
    }

    fun syncActiveBridgeToSafIfNeeded() {
        val project = _uiState.value.activeProject ?: return
        if (!project.isExternalSaf) return
        viewModelScope.launch {
            container.workspaceBridge.syncBridgeToSaf(project)
            refreshExplorerTree()
            refreshGitStatusDebounced(immediate = true)
        }
    }

    fun importActiveSafToInternal() {
        val project = _uiState.value.activeProject ?: return
        if (!project.isExternalSaf) return
        viewModelScope.launch {
            val subdir = settings.value.defaultWorkspaceSubdir
            val destRoot = container.internalWorkspaceManager.getWorkspacesRoot(subdir)
            val safeName = project.name.replace(Regex("[^A-Za-z0-9._-]"), "_")
            val destDir = File(destRoot, "${safeName}_git")
            container.safWorkspaceManager.importSafTreeToInternal(Uri.parse(project.rootPathOrUri), destDir)
                .onSuccess { count ->
                    val internalProject = ProjectWorkspace(
                        id = destDir.absolutePath,
                        name = destDir.name,
                        rootPathOrUri = destDir.absolutePath,
                        isExternalSaf = false,
                        isGitRepo = File(destDir, ".git").exists()
                    )
                    refreshProjects()
                    switchProject(internalProject, openDefaultFile = true)
                    postStatus("Imported $count file(s) into internal workspace for full Git support.")
                }
                .onFailure { err -> postError(err.message ?: "Failed to import SAF folder.") }
        }
    }

    fun toggleFolder(node: FileNode) {
        if (!node.isDirectory) return
        val currentlyExpanded = node.pathOrUri in _uiState.value.expandedFolders
        if (currentlyExpanded) {
            _uiState.update { it.copy(expandedFolders = it.expandedFolders - node.pathOrUri) }
        } else {
            _uiState.update { it.copy(expandedFolders = it.expandedFolders + node.pathOrUri) }
            loadFolderChildren(node.pathOrUri, node.depth + 1)
        }
    }

    fun refreshExplorerTree() {
        val project = _uiState.value.activeProject ?: return
        _uiState.value.expandedFolders.forEachIndexed { _, path ->
            loadFolderChildren(path, if (path == project.rootPathOrUri) 0 else 1)
        }
    }

    private fun loadFolderChildren(folderPathOrUri: String, depth: Int) {
        val project = _uiState.value.activeProject ?: return
        viewModelScope.launch {
            val children = if (project.isExternalSaf) {
                container.safWorkspaceManager.listChildren(folderPathOrUri, depth)
            } else {
                container.internalWorkspaceManager.listChildren(project.rootPathOrUri, folderPathOrUri, depth)
            }
            _uiState.update { state ->
                state.copy(folderChildren = state.folderChildren + (folderPathOrUri to children))
            }
        }
    }

    fun updateFileSearch(query: String) {
        _uiState.update { it.copy(fileSearchQuery = query) }
        searchJob?.cancel()
        val project = _uiState.value.activeProject ?: return
        if (query.isBlank()) {
            _uiState.update { it.copy(fileSearchResults = emptyList()) }
            return
        }
        searchJob = viewModelScope.launch {
            delay(180)
            val results = if (project.isExternalSaf) {
                _uiState.value.folderChildren.values.flatten()
                    .filter { it.name.contains(query, ignoreCase = true) }
            } else {
                container.internalWorkspaceManager.searchFiles(project.rootPathOrUri, query)
            }
            _uiState.update { it.copy(fileSearchResults = results) }
        }
    }

    fun createFile(parentDirPathOrUri: String, fileName: String) {
        val project = _uiState.value.activeProject ?: return
        viewModelScope.launch {
            val res = if (project.isExternalSaf) {
                container.safWorkspaceManager.createFile(parentDirPathOrUri, fileName)
            } else {
                container.internalWorkspaceManager.createFile(project.rootPathOrUri, parentDirPathOrUri, fileName)
            }
            res.onSuccess { created ->
                if (project.isExternalSaf) {
                    container.workspaceBridge.syncSafToBridge(project, forceCheck = true)
                }
                loadFolderChildren(parentDirPathOrUri, 0)
                refreshGitStatusDebounced()
                openFileNode(created)
            }.onFailure { postError(it.message ?: "Could not create file.") }
        }
    }

    fun createFolder(parentDirPathOrUri: String, folderName: String) {
        val project = _uiState.value.activeProject ?: return
        viewModelScope.launch {
            val res = if (project.isExternalSaf) {
                container.safWorkspaceManager.createFolder(parentDirPathOrUri, folderName)
            } else {
                container.internalWorkspaceManager.createFolder(project.rootPathOrUri, parentDirPathOrUri, folderName)
            }
            res.onSuccess { created ->
                if (project.isExternalSaf) {
                    container.workspaceBridge.syncSafToBridge(project, forceCheck = true)
                }
                _uiState.update { it.copy(expandedFolders = it.expandedFolders + created.pathOrUri) }
                loadFolderChildren(parentDirPathOrUri, 0)
            }.onFailure { postError(it.message ?: "Could not create folder.") }
        }
    }

    fun renameNode(node: FileNode, newName: String) {
        val project = _uiState.value.activeProject ?: return
        viewModelScope.launch {
            val res = if (project.isExternalSaf) {
                container.safWorkspaceManager.rename(node.pathOrUri, newName)
            } else {
                container.internalWorkspaceManager.rename(project.rootPathOrUri, node.pathOrUri, newName)
            }
            res.onSuccess { renamed ->
                if (project.isExternalSaf) {
                    container.workspaceBridge.syncSafToBridge(project, forceCheck = true)
                }
                _uiState.update { state ->
                    val updatedTabs = state.openTabs.map { tab ->
                        if (tab.pathOrUri == node.pathOrUri) {
                            tab.copy(
                                fileName = renamed.name,
                                pathOrUri = renamed.pathOrUri,
                                languageId = CodeLanguage.fromFileName(renamed.name).id
                            )
                        } else tab
                    }
                    state.copy(openTabs = updatedTabs)
                }
                refreshExplorerTree()
                refreshGitStatusDebounced()
                postStatus("Renamed to '${renamed.name}'.")
            }.onFailure { postError(it.message ?: "Rename failed.") }
        }
    }

    fun deleteNodes(nodes: List<FileNode>) {
        val project = _uiState.value.activeProject ?: return
        viewModelScope.launch {
            var failures = 0
            nodes.forEach { node ->
                val res = if (project.isExternalSaf) {
                    container.safWorkspaceManager.delete(node.pathOrUri)
                } else {
                    container.internalWorkspaceManager.delete(project.rootPathOrUri, node.pathOrUri)
                }
                if (res.isFailure) {
                    failures++
                } else {
                    _uiState.update { state ->
                        val remaining = state.openTabs.filterNot { it.pathOrUri == node.pathOrUri }
                        val nextActive = if (state.activeTabId != null && remaining.none { it.tabId == state.activeTabId }) {
                            remaining.lastOrNull()?.tabId
                        } else state.activeTabId
                        state.copy(openTabs = remaining, activeTabId = nextActive)
                    }
                }
            }
            if (project.isExternalSaf) {
                container.workspaceBridge.syncSafToBridge(project, forceCheck = true)
            }
            _uiState.update { it.copy(multiSelectPaths = emptySet(), isMultiSelectMode = false) }
            refreshExplorerTree()
            refreshGitStatusDebounced()
            if (failures > 0) postError("$failures item(s) could not be deleted.")
        }
    }

    fun setClipboard(node: FileNode, isMove: Boolean) {
        _uiState.update {
            it.copy(clipboardOp = ClipboardFileOp(node, isMove))
        }
        postStatus("${if (isMove) "Cut" else "Copied"} '${node.name}'. Select destination folder to paste.")
    }

    fun pasteInto(destDirPath: String) {
        val project = _uiState.value.activeProject ?: return
        val op = _uiState.value.clipboardOp ?: return
        if (project.isExternalSaf) {
            postError("Paste across external SAF folders is unsupported; import folder to internal workspace.")
            return
        }
        viewModelScope.launch {
            val res = if (op.isMove) {
                container.internalWorkspaceManager.moveTo(project.rootPathOrUri, op.sourceNode.pathOrUri, destDirPath)
            } else {
                container.internalWorkspaceManager.copyTo(project.rootPathOrUri, op.sourceNode.pathOrUri, destDirPath)
            }
            res.onSuccess {
                if (op.isMove) _uiState.update { it.copy(clipboardOp = null) }
                refreshExplorerTree()
                refreshGitStatusDebounced()
                postStatus("${if (op.isMove) "Moved" else "Copied"} '${op.sourceNode.name}'.")
            }.onFailure { postError(it.message ?: "Paste failed.") }
        }
    }

    fun toggleMultiSelectMode(initialNode: FileNode? = null) {
        _uiState.update { state ->
            val nextMode = !state.isMultiSelectMode
            val nextSet = if (nextMode && initialNode != null) setOf(initialNode.pathOrUri) else emptySet()
            state.copy(isMultiSelectMode = nextMode, multiSelectPaths = nextSet)
        }
    }

    fun toggleNodeSelection(pathOrUri: String) {
        _uiState.update { state ->
            val next = if (pathOrUri in state.multiSelectPaths) {
                state.multiSelectPaths - pathOrUri
            } else {
                state.multiSelectPaths + pathOrUri
            }
            state.copy(multiSelectPaths = next)
        }
    }

    fun openFileByPath(pathOrUri: String) {
        val project = _uiState.value.activeProject ?: return
        val name = if (project.isExternalSaf) {
            Uri.parse(pathOrUri).lastPathSegment?.substringAfterLast('/') ?: "file"
        } else {
            File(pathOrUri).name
        }
        openFileNode(FileNode(name = name, pathOrUri = pathOrUri, isDirectory = false, isExternalSaf = project.isExternalSaf))
    }

    fun openRelativeFile(relativePath: String) {
        val project = _uiState.value.activeProject ?: return
        val cleanRel = relativePath.trimStart('/')
        if (cleanRel.isBlank()) return
        if (project.isExternalSaf) {
            viewModelScope.launch {
                val doc = container.safWorkspaceManager.findDocumentByRelativePath(project.rootPathOrUri, cleanRel)
                if (doc != null && doc.isFile) {
                    openFileNode(
                        FileNode(
                            name = doc.name ?: cleanRel.substringAfterLast('/'),
                            pathOrUri = doc.uri.toString(),
                            isDirectory = false,
                            isExternalSaf = true
                        )
                    )
                } else {
                    postError("File '$cleanRel' is not available in external SAF folder.")
                }
            }
        } else {
            openFileByPath(File(project.rootPathOrUri, cleanRel).absolutePath)
        }
    }

    fun openFileNode(node: FileNode) {
        if (node.isDirectory) {
            toggleFolder(node)
            return
        }
        val existing = _uiState.value.openTabs.firstOrNull { it.pathOrUri == node.pathOrUri }
        if (existing != null) {
            _uiState.update { it.copy(activeTabId = existing.tabId) }
            return
        }
        val project = _uiState.value.activeProject ?: return
        viewModelScope.launch {
            val contentRes = if (node.isExternalSaf || project.isExternalSaf) {
                container.safWorkspaceManager.readFileText(node.pathOrUri)
            } else if (isTermuxSystemPath(node.pathOrUri)) {
                runCatching { File(node.pathOrUri).readText(Charsets.UTF_8) }
            } else {
                container.internalWorkspaceManager.readFileText(project.rootPathOrUri, node.pathOrUri)
            }
            contentRes.onSuccess { text ->
                val rel = if (project.isExternalSaf || isTermuxSystemPath(node.pathOrUri)) node.name else {
                    container.internalWorkspaceManager.relativePath(project.rootPathOrUri, node.pathOrUri)
                }
                val tab = EditorTab(
                    tabId = UUID.randomUUID().toString(),
                    fileName = node.name,
                    pathOrUri = node.pathOrUri,
                    relativePath = rel,
                    languageId = CodeLanguage.fromFileName(node.name).id,
                    content = text,
                    savedContent = text,
                    isExternalSaf = project.isExternalSaf
                )
                _uiState.update { state ->
                    state.copy(
                        openTabs = state.openTabs + tab,
                        activeTabId = tab.tabId
                    )
                }
                container.settingsRepository.addRecentFile(node.pathOrUri)
                container.lspManager.mapCodeLanguageToServerId(CodeLanguage.fromFileName(node.name))?.let { srvId ->
                    val cfg = lspConfigs.value.firstOrNull { it.languageId == srvId }
                    if (cfg?.isEnabled == true) {
                        container.lspManager.ensureSessionReady(project.id, srvId)
                    }
                }
            }.onFailure { err ->
                postError(err.message ?: "Unable to open '${node.name}'.")
            }
        }
    }

    fun selectTab(tabId: String) {
        _uiState.update { it.copy(activeTabId = tabId) }
    }

    fun closeTab(tabId: String) {
        _uiState.update { state ->
            val remaining = state.openTabs.filterNot { it.tabId == tabId }
            val nextActive = if (state.activeTabId == tabId) {
                remaining.lastOrNull()?.tabId
            } else {
                state.activeTabId
            }
            state.copy(openTabs = remaining, activeTabId = nextActive)
        }
    }

    fun reloadOpenFileIfPresent(relativePathOrFullPath: String) {
        val project = _uiState.value.activeProject ?: return
        if (project.isExternalSaf) return
        val fullPath = if (relativePathOrFullPath.startsWith(project.rootPathOrUri)) {
            relativePathOrFullPath
        } else {
            File(project.rootPathOrUri, relativePathOrFullPath).absolutePath
        }
        val tab = _uiState.value.openTabs.firstOrNull { it.pathOrUri == fullPath } ?: return
        viewModelScope.launch {
            container.internalWorkspaceManager.readFileText(project.rootPathOrUri, fullPath)
                .onSuccess { freshText ->
                    _uiState.update { state ->
                        state.copy(
                            openTabs = state.openTabs.map {
                                if (it.tabId == tab.tabId) {
                                    it.copy(
                                        content = freshText,
                                        savedContent = freshText,
                                        reloadRevision = it.reloadRevision + 1
                                    )
                                } else it
                            }
                        )
                    }
                }
        }
    }

    fun onEditorContentChanged(tabId: String, content: String, line: Int, col: Int) {
        _uiState.update { state ->
            state.copy(
                openTabs = state.openTabs.map { tab ->
                    if (tab.tabId == tabId) {
                        tab.copy(content = content, cursorLine = line, cursorColumn = col)
                    } else tab
                }
            )
        }
        if (settings.value.autoSaveEnabled) {
            autoSaveJob?.cancel()
            autoSaveJob = viewModelScope.launch {
                delay(900)
                saveTab(tabId, silent = true)
            }
        }
    }

    fun onEditorCursorChanged(tabId: String, line: Int, col: Int, selLength: Int) {
        _uiState.update { state ->
            state.copy(
                openTabs = state.openTabs.map { tab ->
                    if (tab.tabId == tabId) {
                        tab.copy(cursorLine = line, cursorColumn = col, selectionLength = selLength)
                    } else tab
                }
            )
        }
    }

    fun saveActiveTab() {
        val activeId = _uiState.value.activeTabId ?: return
        saveTab(activeId, silent = false)
    }

    fun saveTab(tabId: String, silent: Boolean = false) {
        val project = _uiState.value.activeProject ?: return
        val tab = _uiState.value.openTabs.firstOrNull { it.tabId == tabId } ?: return
        viewModelScope.launch {
            val res = if (tab.isExternalSaf || project.isExternalSaf) {
                container.safWorkspaceManager.writeFileText(tab.pathOrUri, tab.content)
            } else if (isTermuxSystemPath(tab.pathOrUri)) {
                runCatching {
                    val f = File(tab.pathOrUri)
                    f.parentFile?.mkdirs()
                    f.writeText(tab.content, Charsets.UTF_8)
                }
            } else {
                container.internalWorkspaceManager.writeFileText(project.rootPathOrUri, tab.pathOrUri, tab.content)
            }
            res.onSuccess {
                _uiState.update { state ->
                    state.copy(
                        openTabs = state.openTabs.map {
                            if (it.tabId == tabId) it.copy(savedContent = tab.content) else it
                        }
                    )
                }
                if (project.isExternalSaf) {
                    container.workspaceBridge.syncSafToBridge(project, forceCheck = true)
                }
                refreshExplorerTree()
                refreshGitStatusDebounced()
                if (!silent) postStatus("Saved ${tab.fileName}.")
            }.onFailure { err ->
                postError(err.message ?: "Failed to save '${tab.fileName}'.")
            }
        }
    }

    fun toggleFindBar() {
        _uiState.update { it.copy(findBarOpen = !it.findBarOpen) }
    }

    fun updateFindParams(query: String, replace: String, caseSensitive: Boolean) {
        _uiState.update {
            it.copy(findQuery = query, replaceQuery = replace, findCaseSensitive = caseSensitive)
        }
    }

    fun toggleBottomPanel(tab: BottomPanelTab? = null) {
        val currentState = _uiState.value
        val nextOpen: Boolean
        val nextTab: BottomPanelTab
        if (tab == null) {
            nextOpen = !currentState.isBottomPanelOpen
            nextTab = currentState.activeBottomTab
        } else if (currentState.isBottomPanelOpen && currentState.activeBottomTab == tab) {
            nextOpen = false
            nextTab = tab
        } else {
            nextOpen = true
            nextTab = tab
        }
        val activeProjCwd = currentState.terminalCwdPath.ifBlank {
            currentState.activeProject?.let { container.workspaceBridge.getWorkingDirectory(it).absolutePath }.orEmpty()
        }
        if (nextOpen) {
            container.terminalSessionManager.onOpenVisible(TerminalSessionKind.BOTTOM_PROJECT, activeProjCwd)
        } else {
            container.terminalSessionManager.onMinimize(TerminalSessionKind.BOTTOM_PROJECT)
        }
        _uiState.update { state ->
            // Never keep Top Terminal and Bottom Terminal open simultaneously:
            // auto-minimize Top Terminal while preserving its live session & TERMINAL ON indicator.
            val shouldMinimizeTop = nextOpen && state.isSystemTerminalOpen
            state.copy(
                isBottomPanelOpen = nextOpen,
                activeBottomTab = nextTab,
                isSystemTerminalOpen = if (shouldMinimizeTop) false else state.isSystemTerminalOpen,
                isSystemTerminalMinimized = if (shouldMinimizeTop) true else state.isSystemTerminalMinimized,
                hasActiveSystemTerminalSession = if (shouldMinimizeTop) true else state.hasActiveSystemTerminalSession
            )
        }
    }

    fun updateBottomPanelHeight(heightDp: Float) {
        _uiState.update { it.copy(bottomPanelHeightDp = heightDp.coerceIn(140f, 680f)) }
    }

    fun toggleTerminalLineSelection(lineId: String) {
        _uiState.update { state ->
            val next = if (lineId in state.selectedTerminalLineIds) {
                state.selectedTerminalLineIds - lineId
            } else {
                state.selectedTerminalLineIds + lineId
            }
            state.copy(selectedTerminalLineIds = next)
        }
    }

    fun selectAllTerminalLines() {
        _uiState.update { state ->
            state.copy(selectedTerminalLineIds = state.terminalLines.map { it.id }.toSet())
        }
    }

    fun clearTerminalLineSelection() {
        _uiState.update { it.copy(selectedTerminalLineIds = emptySet()) }
    }

    fun getSelectedTerminalText(): String {
        val state = _uiState.value
        val selected = state.selectedTerminalLineIds
        return state.terminalLines.filter { it.id in selected }.joinToString("\n") { it.text }
    }

    fun getAllTerminalText(): String =
        _uiState.value.terminalLines.joinToString("\n") { it.text }

    fun interruptTerminal() {
        val project = _uiState.value.activeProject ?: return
        val rootDir = container.workspaceBridge.getWorkingDirectory(project)
        terminalJob?.cancel()
        container.commandEngine.interruptProjectSession(rootDir)
        _uiState.update { state ->
            state.copy(
                terminalLines = (state.terminalLines + TerminalEntry(
                    id = UUID.randomUUID().toString(),
                    text = "$ ^C",
                    kind = TerminalLineKind.INFO
                )).takeLast(300),
                isTerminalRunning = false
            )
        }
    }

    fun sendProjectTerminalEof() {
        val project = _uiState.value.activeProject ?: return
        val rootDir = container.workspaceBridge.getWorkingDirectory(project)
        if (container.commandEngine.isProjectSessionRunning(rootDir)) {
            container.commandEngine.sendProjectInteractiveEof(rootDir)
            appendTerminalEntry(TerminalEntry(UUID.randomUUID().toString(), "$ ^D (EOF)", TerminalLineKind.INFO))
        } else {
            appendTerminalEntry(TerminalEntry(UUID.randomUUID().toString(), "$ ^D", TerminalLineKind.INFO))
            container.terminalSessionManager.onClose(TerminalSessionKind.BOTTOM_PROJECT, rootDir.canonicalPath)
            _uiState.update { it.copy(isBottomPanelOpen = false, isTerminalRunning = false) }
        }
    }

    fun completeTerminalTab(currentInput: String): TabCompletionResult {
        val project = _uiState.value.activeProject ?: return TabCompletionResult(currentInput)
        val rootDir = container.workspaceBridge.getWorkingDirectory(project)
        val rawCwd = _uiState.value.terminalCwdPath.takeIf { it.isNotBlank() }?.let { File(it) }
        val cwd = if (rawCwd != null && rawCwd.canonicalPath.startsWith(rootDir.canonicalPath)) rawCwd else rootDir
        return container.commandEngine.completeProjectTab(rootDir, cwd, currentInput)
    }

    fun executeTerminalCommand(commandLine: String) {
        val project = _uiState.value.activeProject ?: return
        val normalized = commandLine.replace("\r\n", "\n").trimStart('\n').trimEnd('\n')
        val rootDir = container.workspaceBridge.getWorkingDirectory(project)
        val displayRoot = container.workspaceBridge.getDisplayPath(project)
        val rawCwd = _uiState.value.terminalCwdPath.takeIf { it.isNotBlank() }?.let { File(it) }
        val cwd = if (rawCwd != null && rawCwd.canonicalPath.startsWith(rootDir.canonicalPath)) rawCwd else rootDir

        if (container.commandEngine.isProjectSessionRunning(rootDir)) {
            if (container.commandEngine.sendProjectInteractiveInput(rootDir, normalized)) {
                appendTerminalEntry(TerminalEntry(UUID.randomUUID().toString(), normalized, TerminalLineKind.INFO))
                return
            }
        }
        if (normalized.isEmpty()) {
            appendTerminalEntry(TerminalEntry(UUID.randomUUID().toString(), "$", TerminalLineKind.COMMAND))
            return
        }

        appendTerminalEntry(TerminalEntry(UUID.randomUUID().toString(), "$ $normalized", TerminalLineKind.COMMAND))
        container.terminalSessionManager.updateExecutionState(
            kind = TerminalSessionKind.BOTTOM_PROJECT,
            isRunning = true,
            cwdPath = cwd.absolutePath,
            incrementCommands = true
        )
        _uiState.update { state ->
            val nextHistory = if (normalized.isNotBlank() && state.terminalCommandHistory.lastOrNull() != normalized) {
                (state.terminalCommandHistory + normalized).takeLast(50)
            } else state.terminalCommandHistory
            state.copy(isTerminalRunning = true, terminalCommandHistory = nextHistory)
        }

        terminalJob = viewModelScope.launch {
            if (project.isExternalSaf) {
                container.workspaceBridge.syncSafToBridge(project)
            }
            val s = settings.value
            val currentLevel = linuxModuleState.value.activeTerminalLevel
            val out = container.commandEngine.executeWithLevel(
                commandLine = normalized,
                projectRoot = rootDir,
                currentDir = cwd,
                gitAuthorName = s.gitUserName,
                gitAuthorEmail = s.gitUserEmail,
                activeLevel = currentLevel,
                displayRootPath = displayRoot,
                workspaceId = project.id,
                scopeMode = TerminalScopeMode.PROJECT,
                workspacesSubdir = s.defaultWorkspaceSubdir
            )
            if (out.clearScreen) {
                _uiState.update {
                    it.copy(
                        terminalLines = emptyList(),
                        selectedTerminalLineIds = emptySet(),
                        isTerminalRunning = false
                    )
                }
                return@launch
            }
            if (project.isExternalSaf && out.filesModified) {
                container.workspaceBridge.syncBridgeToSaf(project)
            }
            val added = mutableListOf<TerminalEntry>()
            if (out.stdout.isNotBlank()) {
                added += TerminalEntry(UUID.randomUUID().toString(), out.stdout, TerminalLineKind.STDOUT)
            }
            if (out.stderr.isNotBlank()) {
                added += TerminalEntry(UUID.randomUUID().toString(), out.stderr, TerminalLineKind.STDERR)
            }
            val nextCwd = out.newWorkingDir?.absolutePath ?: cwd.absolutePath
            container.terminalSessionManager.updateExecutionState(
                kind = TerminalSessionKind.BOTTOM_PROJECT,
                isRunning = false,
                cwdPath = nextCwd
            )
            _uiState.update { state ->
                state.copy(
                    terminalLines = (state.terminalLines + added).takeLast(300),
                    terminalCwdPath = nextCwd,
                    isTerminalRunning = false
                )
            }
            out.openEditorFilePath?.let { pathToOpen ->
                if (!project.isExternalSaf) openFileByPath(pathToOpen)
            }
            refreshExplorerTree()
            if (out.gitModified || out.filesModified) {
                refreshGitStatusDebounced(immediate = true)
            }
        }
    }

    private fun appendTerminalEntry(entry: TerminalEntry) {
        _uiState.update { it.copy(terminalLines = (it.terminalLines + entry).takeLast(300)) }
    }

    // ===== Termux System Terminal Overlay =====

    fun openSystemTerminal() {
        val currentState = _uiState.value
        val startFreshFullscreen = !currentState.hasActiveSystemTerminalSession
        val cwd = if (startFreshFullscreen) {
            currentState.activeProject?.let {
                runCatching { container.workspaceBridge.getWorkingDirectory(it).canonicalPath }.getOrNull()
            } ?: container.termuxHomeDir.apply { mkdirs() }.canonicalPath
        } else {
            currentState.systemTerminalCwdPath.ifBlank {
                container.termuxHomeDir.apply { mkdirs() }.canonicalPath
            }
        }
        if (startFreshFullscreen) {
            container.commandEngine.getOrCreateSystemSession(container.termuxHomeDir).updateCwd(cwd)
        }
        container.terminalSessionManager.onOpenVisible(TerminalSessionKind.TOP_SYSTEM, cwd)
        _uiState.update { state ->
            state.copy(
                isSystemTerminalOpen = true,
                isSystemTerminalMinimized = false,
                hasActiveSystemTerminalSession = true,
                systemTerminalWindowMode = if (startFreshFullscreen) SystemTerminalWindowMode.FULLSCREEN else state.systemTerminalWindowMode,
                systemTerminalCwdPath = cwd,
                // Mutual exclusion: opening Top Terminal closes Bottom Panel without killing bottom session
                isBottomPanelOpen = false
            )
        }
    }

    fun minimizeSystemTerminal() {
        container.terminalSessionManager.onMinimize(TerminalSessionKind.TOP_SYSTEM)
        _uiState.update { state ->
            if (!state.hasActiveSystemTerminalSession && !state.isSystemTerminalOpen) state
            else state.copy(
                isSystemTerminalOpen = false,
                isSystemTerminalMinimized = true,
                hasActiveSystemTerminalSession = true
            )
        }
    }

    fun closeSystemTerminal() {
        systemTerminalJob?.cancel()
        container.commandEngine.closeSystemSession()
        val homePath = container.termuxHomeDir.apply { mkdirs() }.canonicalPath
        val prefixPath = container.pkgManager.getPrefixPath()
        val resetCwd = _uiState.value.activeProject?.let {
            runCatching { container.workspaceBridge.getWorkingDirectory(it).canonicalPath }.getOrNull()
        } ?: homePath
        container.terminalSessionManager.onClose(TerminalSessionKind.TOP_SYSTEM, resetCwd)
        _uiState.update {
            it.copy(
                isSystemTerminalOpen = false,
                isSystemTerminalMinimized = false,
                hasActiveSystemTerminalSession = false,
                isSystemTerminalRunning = false,
                systemTerminalCwdPath = resetCwd,
                systemTerminalWindowMode = SystemTerminalWindowMode.FULLSCREEN,
                selectedSystemTerminalLineIds = emptySet(),
                systemTerminalLines = listOf(
                    TerminalEntry(
                        id = "termux_welcome",
                        text = "Welcome to JCode Bionic Shell (com.jcode.editor)\nHOME=$homePath\nPREFIX=$prefixPath\nType 'help', 'pkg list-installed', or 'jcode-setup-storage'. Missing native binaries return exit code 127.",
                        kind = TerminalLineKind.INFO
                    )
                )
            )
        }
    }

    fun toggleSystemTerminalWindowMode() {
        _uiState.update { state ->
            val next = if (state.systemTerminalWindowMode == SystemTerminalWindowMode.HALF_SCREEN) {
                SystemTerminalWindowMode.FULLSCREEN
            } else {
                SystemTerminalWindowMode.HALF_SCREEN
            }
            state.copy(systemTerminalWindowMode = next)
        }
    }

    fun toggleSystemTerminalLineSelection(lineId: String) {
        _uiState.update { state ->
            val next = if (lineId in state.selectedSystemTerminalLineIds) {
                state.selectedSystemTerminalLineIds - lineId
            } else {
                state.selectedSystemTerminalLineIds + lineId
            }
            state.copy(selectedSystemTerminalLineIds = next)
        }
    }

    fun selectAllSystemTerminalLines() {
        _uiState.update { state ->
            state.copy(selectedSystemTerminalLineIds = state.systemTerminalLines.map { it.id }.toSet())
        }
    }

    fun clearSystemTerminalLineSelection() {
        _uiState.update { it.copy(selectedSystemTerminalLineIds = emptySet()) }
    }

    fun getSelectedSystemTerminalText(): String {
        val state = _uiState.value
        val selected = state.selectedSystemTerminalLineIds
        return state.systemTerminalLines.filter { it.id in selected }.joinToString("\n") { it.text }
    }

    fun getAllSystemTerminalText(): String =
        _uiState.value.systemTerminalLines.joinToString("\n") { it.text }

    fun interruptSystemTerminal() {
        systemTerminalJob?.cancel()
        container.commandEngine.interruptSystemSession()
        val homeDir = container.termuxHomeDir
        val cwdPath = _uiState.value.systemTerminalCwdPath.ifBlank { homeDir.canonicalPath }
        val promptPath = formatTermuxPromptPath(cwdPath, homeDir, container.pkgManager.getPrefixDir())
        _uiState.update { state ->
            state.copy(
                systemTerminalLines = (state.systemTerminalLines + TerminalEntry(
                    id = UUID.randomUUID().toString(),
                    text = "$promptPath $ ^C",
                    kind = TerminalLineKind.INFO
                )).takeLast(400),
                isSystemTerminalRunning = false
            )
        }
    }

    fun sendSystemTerminalEof() {
        val homeDir = container.termuxHomeDir
        val cwdPath = _uiState.value.systemTerminalCwdPath.ifBlank { homeDir.canonicalPath }
        val promptPath = formatTermuxPromptPath(cwdPath, homeDir, container.pkgManager.getPrefixDir())
        if (container.commandEngine.isSystemSessionRunning()) {
            container.commandEngine.sendSystemInteractiveEof()
            _uiState.update { state ->
                state.copy(
                    systemTerminalLines = (state.systemTerminalLines + TerminalEntry(
                        id = UUID.randomUUID().toString(),
                        text = "$promptPath $ ^D (EOF)",
                        kind = TerminalLineKind.INFO
                    )).takeLast(400)
                )
            }
        } else {
            closeSystemTerminal()
        }
    }

    fun completeSystemTerminalTab(currentInput: String): TabCompletionResult =
        container.commandEngine.completeSystemTab(currentInput)

    fun showSystemTabSuggestions(matches: List<String>) {
        if (matches.isEmpty()) return
        val formatted = matches.take(30).joinToString("  ")
        _uiState.update { state ->
            state.copy(
                systemTerminalLines = (state.systemTerminalLines + TerminalEntry(
                    id = UUID.randomUUID().toString(),
                    text = formatted,
                    kind = TerminalLineKind.INFO
                )).takeLast(400)
            )
        }
    }

    fun requestTermuxSharedStorageSaf() {
        _uiState.update { it.copy(pendingSafStorageSetup = true) }
    }

    fun consumePendingSafStorageSetup() {
        _uiState.update { it.copy(pendingSafStorageSetup = false) }
    }

    fun attachTermuxSharedStorageSaf(treeUri: Uri) {
        viewModelScope.launch {
            container.safWorkspaceManager.takePersistablePermission(treeUri)
            val uriStr = treeUri.toString()
            container.settingsRepository.addSharedStorageUri(uriStr)
            val currentUris = container.settingsRepository.sharedStorageUrisFlow.first()
            container.sharedStorageResolver.updateLinkedSafUris(currentUris)
            val rel = container.sharedStorageResolver.extractTreeRelativePath(treeUri)
            val label = if (rel.isBlank()) "/storage/emulated/0" else "/storage/emulated/0/$rel"
            _uiState.update { state ->
                state.copy(
                    systemTerminalLines = (state.systemTerminalLines + TerminalEntry(
                        id = UUID.randomUUID().toString(),
                        text = "✓ Shared storage linked via SAF: $label",
                        kind = TerminalLineKind.INFO
                    )).takeLast(400)
                )
            }
            postStatus("Linked Android shared storage: $label")
        }
    }

    fun executeSystemTerminalCommand(commandLine: String) {
        val normalized = commandLine.replace("\r\n", "\n").trimStart('\n').trimEnd('\n')
        val homeDir = container.termuxHomeDir.apply { mkdirs() }
        val activeProj = _uiState.value.activeProject
        val projectWorkDir = activeProj?.let { container.workspaceBridge.getWorkingDirectory(it) } ?: homeDir
        val cwdPath = _uiState.value.systemTerminalCwdPath.ifBlank { homeDir.canonicalPath }
        val cwdFile = File(cwdPath)
        val promptPath = formatTermuxPromptPath(cwdPath, homeDir, container.pkgManager.getPrefixDir())

        if (container.commandEngine.isSystemSessionRunning()) {
            if (container.commandEngine.sendSystemInteractiveInput(normalized)) {
                _uiState.update { state ->
                    state.copy(
                        systemTerminalLines = (state.systemTerminalLines + TerminalEntry(
                            id = UUID.randomUUID().toString(),
                            text = normalized,
                            kind = TerminalLineKind.INFO
                        )).takeLast(400)
                    )
                }
                return
            }
        }

        if (normalized.isEmpty()) {
            _uiState.update { state ->
                state.copy(
                    systemTerminalLines = (state.systemTerminalLines + TerminalEntry(
                        id = UUID.randomUUID().toString(),
                        text = "$promptPath $",
                        kind = TerminalLineKind.COMMAND
                    )).takeLast(400)
                )
            }
            return
        }

        val cmdEntry = TerminalEntry(UUID.randomUUID().toString(), "$promptPath $ $normalized", TerminalLineKind.COMMAND)
        container.terminalSessionManager.updateExecutionState(
            kind = TerminalSessionKind.TOP_SYSTEM,
            isRunning = true,
            cwdPath = cwdPath,
            incrementCommands = true
        )
        _uiState.update { state ->
            val nextHistory = if (state.systemTerminalCommandHistory.lastOrNull() != normalized) {
                (state.systemTerminalCommandHistory + normalized).takeLast(100)
            } else state.systemTerminalCommandHistory
            state.copy(
                systemTerminalLines = (state.systemTerminalLines + cmdEntry).takeLast(400),
                isSystemTerminalRunning = true,
                hasActiveSystemTerminalSession = true,
                systemTerminalCommandHistory = nextHistory
            )
        }

        systemTerminalJob = viewModelScope.launch {
            val s = settings.value
            val currentLevel = linuxModuleState.value.activeTerminalLevel
            val out = container.commandEngine.executeWithLevel(
                commandLine = normalized,
                projectRoot = projectWorkDir,
                currentDir = cwdFile,
                gitAuthorName = s.gitUserName,
                gitAuthorEmail = s.gitUserEmail,
                activeLevel = currentLevel,
                displayRootPath = "",
                workspaceId = activeProj?.id ?: "global",
                scopeMode = TerminalScopeMode.TERMUX_SYSTEM,
                workspacesSubdir = s.defaultWorkspaceSubdir
            )
            if (out.clearScreen) {
                _uiState.update {
                    it.copy(
                        systemTerminalLines = emptyList(),
                        selectedSystemTerminalLineIds = emptySet(),
                        isSystemTerminalRunning = false
                    )
                }
                return@launch
            }
            if (out.exitOverlay) {
                closeSystemTerminal()
                return@launch
            }
            if (activeProj?.isExternalSaf == true && out.filesModified) {
                val activeBridgePath = projectWorkDir.canonicalPath
                val targetCwdPath = (out.newWorkingDirPath ?: cwdPath)
                if (targetCwdPath.startsWith(activeBridgePath)) {
                    container.workspaceBridge.syncBridgeToSaf(activeProj)
                }
            }
            val added = mutableListOf<TerminalEntry>()
            if (out.stdout.isNotBlank()) {
                added += TerminalEntry(UUID.randomUUID().toString(), out.stdout, TerminalLineKind.STDOUT)
            }
            if (out.stderr.isNotBlank()) {
                added += TerminalEntry(UUID.randomUUID().toString(), out.stderr, TerminalLineKind.STDERR)
            }
            val updatedCwdPath = out.newWorkingDirPath ?: out.newWorkingDir?.path ?: cwdPath
            container.terminalSessionManager.updateExecutionState(
                kind = TerminalSessionKind.TOP_SYSTEM,
                isRunning = false,
                cwdPath = updatedCwdPath
            )
            _uiState.update { state ->
                val minimizeForEditor = out.openEditorFilePath != null
                state.copy(
                    systemTerminalLines = (state.systemTerminalLines + added).takeLast(400),
                    systemTerminalCwdPath = updatedCwdPath,
                    isSystemTerminalRunning = false,
                    isSystemTerminalOpen = if (minimizeForEditor) false else state.isSystemTerminalOpen,
                    isSystemTerminalMinimized = if (minimizeForEditor) true else state.isSystemTerminalMinimized,
                    pendingSafStorageSetup = if (out.requestSafStorageSetup) true else state.pendingSafStorageSetup
                )
            }
            out.openEditorFilePath?.let { pathToOpen ->
                if (isTermuxSystemPath(pathToOpen) ||
                    (activeProj != null && !activeProj.isExternalSaf &&
                        File(pathToOpen).canonicalPath.startsWith(File(activeProj.rootPathOrUri).canonicalPath))
                ) {
                    openFileByPath(pathToOpen)
                }
            }
            if (out.filesModified) {
                refreshStorageStatus()
                refreshProjects()
                refreshExplorerTree()
            }
            if (out.gitModified || out.filesModified) {
                refreshGitStatusDebounced(immediate = true)
            }
        }
    }

    private fun isTermuxSystemPath(path: String): Boolean {
        val canon = runCatching { File(path).canonicalPath }.getOrNull() ?: return false
        val homeCanon = container.termuxHomeDir.canonicalPath
        val prefixCanon = container.pkgManager.getPrefixDir().canonicalPath
        return canon == homeCanon || canon.startsWith("$homeCanon/") ||
            canon == prefixCanon || canon.startsWith("$prefixCanon/")
    }

    private fun formatTermuxPromptPath(cwdPath: String, homeDir: File, prefixDir: File): String {
        val homePath = homeDir.canonicalPath
        val prefixPath = prefixDir.canonicalPath
        return when {
            cwdPath == homePath -> "~"
            cwdPath.startsWith("$homePath/") -> "~" + cwdPath.removePrefix(homePath)
            cwdPath == prefixPath -> "\$PREFIX"
            cwdPath.startsWith("$prefixPath/") -> "\$PREFIX" + cwdPath.removePrefix(prefixPath)
            cwdPath == "/storage/emulated/0" || cwdPath == "/sdcard" -> "/sdcard"
            cwdPath.startsWith("/storage/emulated/0/") -> "/sdcard/" + cwdPath.removePrefix("/storage/emulated/0/")
            else -> File(cwdPath).name.ifBlank { "/" }
        }
    }

    fun addPreviewConsoleLog(level: String, message: String, source: String) {
        _uiState.update { state ->
            val entry = PreviewConsoleEntry(
                id = UUID.randomUUID().toString(),
                level = level,
                message = message,
                source = source
            )
            state.copy(previewConsoleEntries = (state.previewConsoleEntries + entry).takeLast(120))
        }
    }

    fun clearPreviewConsole() {
        _uiState.update { it.copy(previewConsoleEntries = emptyList()) }
    }

    fun setPreviewEntryFile(path: String?) {
        _uiState.update { it.copy(previewEntryFilePath = path) }
    }

    fun refreshGitStatusDebounced(immediate: Boolean = false) {
        val project = _uiState.value.activeProject ?: return
        statusDebounceJob?.cancel()
        statusDebounceJob = viewModelScope.launch {
            if (!immediate) delay(450)
            if (project.isExternalSaf) {
                container.workspaceBridge.syncSafToBridge(project)
            }
            val workDir = container.workspaceBridge.getWorkingDirectory(project)
            val snapshot = container.jgitEngine.getStatus(workDir)
            _gitStatus.value = snapshot.copy(
                repoName = project.name.ifBlank { snapshot.repoName }
            )
        }
    }

    fun postStatus(message: String) {
        _uiState.update { it.copy(statusBanner = message, errorBanner = null) }
    }

    fun postError(message: String) {
        _uiState.update { it.copy(errorBanner = message, statusBanner = null) }
    }

    fun clearBanners() {
        _uiState.update { it.copy(statusBanner = null, errorBanner = null) }
    }

    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return IdeWorkspaceViewModel(container) as T
        }
    }
}
