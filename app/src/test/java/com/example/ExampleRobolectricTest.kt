package com.example

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import com.example.core.common.AppContainer
import com.example.storage.SafWorkspaceManager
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
    fun `native command engine runs file and git commands inside workspace`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val container = AppContainer(context)
        val project = container.internalWorkspaceManager.ensureStarterProject()
        val root = File(project.rootPathOrUri)

        val helpOut = container.commandEngine.execute("help", root, root, "Dev", "dev@jcode.local")
        assertTrue(helpOut.stdout.contains("JCode Lightweight Command Engine"))

        val initOut = container.commandEngine.execute("git init", root, root, "Dev", "dev@jcode.local")
        assertTrue(initOut.gitModified)

        val statusOut = container.commandEngine.execute("git status", root, root, "Dev", "dev@jcode.local")
        assertTrue(statusOut.stdout.contains("On branch"))
    }

    @Test
    fun `lsp manager exposes blocker reasons and updates status on rescan`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val container = AppContainer(context)
        val initialConfigs = container.lspManager.defaultCatalog
        assertTrue(initialConfigs.all { it.blockerReasonEn.isNotBlank() && it.blockerReasonId.isNotBlank() })
        assertTrue(initialConfigs.all { !container.lspManager.isBinaryPresent(it.languageId) })

        // Attempting to enable a missing LSP server keeps it disabled
        container.lspManager.toggleServer("typescript", true, initialConfigs)
        assertEquals(0, container.lspManager.rescanServers())

        // Placing a dummy module file in expected path allows rescanServers to detect it
        val tsDir = File(container.lspManager.getServerDirectoryPath("typescript")).apply { mkdirs() }
        File(tsDir, "server.js").writeText("// lsp stub")
        assertEquals(1, container.lspManager.rescanServers())
        assertTrue(container.lspManager.isBinaryPresent("typescript"))
    }
}
