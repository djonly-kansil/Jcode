package com.example.git

import com.example.core.common.TokenRedactor
import com.example.core.model.DiffLineType
import com.example.core.model.GitBranchInfo
import com.example.core.model.GitCommitInfo
import com.example.core.model.GitDiffFile
import com.example.core.model.GitDiffLine
import com.example.core.model.GitFileChangeKind
import com.example.core.model.GitFileStatusItem
import com.example.core.model.GitRemoteInfo
import com.example.core.model.GitStatusSnapshot
import com.example.core.model.GitTagInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.eclipse.jgit.api.CreateBranchCommand
import org.eclipse.jgit.api.Git
import org.eclipse.jgit.api.ListBranchCommand
import org.eclipse.jgit.api.MergeResult
import org.eclipse.jgit.api.ResetCommand
import org.eclipse.jgit.api.errors.TransportException
import org.eclipse.jgit.diff.DiffFormatter
import org.eclipse.jgit.dircache.DirCacheCheckout
import org.eclipse.jgit.dircache.DirCacheIterator
import org.eclipse.jgit.lib.BranchTrackingStatus
import org.eclipse.jgit.lib.ObjectId
import org.eclipse.jgit.lib.PersonIdent
import org.eclipse.jgit.lib.ProgressMonitor
import org.eclipse.jgit.lib.Repository
import org.eclipse.jgit.revwalk.RevWalk
import org.eclipse.jgit.transport.CredentialsProvider
import org.eclipse.jgit.transport.RemoteRefUpdate
import org.eclipse.jgit.transport.URIish
import org.eclipse.jgit.transport.UsernamePasswordCredentialsProvider
import org.eclipse.jgit.treewalk.CanonicalTreeParser
import org.eclipse.jgit.treewalk.EmptyTreeIterator
import org.eclipse.jgit.treewalk.FileTreeIterator
import org.eclipse.jgit.treewalk.filter.AndTreeFilter
import org.eclipse.jgit.treewalk.filter.PathFilter
import org.eclipse.jgit.treewalk.filter.TreeFilter
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Date

enum class ConflictStrategy {
    MINE,
    THEIRS
}

data class PullResultSummary(
    val success: Boolean,
    val message: String,
    val conflictedFiles: List<String> = emptyList(),
    val updatedFilesCount: Int = 0
)

data class FetchResultSummary(
    val updatedRefs: List<String>,
    val incomingCommits: List<GitCommitInfo>
)

class JGitEngine {

    fun buildCredentialsProvider(username: String?, token: String?): CredentialsProvider? {
        if (token.isNullOrBlank()) return null
        val user = username?.takeIf { it.isNotBlank() } ?: "git"
        return UsernamePasswordCredentialsProvider(user, token)
    }

    suspend fun init(repoDir: File, defaultBranch: String = "main"): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (!repoDir.exists()) repoDir.mkdirs()
                Git.init()
                    .setDirectory(repoDir)
                    .setInitialBranch(defaultBranch)
                    .call()
                    .use { }
            }.mapError()
        }

    fun findGitRepoRoot(dir: File): File? {
        var cur: File? = runCatching { dir.canonicalFile }.getOrDefault(dir.absoluteFile)
        while (cur != null) {
            if (File(cur, ".git").exists()) return cur
            cur = cur.parentFile
        }
        return null
    }

    private fun openGit(repoDir: File): Git {
        val root = findGitRepoRoot(repoDir) ?: repoDir
        return Git.open(root)
    }

    suspend fun cloneRepository(
        remoteUrl: String,
        targetDir: File,
        credentialsProvider: CredentialsProvider?,
        onProgress: (String) -> Unit,
        isCancelled: () -> Boolean,
        allowLocalFileUrl: Boolean = false
    ): Result<File> = withContext(Dispatchers.IO) {
        val cleanUrl = TokenRedactor.stripCredentialsFromUrl(remoteUrl)
        val localFile = File(cleanUrl)
        val isLocalUri = cleanUrl.startsWith("file:/") || (allowLocalFileUrl && localFile.exists())
        val effectiveUri = if (allowLocalFileUrl && localFile.exists() && !cleanUrl.startsWith("file:/")) {
            localFile.toURI().toString()
        } else {
            cleanUrl
        }
        val existedNonEmptyBefore = targetDir.exists() && !targetDir.listFiles().isNullOrEmpty()
        val existedBefore = targetDir.exists()
        runCatching {
            require(
                cleanUrl.startsWith("https://") ||
                    cleanUrl.startsWith("http://") ||
                    (allowLocalFileUrl && isLocalUri)
            ) {
                "Only HTTPS/HTTP clone URLs are supported in base JCode."
            }
            require(!existedNonEmptyBefore) {
                "Destination folder '${targetDir.name}' already exists and is not empty."
            }
            targetDir.parentFile?.mkdirs()
            val monitor = object : ProgressMonitor {
                override fun start(totalTasks: Int) {}
                override fun beginTask(title: String?, totalWork: Int) {
                    if (!title.isNullOrBlank()) onProgress(title)
                }
                override fun update(completed: Int) {}
                override fun endTask() {}
                override fun isCancelled(): Boolean = isCancelled()
                override fun showDuration(enabled: Boolean) {}
            }
            Git.cloneRepository()
                .setURI(effectiveUri)
                .setDirectory(targetDir)
                .setCredentialsProvider(credentialsProvider)
                .setProgressMonitor(monitor)
                .call()
                .use { }
            require(File(targetDir, ".git/HEAD").isFile && File(targetDir, ".git/config").isFile) {
                "Cloned repository is missing .git metadata."
            }
            targetDir
        }.onFailure {
            if (!existedNonEmptyBefore && (!existedBefore || targetDir.exists())) {
                runCatching { targetDir.deleteRecursively() }
            }
        }.mapError()
    }

    suspend fun verifyClonedRepository(
        repoDir: File,
        expectedRemoteUrl: String? = null
    ): Result<GitStatusSnapshot> = withContext(Dispatchers.IO) {
        runCatching {
            require(File(repoDir, ".git/HEAD").exists() && File(repoDir, ".git/config").exists()) {
                "Missing .git/HEAD or .git/config in '${repoDir.name}'."
            }
            val status = getStatus(repoDir)
            require(status.isGitRepo) { "Repository '${repoDir.name}' could not be opened by JGit." }
            if (!expectedRemoteUrl.isNullOrBlank()) {
                val origin = status.remotes.firstOrNull { it.name == "origin" }
                    ?: error("Cloned repository '${repoDir.name}' is missing 'origin' remote.")
                val normExpected = expectedRemoteUrl.trimEnd('/').removeSuffix(".git")
                val normActual = origin.fetchUrl.trimEnd('/').removeSuffix(".git")
                if (normActual.isBlank() || (!normActual.equals(normExpected, ignoreCase = true) && !normActual.endsWith(normExpected))) {
                    // Also allow normalized file:/ / file:/// comparison
                    val expectedFileNorm = normExpected.removePrefix("file:").trimStart('/')
                    val actualFileNorm = normActual.removePrefix("file:").trimStart('/')
                    require(expectedFileNorm == actualFileNorm) {
                        "Cloned origin remote mismatch: expected '$expectedRemoteUrl', found '${origin.fetchUrl}'."
                    }
                }
            }
            status
        }.mapError()
    }

    suspend fun getStatus(repoDir: File): GitStatusSnapshot = withContext(Dispatchers.IO) {
        val effectiveRoot = findGitRepoRoot(repoDir)
            ?: return@withContext GitStatusSnapshot(isGitRepo = false, repoName = repoDir.name)
        runCatching {
            Git.open(effectiveRoot).use { git ->
                val repo = git.repository
                val status = git.status().call()
                val currentBranch = runCatching { repo.branch }.getOrDefault("HEAD")
                val tracking = runCatching { BranchTrackingStatus.of(repo, currentBranch) }.getOrNull()

                val staged = mutableListOf<GitFileStatusItem>()
                status.added.forEach { staged += GitFileStatusItem(it, GitFileChangeKind.ADDED, isStaged = true) }
                status.changed.forEach { staged += GitFileStatusItem(it, GitFileChangeKind.MODIFIED, isStaged = true) }
                status.removed.forEach { staged += GitFileStatusItem(it, GitFileChangeKind.DELETED, isStaged = true) }

                val unstaged = mutableListOf<GitFileStatusItem>()
                status.modified.forEach { unstaged += GitFileStatusItem(it, GitFileChangeKind.MODIFIED, isStaged = false) }
                status.missing.forEach { unstaged += GitFileStatusItem(it, GitFileChangeKind.DELETED, isStaged = false) }

                val untracked = status.untracked.map {
                    GitFileStatusItem(it, GitFileChangeKind.UNTRACKED, isStaged = false)
                }
                val conflicted = status.conflicting.map {
                    GitFileStatusItem(it, GitFileChangeKind.CONFLICTED, isStaged = false)
                }

                val remotes = git.remoteList().call().map { remote ->
                    val fetch = remote.urIs.firstOrNull()?.toString()?.let { TokenRedactor.stripCredentialsFromUrl(it) }.orEmpty()
                    val push = remote.pushURIs.firstOrNull()?.toString()?.let { TokenRedactor.stripCredentialsFromUrl(it) } ?: fetch
                    GitRemoteInfo(remote.name, fetch, push)
                }

                val trackingRemote = repo.config.getString("branch", currentBranch, "remote")
                    ?: remotes.firstOrNull()?.name
                val remoteUrl = remotes.firstOrNull { it.name == trackingRemote }?.fetchUrl
                    ?: remotes.firstOrNull()?.fetchUrl

                val localBranches = git.branchList().call().map { ref ->
                    val short = Repository.shortenRefName(ref.name)
                    val bTracking = runCatching { BranchTrackingStatus.of(repo, short) }.getOrNull()
                    GitBranchInfo(
                        name = short,
                        fullName = ref.name,
                        isCurrent = short == currentBranch,
                        isRemote = false,
                        aheadCount = bTracking?.aheadCount ?: 0,
                        behindCount = bTracking?.behindCount ?: 0
                    )
                }

                val remoteBranches = git.branchList()
                    .setListMode(ListBranchCommand.ListMode.REMOTE)
                    .call()
                    .map { ref ->
                        GitBranchInfo(
                            name = Repository.shortenRefName(ref.name),
                            fullName = ref.name,
                            isCurrent = false,
                            isRemote = true
                        )
                    }

                val tags = runCatching {
                    git.tagList().call().map { ref ->
                        GitTagInfo(
                            name = Repository.shortenRefName(ref.name),
                            targetCommitShort = ref.objectId?.name?.take(7).orEmpty()
                        )
                    }
                }.getOrDefault(emptyList())

                val stashes = runCatching {
                    git.stashList().call().mapIndexed { idx, commit ->
                        "stash@{$idx}: ${commit.shortMessage}"
                    }
                }.getOrDefault(emptyList())

                GitStatusSnapshot(
                    isGitRepo = true,
                    repoName = repoDir.name,
                    currentBranch = currentBranch,
                    currentRemote = trackingRemote,
                    remoteUrl = remoteUrl,
                    aheadCount = tracking?.aheadCount ?: countUnpushedOnUnbornOrDetached(repo),
                    behindCount = tracking?.behindCount ?: 0,
                    stagedFiles = staged.sortedBy { it.path },
                    unstagedFiles = unstaged.sortedBy { it.path },
                    untrackedFiles = untracked.sortedBy { it.path },
                    conflictedFiles = conflicted.sortedBy { it.path },
                    branches = localBranches + remoteBranches,
                    remotes = remotes,
                    tags = tags,
                    stashEntries = stashes,
                    lastRefreshedMillis = System.currentTimeMillis()
                )
            }
        }.getOrElse {
            GitStatusSnapshot(isGitRepo = true, repoName = repoDir.name)
        }
    }

    private fun countUnpushedOnUnbornOrDetached(repo: Repository): Int {
        return runCatching {
            val head = repo.resolve("HEAD") ?: return 0
            val remoteHead = repo.resolve("refs/remotes/origin/${repo.branch}") ?: return 0
            RevWalk(repo).use { walk ->
                walk.markStart(walk.parseCommit(head))
                walk.markUninteresting(walk.parseCommit(remoteHead))
                walk.count()
            }
        }.getOrDefault(0)
    }

    suspend fun stageFiles(repoDir: File, paths: List<String>): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (paths.isEmpty()) return@runCatching
                openGit(repoDir).use { git ->
                    val add = git.add()
                    paths.forEach { add.addFilepattern(it) }
                    add.setUpdate(false).call()
                    // Also stage deletions for missing tracked files
                    val status = git.status().call()
                    val deletedTargets = paths.filter { it in status.missing }
                    if (deletedTargets.isNotEmpty()) {
                        val rm = git.rm().setCached(true)
                        deletedTargets.forEach { rm.addFilepattern(it) }
                        rm.call()
                    }
                }
            }.mapError()
        }

    suspend fun stageAll(repoDir: File): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            openGit(repoDir).use { git ->
                git.add().addFilepattern(".").call()
                git.add().setUpdate(true).addFilepattern(".").call()
            }
            Unit
        }.mapError()
    }

    suspend fun unstageFiles(repoDir: File, paths: List<String>): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (paths.isEmpty()) return@runCatching
                openGit(repoDir).use { git ->
                    val hasHead = git.repository.resolve("HEAD") != null
                    if (hasHead) {
                        val reset = git.reset()
                        paths.forEach { reset.addPath(it) }
                        reset.call()
                    } else {
                        val rm = git.rm().setCached(true)
                        paths.forEach { rm.addFilepattern(it) }
                        rm.call()
                    }
                }
                Unit
            }.mapError()
        }

    suspend fun unstageAll(repoDir: File): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            openGit(repoDir).use { git ->
                val hasHead = git.repository.resolve("HEAD") != null
                if (hasHead) {
                    git.reset().setMode(ResetCommand.ResetType.MIXED).call()
                } else {
                    val status = git.status().call()
                    if (status.added.isNotEmpty()) {
                        val rm = git.rm().setCached(true)
                        status.added.forEach { rm.addFilepattern(it) }
                        rm.call()
                    }
                }
            }
            Unit
        }.mapError()
    }

    suspend fun commit(
        repoDir: File,
        message: String,
        authorName: String,
        authorEmail: String
    ): Result<GitCommitInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanMsg = message.trim()
            require(cleanMsg.isNotEmpty()) { "Commit message cannot be empty." }
            openGit(repoDir).use { git ->
                val status = git.status().call()
                val hasStaged = status.added.isNotEmpty() || status.changed.isNotEmpty() || status.removed.isNotEmpty()
                require(hasStaged) { "No staged changes to commit." }
                require(status.conflicting.isEmpty()) { "Resolve merge conflicts before committing." }

                val ident = PersonIdent(
                    authorName.ifBlank { "JCode Developer" },
                    authorEmail.ifBlank { "developer@jcode.local" }
                )
                val revCommit = git.commit()
                    .setMessage(cleanMsg)
                    .setAuthor(ident)
                    .setCommitter(ident)
                    .call()

                GitCommitInfo(
                    hash = revCommit.id.name,
                    shortHash = revCommit.id.name.take(7),
                    authorName = revCommit.authorIdent.name,
                    authorEmail = revCommit.authorIdent.emailAddress,
                    message = revCommit.fullMessage,
                    timestampMillis = revCommit.commitTime * 1000L
                )
            }
        }.mapError()
    }

    suspend fun fetch(
        repoDir: File,
        remoteName: String = "origin",
        credentialsProvider: CredentialsProvider?
    ): Result<FetchResultSummary> = withContext(Dispatchers.IO) {
        runCatching {
            openGit(repoDir).use { git ->
                val result = git.fetch()
                    .setRemote(remoteName)
                    .setCredentialsProvider(credentialsProvider)
                    .setRemoveDeletedRefs(true)
                    .call()

                val updatedRefs = result.trackingRefUpdates.map {
                    "${Repository.shortenRefName(it.localName)} (${it.result.name})"
                }

                val branch = git.repository.branch
                val remoteRef = git.repository.resolve("refs/remotes/$remoteName/$branch")
                val localHead = git.repository.resolve("HEAD")
                val incoming = if (remoteRef != null && localHead != null) {
                    RevWalk(git.repository).use { walk ->
                        walk.markStart(walk.parseCommit(remoteRef))
                        walk.markUninteresting(walk.parseCommit(localHead))
                        walk.take(30).map { c ->
                            GitCommitInfo(
                                hash = c.id.name,
                                shortHash = c.id.name.take(7),
                                authorName = c.authorIdent.name,
                                authorEmail = c.authorIdent.emailAddress,
                                message = c.fullMessage.trim(),
                                timestampMillis = c.commitTime * 1000L
                            )
                        }
                    }
                } else {
                    emptyList()
                }
                FetchResultSummary(updatedRefs = updatedRefs, incomingCommits = incoming)
            }
        }.mapError()
    }

    suspend fun pull(
        repoDir: File,
        remoteName: String = "origin",
        credentialsProvider: CredentialsProvider?
    ): Result<PullResultSummary> = withContext(Dispatchers.IO) {
        runCatching {
            openGit(repoDir).use { git ->
                val preStatus = git.status().call()
                if (preStatus.conflicting.isNotEmpty()) {
                    throw IllegalStateException("Resolve existing conflicts before pulling.")
                }
                if (preStatus.hasUncommittedChanges()) {
                    throw IllegalStateException(
                        "You have uncommitted local changes. Commit or stash them before pulling so local work is never overwritten."
                    )
                }
                val pullResult = git.pull()
                    .setRemote(remoteName)
                    .setCredentialsProvider(credentialsProvider)
                    .call()

                val merge = pullResult.mergeResult
                if (merge != null && merge.mergeStatus == MergeResult.MergeStatus.CONFLICTING) {
                    val conflicts = merge.conflicts?.keys?.toList().orEmpty()
                    PullResultSummary(
                        success = false,
                        message = "Pull resulted in merge conflicts in ${conflicts.size} file(s).",
                        conflictedFiles = conflicts
                    )
                } else if (!pullResult.isSuccessful) {
                    throw IllegalStateException(
                        merge?.mergeStatus?.toString() ?: "Pull failed."
                    )
                } else {
                    val updatedCount = merge?.mergedCommits?.size ?: 0
                    PullResultSummary(
                        success = true,
                        message = merge?.mergeStatus?.toString() ?: "Already up to date.",
                        updatedFilesCount = updatedCount
                    )
                }
            }
        }.mapError()
    }

    suspend fun push(
        repoDir: File,
        remoteName: String = "origin",
        credentialsProvider: CredentialsProvider?
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            openGit(repoDir).use { git ->
                val branch = git.repository.branch
                val results = git.push()
                    .setRemote(remoteName)
                    .setCredentialsProvider(credentialsProvider)
                    .call()

                val updates = results.flatMap { it.remoteUpdates }
                if (updates.isEmpty()) {
                    return@runCatching "Everything up-to-date on $remoteName/$branch."
                }
                val rejected = updates.firstOrNull {
                    it.status != RemoteRefUpdate.Status.OK &&
                        it.status != RemoteRefUpdate.Status.UP_TO_DATE
                }
                if (rejected != null) {
                    when (rejected.status) {
                        RemoteRefUpdate.Status.REJECTED_NONFASTFORWARD ->
                            throw IllegalStateException(
                                "Non-fast-forward push rejected. Fetch and pull remote changes before pushing."
                            )
                        else ->
                            throw IllegalStateException(
                                "Push rejected (${rejected.status.name}): ${rejected.message.orEmpty()}"
                            )
                    }
                }
                if (updates.all { it.status == RemoteRefUpdate.Status.UP_TO_DATE }) {
                    "Already up-to-date on $remoteName/$branch."
                } else {
                    "Pushed '$branch' to '$remoteName' successfully."
                }
            }
        }.mapError()
    }

    suspend fun createBranch(repoDir: File, branchName: String, checkout: Boolean = true): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val clean = branchName.trim()
                require(clean.isNotEmpty() && !clean.contains(" ")) { "Invalid branch name." }
                openGit(repoDir).use { git ->
                    if (checkout) {
                        val status = git.status().call()
                        require(!status.hasUncommittedChanges()) {
                            "Commit or stash uncommitted changes before switching branches."
                        }
                        git.checkout().setCreateBranch(true).setName(clean).call()
                    } else {
                        git.branchCreate().setName(clean).call()
                    }
                }
                Unit
            }.mapError()
        }

    suspend fun renameBranch(repoDir: File, oldName: String, newName: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                openGit(repoDir).use { git ->
                    git.branchRename().setOldName(oldName.trim()).setNewName(newName.trim()).call()
                }
                Unit
            }.mapError()
        }

    suspend fun deleteBranch(repoDir: File, branchName: String, force: Boolean = false): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                openGit(repoDir).use { git ->
                    require(git.repository.branch != branchName) {
                        "Cannot delete the currently checked-out branch."
                    }
                    git.branchDelete().setBranchNames(branchName).setForce(force).call()
                }
                Unit
            }.mapError()
        }

    suspend fun checkoutBranch(repoDir: File, branchName: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                openGit(repoDir).use { git ->
                    val status = git.status().call()
                    require(!status.hasUncommittedChanges()) {
                        "Uncommitted changes detected. Commit or stash before checking out '$branchName'."
                    }
                    if (branchName.startsWith("origin/")) {
                        val localName = branchName.removePrefix("origin/")
                        git.checkout()
                            .setCreateBranch(true)
                            .setName(localName)
                            .setUpstreamMode(CreateBranchCommand.SetupUpstreamMode.TRACK)
                            .setStartPoint(branchName)
                            .call()
                    } else {
                        git.checkout().setName(branchName).call()
                    }
                }
                Unit
            }.mapError()
        }

    suspend fun mergeBranch(repoDir: File, sourceBranch: String): Result<PullResultSummary> =
        withContext(Dispatchers.IO) {
            runCatching {
                openGit(repoDir).use { git ->
                    val status = git.status().call()
                    require(!status.hasUncommittedChanges()) {
                        "Commit or stash local changes before merging '$sourceBranch'."
                    }
                    val targetId = git.repository.resolve(sourceBranch)
                        ?: throw IllegalArgumentException("Branch '$sourceBranch' not found.")
                    val result = git.merge().include(targetId).call()
                    if (result.mergeStatus == MergeResult.MergeStatus.CONFLICTING) {
                        val conflicts = result.conflicts?.keys?.toList().orEmpty()
                        PullResultSummary(
                            success = false,
                            message = "Merge conflicts in ${conflicts.size} file(s).",
                            conflictedFiles = conflicts
                        )
                    } else {
                        PullResultSummary(
                            success = result.mergeStatus.isSuccessful,
                            message = "Merge status: ${result.mergeStatus}"
                        )
                    }
                }
            }.mapError()
        }

    suspend fun stashSave(repoDir: File, message: String? = null): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                openGit(repoDir).use { git ->
                    val cmd = git.stashCreate().setIncludeUntracked(true)
                    if (!message.isNullOrBlank()) cmd.setWorkingDirectoryMessage(message)
                    val commit = cmd.call() ?: throw IllegalStateException("No local changes to stash.")
                    commit
                }
                Unit
            }.mapError()
        }

    suspend fun stashPop(repoDir: File): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            openGit(repoDir).use { git ->
                git.stashApply().setRestoreUntracked(true).call()
                git.stashDrop().call()
            }
            Unit
        }.mapError()
    }

    suspend fun resolveConflict(
        repoDir: File,
        filePath: String,
        strategy: ConflictStrategy
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            openGit(repoDir).use { git ->
                val stage = if (strategy == ConflictStrategy.MINE) {
                    org.eclipse.jgit.api.CheckoutCommand.Stage.OURS
                } else {
                    org.eclipse.jgit.api.CheckoutCommand.Stage.THEIRS
                }
                git.checkout()
                    .setStage(stage)
                    .addPath(filePath)
                    .call()
                git.add().addFilepattern(filePath).call()
            }
            Unit
        }.mapError()
    }

    suspend fun getLog(repoDir: File, maxCount: Int = 50): List<GitCommitInfo> =
        withContext(Dispatchers.IO) {
            runCatching {
                openGit(repoDir).use { git ->
                    if (git.repository.resolve("HEAD") == null) return@use emptyList()
                    val refMap = git.branchList()
                        .setListMode(ListBranchCommand.ListMode.ALL)
                        .call()
                        .groupBy({ it.objectId?.name.orEmpty() }, { Repository.shortenRefName(it.name) })

                    git.log().setMaxCount(maxCount).call().map { commit ->
                        GitCommitInfo(
                            hash = commit.id.name,
                            shortHash = commit.id.name.take(7),
                            authorName = commit.authorIdent.name,
                            authorEmail = commit.authorIdent.emailAddress,
                            message = commit.fullMessage.trim(),
                            timestampMillis = commit.commitTime * 1000L,
                            branchRefs = refMap[commit.id.name].orEmpty()
                        )
                    }
                }
            }.getOrDefault(emptyList())
        }

    suspend fun getWorkingTreeDiff(
        repoDir: File,
        pathFilter: String? = null,
        stagedOnly: Boolean = false
    ): List<GitDiffFile> = withContext(Dispatchers.IO) {
        runCatching {
            openGit(repoDir).use { git ->
                val repo = git.repository
                val out = ByteArrayOutputStream()
                DiffFormatter(out).use { formatter ->
                    formatter.setRepository(repo)
                    if (!pathFilter.isNullOrBlank()) {
                        formatter.pathFilter = AndTreeFilter.create(
                            PathFilter.create(pathFilter),
                            TreeFilter.ANY_DIFF
                        )
                    }
                    val entries = if (stagedOnly) {
                        val headTree = prepareHeadTreeParser(repo) ?: EmptyTreeIterator()
                        val indexTree = DirCacheIterator(repo.readDirCache())
                        formatter.scan(headTree, indexTree)
                    } else {
                        val indexTree = DirCacheIterator(repo.readDirCache())
                        val workingTree = FileTreeIterator(repo)
                        formatter.scan(indexTree, workingTree)
                    }

                    entries.map { entry ->
                        out.reset()
                        formatter.format(entry)
                        val patch = out.toString(Charsets.UTF_8.name())
                        val path = if (entry.newPath == "/dev/null") entry.oldPath else entry.newPath
                        GitDiffFile(
                            path = path,
                            changeType = entry.changeType.name,
                            lines = parseUnifiedPatchLines(patch),
                            rawPatch = patch
                        )
                    }
                }
            }
        }.getOrDefault(emptyList())
    }

    suspend fun getCommitDiff(repoDir: File, commitHash: String): List<GitDiffFile> =
        withContext(Dispatchers.IO) {
            runCatching {
                openGit(repoDir).use { git ->
                    val repo = git.repository
                    val commitId = ObjectId.fromString(commitHash)
                    RevWalk(repo).use { walk ->
                        val commit = walk.parseCommit(commitId)
                        val newTree = CanonicalTreeParser().apply {
                            repo.newObjectReader().use { reset(it, commit.tree.id) }
                        }
                        val oldTree = if (commit.parentCount > 0) {
                            val parent = walk.parseCommit(commit.getParent(0).id)
                            CanonicalTreeParser().apply {
                                repo.newObjectReader().use { reset(it, parent.tree.id) }
                            }
                        } else {
                            EmptyTreeIterator()
                        }
                        val out = ByteArrayOutputStream()
                        DiffFormatter(out).use { formatter ->
                            formatter.setRepository(repo)
                            formatter.scan(oldTree, newTree).map { entry ->
                                out.reset()
                                formatter.format(entry)
                                val patch = out.toString(Charsets.UTF_8.name())
                                val path = if (entry.newPath == "/dev/null") entry.oldPath else entry.newPath
                                GitDiffFile(
                                    path = path,
                                    changeType = entry.changeType.name,
                                    lines = parseUnifiedPatchLines(patch),
                                    rawPatch = patch
                                )
                            }
                        }
                    }
                }
            }.getOrDefault(emptyList())
        }

    suspend fun addOrUpdateRemote(repoDir: File, name: String, url: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val cleanUrl = TokenRedactor.stripCredentialsFromUrl(url)
                require(cleanUrl.startsWith("https://") || cleanUrl.startsWith("http://") || cleanUrl.startsWith("ssh://") || cleanUrl.startsWith("git@")) {
                    "Enter a valid remote URL."
                }
                openGit(repoDir).use { git ->
                    val existing = git.remoteList().call().any { it.name == name }
                    if (existing) {
                        git.remoteSetUrl().setRemoteName(name).setRemoteUri(URIish(cleanUrl)).call()
                    } else {
                        git.remoteAdd().setName(name).setUri(URIish(cleanUrl)).call()
                    }
                }
                Unit
            }.mapError()
        }

    suspend fun removeRemote(repoDir: File, name: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                openGit(repoDir).use { git ->
                    git.remoteRemove().setRemoteName(name).call()
                }
                Unit
            }.mapError()
        }

    suspend fun createTag(repoDir: File, tagName: String, message: String = ""): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                openGit(repoDir).use { git ->
                    git.tag().setName(tagName.trim()).setMessage(message).call()
                }
                Unit
            }.mapError()
        }

    suspend fun deleteTag(repoDir: File, tagName: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                openGit(repoDir).use { git ->
                    git.tagDelete().setTags(tagName.trim()).call()
                }
                Unit
            }.mapError()
        }

    private fun prepareHeadTreeParser(repo: Repository): CanonicalTreeParser? {
        val headId = repo.resolve("HEAD^{tree}") ?: return null
        return CanonicalTreeParser().apply {
            repo.newObjectReader().use { reader -> reset(reader, headId) }
        }
    }

    private fun parseUnifiedPatchLines(patch: String): List<GitDiffLine> {
        val lines = mutableListOf<GitDiffLine>()
        var oldLine = 0
        var newLine = 0
        val hunkRegex = Regex("""^@@ -(\d+)(?:,\d+)? \+(\d+)(?:,\d+)? @@.*""")

        for (raw in patch.lines()) {
            when {
                raw.startsWith("diff --git") || raw.startsWith("index ") ||
                    raw.startsWith("--- ") || raw.startsWith("+++ ") -> continue
                raw.startsWith("@@") -> {
                    val match = hunkRegex.matchEntire(raw)
                    if (match != null) {
                        oldLine = match.groupValues[1].toIntOrNull() ?: 1
                        newLine = match.groupValues[2].toIntOrNull() ?: 1
                    }
                    lines += GitDiffLine(DiffLineType.HUNK_HEADER, null, null, raw)
                }
                raw.startsWith("+") -> {
                    lines += GitDiffLine(DiffLineType.ADDED, null, newLine++, raw.drop(1))
                }
                raw.startsWith("-") -> {
                    lines += GitDiffLine(DiffLineType.DELETED, oldLine++, null, raw.drop(1))
                }
                raw.startsWith(" ") -> {
                    lines += GitDiffLine(DiffLineType.CONTEXT, oldLine++, newLine++, raw.drop(1))
                }
            }
        }
        return lines
    }

    private fun <T> Result<T>.mapError(): Result<T> {
        return recoverCatching { err ->
            val rawMsg = err.message ?: err.javaClass.simpleName
            val sanitized = TokenRedactor.redact(rawMsg)
            val friendly = when {
                err is TransportException && ("401" in sanitized || "not authorized" in sanitized.lowercase() || "authentication" in sanitized.lowercase()) ->
                    "Authentication failed. Verify your Git account token and permissions in Git Accounts & Credentials."
                else -> sanitized
            }
            throw IllegalStateException(friendly, err)
        }
    }
}
