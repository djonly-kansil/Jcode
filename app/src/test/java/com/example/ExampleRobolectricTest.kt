package com.example

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.example.core.common.AppContainer
import com.example.core.model.LspInstallStatus
import com.example.core.model.TerminalLevel
import com.example.storage.SafWorkspaceManager
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun `app name matches JCode`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("JCode", appName)
    }

    @Test
    fun `saf workspace manager reports unpersisted permission accurately`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val saf = SafWorkspaceManager(context)
        val fakeUri = Uri.parse("content://com.android.externalstorage.documents/tree/primary%3AProjects")
        assertFalse(saf.hasPersistedPermission(fakeUri))
    }

    @Test
    fun `native command engine runs POSIX utilities and returns 127 when native binaries absent`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val container = AppContainer(context)
        val project = container.internalWorkspaceManager.ensureStarterProject()
        val root = File(project.rootPathOrUri)

        val helpOut = container.commandEngine.execute("help", root, root, "Dev", "dev@jcode.local")
        assertTrue(helpOut.stdout.contains("JCode"))

        // JGitEngine handles IDE Git operations directly; CLI `git` requires native Bionic binary in $PREFIX/bin
        container.jgitEngine.init(root, "main").getOrThrow()
        assertEquals("main", container.jgitEngine.getStatus(root).currentBranch)

        val unInstalledGitOut = container.commandEngine.execute("git status", root, root, "Dev", "dev@jcode.local")
        assertEquals(127, unInstalledGitOut.exitCode)
        assertTrue(unInstalledGitOut.stderr.contains("not found", ignoreCase = true) || unInstalledGitOut.stderr.contains("not installed", ignoreCase = true))

        val pkgListOut = container.commandEngine.execute("pkg list-installed", root, root, "Dev", "dev@jcode.local")
        assertEquals(0, pkgListOut.exitCode)
        assertTrue(pkgListOut.stdout.contains("no packages installed"))

        // Unbundled binaries without a real executable on $PATH must fail honestly with exit code 127
        val missingCmdOut = container.commandEngine.executeWithLevel("jcode_unbundled_tool -v", root, root, "Dev", "dev@jcode.local", activeLevel = 2)
        assertEquals(127, missingCmdOut.exitCode)
        assertTrue(missingCmdOut.stderr.contains("not found", ignoreCase = true) || missingCmdOut.stderr.contains("not installed", ignoreCase = true))

        val phpOut = container.commandEngine.executeWithLevel("php -v", root, root, "Dev", "dev@jcode.local", activeLevel = 3)
        assertEquals(127, phpOut.exitCode)

        val clangOut = container.commandEngine.executeWithLevel("clangd", root, root, "Dev", "dev@jcode.local", activeLevel = 4)
        assertEquals(127, clangOut.exitCode)

        val prootOut = container.commandEngine.executeWithLevel("proot", root, root, "Dev", "dev@jcode.local", activeLevel = 5)
        assertEquals(127, prootOut.exitCode)
    }

    @Test
    fun `lsp marketplace installs enables runs diagnostics and uninstalls`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val container = AppContainer(context)
        val catalog = container.lspManager.defaultCatalog
        assertTrue(catalog.all { it.languageName.isNotBlank() && it.displayName.isNotBlank() && it.requiredRuntime.isNotBlank() })
        assertTrue(catalog.all { it.compatibilityNoteEn.isNotBlank() && it.compatibilityNoteId.isNotBlank() })

        // Install Python LSP standalone without terminal
        val installed = container.lspManager.installServer("python").getOrThrow()
        assertEquals(LspInstallStatus.INSTALLED, installed.installStatus)
        assertTrue(installed.isEnabled)
        assertTrue(container.lspManager.isBinaryPresent("python"))

        // Diagnostics run when enabled
        val configs = container.lspManager.configsFlow.first()
        val diags = container.lspManager.getDiagnosticsForContent(
            filePath = "main.py",
            fileName = "main.py",
            content = "def broken()\n    pass\n",
            configs = configs
        )
        assertTrue(diags.isNotEmpty())

        // Disable stops diagnostics
        container.lspManager.toggleServer("python", false, configs)
        val disabledConfigs = container.lspManager.configsFlow.first()
        val diagsAfterDisable = container.lspManager.getDiagnosticsForContent(
            filePath = "main.py",
            fileName = "main.py",
            content = "def broken()\n    pass\n",
            configs = disabledConfigs
        )
        assertTrue(diagsAfterDisable.isEmpty())

        // Uninstall removes package files
        container.lspManager.uninstallServer("python").getOrThrow()
        assertFalse(container.lspManager.isBinaryPresent("python"))
    }

    @Test
    fun `linux runtime manager tracks all 5 terminal levels`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val container = AppContainer(context)

        assertEquals(
            listOf(
                "Basic Terminal",
                "Developer Terminal",
                "Programming Environment",
                "Professional Development",
                "Full Bionic Environment"
            ),
            TerminalLevel.entries.map { it.displayName }
        )

        val installedState = container.linuxRuntimeManager.installLevel(3).getOrThrow()
        assertEquals(3, installedState.activeTerminalLevel)
        assertTrue(3 in installedState.installedLevels)

        container.linuxRuntimeManager.activateLevel(2)
        assertEquals(2, container.linuxRuntimeManager.stateFlow.first().activeTerminalLevel)

        container.linuxRuntimeManager.uninstallLevel(3)
        assertFalse(3 in container.linuxRuntimeManager.stateFlow.first().installedLevels)
    }
}
