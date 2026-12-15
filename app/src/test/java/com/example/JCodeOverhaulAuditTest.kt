package com.example

import android.content.Context
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.core.app.ApplicationProvider
import com.example.core.common.AppContainer
import com.example.core.common.LocalAppStrings
import com.example.core.common.stringsFor
import com.example.core.model.CloneDestinationMode
import com.example.core.model.ProjectWorkspace
import com.example.core.model.SystemTerminalWindowMode
import com.example.core.model.TerminalLineKind
import com.example.feature.accounts.AccountsAndReposViewModel
import com.example.feature.workspace.IdeWorkspaceScreen
import com.example.feature.workspace.IdeWorkspaceViewModel
import com.example.terminal.TerminalScopeMode
import com.example.ui.theme.JCodeTheme
import kotlinx.coroutines.test.runTest
import org.eclipse.jgit.api.Git
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLooper
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class JCodeOverhaulAuditTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `package identity and multiline bash commands with autocd functions case and honest binary execution`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        assertEquals("com.jcode.editor", BuildConfig.APPLICATION_ID)
        assertEquals("com.jcode.editor", context.packageName)

        val container = AppContainer(context)
        val homeDir = container.termuxHomeDir
        val prefixDir = container.pkgManager.getPrefixDir()
        val dummyProj = tempFolder.newFolder("auditProj")

        suspend fun runSystem(cmd: String) = container.commandEngine.executeWithLevel(
            commandLine = cmd,
            projectRoot = dummyProj,
            currentDir = File(container.commandEngine.getSystemSessionCwdPath(homeDir)),
            gitAuthorName = "JCode Dev",
            gitAuthorEmail = "dev@jcode.editor",
            activeLevel = 5,
            scopeMode = TerminalScopeMode.TERMUX_SYSTEM
        )

        // Exact multi-line paste batch requested by user audit
        val batchScript = """
            echo ${'$'}HOME
            echo ${'$'}PREFIX
            echo ${'$'}PATH
            echo "${'$'}HOME"
            echo "${'$'}PREFIX"
            mkdir -p "${'$'}HOME/test"
            "${'$'}HOME/test"
            pwd
            "${'$'}PREFIX"
            pwd
            "${'$'}HOME"
            pwd
        """.trimIndent()

        val batchOut = runSystem(batchScript)
        assertEquals(batchOut.stderr, 0, batchOut.exitCode)
        val lines = batchOut.stdout.lines()
        assertTrue("Missing HOME line in:\n${batchOut.stdout}", lines.contains(homeDir.canonicalPath))
        assertTrue("Missing PREFIX line in:\n${batchOut.stdout}", lines.contains(prefixDir.canonicalPath))
        assertTrue(
            "Direct quoted \$HOME/test navigation failed:\n${batchOut.stdout}",
            lines.contains("${homeDir.canonicalPath}/test")
        )
        assertEquals(homeDir.canonicalPath, File(container.commandEngine.getSystemSessionCwdPath(homeDir)).canonicalPath)

        // Unquoted direct variable directory navigation ($HOME/test and $PREFIX)
        val directPrefix = runSystem("\$PREFIX")
        assertEquals(directPrefix.stderr, 0, directPrefix.exitCode)
        assertEquals(prefixDir.canonicalPath, File(container.commandEngine.getSystemSessionCwdPath(homeDir)).canonicalPath)

        // Bash control structures (case ... esac, for, if, shell functions, redirection, pipes, $?)
        val controlScript = """
            greet() {
              case "${'$'}1" in
                ok) echo "CASE_OK" ;;
                *) echo "CASE_OTHER" ;;
              esac
            }
            greet ok
            SUM=0
            for n in 1 2 3; do
              echo "item_${'$'}n" >> "${'$'}HOME/test/items.txt"
            done
            if [ -f "${'$'}HOME/test/items.txt" ]; then
              cat "${'$'}HOME/test/items.txt" | wc -l
            fi
            false
            echo "STATUS=${'$'}?"
        """.trimIndent()
        val controlOut = runSystem(controlScript)
        assertEquals(controlOut.stderr, 0, controlOut.exitCode)
        assertTrue(controlOut.stdout, controlOut.stdout.contains("CASE_OK"))
        assertTrue(controlOut.stdout, controlOut.stdout.contains("3"))
        assertTrue(controlOut.stdout, controlOut.stdout.contains("STATUS=1"))

        // Un-installed native binaries (git, php, proot) must return exit code 127 cleanly
        val unInstalledGit = runSystem("git --version")
        assertEquals(127, unInstalledGit.exitCode)

        val pkgListEmpty = runSystem("pkg list-installed")
        assertEquals(0, pkgListEmpty.exitCode)
        assertTrue(pkgListEmpty.stdout.contains("no packages installed"))

        // Installing a real .deb into $PREFIX via dpkg -i puts real executable in $PREFIX/bin
        val gitDeb = TestDebBuilder.buildDeb(
            packageName = "git",
            version = "2.47.1",
            description = "Distributed version control",
            files = mapOf("bin/git" to "#!/bin/sh\necho \"git version 2.47.1\"\n".toByteArray()),
            executablePaths = setOf("bin/git")
        )
        File(homeDir, "git_audit.deb").writeBytes(gitDeb.bytes)
        val dpkgInstall = runSystem("dpkg -i ~/git_audit.deb")
        assertEquals(dpkgInstall.stderr, 0, dpkgInstall.exitCode)

        val pkgList = runSystem("pkg list-installed")
        assertTrue(pkgList.stdout.contains("git/"))

        val gitVer = runSystem("git --version")
        assertEquals(0, gitVer.exitCode)
        assertTrue(gitVer.stdout.contains("git version"))

        val missingPhp = runSystem("php -v")
        assertEquals(127, missingPhp.exitCode)
        assertFalse(missingPhp.stdout.contains("8."))

        // If host environment has java in PATH, verify real java -version executes via ProcessBuilder
        val hostJavaExists = (System.getenv("PATH") ?: "").split(File.pathSeparator)
            .any { dir -> File(dir, "java").let { it.exists() && it.canExecute() } }
        if (hostJavaExists) {
            val javaOut = runSystem("java -version")
            assertEquals(javaOut.stderr, 0, javaOut.exitCode)
            val combined = javaOut.stdout + "\n" + javaOut.stderr
            assertTrue("Expected real JVM output, got: $combined", combined.contains("version", ignoreCase = true))
        }
    }

    @Test
    fun `custom clone preserves git history persists across ViewModel reload and guards non-empty targets`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val container = AppContainer(context)

        // Create a real bare remote Git repository with 2 commits
        val remoteBare = tempFolder.newFolder("custom_remote.git")
        Git.init().setBare(true).setDirectory(remoteBare).setInitialBranch("main").call().close()
        val seedDir = tempFolder.newFolder("seed_repo")
        container.jgitEngine.init(seedDir, "main").getOrThrow()
        File(seedDir, "README.md").writeText("# Custom Clone Audit\n")
        File(seedDir, "index.html").writeText("<h1>Audit App</h1>\n")
        container.jgitEngine.stageAll(seedDir).getOrThrow()
        container.jgitEngine.commit(seedDir, "Initial audit commit", "Audit", "audit@jcode.editor").getOrThrow()
        Git.open(seedDir).use { g ->
            g.remoteAdd().setName("origin").setUri(org.eclipse.jgit.transport.URIish(remoteBare.toURI().toString())).call()
        }
        container.jgitEngine.push(seedDir, "origin", null).getOrThrow()

        // Non-empty directory guard must NOT wipe existing directory when clone fails or targets non-empty folder
        val nonEmptyTarget = tempFolder.newFolder("occupied_dir")
        val keepFile = File(nonEmptyTarget, "important_user_file.txt").apply { writeText("do-not-delete") }
        val guardedClone = container.jgitEngine.cloneRepository(
            remoteUrl = remoteBare.toURI().toString(),
            targetDir = nonEmptyTarget,
            credentialsProvider = null,
            onProgress = {},
            isCancelled = { false },
            allowLocalFileUrl = true
        )
        assertTrue(guardedClone.isFailure)
        assertTrue(keepFile.exists())
        assertEquals("do-not-delete", keepFile.readText())

        val viewModelStore = ViewModelStore()
        try {
        // Clone with space-preserving folder name into custom internal subdir via AccountsAndReposViewModel
        val accountsVm = ViewModelProvider(
            viewModelStore,
            AccountsAndReposViewModel.Factory(container)
        )[AccountsAndReposViewModel::class.java]
        var clonedWorkspace: ProjectWorkspace? = null
        accountsVm.cloneRepository(
            remoteUrl = remoteBare.toURI().toString(),
            folderName = "audit cloned app",
            accountId = null,
            destinationMode = CloneDestinationMode.INTERNAL,
            customSubdir = "custom_team/clients",
            allowLocalFileUrl = true
        ) { ws ->
            clonedWorkspace = ws
        }

        val deadline = System.currentTimeMillis() + 8000L
        while (clonedWorkspace == null && System.currentTimeMillis() < deadline) {
            ShadowLooper.idleMainLooper()
            Thread.sleep(50)
        }
        val ws = requireNotNull(clonedWorkspace) {
            "Clone failed: ${accountsVm.uiState.value.errorMessage}"
        }
        val clonedDir = File(ws.rootPathOrUri)
        assertEquals("audit cloned app", clonedDir.name)
        assertTrue(File(clonedDir, ".git").isDirectory)
        assertTrue(File(clonedDir, "README.md").exists())
        val gitStatus = container.jgitEngine.getStatus(clonedDir)
        assertTrue(gitStatus.isGitRepo)
        assertEquals("main", gitStatus.currentBranch)
        assertTrue(!gitStatus.remoteUrl.isNullOrBlank())
        assertTrue(container.jgitEngine.getLog(clonedDir).isNotEmpty())

        // Pre-clone overwrite guard: targeting an already non-empty folder triggers pendingOverwriteConfirm without deleting user files
        var overwrittenWs: ProjectWorkspace? = null
        accountsVm.cloneRepository(
            remoteUrl = remoteBare.toURI().toString(),
            folderName = "audit cloned app",
            accountId = null,
            destinationMode = CloneDestinationMode.INTERNAL,
            customSubdir = "custom_team/clients",
            allowLocalFileUrl = true
        ) { wsOverwritten ->
            overwrittenWs = wsOverwritten
        }
        val confirmDeadline = System.currentTimeMillis() + 4000L
        while (accountsVm.uiState.value.pendingOverwriteConfirm == null && System.currentTimeMillis() < confirmDeadline) {
            ShadowLooper.idleMainLooper()
            Thread.sleep(25)
        }
        assertNotNull(accountsVm.uiState.value.pendingOverwriteConfirm)
        assertTrue(File(clonedDir, "README.md").exists())
        accountsVm.dismissOverwriteClone()
        assertEquals(null, accountsVm.uiState.value.pendingOverwriteConfirm)

        // CUSTOM_PATH to /sdcard/... without MANAGE_EXTERNAL_STORAGE fails honestly with All Files Access error
        accountsVm.cloneRepository(
            remoteUrl = remoteBare.toURI().toString(),
            folderName = "sd clone",
            accountId = null,
            destinationMode = CloneDestinationMode.CUSTOM_PATH,
            customDirectPath = "/sdcard/Projects",
            allowLocalFileUrl = true
        ) {}
        val errDeadline = System.currentTimeMillis() + 4000L
        while (accountsVm.uiState.value.errorMessage == null && System.currentTimeMillis() < errDeadline) {
            ShadowLooper.idleMainLooper()
            Thread.sleep(25)
        }
        assertTrue(
            "Expected All Files Access denial, got '${accountsVm.uiState.value.errorMessage}'",
            accountsVm.uiState.value.errorMessage.orEmpty().contains("All Files Access", ignoreCase = true)
        )

        // CUSTOM_PATH to ~/direct_custom_repos succeeds and persists git repo
        var homeCustomWs: ProjectWorkspace? = null
        accountsVm.cloneRepository(
            remoteUrl = remoteBare.toURI().toString(),
            folderName = "home custom repo",
            accountId = null,
            destinationMode = CloneDestinationMode.CUSTOM_PATH,
            customDirectPath = "~/direct_custom_repos",
            allowLocalFileUrl = true
        ) { homeCustomWs = it }
        val homeDeadline = System.currentTimeMillis() + 6000L
        while (homeCustomWs == null && System.currentTimeMillis() < homeDeadline) {
            ShadowLooper.idleMainLooper()
            Thread.sleep(25)
        }
        assertNotNull("Expected ~/direct_custom_repos clone to succeed: ${accountsVm.uiState.value.errorMessage}", homeCustomWs)
        assertTrue(File(homeCustomWs!!.rootPathOrUri, ".git").isDirectory)

        // Reload fresh IdeWorkspaceViewModel -> custom cloned repo must still appear in project list
        val reloadedVm = ViewModelProvider(
            viewModelStore,
            IdeWorkspaceViewModel.Factory(container)
        )[IdeWorkspaceViewModel::class.java]
        val listDeadline = System.currentTimeMillis() + 6000L
        while (reloadedVm.uiState.value.projects.none { it.rootPathOrUri == clonedDir.absolutePath } &&
            System.currentTimeMillis() < listDeadline
        ) {
            ShadowLooper.idleMainLooper()
            Thread.sleep(50)
        }
        assertTrue(
            "Custom cloned repo missing after IdeWorkspaceViewModel reload",
            reloadedVm.uiState.value.projects.any { it.rootPathOrUri == clonedDir.absolutePath && it.isGitRepo }
        )

        // Commit inside cloned repo -> verify source control sync works
        File(clonedDir, "notes.txt").writeText("audited\n")
        container.jgitEngine.stageAll(clonedDir).getOrThrow()
        container.jgitEngine.commit(clonedDir, "Add notes", "Audit", "audit@jcode.editor").getOrThrow()
        assertEquals(2, container.jgitEngine.getLog(clonedDir).size)
        } finally {
            viewModelStore.clear()
        }
    }

    @Test
    fun `top and bottom terminals enforce coordination fullscreen default minimize indicator and inline buffer`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val container = AppContainer(context)
        val viewModelStore = ViewModelStore()
        val vm = ViewModelProvider(
            viewModelStore,
            IdeWorkspaceViewModel.Factory(container)
        )[IdeWorkspaceViewModel::class.java]
        try {

        composeRule.setContent {
            val uiState by vm.uiState.collectAsStateWithLifecycle()
            val settings by vm.settings.collectAsStateWithLifecycle()
            val gitStatus by vm.gitStatus.collectAsStateWithLifecycle()
            val recentFiles by vm.recentFiles.collectAsStateWithLifecycle()
            val lspConfigs by vm.lspConfigs.collectAsStateWithLifecycle()
            val activeDiagnostics by vm.activeDiagnostics.collectAsStateWithLifecycle()
            val linuxState by vm.linuxModuleState.collectAsStateWithLifecycle()
            val strings = stringsFor(settings.appLanguage)

            JCodeTheme(themeMode = settings.themeMode, useDynamicColor = false) {
                CompositionLocalProvider(LocalAppStrings provides strings) {
                    IdeWorkspaceScreen(
                        uiState = uiState,
                        settings = settings,
                        gitStatus = gitStatus,
                        recentFiles = recentFiles,
                        lspConfigs = lspConfigs,
                        activeDiagnostics = activeDiagnostics,
                        linuxState = linuxState,
                        externalAppDataAvailable = vm.isExternalAppDataAvailable(),
                        getProjectDisplayPath = { container.workspaceBridge.getDisplayPath(it) },
                        termuxHomeDirPath = container.termuxHomeDir.absolutePath,
                        termuxPrefixDirPath = container.pkgManager.getPrefixPath(),
                        onSetSidebarSystemMode = vm::setSidebarSystemMode,
                        onSelectProject = vm::switchProject,
                        onCreateProject = vm::createProject,
                        onRenameProject = vm::renameProject,
                        onRelocateProject = vm::relocateProject,
                        onRemoveProjectFromList = vm::removeProjectFromList,
                        onDeleteProjectPermanently = vm::deleteProjectPermanently,
                        onPostStatus = vm::postStatus,
                        onOpenSafFolderPicker = {},
                        onToggleFolder = vm::toggleFolder,
                        onOpenFile = vm::openFileNode,
                        onOpenRecentPath = vm::openFileByPath,
                        onCreateFile = vm::createFile,
                        onCreateFolder = vm::createFolder,
                        onRenameNode = vm::renameNode,
                        onDeleteNodes = vm::deleteNodes,
                        onSetClipboard = vm::setClipboard,
                        onPasteInto = vm::pasteInto,
                        onToggleMultiSelect = vm::toggleMultiSelectMode,
                        onToggleNodeSelect = vm::toggleNodeSelection,
                        onSearchChange = vm::updateFileSearch,
                        onRefreshExplorer = vm::refreshExplorerTree,
                        onSelectTab = vm::selectTab,
                        onCloseTabConfirmed = vm::closeTab,
                        onEditorContentChanged = vm::onEditorContentChanged,
                        onEditorCursorChanged = vm::onEditorCursorChanged,
                        onSaveActiveTab = vm::saveActiveTab,
                        onToggleFindBar = vm::toggleFindBar,
                        onUpdateFindParams = vm::updateFindParams,
                        onToggleBottomPanel = vm::toggleBottomPanel,
                        onUpdateBottomPanelHeight = vm::updateBottomPanelHeight,
                        onRunTerminalCommand = vm::executeTerminalCommand,
                        onInterruptTerminal = vm::interruptTerminal,
                        onSendEofTerminal = vm::sendProjectTerminalEof,
                        onTabCompleteTerminal = vm::completeTerminalTab,
                        onToggleTerminalLineSelection = vm::toggleTerminalLineSelection,
                        onSelectAllTerminalLines = vm::selectAllTerminalLines,
                        onClearTerminalLineSelection = vm::clearTerminalLineSelection,
                        onCopyTerminalAll = {},
                        onCopyTerminalSelected = {},
                        onOpenSystemTerminal = vm::openSystemTerminal,
                        onMinimizeSystemTerminal = vm::minimizeSystemTerminal,
                        onCloseSystemTerminal = vm::closeSystemTerminal,
                        onToggleSystemTerminalWindowMode = vm::toggleSystemTerminalWindowMode,
                        onRunSystemTerminalCommand = vm::executeSystemTerminalCommand,
                        onInterruptSystemTerminal = vm::interruptSystemTerminal,
                        onSendEofSystemTerminal = vm::sendSystemTerminalEof,
                        onTabCompleteSystemTerminal = vm::completeSystemTerminalTab,
                        onShowSystemTabSuggestions = vm::showSystemTabSuggestions,
                        onRequestSharedStorageSaf = vm::requestTermuxSharedStorageSaf,
                        onToggleSystemTerminalLineSelection = vm::toggleSystemTerminalLineSelection,
                        onSelectAllSystemTerminalLines = vm::selectAllSystemTerminalLines,
                        onClearSystemTerminalLineSelection = vm::clearSystemTerminalLineSelection,
                        onCopySystemTerminalAll = {},
                        onCopySystemTerminalSelected = {},
                        onClearPreviewConsole = vm::clearPreviewConsole,
                        onClearBanners = vm::clearBanners,
                        onNavigateSourceControl = {},
                        onNavigateRepositories = {},
                        onNavigateGitAccounts = {},
                        onNavigatePreview = {},
                        onNavigateSettings = {},
                        onNavigateBackup = {},
                        onNavigateLspManager = {},
                        onNavigateLinuxModule = {},
                        onOpenWorkspacePicker = {}
                    )
                }
            }
        }

        composeRule.waitUntil(timeoutMillis = 6000) {
            ShadowLooper.idleMainLooper()
            vm.uiState.value.activeProject != null
        }

        // 1. Tap Top Terminal button -> opens directly in FULLSCREEN in active project's CWD
        composeRule.onNodeWithTag("toggle_terminal_btn").performClick()
        composeRule.waitUntil(timeoutMillis = 4000) {
            ShadowLooper.idleMainLooper()
            vm.uiState.value.isSystemTerminalOpen
        }
        assertEquals(SystemTerminalWindowMode.FULLSCREEN, vm.uiState.value.systemTerminalWindowMode)
        val expectedProjPath = File(vm.uiState.value.activeProject!!.rootPathOrUri).canonicalPath
        assertEquals(expectedProjPath, File(vm.uiState.value.systemTerminalCwdPath).canonicalPath)
        composeRule.onNodeWithTag("system_termux_overlay").assertIsDisplayed()
        composeRule.onNodeWithTag("termux_minimize_btn").assertIsDisplayed()
        composeRule.onNodeWithTag("termux_close_btn").assertIsDisplayed()
        composeRule.onNodeWithTag("termux_ctrl_d_btn").performScrollTo().assertIsDisplayed()

        // Run command & cd inside Top Terminal so session has output and updated CWD
        composeRule.onNodeWithTag("termux_inline_input").performClick()
        composeRule.onNodeWithTag("termux_inline_input").performTextInput("cd \$HOME && echo SESSION_ALIVE_123")
        composeRule.onNodeWithTag("termux_inline_input").performImeAction()
        composeRule.waitUntil(timeoutMillis = 6000) {
            ShadowLooper.idleMainLooper()
            vm.uiState.value.systemTerminalLines.any {
                it.kind == TerminalLineKind.STDOUT && it.text == "SESSION_ALIVE_123"
            }
        }

        // 2. Tap Minimize -> overlay hides, TERMINAL ON indicator appears, session output & CWD preserved
        composeRule.onNodeWithTag("termux_minimize_btn").performClick()
        composeRule.waitUntil(timeoutMillis = 4000) {
            ShadowLooper.idleMainLooper()
            vm.uiState.value.isSystemTerminalMinimized
        }
        composeRule.onNodeWithTag("system_termux_overlay").assertDoesNotExist()
        composeRule.onNodeWithTag("terminal_on_indicator").assertIsDisplayed()
        composeRule.onNodeWithText("TERMINAL ON").assertIsDisplayed()

        // 3. Tap TERMINAL ON indicator -> restores Top Terminal with session output & $HOME CWD intact
        composeRule.onNodeWithTag("terminal_on_indicator").performClick()
        composeRule.waitUntil(timeoutMillis = 4000) {
            ShadowLooper.idleMainLooper()
            vm.uiState.value.isSystemTerminalOpen
        }
        composeRule.onNodeWithTag("system_termux_overlay").assertIsDisplayed()
        assertEquals(container.termuxHomeDir.canonicalPath, File(vm.uiState.value.systemTerminalCwdPath).canonicalPath)
        assertTrue(vm.uiState.value.systemTerminalLines.any { it.kind == TerminalLineKind.STDOUT && it.text == "SESSION_ALIVE_123" })

        // 4. Minimize and open Bottom Terminal -> old OutlinedTextField & Send button MUST NOT EXIST; inline buffer + CTRL+D work
        composeRule.onNodeWithTag("termux_minimize_btn").performClick()
        composeRule.onNodeWithTag("bottom_status_terminal_btn").performClick()
        composeRule.waitUntil(timeoutMillis = 4000) {
            ShadowLooper.idleMainLooper()
            vm.uiState.value.isBottomPanelOpen
        }
        composeRule.onNodeWithTag("terminal_command_input").assertDoesNotExist()
        composeRule.onNodeWithTag("terminal_send_btn").assertDoesNotExist()
        composeRule.onNodeWithTag("bottom_terminal_inline_input").assertIsDisplayed()
        composeRule.onNodeWithTag("bottom_term_ctrl_d_btn").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithTag("terminal_on_indicator").assertIsDisplayed()

        composeRule.onNodeWithTag("bottom_terminal_inline_input").performClick()
        composeRule.onNodeWithTag("bottom_terminal_inline_input").performTextInput("echo BOTTOM_INLINE_OK")
        composeRule.onNodeWithTag("bottom_terminal_inline_input").performImeAction()
        composeRule.waitUntil(timeoutMillis = 6000) {
            ShadowLooper.idleMainLooper()
            vm.uiState.value.terminalLines.any { it.kind == TerminalLineKind.STDOUT && it.text == "BOTTOM_INLINE_OK" }
        }

        // 5. Mutual exclusion: opening Top Terminal hides Bottom Panel automatically
        composeRule.onNodeWithTag("toggle_terminal_btn").performClick()
        composeRule.waitUntil(timeoutMillis = 4000) {
            ShadowLooper.idleMainLooper()
            vm.uiState.value.isSystemTerminalOpen && !vm.uiState.value.isBottomPanelOpen
        }
        composeRule.onNodeWithTag("bottom_terminal_inline_input").assertDoesNotExist()

        // 6. Tap Close -> terminates session and removes TERMINAL ON indicator
        composeRule.onNodeWithTag("termux_close_btn").performClick()
        composeRule.waitUntil(timeoutMillis = 4000) {
            ShadowLooper.idleMainLooper()
            !vm.uiState.value.isSystemTerminalOpen && !vm.uiState.value.isSystemTerminalMinimized && !vm.uiState.value.hasActiveSystemTerminalSession
        }
        composeRule.onNodeWithTag("terminal_on_indicator").assertDoesNotExist()
        } finally {
            viewModelStore.clear()
        }
    }
}
