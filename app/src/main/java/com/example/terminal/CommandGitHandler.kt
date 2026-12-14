package com.example.terminal

import com.example.git.JGitEngine
import com.example.security.EncryptedCredentialStore
import java.io.File

internal object CommandGitHandler {

    suspend fun handleGit(
        jgitEngine: JGitEngine,
        credentialStore: EncryptedCredentialStore,
        root: File,
        gitArgs: List<String>,
        authorName: String,
        authorEmail: String
    ): TerminalCommandOutput {
        val sub = gitArgs.firstOrNull() ?: return TerminalCommandOutput(
            stdout = "Supported git commands: init, status, add, commit -m \"...\", branch, log, fetch, pull, push, stash"
        )
        return when (sub) {
            "init" -> jgitEngine.init(root).fold(
                onSuccess = { TerminalCommandOutput(stdout = "Initialized empty Git repository in .git/", gitModified = true) },
                onFailure = { TerminalCommandOutput(stderr = it.message ?: "git init failed.") }
            )
            "status" -> {
                val st = jgitEngine.getStatus(root)
                if (!st.isGitRepo) {
                    TerminalCommandOutput(stderr = "fatal: not a git repository (run 'git init')")
                } else {
                    val out = buildString {
                        appendLine("On branch ${st.currentBranch}")
                        if (st.stagedFiles.isNotEmpty()) {
                            appendLine("Staged (${st.stagedFiles.size}):")
                            st.stagedFiles.forEach { appendLine("  + ${it.path} [${it.kind}]") }
                        }
                        if (st.unstagedFiles.isNotEmpty()) {
                            appendLine("Modified (${st.unstagedFiles.size}):")
                            st.unstagedFiles.forEach { appendLine("  M ${it.path}") }
                        }
                        if (st.untrackedFiles.isNotEmpty()) {
                            appendLine("Untracked (${st.untrackedFiles.size}):")
                            st.untrackedFiles.forEach { appendLine("  ? ${it.path}") }
                        }
                        if (st.totalChangesCount == 0) appendLine("nothing to commit, working tree clean")
                    }.trim()
                    TerminalCommandOutput(stdout = out)
                }
            }
            "add" -> {
                val target = gitArgs.getOrNull(1) ?: return TerminalCommandOutput(stderr = "Usage: git add <path|.>")
                val res = if (target == ".") jgitEngine.stageAll(root) else jgitEngine.stageFiles(root, listOf(target))
                res.fold(
                    onSuccess = { TerminalCommandOutput(stdout = "Staged '$target'.", gitModified = true) },
                    onFailure = { TerminalCommandOutput(stderr = it.message ?: "git add failed.") }
                )
            }
            "commit" -> {
                val mIndex = gitArgs.indexOf("-m")
                val msg = if (mIndex >= 0) gitArgs.getOrNull(mIndex + 1) else null
                if (msg.isNullOrBlank()) {
                    TerminalCommandOutput(stderr = "Usage: git commit -m \"Your message\"")
                } else {
                    jgitEngine.commit(root, msg, authorName, authorEmail).fold(
                        onSuccess = { c ->
                            TerminalCommandOutput(
                                stdout = "[${c.shortHash}] ${c.message.lines().firstOrNull().orEmpty()}",
                                gitModified = true
                            )
                        },
                        onFailure = { TerminalCommandOutput(stderr = it.message ?: "git commit failed.") }
                    )
                }
            }
            "branch" -> {
                val st = jgitEngine.getStatus(root)
                val lines = st.branches.filter { !it.isRemote }.joinToString("\n") {
                    if (it.isCurrent) "* ${it.name}" else "  ${it.name}"
                }
                TerminalCommandOutput(stdout = lines.ifBlank { "(no branches yet)" })
            }
            "log" -> {
                val commits = jgitEngine.getLog(root, 15)
                val out = commits.joinToString("\n") {
                    "${it.shortHash} - ${it.message.lines().firstOrNull().orEmpty()} (${it.authorName})"
                }
                TerminalCommandOutput(stdout = out.ifBlank { "No commits yet." })
            }
            "fetch" -> {
                val st = jgitEngine.getStatus(root)
                val account = st.remoteUrl?.let { credentialStore.resolveAccountForRemote(it) }
                val token = account?.let { credentialStore.getDecryptedToken(it.id) }
                val creds = jgitEngine.buildCredentialsProvider(account?.username, token)
                jgitEngine.fetch(root, st.currentRemote ?: "origin", creds).fold(
                    onSuccess = { summary ->
                        TerminalCommandOutput(
                            stdout = "Fetch complete. Updated refs: ${summary.updatedRefs.size}, incoming commits: ${summary.incomingCommits.size}.",
                            gitModified = true
                        )
                    },
                    onFailure = { TerminalCommandOutput(stderr = it.message ?: "git fetch failed.") }
                )
            }
            "pull" -> {
                val st = jgitEngine.getStatus(root)
                val account = st.remoteUrl?.let { credentialStore.resolveAccountForRemote(it) }
                val token = account?.let { credentialStore.getDecryptedToken(it.id) }
                val creds = jgitEngine.buildCredentialsProvider(account?.username, token)
                jgitEngine.pull(root, st.currentRemote ?: "origin", creds).fold(
                    onSuccess = { summary ->
                        if (summary.success) {
                            TerminalCommandOutput(stdout = summary.message, gitModified = true, filesModified = true)
                        } else {
                            TerminalCommandOutput(stderr = summary.message, gitModified = true, filesModified = true)
                        }
                    },
                    onFailure = { TerminalCommandOutput(stderr = it.message ?: "git pull failed.") }
                )
            }
            "push" -> {
                val st = jgitEngine.getStatus(root)
                val account = st.remoteUrl?.let { credentialStore.resolveAccountForRemote(it) }
                val token = account?.let { credentialStore.getDecryptedToken(it.id) }
                val creds = jgitEngine.buildCredentialsProvider(account?.username, token)
                jgitEngine.push(root, st.currentRemote ?: "origin", creds).fold(
                    onSuccess = { msg -> TerminalCommandOutput(stdout = msg, gitModified = true) },
                    onFailure = { TerminalCommandOutput(stderr = it.message ?: "git push failed.") }
                )
            }
            "stash" -> {
                val action = gitArgs.getOrNull(1)
                if (action == "pop") {
                    jgitEngine.stashPop(root).fold(
                        onSuccess = { TerminalCommandOutput(stdout = "Applied and dropped top stash.", gitModified = true, filesModified = true) },
                        onFailure = { TerminalCommandOutput(stderr = it.message ?: "git stash pop failed.") }
                    )
                } else {
                    jgitEngine.stashSave(root).fold(
                        onSuccess = { TerminalCommandOutput(stdout = "Saved working changes to stash.", gitModified = true, filesModified = true) },
                        onFailure = { TerminalCommandOutput(stderr = it.message ?: "git stash failed.") }
                    )
                }
            }
            else -> TerminalCommandOutput(stderr = "git '$sub' is available via the Source Control UI or not yet supported in terminal.")
        }
    }
}
