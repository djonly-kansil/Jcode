package com.example.feature.workspace

import android.net.Uri
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.Backup
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.PermanentNavigationDrawer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.common.CodeLanguage
import com.example.core.common.LocalAppStrings
import com.example.core.model.EditorTab
import com.example.core.model.FileNode
import com.example.core.model.GitStatusSnapshot
import com.example.core.model.IdeSettings
import com.example.core.model.LinuxModuleState
import com.example.core.model.LspDiagnostic
import com.example.core.model.LspInstallStatus
import com.example.core.model.LspServerConfig
import com.example.core.model.ProjectWorkspace
import com.example.core.model.TerminalLineKind
import com.example.core.model.WorkspaceStorageMode
import com.example.feature.editor.CodeMirrorController
import com.example.feature.editor.CodeMirrorEditorView
import com.example.feature.editor.EditorTabStrip
import com.example.feature.editor.FindReplaceBar
import com.example.feature.editor.QuickSymbolBar
import com.example.storage.InternalWorkspaceManager
import com.example.terminal.TabCompletionResult
import com.example.ui.theme.AppThemeMode
import com.example.ui.theme.JetBrainsMono
import com.example.ui.theme.LocalJCodeColors
import kotlinx.coroutines.launch
import java.io.File

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun IdeWorkspaceScreen(
    uiState: IdeWorkspaceUiState,
    settings: IdeSettings,
    gitStatus: GitStatusSnapshot,
    recentFiles: List<String>,
    lspConfigs: List<LspServerConfig>,
    activeDiagnostics: List<LspDiagnostic>,
    linuxState: LinuxModuleState,
    externalAppDataAvailable: Boolean,
    getProjectDisplayPath: (ProjectWorkspace) -> String,
    termuxHomeDirPath: String,
    termuxPrefixDirPath: String,
    onSetSidebarSystemMode: (WorkspaceStorageMode) -> Unit,
    onSelectProject: (ProjectWorkspace) -> Unit,
    onCreateProject: (String, InternalWorkspaceManager.ProjectTemplate, WorkspaceStorageMode) -> Unit,
    onRenameProject: (ProjectWorkspace, String) -> Unit,
    onRelocateProject: (ProjectWorkspace, WorkspaceStorageMode, Uri?, Boolean) -> Unit,
    onRemoveProjectFromList: (ProjectWorkspace) -> Unit,
    onDeleteProjectPermanently: (ProjectWorkspace) -> Unit,
    onPostStatus: (String) -> Unit,
    onOpenSafFolderPicker: () -> Unit,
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
    onRefreshExplorer: () -> Unit,
    onSelectTab: (String) -> Unit,
    onCloseTabConfirmed: (String) -> Unit,
    onEditorContentChanged: (String, String, Int, Int) -> Unit,
    onEditorCursorChanged: (String, Int, Int, Int) -> Unit,
    onSaveActiveTab: () -> Unit,
    onToggleFindBar: () -> Unit,
    onUpdateFindParams: (String, String, Boolean) -> Unit,
    onToggleBottomPanel: (BottomPanelTab?) -> Unit,
    onUpdateBottomPanelHeight: (Float) -> Unit,
    onRunTerminalCommand: (String) -> Unit,
    onInterruptTerminal: () -> Unit = {},
    onSendEofTerminal: () -> Unit = {},
    onTabCompleteTerminal: (String) -> TabCompletionResult = { TabCompletionResult(it) },
    onToggleTerminalLineSelection: (String) -> Unit,
    onSelectAllTerminalLines: () -> Unit,
    onClearTerminalLineSelection: () -> Unit,
    onCopyTerminalAll: () -> Unit,
    onCopyTerminalSelected: () -> Unit,
    onOpenSystemTerminal: () -> Unit,
    onMinimizeSystemTerminal: () -> Unit = {},
    onCloseSystemTerminal: () -> Unit,
    onToggleSystemTerminalWindowMode: () -> Unit,
    onRunSystemTerminalCommand: (String) -> Unit,
    onInterruptSystemTerminal: () -> Unit,
    onSendEofSystemTerminal: () -> Unit = {},
    onTabCompleteSystemTerminal: (String) -> TabCompletionResult,
    onShowSystemTabSuggestions: (List<String>) -> Unit,
    onRequestSharedStorageSaf: () -> Unit,
    onToggleSystemTerminalLineSelection: (String) -> Unit,
    onSelectAllSystemTerminalLines: () -> Unit,
    onClearSystemTerminalLineSelection: () -> Unit,
    onCopySystemTerminalAll: () -> Unit,
    onCopySystemTerminalSelected: () -> Unit,
    onClearPreviewConsole: () -> Unit,
    onClearBanners: () -> Unit,
    onNavigateSourceControl: () -> Unit,
    onNavigateRepositories: () -> Unit,
    onNavigateGitAccounts: () -> Unit,
    onNavigatePreview: () -> Unit,
    onNavigateSettings: () -> Unit,
    onNavigateBackup: () -> Unit,
    onNavigateLspManager: () -> Unit,
    onNavigateLinuxModule: () -> Unit,
    onOpenWorkspacePicker: () -> Unit
) {
    val strings = LocalAppStrings.current
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val cmController = remember { CodeMirrorController() }
    var tabPendingClose by remember { mutableStateOf<EditorTab?>(null) }
    var overflowOpen by remember { mutableStateOf(false) }

    val isDark = when (settings.themeMode) {
        AppThemeMode.DARK -> true
        AppThemeMode.LIGHT -> false
        AppThemeMode.SYSTEM -> isSystemInDarkTheme()
    }

    val drawerBody: @Composable () -> Unit = {
        ProjectExplorerDrawerContent(
            uiState = uiState,
            gitStatus = gitStatus,
            recentFiles = recentFiles,
            externalAppDataAvailable = externalAppDataAvailable,
            getProjectDisplayPath = getProjectDisplayPath,
            onSetSidebarSystemMode = onSetSidebarSystemMode,
            onSelectProject = { proj ->
                onSelectProject(proj)
                scope.launch { drawerState.close() }
            },
            onCreateProject = { name, tpl, mode ->
                onCreateProject(name, tpl, mode)
                scope.launch { drawerState.close() }
            },
            onRenameProject = onRenameProject,
            onRelocateProject = onRelocateProject,
            onRemoveProjectFromList = onRemoveProjectFromList,
            onDeleteProjectPermanently = onDeleteProjectPermanently,
            onCopyProjectPath = onPostStatus,
            onOpenSafFolderPicker = onOpenSafFolderPicker,
            onOpenWorkspacePicker = {
                scope.launch { drawerState.close() }
                onOpenWorkspacePicker()
            },
            onToggleFolder = onToggleFolder,
            onOpenFile = { node ->
                onOpenFile(node)
                scope.launch { drawerState.close() }
            },
            onOpenRecentPath = { path ->
                onOpenRecentPath(path)
                scope.launch { drawerState.close() }
            },
            onCreateFile = onCreateFile,
            onCreateFolder = onCreateFolder,
            onRenameNode = onRenameNode,
            onDeleteNodes = onDeleteNodes,
            onSetClipboard = onSetClipboard,
            onPasteInto = onPasteInto,
            onToggleMultiSelect = onToggleMultiSelect,
            onToggleNodeSelect = onToggleNodeSelect,
            onSearchChange = onSearchChange,
            onRefresh = onRefreshExplorer
        )
    }

    Box(modifier = Modifier.fillMaxSize()) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val isExpandedScreen = maxWidth >= 840.dp
            val maxBottomPanelDp = (maxHeight.value * 0.78f).coerceAtLeast(220f)

        val mainContent: @Composable () -> Unit = {
            Scaffold(
                contentWindowInsets = WindowInsets(0, 0, 0, 0),
                topBar = {
                    TopAppBar(
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.surface
                        ),
                        navigationIcon = {
                            if (!isExpandedScreen) {
                                IconButton(
                                    onClick = { scope.launch { drawerState.open() } },
                                    modifier = Modifier.testTag("open_explorer_btn")
                                ) {
                                    Icon(Icons.Default.Menu, contentDescription = strings.openProjectExplorer)
                                }
                            }
                        },
                        title = {
                            Column {
                                Text(
                                    text = uiState.activeProject?.name ?: "JCode",
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = when {
                                        gitStatus.isGitRepo -> "${strings.branchPrefix}: ${gitStatus.currentBranch}"
                                        uiState.activeProject?.storageMode == WorkspaceStorageMode.EXTERNAL_SAF -> strings.workspaceSafLabel
                                        uiState.activeProject?.storageMode == WorkspaceStorageMode.EXTERNAL_APP_DATA -> strings.workspaceAndroidDataLabel
                                        else -> strings.workspaceInternalLabel
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        },
                        actions = {
                            val activeDirty = uiState.activeTab?.isDirty == true
                            IconButton(
                                onClick = onSaveActiveTab,
                                enabled = uiState.activeTab != null,
                                modifier = Modifier.testTag("save_file_btn")
                            ) {
                                Icon(
                                    Icons.Default.Save,
                                    contentDescription = strings.saveFile,
                                    tint = if (activeDirty) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            IconButton(
                                onClick = onNavigatePreview,
                                modifier = Modifier.testTag("open_preview_btn")
                            ) {
                                Icon(Icons.Default.PlayArrow, contentDescription = strings.webPreview)
                            }
                            IconButton(
                                onClick = onNavigateSourceControl,
                                modifier = Modifier.testTag("open_source_control_btn")
                            ) {
                                BadgedBox(
                                    badge = {
                                        if (gitStatus.totalChangesCount > 0) {
                                            Badge {
                                                Text(gitStatus.totalChangesCount.toString())
                                            }
                                        }
                                    }
                                ) {
                                    Icon(Icons.Default.AccountTree, contentDescription = strings.sourceControl)
                                }
                            }
                            IconButton(
                                onClick = onOpenSystemTerminal,
                                modifier = Modifier.testTag("toggle_terminal_btn")
                            ) {
                                Icon(
                                    Icons.Default.Terminal,
                                    contentDescription = strings.openTermuxTerminal,
                                    tint = if (uiState.isSystemTerminalOpen || uiState.isSystemTerminalMinimized) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                            }
                            Box {
                                IconButton(
                                    onClick = { overflowOpen = true },
                                    modifier = Modifier.testTag("workspace_more_btn")
                                ) {
                                    Icon(Icons.Default.MoreVert, contentDescription = strings.moreOptions)
                                }
                                DropdownMenu(expanded = overflowOpen, onDismissRequest = { overflowOpen = false }) {
                                    DropdownMenuItem(
                                        leadingIcon = { Icon(Icons.Default.Storage, contentDescription = null) },
                                        text = { Text(strings.repositoryManager) },
                                        onClick = { overflowOpen = false; onNavigateRepositories() }
                                    )
                                    DropdownMenuItem(
                                        leadingIcon = { Icon(Icons.Default.Key, contentDescription = null) },
                                        text = { Text(strings.gitAccountsCredentials) },
                                        onClick = { overflowOpen = false; onNavigateGitAccounts() }
                                    )
                                    DropdownMenuItem(
                                        leadingIcon = { Icon(Icons.Default.Backup, contentDescription = null) },
                                        text = { Text(strings.backupRestore) },
                                        onClick = { overflowOpen = false; onNavigateBackup() }
                                    )
                                    DropdownMenuItem(
                                        leadingIcon = { Icon(Icons.Default.Code, contentDescription = null) },
                                        text = { Text(strings.languageServicesLsp) },
                                        onClick = { overflowOpen = false; onNavigateLspManager() }
                                    )
                                    DropdownMenuItem(
                                        leadingIcon = { Icon(Icons.Default.Terminal, contentDescription = null) },
                                        text = { Text(strings.optionalLinuxRuntime) },
                                        onClick = { overflowOpen = false; onNavigateLinuxModule() }
                                    )
                                    HorizontalDivider()
                                    DropdownMenuItem(
                                        leadingIcon = { Icon(Icons.Default.FolderOpen, contentDescription = null) },
                                        text = { Text(strings.switchWorkspace) },
                                        modifier = Modifier.testTag("menu_choose_workspace"),
                                        onClick = { overflowOpen = false; onOpenWorkspacePicker() }
                                    )
                                    DropdownMenuItem(
                                        leadingIcon = { Icon(Icons.Default.Settings, contentDescription = null) },
                                        text = { Text(strings.settings) },
                                        modifier = Modifier.testTag("menu_settings"),
                                        onClick = { overflowOpen = false; onNavigateSettings() }
                                    )
                                }
                            }
                        }
                    )
                }
            ) { innerPadding ->
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .imePadding()
                        .navigationBarsPadding()
                ) {
                    // Status / Error notification banner
                    val bannerText = uiState.errorBanner ?: uiState.statusBanner
                    val isErrorBanner = uiState.errorBanner != null
                    AnimatedVisibility(visible = bannerText != null) {
                        if (bannerText != null) {
                            Surface(
                                color = if (isErrorBanner) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.primaryContainer,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = bannerText,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (isErrorBanner) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onPrimaryContainer,
                                        modifier = Modifier.weight(1f)
                                    )
                                    IconButton(onClick = onClearBanners, modifier = Modifier.size(28.dp)) {
                                        Icon(Icons.Default.Close, contentDescription = strings.dismiss, modifier = Modifier.size(16.dp))
                                    }
                                }
                            }
                        }
                    }

                    // Editor Tabs
                    if (uiState.openTabs.isNotEmpty()) {
                        EditorTabStrip(
                            tabs = uiState.openTabs,
                            activeTabId = uiState.activeTabId,
                            onSelectTab = onSelectTab,
                            onCloseTab = { tab ->
                                if (tab.isDirty) {
                                    tabPendingClose = tab
                                } else {
                                    cmController.closeTab(tab.tabId)
                                    onCloseTabConfirmed(tab.tabId)
                                }
                            }
                        )
                    }

                    // Find & Replace Bar
                    FindReplaceBar(
                        visible = uiState.findBarOpen && uiState.activeTab != null,
                        query = uiState.findQuery,
                        replace = uiState.replaceQuery,
                        caseSensitive = uiState.findCaseSensitive,
                        onParamsChanged = { q, r, cs ->
                            onUpdateFindParams(q, r, cs)
                            cmController.find(q, cs)
                        },
                        onFindNext = { cmController.findNext() },
                        onFindPrev = { cmController.findPrev() },
                        onReplaceOne = { cmController.replaceCurrent(uiState.findQuery, uiState.replaceQuery, uiState.findCaseSensitive) },
                        onReplaceAll = { cmController.replaceAll(uiState.findQuery, uiState.replaceQuery, uiState.findCaseSensitive) },
                        onClose = onToggleFindBar
                    )

                    // Main Code Editor or Empty Workspace State
                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        val activeTab = uiState.activeTab
                        if (activeTab == null) {
                            EmptyEditorWelcomeState(
                                projectName = uiState.activeProject?.name ?: "Workspace",
                                onOpenExplorer = { scope.launch { drawerState.open() } },
                                onOpenSourceControl = onNavigateSourceControl,
                                onOpenRepositories = onNavigateRepositories
                            )
                        } else {
                            CodeMirrorEditorView(
                                activeTab = activeTab,
                                settings = settings,
                                isDarkTheme = isDark,
                                controller = cmController,
                                onContentChanged = onEditorContentChanged,
                                onCursorChanged = onEditorCursorChanged,
                                onSaveShortcut = onSaveActiveTab,
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }

                    // Quick Symbol Toolbar (only when editor tab open) + Persistent Cursor / Terminal Status Bar
                    if (uiState.activeTab != null) {
                        QuickSymbolBar(
                            onInsertSymbol = { cmController.insertSymbol(it) },
                            onUndo = { cmController.undo() },
                            onRedo = { cmController.redo() },
                            onToggleFind = onToggleFindBar
                        )
                    }
                    EditorStatusBar(
                        tab = uiState.activeTab,
                        activeProject = uiState.activeProject,
                        bottomPanelOpen = uiState.isBottomPanelOpen,
                        isSystemTerminalMinimized = uiState.isSystemTerminalMinimized,
                        onToggleBottom = { onToggleBottomPanel(BottomPanelTab.TERMINAL) },
                        onRestoreSystemTerminal = onOpenSystemTerminal
                    )

                    // Collapsible & Draggable Bottom Panel (Project Terminal / Preview Console / Problems)
                    AnimatedVisibility(visible = uiState.isBottomPanelOpen) {
                        CollapsibleBottomPanel(
                            uiState = uiState,
                            maxPanelHeightDp = maxBottomPanelDp,
                            terminalFontSizeSp = settings.terminalFontSizeSp,
                            lspConfigs = lspConfigs,
                            activeDiagnostics = activeDiagnostics,
                            linuxState = linuxState,
                            onSelectTab = { onToggleBottomPanel(it) },
                            onClose = { onToggleBottomPanel(null) },
                            onUpdateHeight = onUpdateBottomPanelHeight,
                            onRunCommand = onRunTerminalCommand,
                            onInterruptTerminal = onInterruptTerminal,
                            onSendEofTerminal = onSendEofTerminal,
                            onTabCompleteTerminal = onTabCompleteTerminal,
                            onToggleTerminalLineSelection = onToggleTerminalLineSelection,
                            onSelectAllTerminalLines = onSelectAllTerminalLines,
                            onClearTerminalLineSelection = onClearTerminalLineSelection,
                            onCopyTerminalAll = onCopyTerminalAll,
                            onCopyTerminalSelected = onCopyTerminalSelected,
                            onClearConsole = onClearPreviewConsole,
                            onOpenLspManager = onNavigateLspManager,
                            onOpenTerminalLevels = onNavigateLinuxModule
                        )
                    }
                }
            }
        }

            if (isExpandedScreen) {
                PermanentNavigationDrawer(drawerContent = drawerBody) {
                    mainContent()
                }
            } else {
                ModalNavigationDrawer(
                    drawerState = drawerState,
                    gesturesEnabled = drawerState.isOpen,
                    drawerContent = drawerBody
                ) {
                    mainContent()
                }
            }
        }

        // Top Bar Termux System Terminal Overlay (Fullscreen / Half-Screen, $HOME & shared $PREFIX)
        SystemTermuxTerminalOverlay(
            visible = uiState.isSystemTerminalOpen,
            windowMode = uiState.systemTerminalWindowMode,
            lines = uiState.systemTerminalLines,
            cwdPath = uiState.systemTerminalCwdPath,
            homeDirPath = termuxHomeDirPath,
            prefixDirPath = termuxPrefixDirPath,
            activeLevel = linuxState.activeTerminalLevel,
            isRunning = uiState.isSystemTerminalRunning,
            selectedLineIds = uiState.selectedSystemTerminalLineIds,
            commandHistory = uiState.systemTerminalCommandHistory,
            terminalFontSizeSp = settings.terminalFontSizeSp,
            onToggleWindowMode = onToggleSystemTerminalWindowMode,
            onMinimize = onMinimizeSystemTerminal,
            onClose = onCloseSystemTerminal,
            onRunCommand = onRunSystemTerminalCommand,
            onInterrupt = onInterruptSystemTerminal,
            onSendEof = onSendEofSystemTerminal,
            onTabComplete = onTabCompleteSystemTerminal,
            onShowTabSuggestions = onShowSystemTabSuggestions,
            onRequestSharedStorageSaf = onRequestSharedStorageSaf,
            onToggleLineSelection = onToggleSystemTerminalLineSelection,
            onSelectAllLines = onSelectAllSystemTerminalLines,
            onClearLineSelection = onClearSystemTerminalLineSelection,
            onCopyAll = onCopySystemTerminalAll,
            onCopySelected = onCopySystemTerminalSelected,
            onOpenTerminalLevels = {
                onMinimizeSystemTerminal()
                onNavigateLinuxModule()
            }
        )
    }

    tabPendingClose?.let { dirtyTab ->
        AlertDialog(
            onDismissRequest = { tabPendingClose = null },
            title = { Text("${strings.unsavedChangesTitle}: ${dirtyTab.fileName}") },
            text = { Text(strings.unsavedChangesPrompt) },
            confirmButton = {
                TextButton(onClick = {
                    onSaveActiveTab()
                    cmController.closeTab(dirtyTab.tabId)
                    onCloseTabConfirmed(dirtyTab.tabId)
                    tabPendingClose = null
                }) {
                    Text(strings.saveAndClose)
                }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = {
                        cmController.closeTab(dirtyTab.tabId)
                        onCloseTabConfirmed(dirtyTab.tabId)
                        tabPendingClose = null
                    }) {
                        Text(strings.discard, color = MaterialTheme.colorScheme.error)
                    }
                    TextButton(onClick = { tabPendingClose = null }) {
                        Text(strings.cancel)
                    }
                }
            }
        )
    }
}

@Composable
private fun EditorStatusBar(
    tab: EditorTab?,
    activeProject: ProjectWorkspace?,
    bottomPanelOpen: Boolean,
    isSystemTerminalMinimized: Boolean,
    onToggleBottom: () -> Unit,
    onRestoreSystemTerminal: () -> Unit
) {
    val strings = LocalAppStrings.current
    val lang = tab?.let { CodeLanguage.fromFileName(it.fileName) }
    Surface(
        color = LocalJCodeColors.current.statusBarBackground,
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = if (tab != null) {
                    "Ln ${tab.cursorLine}, Col ${tab.cursorColumn}" +
                        if (tab.selectionLength > 0) " (${tab.selectionLength} sel)" else ""
                } else {
                    activeProject?.name ?: "JCode"
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (isSystemTerminalMinimized) {
                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer,
                        shape = RoundedCornerShape(6.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)),
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(onClick = onRestoreSystemTerminal)
                            .testTag("terminal_on_indicator")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.primary)
                            )
                            Text(
                                text = strings.terminalOnLabel,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                maxLines = 1
                            )
                        }
                    }
                }
                if (lang != null) {
                    Text(
                        text = lang.displayName,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Text(
                    text = if (bottomPanelOpen) strings.hidePanel else strings.terminalTab,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Medium,
                    color = if (bottomPanelOpen) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .clickable(onClick = onToggleBottom)
                        .padding(horizontal = 8.dp, vertical = 4.dp)
                        .testTag("bottom_status_terminal_btn")
                )
            }
        }
    }
}

@Composable
private fun EmptyEditorWelcomeState(
    projectName: String,
    onOpenExplorer: () -> Unit,
    onOpenSourceControl: () -> Unit,
    onOpenRepositories: () -> Unit
) {
    val strings = LocalAppStrings.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = Icons.Default.Code,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(48.dp)
        )
        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = projectName,
            style = MaterialTheme.typography.titleLarge
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = strings.emptyWorkspaceBody,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(18.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AssistChip(
                onClick = onOpenExplorer,
                label = { Text(strings.explorerLabel) },
                leadingIcon = { Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp)) }
            )
            AssistChip(
                onClick = onOpenSourceControl,
                label = { Text(strings.gitLabel) },
                leadingIcon = { Icon(Icons.Default.AccountTree, contentDescription = null, modifier = Modifier.size(16.dp)) }
            )
            AssistChip(
                onClick = onOpenRepositories,
                label = { Text(strings.cloneLabel) },
                leadingIcon = { Icon(Icons.Default.Storage, contentDescription = null, modifier = Modifier.size(16.dp)) }
            )
        }
    }
}

@Composable
private fun CollapsibleBottomPanel(
    uiState: IdeWorkspaceUiState,
    maxPanelHeightDp: Float,
    terminalFontSizeSp: Int,
    lspConfigs: List<LspServerConfig>,
    activeDiagnostics: List<LspDiagnostic>,
    linuxState: LinuxModuleState,
    onSelectTab: (BottomPanelTab) -> Unit,
    onClose: () -> Unit,
    onUpdateHeight: (Float) -> Unit,
    onRunCommand: (String) -> Unit,
    onInterruptTerminal: () -> Unit,
    onSendEofTerminal: () -> Unit,
    onTabCompleteTerminal: (String) -> TabCompletionResult,
    onToggleTerminalLineSelection: (String) -> Unit,
    onSelectAllTerminalLines: () -> Unit,
    onClearTerminalLineSelection: () -> Unit,
    onCopyTerminalAll: () -> Unit,
    onCopyTerminalSelected: () -> Unit,
    onClearConsole: () -> Unit,
    onOpenLspManager: () -> Unit,
    onOpenTerminalLevels: () -> Unit
) {
    val strings = LocalAppStrings.current
    val density = LocalDensity.current
    var inputField by remember { mutableStateOf(TextFieldValue("")) }
    var historyIndex by remember { mutableIntStateOf(-1) }
    var ctrlArmed by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    val clampedHeightDp = uiState.bottomPanelHeightDp.coerceIn(150f, maxPanelHeightDp)
    val latestHeightDp by rememberUpdatedState(clampedHeightDp)

    val focusInlineInput: () -> Unit = {
        runCatching {
            focusRequester.requestFocus()
            keyboardController?.show()
        }
    }

    val submitInlineCommand: (String) -> Unit = { rawText ->
        val cmd = rawText.replace("\r\n", "\n").trimStart('\n').trimEnd('\n')
        if (ctrlArmed && cmd.equals("l", ignoreCase = true)) {
            onRunCommand("clear")
        } else {
            onRunCommand(cmd)
        }
        inputField = TextFieldValue("")
        historyIndex = -1
        ctrlArmed = false
    }

    LaunchedEffect(uiState.terminalLines.size, uiState.isBottomPanelOpen, uiState.activeBottomTab) {
        if (uiState.isBottomPanelOpen && uiState.activeBottomTab == BottomPanelTab.TERMINAL) {
            listState.animateScrollToItem(uiState.terminalLines.size)
        }
    }

    Surface(
        color = MaterialTheme.colorScheme.surface,
        tonalElevation = 4.dp,
        modifier = Modifier
            .fillMaxWidth()
            .height(clampedHeightDp.dp)
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outline)

            // Draggable Resize Handle
            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(20.dp)
                    .pointerInput(maxPanelHeightDp) {
                        detectVerticalDragGestures { change, dragAmount ->
                            change.consume()
                            val deltaDp = with(density) { dragAmount.toDp().value }
                            val next = (latestHeightDp - deltaDp).coerceIn(150f, maxPanelHeightDp)
                            onUpdateHeight(next)
                        }
                    }
                    .semantics { contentDescription = strings.dragToResizeCd }
                    .testTag("bottom_panel_drag_handle")
            ) {
                Box(
                    modifier = Modifier
                        .width(44.dp)
                        .height(4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f))
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TabRow(
                    selectedTabIndex = BottomPanelTab.entries.indexOf(uiState.activeBottomTab),
                    modifier = Modifier.weight(1f)
                ) {
                    BottomPanelTab.entries.forEach { tab ->
                        val tabTitle = when (tab) {
                            BottomPanelTab.TERMINAL -> strings.terminalTab
                            BottomPanelTab.CONSOLE -> strings.consoleTab
                            BottomPanelTab.PROBLEMS -> strings.problemsTab
                        }
                        Tab(
                            selected = uiState.activeBottomTab == tab,
                            onClick = { onSelectTab(tab) },
                            text = { Text(tabTitle, maxLines = 1) }
                        )
                    }
                }
                if (uiState.activeBottomTab == BottomPanelTab.TERMINAL) {
                    IconButton(
                        onClick = onCopyTerminalAll,
                        modifier = Modifier.minimumInteractiveComponentSize().testTag("bottom_terminal_copy_all_btn")
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = strings.copyAllBtn)
                    }
                }
                IconButton(onClick = onClose, modifier = Modifier.minimumInteractiveComponentSize()) {
                    Icon(Icons.Default.Close, contentDescription = strings.hidePanel)
                }
            }

            when (uiState.activeBottomTab) {
                BottomPanelTab.TERMINAL -> {
                    val repoCwdName = uiState.terminalCwdPath.takeIf { it.isNotBlank() }?.let { File(it).name }
                        ?: uiState.activeProject?.name
                        ?: "repo"

                    if (uiState.isTerminalRunning) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(horizontal = 8.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            shape = RoundedCornerShape(6.dp),
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable(onClick = onOpenTerminalLevels)
                                .testTag("terminal_level_badge_btn")
                        ) {
                            Text(
                                text = linuxState.activeRuntimeName,
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                        Surface(
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = "cwd: $repoCwdName",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = JetBrainsMono,
                                color = MaterialTheme.colorScheme.onSecondaryContainer,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(6.dp),
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable {
                                    val res = onTabCompleteTerminal(inputField.text)
                                    inputField = TextFieldValue(res.updatedText, TextRange(res.updatedText.length))
                                    focusInlineInput()
                                }
                        ) {
                            Text(
                                text = "TAB",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = JetBrainsMono,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(6.dp),
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable {
                                    val hist = uiState.terminalCommandHistory
                                    if (hist.isNotEmpty()) {
                                        val nextIdx = if (historyIndex == -1) hist.lastIndex else (historyIndex - 1).coerceAtLeast(0)
                                        historyIndex = nextIdx
                                        val cmd = hist[nextIdx]
                                        inputField = TextFieldValue(cmd, TextRange(cmd.length))
                                    }
                                    focusInlineInput()
                                }
                        ) {
                            Text(
                                text = "↑",
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(6.dp),
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable {
                                    val hist = uiState.terminalCommandHistory
                                    if (hist.isNotEmpty() && historyIndex != -1) {
                                        if (historyIndex < hist.lastIndex) {
                                            historyIndex += 1
                                            val cmd = hist[historyIndex]
                                            inputField = TextFieldValue(cmd, TextRange(cmd.length))
                                        } else {
                                            historyIndex = -1
                                            inputField = TextFieldValue("")
                                        }
                                    }
                                    focusInlineInput()
                                }
                        ) {
                            Text(
                                text = "↓",
                                style = MaterialTheme.typography.labelSmall,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(6.dp),
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable {
                                    ctrlArmed = false
                                    inputField = TextFieldValue("")
                                    onInterruptTerminal()
                                    focusInlineInput()
                                }
                        ) {
                            Text(
                                text = "CTRL+C",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = JetBrainsMono,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceVariant,
                            shape = RoundedCornerShape(6.dp),
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable {
                                    ctrlArmed = false
                                    inputField = TextFieldValue("")
                                    onSendEofTerminal()
                                    focusInlineInput()
                                }
                                .testTag("bottom_term_ctrl_d_btn")
                        ) {
                            Text(
                                text = "CTRL+D",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = JetBrainsMono,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                            )
                        }
                        val quickCmds = listOf(
                            "pwd",
                            "ls",
                            "git status",
                            "pkg list-installed",
                            "jcode lsp status",
                            "help",
                            "clear"
                        )
                        quickCmds.forEach { shortcut ->
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant,
                                shape = RoundedCornerShape(6.dp),
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .clickable { onRunCommand(shortcut) }
                            ) {
                                Text(
                                    text = shortcut,
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }

                    // Contextual Selection Bar when lines are tapped
                    AnimatedVisibility(visible = uiState.selectedTerminalLineIds.isNotEmpty()) {
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 10.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = String.format(strings.selectedCountFormat, uiState.selectedTerminalLineIds.size),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    TextButton(
                                        onClick = onCopyTerminalSelected,
                                        modifier = Modifier.testTag("bottom_terminal_copy_selected_btn")
                                    ) {
                                        Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(15.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(strings.copySelectedBtn, maxLines = 1)
                                    }
                                    TextButton(onClick = onSelectAllTerminalLines) {
                                        Icon(Icons.Default.SelectAll, contentDescription = null, modifier = Modifier.size(15.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(strings.selectAllBtn, maxLines = 1)
                                    }
                                    TextButton(onClick = onClearTerminalLineSelection) {
                                        Text(strings.clearSelectionBtn, maxLines = 1)
                                    }
                                }
                            }
                        }
                    }

                    // Direct Terminal Buffer Canvas with Inline Prompt & Cursor (no bottom input box or send button)
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .background(LocalJCodeColors.current.editorBackground)
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null
                            ) {
                                focusInlineInput()
                            }
                    ) {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            items(uiState.terminalLines, key = { it.id }) { line ->
                                val isSelected = line.id in uiState.selectedTerminalLineIds
                                val color = when (line.kind) {
                                    TerminalLineKind.COMMAND -> MaterialTheme.colorScheme.primary
                                    TerminalLineKind.STDERR -> LocalJCodeColors.current.deleted
                                    TerminalLineKind.INFO -> MaterialTheme.colorScheme.onSurfaceVariant
                                    TerminalLineKind.STDOUT -> MaterialTheme.colorScheme.onSurface
                                }
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(
                                            if (isSelected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
                                            else Color.Transparent
                                        )
                                        .clickable {
                                            if (uiState.selectedTerminalLineIds.isNotEmpty() || line.text.isNotBlank()) {
                                                onToggleTerminalLineSelection(line.id)
                                            }
                                            focusInlineInput()
                                        }
                                        .padding(horizontal = 4.dp, vertical = 2.dp)
                                ) {
                                    Text(
                                        text = line.text,
                                        fontFamily = JetBrainsMono,
                                        fontSize = terminalFontSizeSp.sp,
                                        lineHeight = (terminalFontSizeSp + 5).sp,
                                        color = color
                                    )
                                }
                            }

                            item(key = "bottom_active_inline_prompt") {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable(
                                            interactionSource = remember { MutableInteractionSource() },
                                            indication = null
                                        ) {
                                            focusInlineInput()
                                        }
                                        .padding(horizontal = 4.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.Top
                                ) {
                                    Text(
                                        text = "$repoCwdName $ ",
                                        fontFamily = JetBrainsMono,
                                        fontSize = terminalFontSizeSp.sp,
                                        lineHeight = (terminalFontSizeSp + 5).sp,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                    BasicTextField(
                                        value = inputField,
                                        onValueChange = { next ->
                                            if (ctrlArmed && next.text.length > inputField.text.length) {
                                                val addedChar = next.text.lastOrNull()?.lowercaseChar()
                                                ctrlArmed = false
                                                when (addedChar) {
                                                    'c' -> {
                                                        inputField = TextFieldValue("")
                                                        onInterruptTerminal()
                                                    }
                                                    'd' -> {
                                                        inputField = TextFieldValue("")
                                                        onSendEofTerminal()
                                                    }
                                                    'l' -> {
                                                        inputField = TextFieldValue("")
                                                        onRunCommand("clear")
                                                    }
                                                    else -> inputField = next
                                                }
                                            } else {
                                                val isSingleEnter = next.text.length - inputField.text.length == 1 &&
                                                    next.text.endsWith('\n') &&
                                                    next.selection.start == next.text.length
                                                if (isSingleEnter) {
                                                    submitInlineCommand(next.text.dropLast(1))
                                                } else {
                                                    inputField = next
                                                }
                                            }
                                        },
                                        textStyle = TextStyle(
                                            fontFamily = JetBrainsMono,
                                            fontSize = terminalFontSizeSp.sp,
                                            lineHeight = (terminalFontSizeSp + 5).sp,
                                            color = MaterialTheme.colorScheme.onSurface
                                        ),
                                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                                        keyboardOptions = KeyboardOptions(
                                            capitalization = KeyboardCapitalization.None,
                                            autoCorrectEnabled = false,
                                            keyboardType = KeyboardType.Ascii,
                                            imeAction = ImeAction.Done
                                        ),
                                        keyboardActions = KeyboardActions(
                                            onDone = { submitInlineCommand(inputField.text) },
                                            onSend = { submitInlineCommand(inputField.text) },
                                            onGo = { submitInlineCommand(inputField.text) }
                                        ),
                                        modifier = Modifier
                                            .weight(1f)
                                            .defaultMinSize(minHeight = 28.dp)
                                            .focusRequester(focusRequester)
                                            .onPreviewKeyEvent { keyEvent ->
                                                if (keyEvent.type == KeyEventType.KeyDown) {
                                                    when {
                                                        keyEvent.key == Key.Enter -> {
                                                            submitInlineCommand(inputField.text)
                                                            true
                                                        }
                                                        keyEvent.key == Key.Tab -> {
                                                            val res = onTabCompleteTerminal(inputField.text)
                                                            inputField = TextFieldValue(res.updatedText, TextRange(res.updatedText.length))
                                                            true
                                                        }
                                                        keyEvent.isCtrlPressed && keyEvent.key == Key.C -> {
                                                            inputField = TextFieldValue("")
                                                            ctrlArmed = false
                                                            onInterruptTerminal()
                                                            true
                                                        }
                                                        keyEvent.isCtrlPressed && keyEvent.key == Key.D -> {
                                                            inputField = TextFieldValue("")
                                                            ctrlArmed = false
                                                            onSendEofTerminal()
                                                            true
                                                        }
                                                        keyEvent.isCtrlPressed && keyEvent.key == Key.L -> {
                                                            inputField = TextFieldValue("")
                                                            ctrlArmed = false
                                                            onRunCommand("clear")
                                                            true
                                                        }
                                                        else -> false
                                                    }
                                                } else false
                                            }
                                            .testTag("bottom_terminal_inline_input")
                                    )
                                }
                            }
                        }
                    }
                }

                BottomPanelTab.CONSOLE -> {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(strings.consoleTab, style = MaterialTheme.typography.labelLarge)
                        TextButton(onClick = onClearConsole) { Text(strings.discard) }
                    }
                    LazyColumn(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .padding(horizontal = 12.dp)
                    ) {
                        if (uiState.previewConsoleEntries.isEmpty()) {
                            item {
                                Text(
                                    "No console messages recorded yet. Open Web Preview to capture JS logs and errors.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        } else {
                            items(uiState.previewConsoleEntries, key = { it.id }) { entry ->
                                val isErr = entry.level.equals("ERROR", true)
                                Text(
                                    text = "[${entry.level}] ${entry.message}",
                                    fontFamily = JetBrainsMono,
                                    fontSize = 11.sp,
                                    color = if (isErr) LocalJCodeColors.current.deleted else MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(vertical = 2.dp)
                                )
                            }
                        }
                    }
                }

                BottomPanelTab.PROBLEMS -> {
                    val activeLspCount = lspConfigs.count {
                        (it.installStatus == LspInstallStatus.INSTALLED || it.installStatus == LspInstallStatus.UPDATE_AVAILABLE) && it.isEnabled
                    }
                    Column(modifier = Modifier.fillMaxSize().padding(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = when {
                                    activeLspCount == 0 -> strings.noLspProblemsMessage
                                    activeDiagnostics.isEmpty() -> "$activeLspCount ${strings.activeLspProblemsMessage}"
                                    else -> "${activeDiagnostics.size} issue(s) · $activeLspCount active LSP"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.weight(1f)
                            )
                            TextButton(onClick = onOpenLspManager) {
                                Text(strings.openLspManager)
                            }
                        }
                        if (activeDiagnostics.isNotEmpty()) {
                            LazyColumn(
                                modifier = Modifier.weight(1f).fillMaxWidth(),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                items(activeDiagnostics) { diag ->
                                    val isErr = diag.severity.equals("ERROR", true)
                                    val color = if (isErr) LocalJCodeColors.current.deleted else LocalJCodeColors.current.modified
                                    Surface(
                                        color = color.copy(alpha = 0.12f),
                                        shape = RoundedCornerShape(6.dp),
                                        modifier = Modifier.fillMaxWidth()
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Text(
                                                text = "[${diag.severity}]",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = color
                                            )
                                            Text(
                                                text = "${diag.filePath}:${diag.line}:${diag.column} — ${diag.message} (${diag.source})",
                                                style = MaterialTheme.typography.labelSmall,
                                                fontFamily = JetBrainsMono,
                                                color = MaterialTheme.colorScheme.onSurface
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
