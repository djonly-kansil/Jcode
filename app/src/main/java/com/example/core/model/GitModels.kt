package com.example.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class GitProvider(
    val displayName: String,
    val defaultApiBaseUrl: String,
    val tokenHelpUrl: String,
    val tokenGuide: String
) {
    GITHUB(
        displayName = "GitHub",
        defaultApiBaseUrl = "https://api.github.com",
        tokenHelpUrl = "https://github.com/settings/tokens/new?scopes=repo,workflow&description=JCode+Android+IDE",
        tokenGuide = "Create a Personal Access Token (classic) with 'repo' (and 'workflow' for Actions) scopes, then copy and paste it here."
    ),
    GITLAB(
        displayName = "GitLab",
        defaultApiBaseUrl = "https://gitlab.com/api/v4",
        tokenHelpUrl = "https://gitlab.com/-/user_settings/personal_access_tokens",
        tokenGuide = "Create a GitLab Personal Access Token with 'api', 'read_repository', and 'write_repository' scopes."
    ),
    BITBUCKET(
        displayName = "Bitbucket",
        defaultApiBaseUrl = "https://api.bitbucket.org/2.0",
        tokenHelpUrl = "https://bitbucket.org/account/settings/app-passwords/",
        tokenGuide = "Create a Bitbucket App Password (or Workspace/Repository Access Token) with Repository Read/Write permissions."
    ),
    GENERIC_HTTPS(
        displayName = "Generic HTTPS",
        defaultApiBaseUrl = "",
        tokenHelpUrl = "https://git-scm.com/book/en/v2/Git-Tools-Credential-Storage",
        tokenGuide = "Enter your Git server username and personal access token or HTTP password."
    )
}

@Serializable
enum class AuthMethod {
    PERSONAL_ACCESS_TOKEN,
    OAUTH_DEVICE_FLOW
}

@Serializable
data class GitAccount(
    val id: String,
    val provider: GitProvider,
    val label: String,
    val username: String,
    val apiBaseUrl: String,
    val authMethod: AuthMethod = AuthMethod.PERSONAL_ACCESS_TOKEN,
    val isDefault: Boolean = false,
    val verifiedAtMillis: Long? = null,
    val statusMessage: String = "Not verified"
)

data class GitFileStatusItem(
    val path: String,
    val kind: GitFileChangeKind,
    val isStaged: Boolean
)

data class GitBranchInfo(
    val name: String,
    val fullName: String,
    val isCurrent: Boolean,
    val isRemote: Boolean = false,
    val aheadCount: Int = 0,
    val behindCount: Int = 0
)

data class GitCommitInfo(
    val hash: String,
    val shortHash: String,
    val authorName: String,
    val authorEmail: String,
    val message: String,
    val timestampMillis: Long,
    val branchRefs: List<String> = emptyList()
)

data class GitDiffLine(
    val type: DiffLineType,
    val oldLineNumber: Int?,
    val newLineNumber: Int?,
    val text: String
)

enum class DiffLineType {
    CONTEXT,
    ADDED,
    DELETED,
    HUNK_HEADER
}

data class GitDiffFile(
    val path: String,
    val changeType: String,
    val lines: List<GitDiffLine>,
    val rawPatch: String
)

data class GitRemoteInfo(
    val name: String,
    val fetchUrl: String,
    val pushUrl: String
)

data class GitTagInfo(
    val name: String,
    val targetCommitShort: String
)

data class GitStatusSnapshot(
    val isGitRepo: Boolean = false,
    val repoName: String = "",
    val currentBranch: String = "",
    val currentRemote: String? = null,
    val remoteUrl: String? = null,
    val aheadCount: Int = 0,
    val behindCount: Int = 0,
    val stagedFiles: List<GitFileStatusItem> = emptyList(),
    val unstagedFiles: List<GitFileStatusItem> = emptyList(),
    val untrackedFiles: List<GitFileStatusItem> = emptyList(),
    val conflictedFiles: List<GitFileStatusItem> = emptyList(),
    val branches: List<GitBranchInfo> = emptyList(),
    val remotes: List<GitRemoteInfo> = emptyList(),
    val tags: List<GitTagInfo> = emptyList(),
    val stashEntries: List<String> = emptyList(),
    val lastRefreshedMillis: Long = 0L
) {
    val totalChangesCount: Int
        get() = (stagedFiles.map { it.path } +
            unstagedFiles.map { it.path } +
            untrackedFiles.map { it.path } +
            conflictedFiles.map { it.path }).distinct().size
}

data class RemoteRepoInfo(
    val id: String,
    val name: String,
    val fullName: String,
    val cloneUrl: String,
    val defaultBranch: String,
    val isPrivate: Boolean,
    val description: String
)

data class GitHubWorkflowInfo(
    val id: Long,
    val name: String,
    val path: String,
    val state: String,
    val latestRunStatus: String? = null,
    val latestRunConclusion: String? = null
)

data class DeviceFlowCodeState(
    val deviceCode: String,
    val userCode: String,
    val verificationUri: String,
    val expiresInSeconds: Int,
    val intervalSeconds: Int
)
