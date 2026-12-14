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
import com.example.terminal.AndroidSharedStorageResolver
import com.example.terminal.NativeCommandEngine
import com.example.terminal.TermuxEnvironmentInitializer
import java.io.File

class AppContainer(context: Context) {
    private val appContext = context.applicationContext
    val appFilesDir: File = appContext.filesDir
    val appCacheDir: File = appContext.cacheDir
    val termuxHomeDir: File = File(appFilesDir, "home").apply { mkdirs() }

    val settingsRepository = SettingsRepository(appContext)
    val internalWorkspaceManager = InternalWorkspaceManager(
        appFilesDir = appFilesDir,
        externalAppFilesDir = appContext.getExternalFilesDir(null)
    )
    val safWorkspaceManager = SafWorkspaceManager(appContext)
    val workspaceBridge = WorkspaceBridge(
        context = appContext,
        appFilesDir = appFilesDir,
        internalWorkspaceManager = internalWorkspaceManager,
        safWorkspaceManager = safWorkspaceManager,
        settingsRepository = settingsRepository
    )
    val zipBackupManager = ZipBackupManager()

    val cryptoManager = KeystoreCryptoManager()
    val credentialStore = EncryptedCredentialStore(
        storeDir = File(appFilesDir, "jcode_credentials"),
        cipher = cryptoManager
    )

    val jgitEngine = JGitEngine()
    val gitProviderClient = GitProviderClient()
    val lspManager = LspServerManager(appFilesDir, settingsRepository)
    val linuxRuntimeManager = LinuxRuntimeManager(appFilesDir, settingsRepository)
    val pkgManager = TermuxPackageManager(appFilesDir)
    val sharedStorageResolver = AndroidSharedStorageResolver(appContext, termuxHomeDir)
    val termuxEnvironmentInitializer = TermuxEnvironmentInitializer(appFilesDir, pkgManager).apply {
        ensureInitialized()
    }
    val commandEngine = NativeCommandEngine(
        jgitEngine = jgitEngine,
        credentialStore = credentialStore,
        pkgManager = pkgManager,
        lspManager = lspManager,
        linuxRuntimeManager = linuxRuntimeManager,
        termuxHomeDir = termuxHomeDir,
        internalWorkspacesBaseDir = appFilesDir,
        externalAppDataBaseDir = appContext.getExternalFilesDir(null),
        sharedStorageResolver = sharedStorageResolver
    )
}
