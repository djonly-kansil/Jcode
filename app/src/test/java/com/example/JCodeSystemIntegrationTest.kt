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
    fun `termux pkg parses APT index resolves dependencies verifies sha256 blocks conflicts and repairs deb`() = runTest {
        val libonigDeb = TestDebBuilder.buildDeb(
            packageName = "libonig",
            version = "6.9.9",
            section = "libs",
            description = "Regular expression library",
            files = mapOf("lib/libonig.so" to "ELF_DUMMY_ONIG".toByteArray())
        )
        val jqDeb = TestDebBuilder.buildDeb(
            packageName = "jq-custom",
            version = "1.7.1-2",
            depends = listOf("libonig"),
            description = "Lightweight CLI JSON processor",
            files = mapOf("bin/jq-custom" to "#!/bin/sh\necho '{\"ok\":true}'\n".toByteArray()),
            executablePaths = setOf("bin/jq-custom")
        )
        val nodeDeb = TestDebBuilder.buildDeb(
            packageName = "nodejs",
            version = "22.12.0",
            description = "Node.js Bionic runtime",
            files = mapOf("bin/node" to "#!/bin/sh\necho 'v22.12.0'\n".toByteArray()),
            executablePaths = setOf("bin/node")
        )
        val nodeLtsDeb = TestDebBuilder.buildDeb(
            packageName = "nodejs-lts",
            version = "20.18.0",
            conflicts = listOf("nodejs"),
            description = "Node.js LTS Bionic runtime",
            files = mapOf("bin/node" to "#!/bin/sh\necho 'v20.18.0'\n".toByteArray()),
            executablePaths = setOf("bin/node")
        )
        val badHashDeb = TestDebBuilder.buildDeb(
            packageName = "tampered-pkg",
            version = "1.0",
            description = "Package with bad SHA-256",
            files = mapOf("bin/tampered" to "#!/bin/sh\necho bad\n".toByteArray())
        )

        val aptPackagesText = """
            Package: jq-custom
            Version: 1.7.1-2
            Architecture: all
            Depends: libonig
            Section: utils
            Installed-Size: 64
            Size: ${jqDeb.bytes.size}
            Filename: pool/jq-custom.deb
            SHA256: ${jqDeb.sha256}
            Description: Lightweight CLI JSON processor

            Package: libonig
            Version: 6.9.9
            Architecture: all
            Section: libs
            Installed-Size: 32
            Size: ${libonigDeb.bytes.size}
            Filename: pool/libonig.deb
            SHA256: ${libonigDeb.sha256}
            Description: Regular expression library

            Package: nodejs
            Version: 22.12.0
            Architecture: all
            Section: runtime
            Installed-Size: 128
            Size: ${nodeDeb.bytes.size}
            Filename: pool/nodejs.deb
            SHA256: ${nodeDeb.sha256}
            Description: Node.js Bionic runtime

            Package: nodejs-lts
            Version: 20.18.0
            Architecture: all
            Conflicts: nodejs
            Section: runtime
            Installed-Size: 128
            Size: ${nodeLtsDeb.bytes.size}
            Filename: pool/nodejs-lts.deb
            SHA256: ${nodeLtsDeb.sha256}
            Description: Node.js LTS Bionic runtime

            Package: tampered-pkg
            Version: 1.0
            Architecture: all
            Section: utils
            Installed-Size: 16
            Size: ${badHashDeb.bytes.size}
            Filename: pool/tampered.deb
            SHA256: 0000000000000000000000000000000000000000000000000000000000000000
            Description: Package with mismatched SHA-256

            Package: foreign-riscv-tool
            Version: 1.0
            Architecture: riscv64
            Section: devel
            Installed-Size: 128
            Size: 40000
            Filename: pool/foreign.deb
            Description: Incompatible RISC-V binary
        """.trimIndent()

        val debPayloads = mapOf(
            "/pool/jq-custom.deb" to jqDeb.bytes,
            "/pool/libonig.deb" to libonigDeb.bytes,
            "/pool/nodejs.deb" to nodeDeb.bytes,
            "/pool/nodejs-lts.deb" to nodeLtsDeb.bytes,
            "/pool/tampered.deb" to badHashDeb.bytes
        )

        val mockHttp = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val url = chain.request().url.toString()
                val matchedDeb = debPayloads.entries.firstOrNull { url.endsWith(it.key) }
                when {
                    url.endsWith("/Packages") -> Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(aptPackagesText.toResponseBody())
                        .build()
                    matchedDeb != null -> Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(matchedDeb.value.toResponseBody())
                        .build()
                    else -> Response.Builder()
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

        // Fresh PREFIX starts with ZERO fake pre-seeded packages
        assertTrue(pkgMgr.listInstalled().isEmpty())

        // 1. Update index from mocked APT Packages feed
        val updateRes = pkgMgr.updateIndex("https://repo.example.test/bionic")
        assertTrue(updateRes.output, updateRes.success)
        assertNotNull(pkgMgr.show("jq-custom"))

        // 2. Transitive dependency install (jq-custom -> libonig) extracts real files + dpkg metadata
        val jqRes = pkgMgr.install(listOf("jq-custom"))
        assertTrue("${jqRes.output} | ${jqRes.error}", jqRes.success)
        val installedNames = pkgMgr.listInstalled().map { it.name }.toSet()
        assertTrue("jq-custom" in installedNames)
        assertTrue("libonig" in installedNames)
        assertTrue(File(pkgMgr.getPrefixBinDir(), "jq-custom").isFile)
        assertTrue(pkgMgr.getInstalledPackageFiles("jq-custom").any { it.endsWith("bin/jq-custom") })

        // 3. SHA-256 mismatch rejects tampered .deb archive
        val shaFail = pkgMgr.install(listOf("tampered-pkg"))
        assertFalse(shaFail.success)
        assertTrue(shaFail.error, shaFail.error.contains("SHA-256", ignoreCase = true))

        // 4. Compatibility check blocks foreign architecture (riscv64)
        val compatFail = pkgMgr.install(listOf("foreign-riscv-tool"))
        assertFalse(compatFail.success)
        assertTrue(compatFail.error.contains("Compatibility check failed", ignoreCase = true))

        // 5. Conflict blocking: nodejs vs nodejs-lts
        assertTrue(pkgMgr.install(listOf("nodejs")).success)
        val conflictRes = pkgMgr.install(listOf("nodejs-lts"))
        assertFalse(conflictRes.success)
        assertTrue(conflictRes.error.contains("conflict", ignoreCase = true))

        // 6. Reverse dependency uninstall protection
        val blockedUninstall = pkgMgr.uninstall(listOf("libonig"))
        assertFalse(blockedUninstall.success)
        assertTrue(blockedUninstall.error.contains("required by", ignoreCase = true))

        // 7. Simulate broken disk package -> BROKEN -> pkg repair
        pkgMgr.markBrokenForDiagnostics("jq-custom")
        val brokenMeta = pkgMgr.show("jq-custom")
        assertEquals(PkgInstallStatus.BROKEN, brokenMeta?.status)
        val repairRes = pkgMgr.repair("jq-custom")
        assertTrue(repairRes.error, repairRes.success)
        assertEquals(PkgInstallStatus.INSTALLED, pkgMgr.show("jq-custom")?.status)
        assertTrue(File(pkgMgr.getPrefixBinDir(), "jq-custom").isFile)

        // 8. Honest 127 check: proot does not exist in Bionic environment
        val context = ApplicationProvider.getApplicationContext<Context>()
        val container = AppContainer(context)
        val root = tempFolder.newFolder("cmdRoot")
        val prootRes = container.commandEngine.executeWithLevel(
            commandLine = "proot --help",
            projectRoot = root,
            currentDir = root,
            gitAuthorName = "Dev",
            gitAuthorEmail = "dev@jcode.local",
            activeLevel = 5
        )
        assertEquals(127, prootRes.exitCode)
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

        // Verify JGit shares the bridge .git directory while CLI `git` returns 127 when un-installed
        assertEquals("main", container.jgitEngine.getStatus(bridgeWorkDir).currentBranch)
        val gitStatusOut = container.commandEngine.executeWithLevel(
            commandLine = "git status",
            projectRoot = bridgeWorkDir,
            currentDir = bridgeWorkDir,
            gitAuthorName = "Dev",
            gitAuthorEmail = "dev@jcode.local",
            activeLevel = 1,
            displayRootPath = displayPath
        )
        assertEquals(127, gitStatusOut.exitCode)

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

        // Install a real .deb into $PREFIX via dpkg -i -> real executable lands in $PREFIX/bin/node
        val nodeDeb = TestDebBuilder.buildDeb(
            packageName = "nodejs",
            version = "22.real-exec",
            description = "Node.js Bionic runtime",
            files = mapOf("bin/node" to "#!/bin/sh\necho \"v22.real-exec\"\n".toByteArray()),
            executablePaths = setOf("bin/node")
        )
        val nodeDebFile = File(container.termuxHomeDir, "nodejs_22.deb").apply { writeBytes(nodeDeb.bytes) }
        val installNode = container.pkgManager.installLocalDeb(nodeDebFile)
        assertTrue(installNode.error, installNode.success)
        val realNodeBin = File(container.pkgManager.getPrefixBinDir(), "node")
        assertTrue(realNodeBin.isFile && realNodeBin.canExecute())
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

        // 4. Shared storage test: honest permission check + /dev/null redirection + jcode-setup-storage symlinks
        assertEquals(0, runTermux("echo ignored_out > /dev/null").exitCode)
        val setupStorageRes = runTermux("jcode-setup-storage")
        assertTrue(setupStorageRes.stdout.contains("Android Shared Storage Status"))

        val cdSd = runTermux("cd /sdcard")
        assertEquals(cdSd.stderr, 0, cdSd.exitCode)
        val sdPwd = runTermux("pwd")
        assertEquals("/storage/emulated/0", sdPwd.stdout.trim())
        // Without MANAGE_EXTERNAL_STORAGE or SAF trees granted, ls /sdcard must report honest permission denial (never fake folders)
        val sdLs = runTermux("ls")
        assertTrue("Expected honest denial or real listing, got exit=${sdLs.exitCode}", sdLs.exitCode != 0 || container.sharedStorageResolver.getStoragePermissionStatus().hasAnyAccess)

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

        // 6. Real dpkg -i + dpkg -l + dpkg -L + native execution + honest 127 when uninstalled
        val unInstalledGit = runTermux("git --version")
        assertEquals(127, unInstalledGit.exitCode)

        val gitDeb = TestDebBuilder.buildDeb(
            packageName = "git",
            version = "2.47.1",
            description = "Fast distributed version control system",
            files = mapOf("bin/git" to "#!/bin/sh\necho \"git version 2.47.1 (JCode Bionic)\"\n".toByteArray()),
            executablePaths = setOf("bin/git")
        )
        File(homeDir, "git_2.47.1.deb").writeBytes(gitDeb.bytes)
        val dpkgInstall = runTermux("dpkg -i ~/git_2.47.1.deb")
        assertEquals(dpkgInstall.stderr, 0, dpkgInstall.exitCode)

        val pkgInstalled = runTermux("pkg list-installed")
        assertTrue(pkgInstalled.stdout, pkgInstalled.stdout.contains("git/"))

        val whichGit = runTermux("which git")
        assertEquals(0, whichGit.exitCode)
        assertTrue(whichGit.stdout.contains("${prefixDir.canonicalPath}/bin/git"))

        val gitVer = runTermux("git --version")
        assertEquals(gitVer.stderr, 0, gitVer.exitCode)
        assertTrue(gitVer.stdout, gitVer.stdout.contains("git version"))

        val dpkgOut = runTermux("dpkg -l")
        assertEquals(0, dpkgOut.exitCode)
        assertTrue(dpkgOut.stdout.contains("git"))

        val dpkgFilesOut = runTermux("dpkg -L git")
        assertEquals(0, dpkgFilesOut.exitCode)
        assertTrue(dpkgFilesOut.stdout.contains("bin/git"))
    }
}
