package com.example.feature.git

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.core.common.AppContainer
import com.example.core.model.GitAccount
import com.example.core.model.GitCommitInfo
import com.example.core.model.GitDiffFile
import com.example.core.model.GitStatusSnapshot
import com.example.git.ConflictStrategy
import com.example.git.FetchResultSummary
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

data class GitScreenUiState(
    val isBusy: Boolean = false,
    val busyLabel: String = "",
    val commitMessage: String = "",
    val diffFiles: List<GitDiffFile> = emptyList(),
    val diffTitle: String = "Working Tree Diff",
    val commitHistory: List<GitCommitInfo> = emptyList(),
    val selectedCommit: GitCommitInfo? = null,
    val fetchSummary: FetchResultSummary? = null,
    val conflictedFiles: List<String> = emptyList(),
    val selectedAccountIdOverride: String? = null,
    val feedbackMessage: String? = null,
    val errorMessage: String? = null
)

class GitViewModel(
    private val container: AppContainer
) : ViewModel() {

    private val _uiState = MutableStateFlow(GitScreenUiState())
    val uiState: StateFlow<GitScreenUiState> = _uiState.asStateFlow()

    val accounts: StateFlow<List<GitAccount>> = container.credentialStore.accounts

    fun updateCommitMessage(msg: String) {
        _uiState.update { it.copy(commitMessage = msg) }
    }

    fun selectAccountOverride(accountId: String?) {
        _uiState.update { it.copy(selectedAccountIdOverride = accountId) }
    }

    fun clearFeedback() {
        _uiState.update { it.copy(feedbackMessage = null, errorMessage = null) }
    }

    fun initRepository(repoDir: File, onComplete: () -> Unit) {
        runOp("Initializing Git repository...") {
            container.jgitEngine.init(repoDir).onSuccess {
                _uiState.update { it.copy(feedbackMessage = "Initialized Git repository.") }
                onComplete()
            }.onFailure { err ->
                _uiState.update { it.copy(errorMessage = err.message ?: "Failed to init repository.") }
            }
        }
    }

    fun stageFile(repoDir: File, path: String, onDone: () -> Unit) {
        runOp("Staging $path...") {
            container.jgitEngine.stageFiles(repoDir, listOf(path)).onSuccess {
                onDone()
            }.onFailure { err ->
                _uiState.update { it.copy(errorMessage = err.message ?: "Stage failed.") }
            }
        }
    }

    fun unstageFile(repoDir: File, path: String, onDone: () -> Unit) {
        runOp("Unstaging $path...") {
            container.jgitEngine.unstageFiles(repoDir, listOf(path)).onSuccess {
                onDone()
            }.onFailure { err ->
                _uiState.update { it.copy(errorMessage = err.message ?: "Unstage failed.") }
            }
        }
    }

    fun stageAll(repoDir: File, onDone: () -> Unit) {
        runOp("Staging all changes...") {
            container.jgitEngine.stageAll(repoDir).onSuccess {
                onDone()
            }.onFailure { err ->
                _uiState.update { it.copy(errorMessage = err.message ?: "Stage all failed.") }
            }
        }
    }

    fun unstageAll(repoDir: File, onDone: () -> Unit) {
        runOp("Unstaging all files...") {
            container.jgitEngine.unstageAll(repoDir).onSuccess {
                onDone()
            }.onFailure { err ->
                _uiState.update { it.copy(errorMessage = err.message ?: "Unstage all failed.") }
            }
        }
    }

    fun commit(repoDir: File, onDone: () -> Unit) {
        val message = _uiState.value.commitMessage
        runOp("Creating commit...") {
            val settings = container.settingsRepository.settingsFlow.first()
            container.jgitEngine.commit(repoDir, message, settings.gitUserName, settings.gitUserEmail)
                .onSuccess { info ->
                    _uiState.update {
                        it.copy(
                            commitMessage = "",
                            feedbackMessage = "Committed [${info.shortHash}] ${info.message.lines().firstOrNull().orEmpty()}"
                        )
                    }
                    onDone()
                }
                .onFailure { err ->
                    _uiState.update { it.copy(errorMessage = err.message ?: "Commit failed.") }
                }
        }
    }

    fun fetch(repoDir: File, status: GitStatusSnapshot, onDone: () -> Unit) {
        runOp("Fetching from ${status.currentRemote ?: "origin"}...") {
            val creds = resolveCredentials(status.remoteUrl)
            container.jgitEngine.fetch(repoDir, status.currentRemote ?: "origin", creds)
                .onSuccess { summary ->
                    _uiState.update {
                        it.copy(
                            fetchSummary = summary,
                            feedbackMessage = "Fetched ${summary.updatedRefs.size} ref(s), ${summary.incomingCommits.size} incoming commit(s)."
                        )
                    }
                    onDone()
                }
                .onFailure { err ->
                    _uiState.update { it.copy(errorMessage = err.message ?: "Fetch failed.") }
                }
        }
    }

    fun pull(repoDir: File, status: GitStatusSnapshot, onDone: () -> Unit) {
        runOp("Pulling from ${status.currentRemote ?: "origin"}...") {
            val creds = resolveCredentials(status.remoteUrl)
            container.jgitEngine.pull(repoDir, status.currentRemote ?: "origin", creds)
                .onSuccess { result ->
                    if (result.conflictedFiles.isNotEmpty()) {
                        _uiState.update {
                            it.copy(
                                conflictedFiles = result.conflictedFiles,
                                errorMessage = result.message
                            )
                        }
                    } else {
                        _uiState.update { it.copy(feedbackMessage = result.message) }
                    }
                    onDone()
                }
                .onFailure { err ->
                    _uiState.update { it.copy(errorMessage = err.message ?: "Pull failed.") }
                }
        }
    }

    fun push(repoDir: File, status: GitStatusSnapshot, onDone: () -> Unit) {
        runOp("Pushing '${status.currentBranch}'...") {
            val creds = resolveCredentials(status.remoteUrl)
            container.jgitEngine.push(repoDir, status.currentRemote ?: "origin", creds)
                .onSuccess { msg ->
                    _uiState.update { it.copy(feedbackMessage = msg) }
                    onDone()
                }
                .onFailure { err ->
                    _uiState.update { it.copy(errorMessage = err.message ?: "Push failed.") }
                }
        }
    }

    fun createBranch(repoDir: File, name: String, checkout: Boolean, onDone: () -> Unit) {
        runOp("Creating branch '$name'...") {
            container.jgitEngine.createBranch(repoDir, name, checkout)
                .onSuccess {
                    _uiState.update { it.copy(feedbackMessage = "Branch '$name' created.") }
                    onDone()
                }
                .onFailure { err ->
                    _uiState.update { it.copy(errorMessage = err.message ?: "Create branch failed.") }
                }
        }
    }

    fun renameBranch(repoDir: File, oldName: String, newName: String, onDone: () -> Unit) {
        runOp("Renaming branch '$oldName'...") {
            container.jgitEngine.renameBranch(repoDir, oldName, newName)
                .onSuccess {
                    _uiState.update { it.copy(feedbackMessage = "Renamed '$oldName' to '$newName'.") }
                    onDone()
                }
                .onFailure { err ->
                    _uiState.update { it.copy(errorMessage = err.message ?: "Rename branch failed.") }
                }
        }
    }

    fun deleteBranch(repoDir: File, name: String, force: Boolean, onDone: () -> Unit) {
        runOp("Deleting branch '$name'...") {
            container.jgitEngine.deleteBranch(repoDir, name, force)
                .onSuccess {
                    _uiState.update { it.copy(feedbackMessage = "Deleted branch '$name'.") }
                    onDone()
                }
                .onFailure { err ->
                    _uiState.update { it.copy(errorMessage = err.message ?: "Delete branch failed.") }
                }
        }
    }

    fun checkoutBranch(repoDir: File, name: String, onDone: () -> Unit) {
        runOp("Checking out '$name'...") {
            container.jgitEngine.checkoutBranch(repoDir, name)
                .onSuccess {
                    _uiState.update { it.copy(feedbackMessage = "Switched to branch '$name'.") }
                    onDone()
                }
                .onFailure { err ->
                    _uiState.update { it.copy(errorMessage = err.message ?: "Checkout failed.") }
                }
        }
    }

    fun mergeBranch(repoDir: File, sourceBranch: String, onDone: () -> Unit) {
        runOp("Merging '$sourceBranch'...") {
            container.jgitEngine.mergeBranch(repoDir, sourceBranch)
                .onSuccess { result ->
                    if (result.conflictedFiles.isNotEmpty()) {
                        _uiState.update {
                            it.copy(
                                conflictedFiles = result.conflictedFiles,
                                errorMessage = result.message
                            )
                        }
                    } else {
                        _uiState.update { it.copy(feedbackMessage = result.message) }
                    }
                    onDone()
                }
                .onFailure { err ->
                    _uiState.update { it.copy(errorMessage = err.message ?: "Merge failed.") }
                }
        }
    }

    fun stashSave(repoDir: File, onDone: () -> Unit) {
        runOp("Stashing changes...") {
            container.jgitEngine.stashSave(repoDir)
                .onSuccess {
                    _uiState.update { it.copy(feedbackMessage = "Saved working changes to stash.") }
                    onDone()
                }
                .onFailure { err ->
                    _uiState.update { it.copy(errorMessage = err.message ?: "Stash failed.") }
                }
        }
    }

    fun stashPop(repoDir: File, onDone: () -> Unit) {
        runOp("Applying stash...") {
            container.jgitEngine.stashPop(repoDir)
                .onSuccess {
                    _uiState.update { it.copy(feedbackMessage = "Applied and dropped top stash.") }
                    onDone()
                }
                .onFailure { err ->
                    _uiState.update { it.copy(errorMessage = err.message ?: "Stash pop failed.") }
                }
        }
    }

    fun resolveConflict(repoDir: File, filePath: String, strategy: ConflictStrategy, onDone: () -> Unit) {
        runOp("Resolving conflict in $filePath...") {
            container.jgitEngine.resolveConflict(repoDir, filePath, strategy)
                .onSuccess {
                    _uiState.update { state ->
                        val remaining = state.conflictedFiles.filterNot { it == filePath }
                        state.copy(
                            conflictedFiles = remaining,
                            feedbackMessage = "Resolved '$filePath' using ${strategy.name.lowercase()}."
                        )
                    }
                    onDone()
                }
                .onFailure { err ->
                    _uiState.update { it.copy(errorMessage = err.message ?: "Conflict resolution failed.") }
                }
        }
    }

    fun loadWorkingDiff(repoDir: File, filePath: String? = null, stagedOnly: Boolean = false) {
        runOp("Loading diff...") {
            val diffs = container.jgitEngine.getWorkingTreeDiff(repoDir, filePath, stagedOnly)
            _uiState.update {
                it.copy(
                    diffFiles = diffs,
                    diffTitle = filePath ?: if (stagedOnly) "Staged Changes" else "Working Changes"
                )
            }
        }
    }

    fun loadCommitHistory(repoDir: File) {
        runOp("Loading commit log...") {
            val log = container.jgitEngine.getLog(repoDir, 60)
            _uiState.update { it.copy(commitHistory = log) }
        }
    }

    fun loadCommitDiff(repoDir: File, commit: GitCommitInfo) {
        runOp("Loading commit diff...") {
            val diffs = container.jgitEngine.getCommitDiff(repoDir, commit.hash)
            _uiState.update {
                it.copy(
                    selectedCommit = commit,
                    diffFiles = diffs,
                    diffTitle = "Commit ${commit.shortHash}"
                )
            }
        }
    }

    fun saveRemote(repoDir: File, name: String, url: String, onDone: () -> Unit) {
        runOp("Updating remote '$name'...") {
            container.jgitEngine.addOrUpdateRemote(repoDir, name.trim(), url.trim())
                .onSuccess {
                    _uiState.update { it.copy(feedbackMessage = "Saved remote '$name'.") }
                    onDone()
                }
                .onFailure { err ->
                    _uiState.update { it.copy(errorMessage = err.message ?: "Remote update failed.") }
                }
        }
    }

    fun removeRemote(repoDir: File, name: String, onDone: () -> Unit) {
        runOp("Removing remote '$name'...") {
            container.jgitEngine.removeRemote(repoDir, name)
                .onSuccess {
                    _uiState.update { it.copy(feedbackMessage = "Removed remote '$name'.") }
                    onDone()
                }
                .onFailure { err ->
                    _uiState.update { it.copy(errorMessage = err.message ?: "Remove remote failed.") }
                }
        }
    }

    fun createTag(repoDir: File, tagName: String, message: String, onDone: () -> Unit) {
        runOp("Creating tag '$tagName'...") {
            container.jgitEngine.createTag(repoDir, tagName, message)
                .onSuccess {
                    _uiState.update { it.copy(feedbackMessage = "Created tag '$tagName'.") }
                    onDone()
                }
                .onFailure { err ->
                    _uiState.update { it.copy(errorMessage = err.message ?: "Create tag failed.") }
                }
        }
    }

    private suspend fun resolveCredentials(remoteUrl: String?) = run {
        val overrideId = _uiState.value.selectedAccountIdOverride
        val account = if (overrideId != null) {
            accounts.value.firstOrNull { it.id == overrideId }
        } else if (!remoteUrl.isNullOrBlank()) {
            container.credentialStore.resolveAccountForRemote(remoteUrl)
        } else {
            accounts.value.firstOrNull { it.isDefault } ?: accounts.value.firstOrNull()
        }
        val token = account?.let { container.credentialStore.getDecryptedToken(it.id) }
        container.jgitEngine.buildCredentialsProvider(account?.username, token)
    }

    private fun runOp(label: String, block: suspend () -> Unit) {
        viewModelScope.launch {
            _uiState.update { it.copy(isBusy = true, busyLabel = label, errorMessage = null) }
            try {
                block()
            } finally {
                _uiState.update { it.copy(isBusy = false, busyLabel = "") }
            }
        }
    }

    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return GitViewModel(container) as T
        }
    }
}
