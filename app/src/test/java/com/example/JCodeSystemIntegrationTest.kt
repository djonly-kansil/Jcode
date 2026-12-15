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

        // Unbundled command not present on $PREFIX/bin or host $PATH must fail honestly with exit code 127 (no fake stub)
        container.pkgManager.uninstall(listOf("nodejs", "nodejs-lts"))
        val missingBefore = container.commandEngine.executeWithLevel(
            commandLine = "jcode_unbundled_node_test -v",
            projectRoot = File(projDir.rootPathOrUri),
            currentDir = container.termuxHomeDir,
            gitAuthorName = "Dev",
            gitAuthorEmail = "dev@jcode.local",
            activeLevel = 1,
            scopeMode = com.example.terminal.TerminalScopeMode.TERMUX_SYSTEM
        )
        assertEquals(127, missingBefore.exitCode)
        assertFalse(missingBefore.stdout.contains("v22"))

        // pkg install nodejs tracks package metadata & $PREFIX/lib without creating a fake wrapper script
        val installNode = container.pkgManager.install(listOf("nodejs"))
        assertTrue(installNode.success)
        assertFalse(File(container.pkgManager.getPrefixBinDir(), "node").exists())

        // Placing a genuine executable in $PREFIX/bin/node resolves `which node` & overrides any host PATH node via ProcessBuilder
        val realNodeBin = File(container.pkgManager.getPrefixBinDir(), "node").apply {
            writeText("#!/bin/sh\necho \"v22.real-exec\"\n")
            setExecutable(true)
        }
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
        assertEquals(0, nodeTermux.exitCode)
        assertTrue(nodeTermux.stdout.contains("v22.real-exec"))

        val nodeProject = container.commandEngine.executeWithLevel(
            commandLine = "node -v",
            projectRoot = File(projDir.rootPathOrUri),
            currentDir = File(projDir.rootPathOrUri),
            gitAuthorName = "Dev",
            gitAuthorEmail = "dev@jcode.local",
            activeLevel = 1,
            scopeMode = com.example.terminal.TerminalScopeMode.PROJECT
        )
        assertEquals(0, nodeProject.exitCode)
        assertTrue(nodeProject.stdout.contains("v22.real-exec"))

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
        assertTrue(whichNode.stdout.contains(realNodeBin.absolutePath))
        realNodeBin.delete()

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

    @Test
    fun `requirement 8 mandatory termux environment directory shell storage and pkg verification`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val container = AppContainer(context)
        val homeDir = container.termuxHomeDir
        val prefixDir = container.pkgManager.getPrefixDir()
        val dummyProj = tempFolder.newFolder("req8Proj")

        // 1. Structure & non-destructive persistence check
        listOf("bin", "etc", "include", "lib", "libexec", "opt", "share", "tmp", "var").forEach { sub ->
            val d = File(prefixDir, sub)
            assertTrue("Missing \$PREFIX/$sub", d.exists() && d.isDirectory)
        }
        val markerFile = File(homeDir, "user_persist_marker.txt").apply { writeText("keep-me") }
        container.termuxEnvironmentInitializer.ensureInitialized()
        assertTrue(markerFile.exists())
        assertEquals("keep-me", markerFile.readText())

        suspend fun runTermux(cmd: String): com.example.terminal.TerminalCommandOutput {
            val cwd = File(container.commandEngine.getSystemSessionCwdPath(homeDir))
            return container.commandEngine.executeWithLevel(
                commandLine = cmd,
                projectRoot = dummyProj,
                currentDir = cwd,
                gitAuthorName = "Dev",
                gitAuthorEmail = "dev@jcode.local",
                activeLevel = 2,
                scopeMode = com.example.terminal.TerminalScopeMode.TERMUX_SYSTEM
            )
        }

        // 2. Environment variables test
        val envEcho = runTermux("echo \$HOME \$PREFIX \$PATH \$SHELL \$TMPDIR")
        val echoH = runTermux("echo \$HOME")
        val echoP = runTermux("echo \$PREFIX")
        val echoPath = runTermux("echo \$PATH")
        val echoSh = runTermux("echo \$SHELL")
        val echoTmp = runTermux("echo \$TMPDIR")
        val pwdOut = runTermux("pwd")
        val envOut = runTermux("env")

        assertEquals(homeDir.canonicalPath, echoH.stdout.trim())
        assertEquals(prefixDir.canonicalPath, echoP.stdout.trim())
        assertTrue(echoPath.stdout.contains("${prefixDir.canonicalPath}/bin"))
        assertEquals("${prefixDir.canonicalPath}/bin/bash", echoSh.stdout.trim())
        assertEquals("${prefixDir.canonicalPath}/tmp", echoTmp.stdout.trim())
        assertTrue(pwdOut.stdout.isNotBlank())
        listOf("HOME=", "PREFIX=", "PATH=", "TMPDIR=", "SHELL=", "TERM=", "LANG=", "PWD=", "OLDPWD=", "LD_LIBRARY_PATH=", "USER=").forEach { key ->
            assertTrue("Missing $key in env output:\n${envOut.stdout}", envOut.stdout.contains(key))
        }
        assertTrue(envEcho.stdout.contains(homeDir.canonicalPath) && envEcho.stdout.contains(prefixDir.canonicalPath))

        // 3. Directory and POSIX operations test: cd $HOME; pwd; mkdir test; cd test; touch hello.txt; ls -la
        assertEquals(0, runTermux("cd \$HOME").exitCode)
        assertEquals(homeDir.canonicalPath, runTermux("pwd").stdout.trim())
        runTermux("rm -rf test")
        assertEquals(0, runTermux("mkdir test").exitCode)
        assertEquals(0, runTermux("cd test").exitCode)
        assertEquals(0, runTermux("touch hello.txt").exitCode)
        val lsLa = runTermux("ls -la")
        assertTrue(lsLa.stdout, lsLa.stdout.contains("hello.txt"))

        // Redirection, pipe, sed, awk, grep, tar, gzip, chmod, find, uname, date
        assertEquals(0, runTermux("echo 'alpha 10' > data.txt").exitCode)
        assertEquals(0, runTermux("echo 'beta 20' >> data.txt").exitCode)
        assertEquals("beta 20", runTermux("cat data.txt | grep beta").stdout.trim())
        assertTrue(runTermux("sed 's/alpha/gamma/' data.txt").stdout.contains("gamma 10"))
        assertTrue(runTermux("awk '{print \$2}' data.txt").stdout.contains("20"))
        assertEquals(0, runTermux("chmod 755 hello.txt").exitCode)
        assertTrue(runTermux("find . -name '*.txt'").stdout.contains("hello.txt"))
        assertEquals(0, runTermux("tar -czf bundle.tar.gz hello.txt data.txt").exitCode)
        assertTrue(runTermux("tar -tf bundle.tar.gz").stdout.contains("data.txt"))
        assertTrue(runTermux("uname -a").stdout.contains("Linux"))
        assertTrue(runTermux("date").stdout.isNotBlank())

        // 4. Shared storage test: cd /sdcard; pwd; ls
        val cdSd = runTermux("cd /sdcard")
        assertEquals(cdSd.stderr, 0, cdSd.exitCode)
        val sdPwd = runTermux("pwd")
        assertEquals("/storage/emulated/0", sdPwd.stdout.trim())
        val sdLs = runTermux("ls")
        assertEquals(sdLs.stderr, 0, sdLs.exitCode)
        assertTrue(sdLs.stdout.contains("Download") && sdLs.stdout.contains("Documents"))

        // 5. Bash shell features test: &&, export, $(), pipes, aliases, functions, $?
        assertEquals(0, runTermux("cd \$HOME").exitCode)
        val chainOut = runTermux("echo JCode && pwd")
        assertTrue(chainOut.stdout.contains("JCode"))
        assertTrue(chainOut.stdout.contains(homeDir.canonicalPath))

        assertEquals(0, runTermux("export TEST=JCODE").exitCode)
        assertEquals("JCODE", runTermux("echo \$TEST").stdout.trim())

        val subOut = runTermux("echo \$(pwd)")
        assertEquals(homeDir.canonicalPath, subOut.stdout.trim())

        val aliasOut = runTermux("alias hi='echo halo' && hi")
        assertEquals("halo", aliasOut.stdout.trim())

        val statusOrOut = runTermux("false || echo recovered")
        assertEquals("recovered", statusOrOut.stdout.trim())

        // 6. Package Manager + Git test
        val pkgUpdate = runTermux("pkg update")
        assertEquals(pkgUpdate.stderr, 0, pkgUpdate.exitCode)
        val pkgInstalled = runTermux("pkg list-installed")
        assertTrue(pkgInstalled.stdout, pkgInstalled.stdout.contains("git/"))
        assertTrue(pkgInstalled.stdout, pkgInstalled.stdout.contains("bash/"))

        val whichGit = runTermux("which git")
        assertEquals(0, whichGit.exitCode)
        assertTrue(whichGit.stdout.contains("${prefixDir.canonicalPath}/bin/git"))

        val gitVer = runTermux("git --version")
        assertEquals(0, gitVer.exitCode)
        assertTrue(gitVer.stdout, gitVer.stdout.contains("git version"))

        val dpkgOut = runTermux("dpkg -l")
        assertEquals(0, dpkgOut.exitCode)
        assertTrue(dpkgOut.stdout.contains("git"))
    }
}
