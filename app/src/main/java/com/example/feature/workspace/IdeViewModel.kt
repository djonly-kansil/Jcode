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
import com.example.core.model.TerminalEntry
import com.example.core.model.TerminalLineKind
import com.example.core.model.WorkspaceStorageMode
import com.example.storage.InternalWorkspaceManager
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
    val terminalLines: List<TerminalEntry> = listOf(
        TerminalEntry(
            id = "welcome",
            text = "JCode Native Shell — type 'help' for built-in file & Git commands.",
            kind = TerminalLineKind.INFO
        )
    ),
    val terminalCwdPath: String = "",
    val isTerminalRunning: Boolean = false,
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

    init {
        viewModelScope.launch {
            container.credentialStore.load()
            val currentSettings = container.settingsRepository.settingsFlow.first()
            val starter = container.internalWorkspaceManager.ensureStarterProject(currentSettings.defaultWorkspaceSubdir)
            val savedActiveId = container.settingsRepository.activeProjectIdFlow.first()
            val allProjects = loadAllProjects(currentSettings.defaultWorkspaceSubdir)
            val chosen = allProjects.firstOrNull { it.id == savedActiveId } ?: starter
            switchProject(chosen, openDefaultFile = true)
            _uiState.update { it.copy(isInitializing = false, projects = allProjects) }
        }
    }

    private suspend fun loadAllProjects(subdir: String): List<ProjectWorkspace> {
        val internal = container.internalWorkspaceManager.listProjects(subdir)
        val safUris = container.settingsRepository.safWorkspaceUrisFlow.first()
        val safProjects = safUris.mapNotNull { uriStr ->
            val uri = Uri.parse(uriStr)
            if (container.safWorkspaceManager.hasPersistedPermission(uri)) {
                container.safWorkspaceManager.getWorkspaceForTreeUri(uri)
            } else {
                null
            }
        }
        return internal + safProjects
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
            container.settingsRepository.setActiveProjectId(project.id)
            container.settingsRepository.updateSettings { it.copy(workspaceStorageMode = project.storageMode) }
            _uiState.update {
                it.copy(
                    activeProject = project,
                    expandedFolders = setOf(project.rootPathOrUri),
                    folderChildren = emptyMap(),
                    openTabs = emptyList(),
                    activeTabId = null,
                    multiSelectPaths = emptySet(),
                    isMultiSelectMode = false,
                    terminalCwdPath = if (project.isExternalSaf) "" else project.rootPathOrUri,
                    previewEntryFilePath = null
                )
            }
            loadFolderChildren(project.rootPathOrUri, 0)
            refreshGitStatusDebounced(immediate = true)
            refreshProjects()

            if (openDefaultFile) {
                val rootChildren = if (project.isExternalSaf) {
                    container.safWorkspaceManager.listChildren(project.rootPathOrUri)
                } else {
                    container.internalWorkspaceManager.listChildren(project.rootPathOrUri, project.rootPathOrUri)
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
            container.settingsRepository.addSafWorkspaceUri(treeUri.toString())
            val workspace = container.safWorkspaceManager.getWorkspaceForTreeUri(treeUri)
            if (workspace != null) {
                refreshProjects()
                switchProject(workspace, openDefaultFile = true)
                postStatus("Opened external SAF folder '${workspace.name}'.")
            } else {
                postError("Unable to read selected folder.")
            }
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
            } else {
                container.internalWorkspaceManager.readFileText(project.rootPathOrUri, node.pathOrUri)
            }
            contentRes.onSuccess { text ->
                val rel = if (project.isExternalSaf) node.name else {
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
        _uiState.update { state ->
            if (tab == null) {
                state.copy(isBottomPanelOpen = !state.isBottomPanelOpen)
            } else if (state.isBottomPanelOpen && state.activeBottomTab == tab) {
                state.copy(isBottomPanelOpen = false)
            } else {
                state.copy(isBottomPanelOpen = true, activeBottomTab = tab)
            }
        }
    }

    fun executeTerminalCommand(commandLine: String) {
        val project = _uiState.value.activeProject ?: return
        if (project.isExternalSaf) {
            appendTerminalEntry(TerminalEntry(UUID.randomUUID().toString(), "$ $commandLine", TerminalLineKind.COMMAND))
            appendTerminalEntry(
                TerminalEntry(
                    UUID.randomUUID().toString(),
                    "Terminal file & Git commands require an internal workspace. Use 'Import to Internal' from the drawer.",
                    TerminalLineKind.STDERR
                )
            )
            return
        }
        val rootDir = File(project.rootPathOrUri)
        val cwd = _uiState.value.terminalCwdPath.takeIf { it.isNotBlank() }?.let { File(it) } ?: rootDir
        appendTerminalEntry(TerminalEntry(UUID.randomUUID().toString(), "$ $commandLine", TerminalLineKind.COMMAND))
        _uiState.update { it.copy(isTerminalRunning = true) }

        viewModelScope.launch {
            val s = settings.value
            val currentLevel = linuxModuleState.value.activeTerminalLevel
            val out = container.commandEngine.executeWithLevel(
                commandLine = commandLine,
                projectRoot = rootDir,
                currentDir = cwd,
                gitAuthorName = s.gitUserName,
                gitAuthorEmail = s.gitUserEmail,
                activeLevel = currentLevel
            )
            if (out.clearScreen) {
                _uiState.update { it.copy(terminalLines = emptyList(), isTerminalRunning = false) }
                return@launch
            }
            val added = mutableListOf<TerminalEntry>()
            if (out.stdout.isNotBlank()) {
                added += TerminalEntry(UUID.randomUUID().toString(), out.stdout, TerminalLineKind.STDOUT)
            }
            if (out.stderr.isNotBlank()) {
                added += TerminalEntry(UUID.randomUUID().toString(), out.stderr, TerminalLineKind.STDERR)
            }
            _uiState.update { state ->
                state.copy(
                    terminalLines = (state.terminalLines + added).takeLast(300),
                    terminalCwdPath = out.newWorkingDir?.absolutePath ?: state.terminalCwdPath,
                    isTerminalRunning = false
                )
            }
            out.openEditorFilePath?.let { pathToOpen ->
                openFileByPath(pathToOpen)
            }
            refreshExplorerTree()
            if (out.gitModified) {
                refreshGitStatusDebounced(immediate = true)
            }
        }
    }

    private fun appendTerminalEntry(entry: TerminalEntry) {
        _uiState.update { it.copy(terminalLines = (it.terminalLines + entry).takeLast(300)) }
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
        if (project.isExternalSaf) {
            _gitStatus.value = GitStatusSnapshot(isGitRepo = false, repoName = project.name)
            return
        }
        statusDebounceJob?.cancel()
        statusDebounceJob = viewModelScope.launch {
            if (!immediate) delay(450)
            val snapshot = container.jgitEngine.getStatus(File(project.rootPathOrUri))
            _gitStatus.value = snapshot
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
