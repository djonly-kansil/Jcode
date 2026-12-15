package com.example.ui.navigation

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.example.core.common.AppContainer
import com.example.core.common.LocalAppStrings
import com.example.core.common.stringsFor
import com.example.core.model.CloneDestinationMode
import com.example.core.model.WorkspaceStorageMode
import com.example.feature.accounts.AccountsAndReposViewModel
import com.example.feature.accounts.CloneRepositoryScreen
import com.example.feature.accounts.GitAccountsScreen
import com.example.feature.accounts.RepositoryManagerScreen
import com.example.feature.git.BranchManagerScreen
import com.example.feature.git.CommitScreen
import com.example.feature.git.DiffViewerScreen
import com.example.feature.git.GitHistoryScreen
import com.example.feature.git.GitViewModel
import com.example.feature.git.PullFetchScreen
import com.example.feature.git.PushScreen
import com.example.feature.git.SourceControlScreen
import com.example.feature.preview.WebPreviewScreen
import com.example.feature.settings.BackupRestoreScreen
import com.example.feature.settings.LinuxModuleScreen
import com.example.feature.settings.LspManagerScreen
import com.example.feature.settings.SettingsScreen
import com.example.feature.workspace.IdeWorkspaceScreen
import com.example.feature.workspace.IdeWorkspaceViewModel
import com.example.feature.workspace.WorkspaceStoragePickerDialog
import com.example.ui.theme.JCodeTheme
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import java.io.File

@Serializable object WorkspaceRoute
@Serializable object SourceControlRoute
@Serializable object CommitRoute
@Serializable object PushRoute
@Serializable object PullFetchRoute
@Serializable object BranchManagerRoute
@Serializable object GitHistoryRoute
@Serializable object DiffViewerRoute
@Serializable object GitAccountsRoute
@Serializable object RepositoryManagerRoute
@Serializable data class CloneRepoRoute(val initialUrl: String = "", val accountId: String? = null)
@Serializable object WebPreviewRoute
@Serializable object SettingsRoute
@Serializable object BackupRestoreRoute
@Serializable object LspManagerRoute
@Serializable object LinuxModuleRoute

@Composable
fun JCodeRootApp(container: AppContainer) {
    val workspaceVm: IdeWorkspaceViewModel = viewModel(factory = IdeWorkspaceViewModel.Factory(container))
    val gitVm: GitViewModel = viewModel(factory = GitViewModel.Factory(container))
    val accountsVm: AccountsAndReposViewModel = viewModel(factory = AccountsAndReposViewModel.Factory(container))

    val workspaceState by workspaceVm.uiState.collectAsStateWithLifecycle()
    val settings by workspaceVm.settings.collectAsStateWithLifecycle()
    val gitStatus by workspaceVm.gitStatus.collectAsStateWithLifecycle()
    val recentFiles by workspaceVm.recentFiles.collectAsStateWithLifecycle()
    val lspConfigs by workspaceVm.lspConfigs.collectAsStateWithLifecycle()
    val lspInstallingProgress by workspaceVm.lspInstallingProgress.collectAsStateWithLifecycle()
    val activeDiagnostics by workspaceVm.activeDiagnostics.collectAsStateWithLifecycle()
    val linuxState by workspaceVm.linuxModuleState.collectAsStateWithLifecycle()
    val pkgSnapshot by container.pkgManager.snapshotFlow.collectAsStateWithLifecycle()
    val lspSessions by container.lspManager.sessionStatusesFlow.collectAsStateWithLifecycle()
    val lspLogs by container.lspManager.logsFlow.collectAsStateWithLifecycle()

    val gitUiState by gitVm.uiState.collectAsStateWithLifecycle()
    val accounts by accountsVm.accounts.collectAsStateWithLifecycle()
    val remoteBindings by accountsVm.remoteBindings.collectAsStateWithLifecycle()
    val accountsUiState by accountsVm.uiState.collectAsStateWithLifecycle()

    val navController = rememberNavController()
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val currentStrings = stringsFor(settings.appLanguage)
    var showWorkspacePicker by remember { mutableStateOf(false) }

    val safFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
            workspaceVm.setSidebarSystemMode(WorkspaceStorageMode.EXTERNAL_SAF)
            workspaceVm.attachSafWorkspace(treeUri)
            navController.popBackStack(WorkspaceRoute, inclusive = false)
        }
    }

    val termuxStorageSafLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { treeUri ->
        if (treeUri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    treeUri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
            workspaceVm.attachTermuxSharedStorageSaf(treeUri)
        }
    }

    val allFilesAccessLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) {
        container.sharedStorageResolver.createHomeStorageSymlinks()
        workspaceVm.refreshStorageStatus()
    }

    LaunchedEffect(workspaceState.pendingSafStorageSetup) {
        if (workspaceState.pendingSafStorageSetup) {
            workspaceVm.consumePendingSafStorageSetup()
            if (!container.sharedStorageResolver.hasAllFilesAccessPermission() &&
                android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R
            ) {
                allFilesAccessLauncher.launch(container.sharedStorageResolver.buildAllFilesAccessIntent())
            } else {
                termuxStorageSafLauncher.launch(null)
            }
        }
    }

    val activeWorkspaceId = workspaceState.activeProject?.id ?: "global"
    val activeRepoDir = workspaceState.activeProject?.let {
        container.workspaceBridge.getWorkingDirectory(it)
    }

    val currentDirectStorageMode = settings.workspaceStorageMode.let {
        if (it == WorkspaceStorageMode.EXTERNAL_SAF) WorkspaceStorageMode.INTERNAL else it
    }

    JCodeTheme(
        themeMode = settings.themeMode,
        useDynamicColor = settings.useDynamicColors
    ) {
        CompositionLocalProvider(LocalAppStrings provides currentStrings) {
            NavHost(
                navController = navController,
                startDestination = WorkspaceRoute
            ) {
                composable<WorkspaceRoute> {
                    IdeWorkspaceScreen(
                        uiState = workspaceState,
                        settings = settings,
                        gitStatus = gitStatus,
                        recentFiles = recentFiles,
                        lspConfigs = lspConfigs,
                        activeDiagnostics = activeDiagnostics,
                        linuxState = linuxState,
                        externalAppDataAvailable = workspaceVm.isExternalAppDataAvailable(),
                        getProjectDisplayPath = { proj -> container.workspaceBridge.getDisplayPath(proj) },
                        termuxHomeDirPath = container.termuxHomeDir.absolutePath,
                        termuxPrefixDirPath = container.pkgManager.getPrefixPath(),
                        onSetSidebarSystemMode = workspaceVm::setSidebarSystemMode,
                        onSelectProject = workspaceVm::switchProject,
                        onCreateProject = workspaceVm::createProject,
                        onRenameProject = workspaceVm::renameProject,
                        onRelocateProject = workspaceVm::relocateProject,
                        onRemoveProjectFromList = workspaceVm::removeProjectFromList,
                        onDeleteProjectPermanently = workspaceVm::deleteProjectPermanently,
                        onPostStatus = workspaceVm::postStatus,
                        onOpenSafFolderPicker = { safFolderLauncher.launch(null) },
                        onToggleFolder = workspaceVm::toggleFolder,
                        onOpenFile = workspaceVm::openFileNode,
                        onOpenRecentPath = workspaceVm::openFileByPath,
                        onCreateFile = workspaceVm::createFile,
                        onCreateFolder = workspaceVm::createFolder,
                        onRenameNode = workspaceVm::renameNode,
                        onDeleteNodes = workspaceVm::deleteNodes,
                        onSetClipboard = workspaceVm::setClipboard,
                        onPasteInto = workspaceVm::pasteInto,
                        onToggleMultiSelect = workspaceVm::toggleMultiSelectMode,
                        onToggleNodeSelect = workspaceVm::toggleNodeSelection,
                        onSearchChange = workspaceVm::updateFileSearch,
                        onRefreshExplorer = workspaceVm::refreshExplorerTree,
                        onSelectTab = workspaceVm::selectTab,
                        onCloseTabConfirmed = workspaceVm::closeTab,
                        onEditorContentChanged = workspaceVm::onEditorContentChanged,
                        onEditorCursorChanged = workspaceVm::onEditorCursorChanged,
                        onSaveActiveTab = workspaceVm::saveActiveTab,
                        onToggleFindBar = workspaceVm::toggleFindBar,
                        onUpdateFindParams = workspaceVm::updateFindParams,
                        onToggleBottomPanel = workspaceVm::toggleBottomPanel,
                        onUpdateBottomPanelHeight = workspaceVm::updateBottomPanelHeight,
                        onRunTerminalCommand = workspaceVm::executeTerminalCommand,
                        onInterruptTerminal = workspaceVm::interruptTerminal,
                        onSendEofTerminal = workspaceVm::sendProjectTerminalEof,
                        onTabCompleteTerminal = workspaceVm::completeTerminalTab,
                        onToggleTerminalLineSelection = workspaceVm::toggleTerminalLineSelection,
                        onSelectAllTerminalLines = workspaceVm::selectAllTerminalLines,
                        onClearTerminalLineSelection = workspaceVm::clearTerminalLineSelection,
                        onCopyTerminalAll = {
                            clipboard.setText(AnnotatedString(workspaceVm.getAllTerminalText()))
                            workspaceVm.postStatus(currentStrings.copiedAllMsg)
                        },
                        onCopyTerminalSelected = {
                            val count = workspaceState.selectedTerminalLineIds.size
                            clipboard.setText(AnnotatedString(workspaceVm.getSelectedTerminalText()))
                            workspaceVm.clearTerminalLineSelection()
                            workspaceVm.postStatus(String.format(currentStrings.copiedSelectedFormat, count))
                        },
                        onOpenSystemTerminal = workspaceVm::openSystemTerminal,
                        onMinimizeSystemTerminal = workspaceVm::minimizeSystemTerminal,
                        onCloseSystemTerminal = workspaceVm::closeSystemTerminal,
                        onToggleSystemTerminalWindowMode = workspaceVm::toggleSystemTerminalWindowMode,
                        onRunSystemTerminalCommand = workspaceVm::executeSystemTerminalCommand,
                        onInterruptSystemTerminal = workspaceVm::interruptSystemTerminal,
                        onSendEofSystemTerminal = workspaceVm::sendSystemTerminalEof,
                        onTabCompleteSystemTerminal = workspaceVm::completeSystemTerminalTab,
                        onShowSystemTabSuggestions = workspaceVm::showSystemTabSuggestions,
                        onRequestSharedStorageSaf = workspaceVm::requestTermuxSharedStorageSaf,
                        onToggleSystemTerminalLineSelection = workspaceVm::toggleSystemTerminalLineSelection,
                        onSelectAllSystemTerminalLines = workspaceVm::selectAllSystemTerminalLines,
                        onClearSystemTerminalLineSelection = workspaceVm::clearSystemTerminalLineSelection,
                        onCopySystemTerminalAll = {
                            clipboard.setText(AnnotatedString(workspaceVm.getAllSystemTerminalText()))
                            workspaceVm.postStatus(currentStrings.copiedAllMsg)
                        },
                        onCopySystemTerminalSelected = {
                            val count = workspaceState.selectedSystemTerminalLineIds.size
                            clipboard.setText(AnnotatedString(workspaceVm.getSelectedSystemTerminalText()))
                            workspaceVm.clearSystemTerminalLineSelection()
                            workspaceVm.postStatus(String.format(currentStrings.copiedSelectedFormat, count))
                        },
                        onClearPreviewConsole = workspaceVm::clearPreviewConsole,
                        onClearBanners = workspaceVm::clearBanners,
                        onNavigateSourceControl = {
                            workspaceVm.refreshGitStatusDebounced(immediate = true)
                            navController.navigate(SourceControlRoute)
                        },
                        onNavigateRepositories = { navController.navigate(RepositoryManagerRoute) },
                        onNavigateGitAccounts = { navController.navigate(GitAccountsRoute) },
                        onNavigatePreview = { navController.navigate(WebPreviewRoute) },
                        onNavigateSettings = { navController.navigate(SettingsRoute) },
                        onNavigateBackup = { navController.navigate(BackupRestoreRoute) },
                        onNavigateLspManager = { navController.navigate(LspManagerRoute) },
                        onNavigateLinuxModule = { navController.navigate(LinuxModuleRoute) },
                        onOpenWorkspacePicker = { showWorkspacePicker = true }
                    )
                }

            composable<SourceControlRoute> {
                SourceControlScreen(
                    activeProject = workspaceState.activeProject,
                    workRepoDir = activeRepoDir,
                    gitStatus = gitStatus,
                    gitUiState = gitUiState,
                    onBack = { navController.popBackStack() },
                    onRefreshStatus = { workspaceVm.refreshGitStatusDebounced(immediate = true) },
                    onInitRepo = { dir ->
                        gitVm.initRepository(dir) {
                            workspaceVm.refreshGitStatusDebounced(immediate = true)
                            workspaceVm.refreshProjects()
                        }
                    },
                    onImportSafToInternal = workspaceVm::importActiveSafToInternal,
                    onStageFile = { dir, path ->
                        gitVm.stageFile(dir, path) { workspaceVm.refreshGitStatusDebounced(immediate = true) }
                    },
                    onUnstageFile = { dir, path ->
                        gitVm.unstageFile(dir, path) { workspaceVm.refreshGitStatusDebounced(immediate = true) }
                    },
                    onStageAll = { dir ->
                        gitVm.stageAll(dir) { workspaceVm.refreshGitStatusDebounced(immediate = true) }
                    },
                    onUnstageAll = { dir ->
                        gitVm.unstageAll(dir) { workspaceVm.refreshGitStatusDebounced(immediate = true) }
                    },
                    onViewFileDiff = { dir, path, stagedOnly ->
                        gitVm.loadWorkingDiff(dir, path.ifBlank { null }, stagedOnly)
                        navController.navigate(DiffViewerRoute)
                    },
                    onOpenFileInEditor = { relPath ->
                        workspaceVm.openRelativeFile(relPath)
                        navController.popBackStack(WorkspaceRoute, inclusive = false)
                    },
                    onResolveConflict = { dir, path, strategy ->
                        gitVm.resolveConflict(dir, path, strategy) {
                            workspaceVm.syncActiveBridgeToSafIfNeeded()
                            workspaceVm.reloadOpenFileIfPresent(path)
                            workspaceVm.refreshGitStatusDebounced(immediate = true)
                        }
                    },
                    onStashSave = { dir ->
                        gitVm.stashSave(dir) {
                            workspaceVm.syncActiveBridgeToSafIfNeeded()
                            workspaceVm.refreshExplorerTree()
                            workspaceVm.refreshGitStatusDebounced(immediate = true)
                        }
                    },
                    onStashPop = { dir ->
                        gitVm.stashPop(dir) {
                            workspaceVm.syncActiveBridgeToSafIfNeeded()
                            workspaceVm.refreshExplorerTree()
                            workspaceVm.refreshGitStatusDebounced(immediate = true)
                        }
                    },
                    onSaveRemote = { dir, name, url ->
                        gitVm.saveRemote(dir, name, url) { workspaceVm.refreshGitStatusDebounced(immediate = true) }
                    },
                    onRemoveRemote = { dir, name ->
                        gitVm.removeRemote(dir, name) { workspaceVm.refreshGitStatusDebounced(immediate = true) }
                    },
                    onCreateTag = { dir, tag, msg ->
                        gitVm.createTag(dir, tag, msg) { workspaceVm.refreshGitStatusDebounced(immediate = true) }
                    },
                    onNavigateCommit = { navController.navigate(CommitRoute) },
                    onNavigatePush = { navController.navigate(PushRoute) },
                    onNavigatePull = { navController.navigate(PullFetchRoute) },
                    onNavigateBranches = { navController.navigate(BranchManagerRoute) },
                    onNavigateHistory = {
                        activeRepoDir?.let { gitVm.loadCommitHistory(it) }
                        navController.navigate(GitHistoryRoute)
                    },
                    onClearFeedback = gitVm::clearFeedback
                )
            }

            composable<CommitRoute> {
                CommitScreen(
                    repoDir = activeRepoDir,
                    gitStatus = gitStatus,
                    gitUiState = gitUiState,
                    onBack = { navController.popBackStack() },
                    onMessageChange = gitVm::updateCommitMessage,
                    onStageFile = { dir, path ->
                        gitVm.stageFile(dir, path) { workspaceVm.refreshGitStatusDebounced(immediate = true) }
                    },
                    onUnstageFile = { dir, path ->
                        gitVm.unstageFile(dir, path) { workspaceVm.refreshGitStatusDebounced(immediate = true) }
                    },
                    onStageAll = { dir ->
                        gitVm.stageAll(dir) { workspaceVm.refreshGitStatusDebounced(immediate = true) }
                    },
                    onUnstageAll = { dir ->
                        gitVm.unstageAll(dir) { workspaceVm.refreshGitStatusDebounced(immediate = true) }
                    },
                    onViewDiff = { dir, path, staged ->
                        gitVm.loadWorkingDiff(dir, path, staged)
                        navController.navigate(DiffViewerRoute)
                    },
                    onCommitConfirmed = { dir ->
                        gitVm.commit(dir) {
                            workspaceVm.refreshGitStatusDebounced(immediate = true)
                            navController.popBackStack()
                        }
                    }
                )
            }

            composable<PushRoute> {
                PushScreen(
                    repoDir = activeRepoDir,
                    gitStatus = gitStatus,
                    gitUiState = gitUiState,
                    accounts = accounts,
                    onBack = { navController.popBackStack() },
                    onSelectAccount = gitVm::selectAccountOverride,
                    onPush = { dir ->
                        gitVm.push(dir, gitStatus) { workspaceVm.refreshGitStatusDebounced(immediate = true) }
                    },
                    onOpenAccounts = { navController.navigate(GitAccountsRoute) },
                    onClearFeedback = gitVm::clearFeedback
                )
            }

            composable<PullFetchRoute> {
                PullFetchScreen(
                    repoDir = activeRepoDir,
                    gitStatus = gitStatus,
                    gitUiState = gitUiState,
                    accounts = accounts,
                    onBack = { navController.popBackStack() },
                    onSelectAccount = gitVm::selectAccountOverride,
                    onFetch = { dir ->
                        gitVm.fetch(dir, gitStatus) { workspaceVm.refreshGitStatusDebounced(immediate = true) }
                    },
                    onPull = { dir ->
                        gitVm.pull(dir, gitStatus) {
                            workspaceVm.syncActiveBridgeToSafIfNeeded()
                            workspaceVm.refreshExplorerTree()
                            workspaceVm.refreshGitStatusDebounced(immediate = true)
                        }
                    },
                    onResolveConflict = { dir, path, strategy ->
                        gitVm.resolveConflict(dir, path, strategy) {
                            workspaceVm.syncActiveBridgeToSafIfNeeded()
                            workspaceVm.reloadOpenFileIfPresent(path)
                            workspaceVm.refreshGitStatusDebounced(immediate = true)
                        }
                    },
                    onOpenAccounts = { navController.navigate(GitAccountsRoute) },
                    onClearFeedback = gitVm::clearFeedback
                )
            }

            composable<BranchManagerRoute> {
                BranchManagerScreen(
                    repoDir = activeRepoDir,
                    gitStatus = gitStatus,
                    gitUiState = gitUiState,
                    onBack = { navController.popBackStack() },
                    onCreateBranch = { dir, name, checkout ->
                        gitVm.createBranch(dir, name, checkout) { workspaceVm.refreshGitStatusDebounced(immediate = true) }
                    },
                    onRenameBranch = { dir, old, newName ->
                        gitVm.renameBranch(dir, old, newName) { workspaceVm.refreshGitStatusDebounced(immediate = true) }
                    },
                    onDeleteBranch = { dir, name ->
                        gitVm.deleteBranch(dir, name, false) { workspaceVm.refreshGitStatusDebounced(immediate = true) }
                    },
                    onCheckoutBranch = { dir, name ->
                        gitVm.checkoutBranch(dir, name) {
                            workspaceVm.syncActiveBridgeToSafIfNeeded()
                            workspaceVm.refreshExplorerTree()
                            workspaceVm.refreshGitStatusDebounced(immediate = true)
                        }
                    },
                    onMergeBranch = { dir, src ->
                        gitVm.mergeBranch(dir, src) {
                            workspaceVm.syncActiveBridgeToSafIfNeeded()
                            workspaceVm.refreshExplorerTree()
                            workspaceVm.refreshGitStatusDebounced(immediate = true)
                        }
                    }
                )
            }

            composable<GitHistoryRoute> {
                GitHistoryScreen(
                    repoDir = activeRepoDir,
                    commits = gitUiState.commitHistory,
                    isBusy = gitUiState.isBusy,
                    onBack = { navController.popBackStack() },
                    onSelectCommit = { dir, commit ->
                        gitVm.loadCommitDiff(dir, commit)
                        navController.navigate(DiffViewerRoute)
                    }
                )
            }

            composable<DiffViewerRoute> {
                DiffViewerScreen(
                    title = gitUiState.diffTitle,
                    diffFiles = gitUiState.diffFiles,
                    onBack = { navController.popBackStack() }
                )
            }

            composable<GitAccountsRoute> {
                GitAccountsScreen(
                    uiState = accountsUiState,
                    accounts = accounts,
                    defaultGithubClientId = settings.githubOAuthClientId,
                    activeRemoteUrl = gitStatus.remoteUrl,
                    remoteBindings = remoteBindings,
                    onBack = { navController.popBackStack() },
                    onSaveAccount = accountsVm::saveAndVerifyAccount,
                    onStartDeviceFlow = accountsVm::startGitHubDeviceFlow,
                    onCancelDeviceFlow = accountsVm::cancelDeviceFlow,
                    onVerifyAccount = accountsVm::verifyExistingAccount,
                    onSetDefault = accountsVm::setDefaultAccount,
                    onRemoveAccount = accountsVm::removeAccount,
                    onBindActiveRemote = accountsVm::bindRemoteToAccount,
                    onClearMessages = accountsVm::clearMessages
                )
            }

            composable<RepositoryManagerRoute> {
                RepositoryManagerScreen(
                    uiState = accountsUiState,
                    accounts = accounts,
                    activeRemoteUrl = gitStatus.remoteUrl,
                    activeBranch = gitStatus.currentBranch,
                    onBack = { navController.popBackStack() },
                    onSelectAccount = { acc -> accountsVm.selectAccount(acc.id) },
                    onLoadRepos = accountsVm::loadRepositoriesForAccount,
                    onCreateRemoteRepo = accountsVm::createRemoteRepository,
                    onOpenCloneScreen = { url, accId ->
                        navController.navigate(CloneRepoRoute(initialUrl = url.orEmpty(), accountId = accId))
                    },
                    onLoadWorkflows = accountsVm::loadGitHubWorkflows,
                    onDispatchWorkflow = accountsVm::dispatchGitHubWorkflow,
                    onNavigateAccounts = { navController.navigate(GitAccountsRoute) },
                    onClearMessages = accountsVm::clearMessages
                )
            }

            composable<CloneRepoRoute> { backStackEntry ->
                val args = backStackEntry.toRoute<CloneRepoRoute>()
                val onCloneDone: (com.example.core.model.ProjectWorkspace) -> Unit = { workspace ->
                    workspaceVm.setSidebarSystemMode(workspace.storageMode)
                    workspaceVm.refreshProjects()
                    workspaceVm.switchProject(workspace, openDefaultFile = true)
                    navController.popBackStack(WorkspaceRoute, inclusive = false)
                }
                CloneRepositoryScreen(
                    initialUrl = args.initialUrl,
                    initialAccountId = args.accountId,
                    defaultWorkspaceSubdir = settings.defaultWorkspaceSubdir,
                    initialStorageMode = settings.workspaceStorageMode,
                    externalAppDataAvailable = workspaceVm.isExternalAppDataAvailable(),
                    hasAllFilesAccess = workspaceState.allFilesAccessGranted,
                    allFilesAccessIntent = container.sharedStorageResolver.buildAllFilesAccessIntent(),
                    onRefreshStorageAccess = {
                        container.sharedStorageResolver.createHomeStorageSymlinks()
                        workspaceVm.refreshStorageStatus()
                    },
                    getRootPathPreview = { mode, subdir ->
                        val cleanSub = subdir.trim().ifBlank { settings.defaultWorkspaceSubdir }
                        val storageMode = when (mode) {
                            CloneDestinationMode.EXTERNAL_APP_DATA -> WorkspaceStorageMode.EXTERNAL_APP_DATA
                            else -> WorkspaceStorageMode.INTERNAL
                        }
                        container.internalWorkspaceManager.getDisplayPath(cleanSub, storageMode)
                    },
                    accounts = accounts,
                    uiState = accountsUiState,
                    onBack = { navController.popBackStack() },
                    onClone = { url, folder, accId, destMode, customSubdir, customDirectPath, safUri, createSubfolder ->
                        accountsVm.cloneRepository(
                            remoteUrl = url,
                            folderName = folder,
                            accountId = accId,
                            destinationMode = destMode,
                            customSubdir = customSubdir,
                            customDirectPath = customDirectPath,
                            safTreeUriString = safUri,
                            createSafSubfolder = createSubfolder,
                            openSafAfterClone = true,
                            onCloned = onCloneDone
                        )
                    },
                    onConfirmOverwriteClone = accountsVm::confirmOverwriteClone,
                    onDismissOverwriteClone = accountsVm::dismissOverwriteClone,
                    onCancelClone = accountsVm::cancelClone,
                    onOpenAccounts = { navController.navigate(GitAccountsRoute) }
                )
            }

            composable<WebPreviewRoute> {
                WebPreviewScreen(
                    activeProject = workspaceState.activeProject,
                    activeTabRelativePath = workspaceState.activeTab?.relativePath,
                    settings = settings,
                    consoleEntries = workspaceState.previewConsoleEntries,
                    onToggleJavaScript = { enabled ->
                        scope.launch {
                            container.settingsRepository.updateSettings { it.copy(previewJavaScriptEnabled = enabled) }
                        }
                    },
                    onConsoleLog = workspaceVm::addPreviewConsoleLog,
                    onClearConsole = workspaceVm::clearPreviewConsole,
                    onBack = { navController.popBackStack() }
                )
            }

            composable<SettingsRoute> {
                SettingsScreen(
                    settings = settings,
                    activeProject = workspaceState.activeProject,
                    allFilesAccessGranted = workspaceState.allFilesAccessGranted,
                    linkedSafCount = workspaceState.linkedSafRootsCount,
                    storageSymlinksCount = workspaceState.storageSymlinksCount,
                    allFilesAccessIntent = container.sharedStorageResolver.buildAllFilesAccessIntent(),
                    onRefreshStorageAccess = {
                        container.sharedStorageResolver.createHomeStorageSymlinks()
                        workspaceVm.refreshStorageStatus()
                    },
                    onLinkSafFolder = { termuxStorageSafLauncher.launch(null) },
                    onUpdateSettings = { transform ->
                        scope.launch { container.settingsRepository.updateSettings(transform) }
                    },
                    onOpenWorkspacePicker = { showWorkspacePicker = true },
                    onNavigateAccounts = { navController.navigate(GitAccountsRoute) },
                    onNavigateLsp = { navController.navigate(LspManagerRoute) },
                    onNavigateLinux = { navController.navigate(LinuxModuleRoute) },
                    onNavigateBackup = { navController.navigate(BackupRestoreRoute) },
                    onBack = { navController.popBackStack() }
                )
            }

            composable<BackupRestoreRoute> {
                BackupRestoreScreen(
                    activeProject = workspaceState.activeProject,
                    workspaceRootDir = container.internalWorkspaceManager.getWorkspacesRoot(
                        settings.defaultWorkspaceSubdir,
                        currentDirectStorageMode
                    ),
                    zipBackupManager = container.zipBackupManager,
                    onProjectRestored = { restored ->
                        workspaceVm.refreshProjects()
                        workspaceVm.switchProject(restored, openDefaultFile = true)
                    },
                    onBack = { navController.popBackStack() }
                )
            }

            composable<LspManagerRoute> {
                LspManagerScreen(
                    configs = lspConfigs,
                    installingProgress = lspInstallingProgress,
                    sessionStatuses = lspSessions,
                    lspLogs = lspLogs,
                    activeWorkspaceId = activeWorkspaceId,
                    appLanguage = settings.appLanguage,
                    storageUsedBytes = container.lspManager.getModuleStorageBytes(),
                    getServerDirPath = container.lspManager::getServerDirectoryPath,
                    onRescan = container.lspManager::rescanServers,
                    onInstallServer = { lang, url ->
                        scope.launch {
                            container.lspManager.installServer(lang, url).onSuccess {
                                container.lspManager.ensureSessionReady(activeWorkspaceId, lang)
                            }
                        }
                    },
                    onUpdateServer = { lang ->
                        scope.launch { container.lspManager.updateServer(lang) }
                    },
                    onUninstallServer = { lang ->
                        scope.launch { container.lspManager.uninstallServer(lang) }
                    },
                    onToggleServer = { lang, enabled ->
                        scope.launch {
                            container.lspManager.toggleServer(lang, enabled, lspConfigs, activeWorkspaceId)
                            if (enabled) {
                                container.lspManager.ensureSessionReady(activeWorkspaceId, lang)
                            }
                        }
                    },
                    onRestartServer = { lang ->
                        scope.launch { container.lspManager.restartSession(activeWorkspaceId, lang) }
                    },
                    onRepairServer = { lang ->
                        scope.launch { container.lspManager.repairServer(lang, activeWorkspaceId) }
                    },
                    onUpdateCommand = { lang, cmd ->
                        scope.launch { container.lspManager.updateCommand(lang, cmd, lspConfigs) }
                    },
                    onUpdateCustomUrl = { lang, url ->
                        scope.launch { container.lspManager.updateCustomPackageUrl(lang, url, lspConfigs) }
                    },
                    onBack = { navController.popBackStack() }
                )
            }

            composable<LinuxModuleRoute> {
                LinuxModuleScreen(
                    state = linuxState,
                    levelSpecs = container.linuxRuntimeManager.levelSpecs,
                    pkgSnapshot = pkgSnapshot,
                    appLanguage = settings.appLanguage,
                    onInstallLevel = { lvl, url ->
                        scope.launch { container.linuxRuntimeManager.installLevel(lvl, url) }
                    },
                    onUpdateLevel = { lvl ->
                        scope.launch { container.linuxRuntimeManager.updateLevel(lvl) }
                    },
                    onRepairLevel = { lvl ->
                        scope.launch { container.linuxRuntimeManager.repairLevel(lvl) }
                    },
                    onActivateLevel = { lvl ->
                        scope.launch { container.linuxRuntimeManager.activateLevel(lvl) }
                    },
                    onUninstallLevel = { lvl ->
                        scope.launch { container.linuxRuntimeManager.uninstallLevel(lvl) }
                    },
                    onSaveArchiveUrl = { lvl, url ->
                        scope.launch { container.linuxRuntimeManager.saveArchiveUrl(lvl, url) }
                    },
                    onSetConsent = { granted ->
                        scope.launch { container.linuxRuntimeManager.setRuntimeConsent(granted, linuxState) }
                    },
                    onClearStorage = {
                        scope.launch { container.linuxRuntimeManager.clearOptionalRuntimeStorage(linuxState) }
                    },
                    onPkgUpdate = { repoUrl ->
                        scope.launch { container.pkgManager.updateIndex(repoUrl) }
                    },
                    onPkgUpgrade = {
                        scope.launch { container.pkgManager.upgradeAll() }
                    },
                    onPkgInstall = { pkgName ->
                        scope.launch { container.pkgManager.install(listOf(pkgName)) }
                    },
                    onPkgUninstall = { pkgName ->
                        scope.launch { container.pkgManager.uninstall(listOf(pkgName)) }
                    },
                    onPkgRepair = { pkgName ->
                        scope.launch { container.pkgManager.repair(pkgName) }
                    },
                    onBack = { navController.popBackStack() }
                )
            }
        }

            WorkspaceStoragePickerDialog(
                visible = showWorkspacePicker,
                activeProject = workspaceState.activeProject,
                projects = workspaceState.projects,
                internalDisplayPath = workspaceVm.getStorageDisplayPath(WorkspaceStorageMode.INTERNAL),
                externalAppDataDisplayPath = workspaceVm.getStorageDisplayPath(WorkspaceStorageMode.EXTERNAL_APP_DATA),
                externalAppDataAvailable = workspaceVm.isExternalAppDataAvailable(),
                onDismiss = { showWorkspacePicker = false },
                onUseInternalMode = {
                    workspaceVm.switchWorkspaceStorageMode(WorkspaceStorageMode.INTERNAL)
                    navController.popBackStack(WorkspaceRoute, inclusive = false)
                },
                onUseExternalAppDataMode = {
                    workspaceVm.switchWorkspaceStorageMode(WorkspaceStorageMode.EXTERNAL_APP_DATA)
                    navController.popBackStack(WorkspaceRoute, inclusive = false)
                },
                onSelectProject = { proj ->
                    workspaceVm.switchProject(proj, openDefaultFile = true)
                    navController.popBackStack(WorkspaceRoute, inclusive = false)
                },
                onOpenManualSafPicker = { safFolderLauncher.launch(null) }
            )
        }
    }
}
