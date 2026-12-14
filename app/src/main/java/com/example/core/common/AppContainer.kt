package com.example.core.common

import android.content.Context
import com.example.git.JGitEngine
import com.example.modules.linux.LinuxRuntimeManager
import com.example.modules.lsp.LspServerManager
import com.example.modules.pkg.TermuxPackageManager
import com.example.network.GitProviderClient
import com.example.security.EncryptedCredentialStore
import com.example.security.KeystoreCryptoManager
import com.example.settings.SettingsRepository
import com.example.storage.InternalWorkspaceManager
import com.example.storage.SafWorkspaceManager
import com.example.storage.WorkspaceBridge
import com.example.storage.ZipBackupManager
import com.example.terminal.NativeCommandEngine
import java.io.File

class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val settingsRepository = SettingsRepository(appContext)
    val internalWorkspaceManager = InternalWorkspaceManager(
        appFilesDir = appContext.filesDir,
        externalAppFilesDir = appContext.getExternalFilesDir(null)
    )
    val safWorkspaceManager = SafWorkspaceManager(appContext)
    val workspaceBridge = WorkspaceBridge(
        context = appContext,
        appFilesDir = appContext.filesDir,
        internalWorkspaceManager = internalWorkspaceManager,
        safWorkspaceManager = safWorkspaceManager,
        settingsRepository = settingsRepository
    )
    val zipBackupManager = ZipBackupManager()

    val cryptoManager = KeystoreCryptoManager()
    val credentialStore = EncryptedCredentialStore(
        storeDir = File(appContext.filesDir, "jcode_credentials"),
        cipher = cryptoManager
    )

    val jgitEngine = JGitEngine()
    val gitProviderClient = GitProviderClient()
    val lspManager = LspServerManager(appContext.filesDir, settingsRepository)
    val linuxRuntimeManager = LinuxRuntimeManager(appContext.filesDir, settingsRepository)
    val pkgManager = TermuxPackageManager(appContext.filesDir)
    val commandEngine = NativeCommandEngine(
        jgitEngine = jgitEngine,
        credentialStore = credentialStore,
        pkgManager = pkgManager,
        lspManager = lspManager,
        linuxRuntimeManager = linuxRuntimeManager
    )
}
