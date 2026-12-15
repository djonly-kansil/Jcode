package com.example.feature.accounts

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.core.common.AppContainer
import com.example.core.common.TokenRedactor
import com.example.core.model.AuthMethod
import com.example.core.model.DeviceFlowCodeState
import android.net.Uri
import com.example.core.model.CloneDestinationMode
import com.example.core.model.GitAccount
import com.example.core.model.GitHubWorkflowInfo
import com.example.core.model.GitProvider
import com.example.core.model.ProjectWorkspace
import com.example.core.model.RemoteRepoInfo
import com.example.core.model.WorkspaceStorageMode
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.UUID

data class PendingCloneRequest(
    val targetDisplayPath: String,
    val remoteUrl: String,
    val folderName: String,
    val accountId: String?,
    val destinationMode: CloneDestinationMode,
    val customSubdir: String,
    val customDirectPath: String,
    val safTreeUriString: String?,
    val createSafSubfolder: Boolean,
    val openSafAfterClone: Boolean,
    val allowLocalFileUrl: Boolean
)

data class AccountsAndReposUiState(
    val isBusy: Boolean = false,
    val busyMessage: String = "",
    val deviceFlowCode: DeviceFlowCodeState? = null,
    val isPollingDeviceFlow: Boolean = false,
    val selectedAccountId: String? = null,
    val remoteRepos: List<RemoteRepoInfo> = emptyList(),
    val workflows: List<GitHubWorkflowInfo> = emptyList(),
    val workflowsRepoLabel: String = "",
    val isCloning: Boolean = false,
    val cloneProgressText: String = "",
    val pendingOverwriteConfirm: PendingCloneRequest? = null,
    val feedbackMessage: String? = null,
    val errorMessage: String? = null
)

class AccountsAndReposViewModel(
    private val container: AppContainer
) : ViewModel() {

    private val _uiState = MutableStateFlow(AccountsAndReposUiState())
    val uiState: StateFlow<AccountsAndReposUiState> = _uiState.asStateFlow()

    val accounts: StateFlow<List<GitAccount>> = container.credentialStore.accounts
    val remoteBindings: StateFlow<Map<String, String>> = container.credentialStore.remoteBindings

    private var deviceFlowJob: Job? = null
    private var cloneJob: Job? = null
    private var pendingCloneOnCloned: ((ProjectWorkspace) -> Unit)? = null
    @Volatile
    private var cloneCancelled = false

    fun clearMessages() {
        _uiState.update { it.copy(feedbackMessage = null, errorMessage = null) }
    }

    fun selectAccount(accountId: String?) {
        _uiState.update { it.copy(selectedAccountId = accountId) }
    }

    fun saveAndVerifyAccount(
        existingId: String?,
        provider: GitProvider,
        label: String,
        username: String,
        token: String,
        apiBaseUrl: String,
        genericVerifyUrl: String,
        setAsDefault: Boolean
    ) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, busyMessage = "Verifying ${provider.displayName} credentials...", errorMessage = null) }
            val effectiveToken = token.trim().ifBlank {
                existingId?.let { container.credentialStore.getDecryptedToken(it) }.orEmpty()
            }
            if (effectiveToken.isBlank()) {
                _uiState.update { it.copy(isBusy = false, errorMessage = "Personal Access Token is required.") }
                return@launch
            }
            val accountId = existingId ?: UUID.randomUUID().toString()
            val verifyRes = container.gitProviderClient.verifyAccount(
                provider = provider,
                username = username.trim(),
                token = effectiveToken,
                apiBaseUrl = apiBaseUrl.trim(),
                genericRepoUrl = genericVerifyUrl.trim()
            )
            verifyRes.onSuccess { verified ->
                val account = GitAccount(
                    id = accountId,
                    provider = provider,
                    label = label.trim().ifBlank { "${provider.displayName} (${verified.username})" },
                    username = verified.username,
                    apiBaseUrl = apiBaseUrl.trim().ifBlank { provider.defaultApiBaseUrl },
                    authMethod = AuthMethod.PERSONAL_ACCESS_TOKEN,
                    isDefault = setAsDefault,
                    verifiedAtMillis = System.currentTimeMillis(),
                    statusMessage = verified.displayDetail
                )
                container.credentialStore.saveAccount(account, effectiveToken)
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        selectedAccountId = account.id,
                        feedbackMessage = verified.displayDetail
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isBusy = false,
                        errorMessage = err.message ?: "Credential verification failed."
                    )
                }
            }
        }
    }

    fun startGitHubDeviceFlow(clientId: String, label: String) {
        deviceFlowJob?.cancel()
        deviceFlowJob = viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, busyMessage = "Requesting GitHub Device Code...", errorMessage = null) }
            container.gitProviderClient.startGitHubDeviceFlow(clientId)
                .onSuccess { codeState ->
                    container.settingsRepository.updateSettings { it.copy(githubOAuthClientId = clientId.trim()) }
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            deviceFlowCode = codeState,
                            isPollingDeviceFlow = true
                        )
                    }
                    pollDeviceFlow(clientId.trim(), codeState, label)
                }
                .onFailure { err ->
                    _uiState.update {
                        it.copy(isBusy = false, errorMessage = err.message ?: "Unable to start Device Flow.")
                    }
                }
        }
    }

    private suspend fun pollDeviceFlow(clientId: String, codeState: DeviceFlowCodeState, label: String) {
        container.gitProviderClient.pollGitHubDeviceFlowToken(clientId, codeState)
            .onSuccess { accessToken ->
                val verified = container.gitProviderClient.verifyAccount(
                    provider = GitProvider.GITHUB,
                    username = "",
                    token = accessToken,
                    apiBaseUrl = GitProvider.GITHUB.defaultApiBaseUrl
                )
                verified.onSuccess { res ->
                    val account = GitAccount(
                        id = UUID.randomUUID().toString(),
                        provider = GitProvider.GITHUB,
                        label = label.trim().ifBlank { "GitHub OAuth (@${res.username})" },
                        username = res.username,
                        apiBaseUrl = GitProvider.GITHUB.defaultApiBaseUrl,
                        authMethod = AuthMethod.OAUTH_DEVICE_FLOW,
                        isDefault = accounts.value.isEmpty(),
                        verifiedAtMillis = System.currentTimeMillis(),
                        statusMessage = "Connected via GitHub Device Flow"
                    )
                    container.credentialStore.saveAccount(account, accessToken)
                    _uiState.update {
                        it.copy(
                            deviceFlowCode = null,
                            isPollingDeviceFlow = false,
                            selectedAccountId = account.id,
                            feedbackMessage = "Connected GitHub account @${res.username} via OAuth Device Flow."
                        )
                    }
                }.onFailure { err ->
                    _uiState.update {
                        it.copy(
                            deviceFlowCode = null,
                            isPollingDeviceFlow = false,
                            errorMessage = err.message ?: "Failed to verify OAuth token."
                        )
                    }
                }
            }
            .onFailure { err ->
                _uiState.update {
                    it.copy(
                        deviceFlowCode = null,
                        isPollingDeviceFlow = false,
                        errorMessage = err.message ?: "Device Flow failed."
                    )
                }
            }
    }

    fun cancelDeviceFlow() {
        deviceFlowJob?.cancel()
        _uiState.update { it.copy(deviceFlowCode = null, isPollingDeviceFlow = false) }
    }

    fun verifyExistingAccount(account: GitAccount) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, busyMessage = "Verifying ${account.label}...") }
            val token = container.credentialStore.getDecryptedToken(account.id)
            if (token.isNullOrBlank()) {
                _uiState.update { it.copy(isBusy = false, errorMessage = "Stored token unavailable.") }
                return@launch
            }
            container.gitProviderClient.verifyAccount(account.provider, account.username, token, account.apiBaseUrl)
                .onSuccess { res ->
                    container.credentialStore.updateVerificationStatus(account.id, System.currentTimeMillis(), res.displayDetail)
                    _uiState.update { it.copy(isBusy = false, feedbackMessage = res.displayDetail) }
                }
                .onFailure { err ->
                    val msg = err.message ?: "Verification failed"
                    container.credentialStore.updateVerificationStatus(account.id, null, msg)
                    _uiState.update { it.copy(isBusy = false, errorMessage = msg) }
                }
        }
    }

    fun setDefaultAccount(accountId: String) {
        viewModelScope.launch {
            container.credentialStore.setDefaultAccount(accountId)
            _uiState.update { it.copy(feedbackMessage = "Updated default Git account.") }
        }
    }

    fun removeAccount(accountId: String) {
        viewModelScope.launch {
            container.credentialStore.removeAccount(accountId)
            _uiState.update {
                it.copy(
                    selectedAccountId = if (it.selectedAccountId == accountId) null else it.selectedAccountId,
                    feedbackMessage = "Credential removed and revoked locally."
                )
            }
        }
    }

    fun bindRemoteToAccount(remoteUrl: String, accountId: String) {
        viewModelScope.launch {
            container.credentialStore.bindRemoteToAccount(remoteUrl, accountId)
            _uiState.update { it.copy(feedbackMessage = "Bound remote to selected account.") }
        }
    }

    fun loadRepositoriesForAccount(account: GitAccount) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, busyMessage = "Fetching repositories from ${account.provider.displayName}...", selectedAccountId = account.id) }
            val token = container.credentialStore.getDecryptedToken(account.id)
            if (token.isNullOrBlank()) {
                _uiState.update { it.copy(isBusy = false, errorMessage = "Missing token for ${account.label}.") }
                return@launch
            }
            container.gitProviderClient.listRepositories(account.provider, account.username, token, account.apiBaseUrl)
                .onSuccess { repos ->
                    _uiState.update { it.copy(isBusy = false, remoteRepos = repos) }
                }
                .onFailure { err ->
                    _uiState.update { it.copy(isBusy = false, errorMessage = err.message ?: "Failed to list repositories.") }
                }
        }
    }

    fun createRemoteRepository(account: GitAccount, name: String, description: String, isPrivate: Boolean) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, busyMessage = "Creating repository '$name'...") }
            val token = container.credentialStore.getDecryptedToken(account.id)
            if (token.isNullOrBlank()) {
                _uiState.update { it.copy(isBusy = false, errorMessage = "Missing token for ${account.label}.") }
                return@launch
            }
            container.gitProviderClient.createRepository(
                provider = account.provider,
                username = account.username,
                token = token,
                apiBaseUrl = account.apiBaseUrl,
                name = name.trim(),
                description = description.trim(),
                isPrivate = isPrivate
            ).onSuccess { repo ->
                _uiState.update { state ->
                    state.copy(
                        isBusy = false,
                        remoteRepos = listOf(repo) + state.remoteRepos,
                        feedbackMessage = "Created repository '${repo.fullName}'."
                    )
                }
            }.onFailure { err ->
                _uiState.update { it.copy(isBusy = false, errorMessage = err.message ?: "Repository creation failed.") }
            }
        }
    }

    fun sanitizeFolderName(folderName: String, cleanUrl: String): String {
        val raw = folderName.trim().ifBlank {
            cleanUrl.substringAfterLast('/').removeSuffix(".git").ifBlank { "cloned-repo" }
        }
        val stripped = raw
            .replace(Regex("[/\\\\:*?\"<>|\\u0000]"), "")
            .trim()
        return if (stripped.isBlank() || stripped == "." || stripped == "..") {
            "cloned-repo"
        } else {
            stripped
        }
    }

    private fun resolveCustomDirectParent(rawPath: String): Result<File> = runCatching {
        val trimmed = rawPath.trim()
        require(trimmed.isNotBlank()) { "Please enter a custom clone directory path." }
        val homePath = container.termuxHomeDir.canonicalPath
        val prefixPath = container.termuxEnvironmentInitializer.prefixDir.canonicalPath
        val expanded = when {
            trimmed == "~" -> homePath
            trimmed.startsWith("~/") -> "$homePath/${trimmed.removePrefix("~/")}"
            trimmed.startsWith("\$HOME/") -> "$homePath/${trimmed.removePrefix("\$HOME/")}"
            trimmed == "\$HOME" -> homePath
            trimmed.startsWith("\$PREFIX") -> error("Cannot clone directly into \$PREFIX ($prefixPath).")
            else -> trimmed
        }
        val resolver = container.sharedStorageResolver
        if (resolver.isSharedStoragePath(expanded)) {
            val writableDir = resolver.resolveDirectOsFileForWrite(expanded)
                ?: error(
                    "Direct write access to '$expanded' is denied. Grant All Files Access (MANAGE_EXTERNAL_STORAGE) in Settings or use External Folder (SAF)."
                )
            if (!writableDir.exists()) {
                require(writableDir.mkdirs()) {
                    "Cannot create directory '$expanded'. Grant All Files Access or choose an existing writable folder."
                }
            }
            require(writableDir.isDirectory && writableDir.canWrite()) {
                "Custom directory '$expanded' is not writable."
            }
            writableDir
        } else {
            val dir = File(expanded).canonicalFile
            val prefixCanon = container.termuxEnvironmentInitializer.prefixDir.canonicalFile
            require(dir != prefixCanon && !dir.path.startsWith(prefixCanon.path + File.separator)) {
                "Cannot clone inside \$PREFIX."
            }
            if (!dir.exists()) {
                require(dir.mkdirs()) {
                    "Cannot create directory '$expanded'. Verify path or storage permissions."
                }
            }
            require(dir.isDirectory && dir.canWrite()) {
                "Custom directory '$expanded' is not writable."
            }
            dir
        }
    }

    fun dismissOverwriteClone() {
        pendingCloneOnCloned = null
        _uiState.update { it.copy(pendingOverwriteConfirm = null) }
    }

    fun confirmOverwriteClone() {
        val pending = _uiState.value.pendingOverwriteConfirm ?: return
        val callback = pendingCloneOnCloned ?: {}
        pendingCloneOnCloned = null
        _uiState.update { it.copy(pendingOverwriteConfirm = null) }
        cloneRepository(
            remoteUrl = pending.remoteUrl,
            folderName = pending.folderName,
            accountId = pending.accountId,
            destinationMode = pending.destinationMode,
            customSubdir = pending.customSubdir,
            customDirectPath = pending.customDirectPath,
            safTreeUriString = pending.safTreeUriString,
            createSafSubfolder = pending.createSafSubfolder,
            openSafAfterClone = pending.openSafAfterClone,
            allowLocalFileUrl = pending.allowLocalFileUrl,
            overwriteNonEmpty = true,
            onCloned = callback
        )
    }

    fun cloneRepository(
        remoteUrl: String,
        folderName: String,
        accountId: String?,
        destinationMode: CloneDestinationMode = CloneDestinationMode.INTERNAL,
        customSubdir: String = "",
        customDirectPath: String = "",
        safTreeUriString: String? = null,
        createSafSubfolder: Boolean = true,
        openSafAfterClone: Boolean = true,
        allowLocalFileUrl: Boolean = false,
        overwriteNonEmpty: Boolean = false,
        onCloned: (ProjectWorkspace) -> Unit
    ) {
        val cleanUrl = TokenRedactor.stripCredentialsFromUrl(remoteUrl)
        val isLocal = cleanUrl.startsWith("file:/") || File(cleanUrl).exists()
        if (!cleanUrl.startsWith("https://") && !cleanUrl.startsWith("http://") && !(allowLocalFileUrl && isLocal)) {
            _uiState.update { it.copy(errorMessage = "Only HTTPS/HTTP clone URLs are supported in base JCode.") }
            return
        }
        if (destinationMode == CloneDestinationMode.EXTERNAL_APP_DATA && !container.internalWorkspaceManager.isExternalAppDataAvailable()) {
            _uiState.update { it.copy(errorMessage = "External Android/data storage is unavailable on this device.") }
            return
        }
        if (destinationMode == CloneDestinationMode.EXTERNAL_SAF && safTreeUriString.isNullOrBlank()) {
            _uiState.update { it.copy(errorMessage = "Please select an external folder first.") }
            return
        }
        if (destinationMode == CloneDestinationMode.CUSTOM_PATH && customDirectPath.isBlank()) {
            _uiState.update { it.copy(errorMessage = "Please enter a custom clone directory path.") }
            return
        }
        cloneCancelled = false
        cloneJob?.cancel()
        cloneJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isCloning = true,
                    cloneProgressText = "Preparing clone...",
                    pendingOverwriteConfirm = null,
                    errorMessage = null
                )
            }
            val defaultSubdir = container.settingsRepository.settingsFlow.first().defaultWorkspaceSubdir
            val effectiveSubdir = customSubdir.trim().ifBlank { defaultSubdir }
            val safeFolder = sanitizeFolderName(folderName, cleanUrl)

            val stagingRoot: File? = if (destinationMode == CloneDestinationMode.EXTERNAL_SAF) {
                File(container.appCacheDir, "jcode_clone_staging/${UUID.randomUUID()}").apply { mkdirs() }
            } else {
                null
            }

            try {
                val storageMode = when (destinationMode) {
                    CloneDestinationMode.INTERNAL,
                    CloneDestinationMode.EXTERNAL_SAF,
                    CloneDestinationMode.CUSTOM_PATH -> WorkspaceStorageMode.INTERNAL
                    CloneDestinationMode.EXTERNAL_APP_DATA -> WorkspaceStorageMode.EXTERNAL_APP_DATA
                }
                val destDir = when (destinationMode) {
                    CloneDestinationMode.EXTERNAL_SAF -> File(stagingRoot!!, safeFolder)
                    CloneDestinationMode.CUSTOM_PATH -> {
                        val parentRes = resolveCustomDirectParent(customDirectPath)
                        if (parentRes.isFailure) {
                            _uiState.update {
                                it.copy(
                                    isCloning = false,
                                    cloneProgressText = "",
                                    errorMessage = parentRes.exceptionOrNull()?.message ?: "Invalid custom path."
                                )
                            }
                            return@launch
                        }
                        File(parentRes.getOrThrow(), safeFolder)
                    }
                    CloneDestinationMode.INTERNAL,
                    CloneDestinationMode.EXTERNAL_APP_DATA -> {
                        val root = container.internalWorkspaceManager.getWorkspacesRoot(effectiveSubdir, storageMode)
                        File(root, safeFolder)
                    }
                }

                // Non-empty destination check with explicit user confirmation before overwriting
                if (destinationMode != CloneDestinationMode.EXTERNAL_SAF) {
                    if (destDir.exists() && destDir.isDirectory && !destDir.listFiles().isNullOrEmpty()) {
                        if (!overwriteNonEmpty) {
                            pendingCloneOnCloned = onCloned
                            _uiState.update {
                                it.copy(
                                    isCloning = false,
                                    cloneProgressText = "",
                                    pendingOverwriteConfirm = PendingCloneRequest(
                                        targetDisplayPath = destDir.absolutePath,
                                        remoteUrl = remoteUrl,
                                        folderName = safeFolder,
                                        accountId = accountId,
                                        destinationMode = destinationMode,
                                        customSubdir = customSubdir,
                                        customDirectPath = customDirectPath,
                                        safTreeUriString = safTreeUriString,
                                        createSafSubfolder = createSafSubfolder,
                                        openSafAfterClone = openSafAfterClone,
                                        allowLocalFileUrl = allowLocalFileUrl
                                    )
                                )
                            }
                            return@launch
                        } else {
                            destDir.deleteRecursively()
                        }
                    }
                } else if (!safTreeUriString.isNullOrBlank() && !overwriteNonEmpty) {
                    val safUri = Uri.parse(safTreeUriString)
                    val nonEmptySaf = container.safWorkspaceManager.isSafDestinationNonEmpty(
                        targetTreeUri = safUri,
                        subfolderName = if (createSafSubfolder) safeFolder else null
                    )
                    if (nonEmptySaf) {
                        val baseName = container.safWorkspaceManager.getFolderDisplayName(safUri) ?: "SAF"
                        val display = if (createSafSubfolder) "SAF://$baseName/$safeFolder" else "SAF://$baseName"
                        pendingCloneOnCloned = onCloned
                        _uiState.update {
                            it.copy(
                                isCloning = false,
                                cloneProgressText = "",
                                pendingOverwriteConfirm = PendingCloneRequest(
                                    targetDisplayPath = display,
                                    remoteUrl = remoteUrl,
                                    folderName = safeFolder,
                                    accountId = accountId,
                                    destinationMode = destinationMode,
                                    customSubdir = customSubdir,
                                    customDirectPath = customDirectPath,
                                    safTreeUriString = safTreeUriString,
                                    createSafSubfolder = createSafSubfolder,
                                    openSafAfterClone = openSafAfterClone,
                                    allowLocalFileUrl = allowLocalFileUrl
                                )
                            )
                        }
                        return@launch
                    }
                }

                val account = accountId?.let { id -> accounts.value.firstOrNull { it.id == id } }
                val token = account?.let { container.credentialStore.getDecryptedToken(it.id) }
                val creds = container.jgitEngine.buildCredentialsProvider(account?.username, token)

                val cloneResult = container.jgitEngine.cloneRepository(
                    remoteUrl = cleanUrl,
                    targetDir = destDir,
                    credentialsProvider = creds,
                    onProgress = { msg -> _uiState.update { it.copy(cloneProgressText = msg) } },
                    isCancelled = { cloneCancelled },
                    allowLocalFileUrl = allowLocalFileUrl && isLocal
                )

                cloneResult.onSuccess { clonedDir ->
                    val verifyResult = container.jgitEngine.verifyClonedRepository(
                        repoDir = clonedDir,
                        expectedRemoteUrl = cleanUrl
                    )
                    if (verifyResult.isFailure) {
                        _uiState.update {
                            it.copy(
                                isCloning = false,
                                cloneProgressText = "",
                                errorMessage = verifyResult.exceptionOrNull()?.message ?: "Cloned repository verification failed."
                            )
                        }
                        return@launch
                    }
                    if (account != null) {
                        container.credentialStore.bindRemoteToAccount(cleanUrl, account.id)
                    }

                    val finalWorkspace: ProjectWorkspace = if (destinationMode == CloneDestinationMode.EXTERNAL_SAF && !safTreeUriString.isNullOrBlank()) {
                        _uiState.update { it.copy(cloneProgressText = "Syncing repository files to external folder...") }
                        val safUri = Uri.parse(safTreeUriString)
                        container.safWorkspaceManager.takePersistablePermission(safUri)
                        val exportRes = container.safWorkspaceManager.exportInternalDirToSafTree(
                            sourceDir = clonedDir,
                            targetTreeUri = safUri,
                            subfolderName = if (createSafSubfolder) safeFolder else null,
                            overwriteNonEmpty = overwriteNonEmpty,
                            onProgress = { msg -> _uiState.update { st -> st.copy(cloneProgressText = msg) } }
                        )
                        if (exportRes.isFailure) {
                            _uiState.update {
                                it.copy(
                                    isCloning = false,
                                    cloneProgressText = "",
                                    errorMessage = exportRes.exceptionOrNull()?.message ?: "Failed syncing to external folder."
                                )
                            }
                            return@launch
                        }
                        val targetSafUri = exportRes.getOrThrow()
                        val targetSafUriStr = targetSafUri.toString()
                        container.workspaceBridge.seedBridgeFromClonedDir(clonedDir, targetSafUriStr)
                        container.settingsRepository.addSafWorkspaceUri(targetSafUriStr)
                        container.settingsRepository.unhideProjectId(targetSafUriStr)

                        if (openSafAfterClone) {
                            val displayName = if (createSafSubfolder) safeFolder else (container.safWorkspaceManager.getFolderDisplayName(safUri) ?: safeFolder)
                            val safWorkspace = container.safWorkspaceManager.getWorkspaceForTreeUri(targetSafUri)
                            (safWorkspace ?: ProjectWorkspace(
                                id = targetSafUriStr,
                                name = displayName,
                                rootPathOrUri = targetSafUriStr,
                                isExternalSaf = true,
                                isGitRepo = true,
                                storageMode = WorkspaceStorageMode.EXTERNAL_SAF
                            )).copy(
                                isGitRepo = true,
                                displayPath = container.workspaceBridge.formatSafDisplayPath(targetSafUri, displayName)
                            )
                        } else {
                            val internalRoot = container.internalWorkspaceManager.getWorkspacesRoot(effectiveSubdir, WorkspaceStorageMode.INTERNAL)
                            var internalMirror = File(internalRoot, safeFolder)
                            if (internalMirror.exists()) {
                                internalMirror = File(internalRoot, "${safeFolder}_${System.currentTimeMillis() % 10000}")
                            }
                            clonedDir.copyRecursively(internalMirror, overwrite = false)
                            container.settingsRepository.addCustomProjectPath(internalMirror.absolutePath)
                            container.settingsRepository.unhideProjectId(internalMirror.absolutePath)
                            ProjectWorkspace(
                                id = internalMirror.absolutePath,
                                name = internalMirror.name,
                                rootPathOrUri = internalMirror.absolutePath,
                                isExternalSaf = false,
                                isGitRepo = true,
                                storageMode = WorkspaceStorageMode.INTERNAL,
                                displayPath = internalMirror.absolutePath
                            )
                        }
                    } else {
                        container.settingsRepository.addCustomProjectPath(clonedDir.absolutePath)
                        container.settingsRepository.unhideProjectId(clonedDir.absolutePath)
                        ProjectWorkspace(
                            id = clonedDir.absolutePath,
                            name = clonedDir.name,
                            rootPathOrUri = clonedDir.absolutePath,
                            isExternalSaf = false,
                            isGitRepo = true,
                            storageMode = storageMode,
                            displayPath = clonedDir.absolutePath
                        )
                    }

                    _uiState.update {
                        it.copy(
                            isCloning = false,
                            cloneProgressText = "",
                            feedbackMessage = "Cloned '${finalWorkspace.name}'."
                        )
                    }
                    onCloned(finalWorkspace)
                }.onFailure { err ->
                    _uiState.update {
                        it.copy(
                            isCloning = false,
                            cloneProgressText = "",
                            errorMessage = if (cloneCancelled) "Clone cancelled." else (err.message ?: "Clone failed.")
                        )
                    }
                }
            } finally {
                stagingRoot?.deleteRecursively()
            }
        }
    }

    fun cancelClone() {
        cloneCancelled = true
        cloneJob?.cancel()
        _uiState.update { it.copy(isCloning = false, cloneProgressText = "") }
    }

    fun loadGitHubWorkflows(account: GitAccount, ownerRepo: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, busyMessage = "Loading GitHub Actions workflows...") }
            val token = container.credentialStore.getDecryptedToken(account.id)
            if (token.isNullOrBlank()) {
                _uiState.update { it.copy(isBusy = false, errorMessage = "Missing GitHub token.") }
                return@launch
            }
            container.gitProviderClient.listGitHubWorkflows(token, account.apiBaseUrl, ownerRepo)
                .onSuccess { list ->
                    _uiState.update {
                        it.copy(
                            isBusy = false,
                            workflows = list,
                            workflowsRepoLabel = ownerRepo
                        )
                    }
                }
                .onFailure { err ->
                    _uiState.update { it.copy(isBusy = false, errorMessage = err.message ?: "Failed to load workflows.") }
                }
        }
    }

    fun dispatchGitHubWorkflow(account: GitAccount, ownerRepo: String, workflowId: Long, ref: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, busyMessage = "Triggering workflow...") }
            val token = container.credentialStore.getDecryptedToken(account.id)
            if (token.isNullOrBlank()) {
                _uiState.update { it.copy(isBusy = false, errorMessage = "Missing GitHub token.") }
                return@launch
            }
            container.gitProviderClient.dispatchGitHubWorkflow(token, account.apiBaseUrl, ownerRepo, workflowId, ref)
                .onSuccess {
                    _uiState.update { it.copy(isBusy = false, feedbackMessage = "Workflow dispatch triggered on '$ref'.") }
                    loadGitHubWorkflows(account, ownerRepo)
                }
                .onFailure { err ->
                    _uiState.update { it.copy(isBusy = false, errorMessage = err.message ?: "Workflow dispatch failed.") }
                }
        }
    }

    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return AccountsAndReposViewModel(container) as T
        }
    }
}
