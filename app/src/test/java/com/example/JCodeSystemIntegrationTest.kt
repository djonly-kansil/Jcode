package com.example

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.example.core.common.AppContainer
import com.example.core.model.LspRuntimeState
import com.example.core.model.PkgInstallStatus
import com.example.core.model.WorkspaceStorageMode
import com.example.modules.pkg.TermuxPackageManager
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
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
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class JCodeSystemIntegrationTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `termux pkg parses APT index resolves dependencies blocks conflicts repairs broken and isolates proot apt`() = runTest {
        val aptPackagesText = """
            Package: jq-custom
            Version: 1.7.1-2
            Architecture: aarch64
            Depends: libonig
            Section: utils
            Installed-Size: 512
            Size: 180000
            Description: Lightweight CLI JSON processor

            Package: libonig
            Version: 6.9.9
            Architecture: aarch64
            Section: libs
            Installed-Size: 256
            Size: 90000
            Description: Regular expression library

            Package: foreign-riscv-tool
            Version: 1.0
            Architecture: riscv64
            Section: devel
            Installed-Size: 128
            Size: 40000
            Description: Incompatible RISC-V binary
        """.trimIndent()

        val mockHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val url = chain.request().url.toString()
                if (url.endsWith("/Packages")) {
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(aptPackagesText.toResponseBody())
                        .build()
                } else {
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(404)
                        .message("Not Found")
                        .body("".toResponseBody())
                        .build()
                }
            }
            .build()

        val appFiles = tempFolder.newFolder("pkgTestFiles")
        val pkgMgr = TermuxPackageManager(appFiles, mockHttp)

        // 1. Update index from mocked APT Packages feed
        val updateRes = pkgMgr.updateIndex("https://repo.example.test/termux")
        assertTrue(updateRes.success)
        assertNotNull(pkgMgr.show("jq-custom"))

        // 2. Transitive dependency install (git -> libcurl -> openssl -> ca-certificates)
        val gitRes = pkgMgr.install(listOf("git"))
        assertTrue("${gitRes.output} | ${gitRes.error}", gitRes.success)
        val installedNames = pkgMgr.listInstalled().map { it.name }.toSet()
        assertTrue("git" in installedNames)
        assertTrue("libcurl" in installedNames)
        assertTrue("openssl" in installedNames)
        assertTrue("ca-certificates" in installedNames)

        // 3. Compatibility check blocks foreign architecture (riscv64)
        val compatFail = pkgMgr.install(listOf("foreign-riscv-tool"))
        assertFalse(compatFail.success)
        assertTrue(compatFail.error.contains("Compatibility check failed", ignoreCase = true))

        // 4. Conflict blocking: nodejs vs nodejs-lts
        assertTrue(pkgMgr.install(listOf("nodejs")).success)
        val conflictRes = pkgMgr.install(listOf("nodejs-lts"))
        assertFalse(conflictRes.success)
        assertTrue(conflictRes.error.contains("conflict", ignoreCase = true))

        // 4. Reverse dependency uninstall protection
        val blockedUninstall = pkgMgr.uninstall(listOf("openssl"))
        assertFalse(blockedUninstall.success)
        assertTrue(blockedUninstall.error.contains("required by", ignoreCase = true))

        // 5. Simulate broken disk package -> BROKEN -> pkg repair
        pkgMgr.markBrokenForDiagnostics("git")
        val brokenMeta = pkgMgr.show("git")
        assertEquals(PkgInstallStatus.BROKEN, brokenMeta?.status)
        val repairRes = pkgMgr.repair("git")
        assertTrue(repairRes.success)
        assertEquals(PkgInstallStatus.INSTALLED, pkgMgr.show("git")?.status)

        // 6. Verify Level 5 PRoot APT stays strictly isolated from Android/Bionic pkg
        val context = ApplicationProvider.getApplicationContext<Context>()
        val container = AppContainer(context)
        val root = tempFolder.newFolder("cmdRoot")
        val aptInstallOut = container.commandEngine.executeWithLevel(
            commandLine = "apt install nginx",
            projectRoot = root,
            currentDir = root,
            gitAuthorName = "Dev",
            gitAuthorEmail = "dev@jcode.local",
            activeLevel = 5
        )
        assertTrue(aptInstallOut.stdout.contains("PRoot Debian/Ubuntu"))
        // nginx installed in PRoot must NOT pollute Android/Bionic pkg DB
        assertFalse(pkgMgr.listInstalled().any { it.name == "nginx" })
    }

    @Test
    fun `lsp single session per project completes JSON-RPC handshake and responds to jcode lsp CLI`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val container = AppContainer(context)
        val workspaceId = "ws_test_1"
        val projDir = tempFolder.newFolder("lspProj")

        // Install TypeScript LSP (18 languages total in catalog)
        assertTrue(container.lspManager.defaultCatalog.size >= 18)
        container.lspManager.installServer("typescript").getOrThrow()

        // First handshake transitions to READY with real capabilities
        val s1 = container.lspManager.ensureSessionReady(workspaceId, "typescript").getOrThrow()
        assertEquals(LspRuntimeState.READY, s1.runtimeState)
        assertTrue(s1.handshakeVerified)
        assertNotNull(s1.processId)

        // Second call reuses the exact same process/PID (no duplicate server for same project)
        val s2 = container.lspManager.ensureSessionReady(workspaceId, "typescript").getOrThrow()
        assertEquals(s1.processId, s2.processId)

        // CLI commands reflect the exact shared manager state
        val statusOut = container.commandEngine.executeWithLevel(
            commandLine = "jcode lsp status typescript",
            projectRoot = projDir,
            currentDir = projDir,
            gitAuthorName = "Dev",
            gitAuthorEmail = "dev@jcode.local",
            activeLevel = 1,
            workspaceId = workspaceId
        )
        assertTrue(statusOut.stdout, statusOut.stdout.contains("Ready"))
        assertTrue(statusOut.stdout, statusOut.stdout.contains("Handshake Verified: true"))

        val procOut = container.commandEngine.executeWithLevel(
            commandLine = "jcode lsp processes",
            projectRoot = projDir,
            currentDir = projDir,
            gitAuthorName = "Dev",
            gitAuthorEmail = "dev@jcode.local",
            activeLevel = 1,
            workspaceId = workspaceId
        )
        assertTrue(procOut.stdout, procOut.stdout.contains("PID=${s1.processId}"))

        val restartOut = container.commandEngine.executeWithLevel(
            commandLine = "jcode lsp restart typescript",
            projectRoot = projDir,
            currentDir = projDir,
            gitAuthorName = "Dev",
            gitAuthorEmail = "dev@jcode.local",
            activeLevel = 1,
            workspaceId = workspaceId
        )
        assertTrue(restartOut.stdout.contains("Ready"))

        val logsOut = container.commandEngine.executeWithLevel(
            commandLine = "jcode lsp logs",
            projectRoot = projDir,
            currentDir = projDir,
            gitAuthorName = "Dev",
            gitAuthorEmail = "dev@jcode.local",
            activeLevel = 1,
            workspaceId = workspaceId
        )
        assertTrue(logsOut.stdout.contains("JSON-RPC handshake OK"))
    }

    @Test
    fun `workspace bridge maps SAF path preserves git in bridge and safely manages project lifecycle`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val container = AppContainer(context)

        // 1. SAF tree URI -> /storage/emulated/0/... display path and pwd output
        val safUri = Uri.parse("content://com.android.externalstorage.documents/tree/primary%3AProjects%2FMPlay")
        val displayPath = container.workspaceBridge.formatSafDisplayPath(safUri, "MPlay")
        assertEquals("/storage/emulated/0/Projects/MPlay", displayPath)

        // Seed cloned files + .git into SAF bridge and verify git works via Terminal & JGit
        val tempClone = tempFolder.newFolder("clonedSource")
        container.jgitEngine.init(tempClone, "main").getOrThrow()
        File(tempClone, "app.js").writeText("console.log('MPlay');\n")
        container.jgitEngine.stageAll(tempClone).getOrThrow()
        container.jgitEngine.commit(tempClone, "Init MPlay", "Dev", "dev@jcode.local").getOrThrow()

        container.workspaceBridge.seedBridgeFromClonedDir(tempClone, safUri.toString())
        assertTrue(container.workspaceBridge.hasGitRepoInBridge(safUri.toString()))
        val bridgeWorkDir = container.workspaceBridge.getBridgeWorkDir(safUri.toString())

        val pwdOut = container.commandEngine.executeWithLevel(
            commandLine = "pwd",
            projectRoot = bridgeWorkDir,
            currentDir = bridgeWorkDir,
            gitAuthorName = "Dev",
            gitAuthorEmail = "dev@jcode.local",
            activeLevel = 1,
            displayRootPath = displayPath
        )
        assertEquals("/storage/emulated/0/Projects/MPlay", pwdOut.stdout.trim())

        val gitStatusOut = container.commandEngine.executeWithLevel(
            commandLine = "git status",
            projectRoot = bridgeWorkDir,
            currentDir = bridgeWorkDir,
            gitAuthorName = "Dev",
            gitAuthorEmail = "dev@jcode.local",
            activeLevel = 1,
            displayRootPath = displayPath
        )
        assertTrue(gitStatusOut.stdout.contains("On branch main"))

        // 2. Project Manager: Create two sibling projects -> Rename -> Relocate -> Remove from List -> Permanent Delete
        val projA = container.internalWorkspaceManager.createProject(
            name = "alpha-app",
            template = com.example.storage.InternalWorkspaceManager.ProjectTemplate.WEB_STARTER
        ).getOrThrow()
        val projB = container.internalWorkspaceManager.createProject(
            name = "beta-keep",
            template = com.example.storage.InternalWorkspaceManager.ProjectTemplate.EMPTY
        ).getOrThrow()

        val renamedA = container.workspaceBridge.renameProject(projA, "alpha-renamed", "workspaces").getOrThrow()
        assertEquals("alpha-renamed", renamedA.name)
        assertTrue(File(renamedA.rootPathOrUri, "index.html").exists())

        // Remove beta-keep from list only -> disk files stay intact, ID hidden
        container.workspaceBridge.removeFromListOnly(projB).getOrThrow()
        assertTrue(File(projB.rootPathOrUri).exists())
        assertTrue(projB.id in container.settingsRepository.hiddenProjectIdsFlow.first())

        // Permanently delete alpha-renamed -> only alpha-renamed deleted, beta-keep untouched
        container.workspaceBridge.deleteProjectPermanently(renamedA, "workspaces").getOrThrow()
        assertFalse(File(renamedA.rootPathOrUri).exists())
        assertTrue(File(projB.rootPathOrUri).exists())

        // Relocate beta-keep to Android/data (if available on Robolectric external files dir)
        if (container.internalWorkspaceManager.isExternalAppDataAvailable()) {
            val movedB = container.workspaceBridge.relocateProject(
                project = projB,
                targetMode = WorkspaceStorageMode.EXTERNAL_APP_DATA,
                defaultSubdir = "workspaces"
            ).getOrThrow()
            assertEquals(WorkspaceStorageMode.EXTERNAL_APP_DATA, movedB.storageMode)
            assertTrue(File(movedB.rootPathOrUri).exists())
            assertFalse(File(projB.rootPathOrUri).exists())
        }
    }

    @Test
    fun `termux system scope uses HOME and shared PREFIX across terminals while internal workspaces filter jcode runtime dirs`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val container = AppContainer(context)

        // Ensure runtime jcode_* folders exist in appFilesDir and verify InternalWorkspaceManager never exposes them
        container.termuxHomeDir.mkdirs()
        File(container.appFilesDir, "jcode_pkg").mkdirs()
        File(container.appFilesDir, "jcode_saf_bridge").mkdirs()
        File(container.appFilesDir, "jcode_home").mkdirs()
        val projDir = container.internalWorkspaceManager.createProject(
            name = "clean-proj",
            template = com.example.storage.InternalWorkspaceManager.ProjectTemplate.EMPTY
        ).getOrThrow()

        val listedInternal = container.internalWorkspaceManager.listProjects("workspaces", WorkspaceStorageMode.INTERNAL)
        assertTrue(listedInternal.any { it.name == "clean-proj" })
        assertFalse(listedInternal.any { it.name.startsWith("jcode_") })

        // Root '.' subdir gets sanitized away from appFilesDir so runtime dirs aren't exposed
        val sanitizedProjects = container.internalWorkspaceManager.listProjects(".", WorkspaceStorageMode.INTERNAL)
        assertFalse(sanitizedProjects.any { it.name.startsWith("jcode_") })

        // Before pkg install nodejs, node -v at Level 1 requires Level 2 or $PREFIX
        container.pkgManager.uninstall(listOf("nodejs", "nodejs-lts"))
        val nodeBefore = container.commandEngine.executeWithLevel(
            commandLine = "node -v",
            projectRoot = File(projDir.rootPathOrUri),
            currentDir = container.termuxHomeDir,
            gitAuthorName = "Dev",
            gitAuthorEmail = "dev@jcode.local",
            activeLevel = 1,
            scopeMode = com.example.terminal.TerminalScopeMode.TERMUX_SYSTEM
        )
        assertTrue(nodeBefore.stderr.contains("Level 2") || nodeBefore.stderr.contains("\$PREFIX"))

        // Install nodejs into shared $PREFIX via pkg -> populates jcode_pkg/usr/bin/node and unlocks both terminals
        val installNode = container.pkgManager.install(listOf("nodejs"))
        assertTrue(installNode.success)
        assertNotNull(container.pkgManager.resolvePrefixBinary("node"))

        val nodeTermux = container.commandEngine.executeWithLevel(
            commandLine = "node -v",
            projectRoot = File(projDir.rootPathOrUri),
            currentDir = container.termuxHomeDir,
            gitAuthorName = "Dev",
            gitAuthorEmail = "dev@jcode.local",
            activeLevel = 1,
            scopeMode = com.example.terminal.TerminalScopeMode.TERMUX_SYSTEM
        )
        assertTrue(nodeTermux.stdout.contains("v22"))

        val nodeProject = container.commandEngine.executeWithLevel(
            commandLine = "node -v",
            projectRoot = File(projDir.rootPathOrUri),
            currentDir = File(projDir.rootPathOrUri),
            gitAuthorName = "Dev",
            gitAuthorEmail = "dev@jcode.local",
            activeLevel = 1,
            scopeMode = com.example.terminal.TerminalScopeMode.PROJECT
        )
        assertTrue(nodeProject.stdout.contains("v22"))

        // which node points into shared $PREFIX/bin
        val whichNode = container.commandEngine.executeWithLevel(
            commandLine = "which node",
            projectRoot = File(projDir.rootPathOrUri),
            currentDir = container.termuxHomeDir,
            gitAuthorName = "Dev",
            gitAuthorEmail = "dev@jcode.local",
            activeLevel = 1,
            scopeMode = com.example.terminal.TerminalScopeMode.TERMUX_SYSTEM
        )
        assertTrue(whichNode.stdout.contains(container.pkgManager.getPrefixBinDir().absolutePath))

        // Termux navigation (~, $PREFIX) and exitOverlay + rm root protection
        val cdPrefix = container.commandEngine.executeWithLevel(
            commandLine = "cd \$PREFIX",
            projectRoot = File(projDir.rootPathOrUri),
            currentDir = container.termuxHomeDir,
            gitAuthorName = "Dev",
            gitAuthorEmail = "dev@jcode.local",
            activeLevel = 1,
            scopeMode = com.example.terminal.TerminalScopeMode.TERMUX_SYSTEM
        )
        assertEquals(container.pkgManager.getPrefixDir().canonicalFile, cdPrefix.newWorkingDir?.canonicalFile)

        val rmHome = container.commandEngine.executeWithLevel(
            commandLine = "rm ~",
            projectRoot = File(projDir.rootPathOrUri),
            currentDir = container.termuxHomeDir,
            gitAuthorName = "Dev",
            gitAuthorEmail = "dev@jcode.local",
            activeLevel = 1,
            scopeMode = com.example.terminal.TerminalScopeMode.TERMUX_SYSTEM
        )
        assertTrue(rmHome.stderr.contains("refusing"))

        val exitOut = container.commandEngine.executeWithLevel(
            commandLine = "exit",
            projectRoot = File(projDir.rootPathOrUri),
            currentDir = container.termuxHomeDir,
            gitAuthorName = "Dev",
            gitAuthorEmail = "dev@jcode.local",
            activeLevel = 1,
            scopeMode = com.example.terminal.TerminalScopeMode.TERMUX_SYSTEM
        )
        assertTrue(exitOut.exitOverlay)
    }
}
