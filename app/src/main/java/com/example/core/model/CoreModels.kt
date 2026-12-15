package com.example.core.model

import com.example.ui.theme.AppThemeMode
import kotlinx.serialization.Serializable

@Serializable
enum class AppLanguage(val code: String, val displayLabel: String) {
    INDONESIAN("id", "Bahasa Indonesia"),
    ENGLISH("en", "English")
}

@Serializable
enum class WorkspaceStorageMode {
    INTERNAL,
    EXTERNAL_APP_DATA,
    EXTERNAL_SAF
}

@Serializable
enum class CloneDestinationMode {
    INTERNAL,
    EXTERNAL_APP_DATA,
    EXTERNAL_SAF,
    CUSTOM_PATH
}

@Serializable
data class ProjectWorkspace(
    val id: String,
    val name: String,
    val rootPathOrUri: String,
    val isExternalSaf: Boolean = false,
    val isGitRepo: Boolean = false,
    val lastOpenedMillis: Long = System.currentTimeMillis(),
    val storageMode: WorkspaceStorageMode = if (isExternalSaf) WorkspaceStorageMode.EXTERNAL_SAF else WorkspaceStorageMode.INTERNAL,
    val displayPath: String = ""
)

enum class GitFileChangeKind {
    MODIFIED,
    ADDED,
    DELETED,
    UNTRACKED,
    CONFLICTED,
    UNMODIFIED
}

data class FileNode(
    val name: String,
    val pathOrUri: String,
    val isDirectory: Boolean,
    val sizeBytes: Long = 0L,
    val lastModifiedMillis: Long = 0L,
    val isExternalSaf: Boolean = false,
    val gitChangeKind: GitFileChangeKind = GitFileChangeKind.UNMODIFIED,
    val isStaged: Boolean = false,
    val depth: Int = 0
)

data class EditorTab(
    val tabId: String,
    val fileName: String,
    val pathOrUri: String,
    val relativePath: String,
    val languageId: String,
    val content: String,
    val savedContent: String,
    val isExternalSaf: Boolean = false,
    val isReadOnly: Boolean = false,
    val cursorLine: Int = 1,
    val cursorColumn: Int = 1,
    val selectionLength: Int = 0,
    val reloadRevision: Int = 0
) {
    val isDirty: Boolean get() = content != savedContent
}

@Serializable
data class IdeSettings(
    val appLanguage: AppLanguage = AppLanguage.ENGLISH,
    val themeMode: AppThemeMode = AppThemeMode.DARK,
    val useDynamicColors: Boolean = false,
    val fontSizeSp: Int = 14,
    val fontFamily: String = "JetBrains Mono",
    val tabSize: Int = 2,
    val wordWrap: Boolean = true,
    val lineNumbers: Boolean = true,
    val minimapEnabled: Boolean = false,
    val autoSaveEnabled: Boolean = false,
    val autoCloseBrackets: Boolean = true,
    val autocompleteEnabled: Boolean = true,
    val workspaceStorageMode: WorkspaceStorageMode = WorkspaceStorageMode.INTERNAL,
    val defaultWorkspaceSubdir: String = "workspaces",
    val previewJavaScriptEnabled: Boolean = true,
    val previewAutoReloadOnSave: Boolean = true,
    val terminalFontSizeSp: Int = 12,
    val gitUserName: String = "JCode Developer",
    val gitUserEmail: String = "developer@jcode.local",
    val githubOAuthClientId: String = ""
)

enum class SystemTerminalWindowMode {
    FULLSCREEN,
    HALF_SCREEN
}

sealed interface UiResult<out T> {
    data object Loading : UiResult<Nothing>
    data class Success<T>(val data: T) : UiResult<T>
    data class Error(val message: String) : UiResult<Nothing>
}
