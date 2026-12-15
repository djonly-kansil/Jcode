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
        authorEmail: String,
        cwd: File = root
    ): TerminalCommandOutput {
        val sub = gitArgs.firstOrNull() ?: return TerminalCommandOutput(
            stdout = buildString {
                appendLine("usage: git <command> [<args>]")
                appendLine("Supported commands:")
                appendLine("  init, clone, status, add, commit, branch, checkout, switch")
                appendLine("  diff, show, log, remote, tag, fetch, pull, push, stash, config, rev-parse")
            }.trim()
        )
        return when (sub) {
            "--version", "-v", "version" -> TerminalCommandOutput(stdout = "git version 2.46.0 (JCode JGit Android/Bionic)")
            "init" -> {
                val targetArg = gitArgs.drop(1).firstOrNull { !it.startsWith("-") }
                val targetDir = if (targetArg != null) File(cwd, targetArg).canonicalFile else cwd
                jgitEngine.init(targetDir).fold(
                    onSuccess = {
                        TerminalCommandOutput(
                            stdout = "Initialized empty Git repository in ${File(targetDir, ".git").absolutePath}/",
                            gitModified = true,
                            filesModified = true
                        )
                    },
                    onFailure = { TerminalCommandOutput(stderr = it.message ?: "git init failed.", exitCode = 1) }
                )
            }
            "clone" -> {
                val positional = gitArgs.drop(1).filter { !it.startsWith("-") }
                val url = positional.firstOrNull()
                    ?: return TerminalCommandOutput(stderr = "usage: git clone <repository> [<directory>]", exitCode = 129)
                val folderName = positional.getOrNull(1)
                    ?: url.substringAfterLast('/').removeSuffix(".git").ifBlank { "cloned-repo" }
                val targetDir = File(cwd, folderName).canonicalFile
                val isLocal = url.startsWith("file://") || File(url).exists()
                val account = credentialStore.resolveAccountForRemote(url)
                val token = account?.let { credentialStore.getDecryptedToken(it.id) }
                val creds = jgitEngine.buildCredentialsProvider(account?.username, token)
                jgitEngine.cloneRepository(
                    remoteUrl = url,
                    targetDir = targetDir,
                    credentialsProvider = creds,
                    onProgress = {},
                    isCancelled = { false },
                    allowLocalFileUrl = isLocal
                ).fold(
                    onSuccess = { clonedDir ->
                        val verified = jgitEngine.verifyClonedRepository(clonedDir)
                        if (verified.isFailure) {
                            TerminalCommandOutput(
                                stderr = "fatal: ${verified.exceptionOrNull()?.message ?: "cloned repository verification failed."}",
                                exitCode = 128
                            )
                        } else {
                            TerminalCommandOutput(
                                stdout = "Cloning into '$folderName'... done.",
                                gitModified = true,
                                filesModified = true
                            )
                        }
                    },
                    onFailure = { TerminalCommandOutput(stderr = "fatal: ${it.message ?: "git clone failed."}", exitCode = 128) }
                )
            }
            "status" -> {
                val shortMode = gitArgs.contains("-s") || gitArgs.contains("--short")
                val st = jgitEngine.getStatus(root)
                if (!st.isGitRepo) {
                    TerminalCommandOutput(stderr = "fatal: not a git repository (or any of the parent directories): .git", exitCode = 128)
                } else if (shortMode) {
                    val out = buildString {
                        st.stagedFiles.forEach { appendLine("${it.kind.name.first()}  ${it.path}") }
                        st.unstagedFiles.forEach { appendLine(" M ${it.path}") }
                        st.untrackedFiles.forEach { appendLine("?? ${it.path}") }
                        st.conflictedFiles.forEach { appendLine("UU ${it.path}") }
                    }.trimEnd()
                    TerminalCommandOutput(stdout = out)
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
                val targets = gitArgs.drop(1)
                if (targets.isEmpty()) return TerminalCommandOutput(stderr = "Usage: git add <path|.|-A>", exitCode = 1)
                val res = if (targets.contains(".") || targets.contains("-A") || targets.contains("--all")) {
                    jgitEngine.stageAll(root)
                } else {
                    val relPaths = targets.filterNot { it.startsWith("-") }.map { arg ->
                        val f = File(cwd, arg).canonicalFile
                        f.relativeToOrNull(root.canonicalFile)?.invariantSeparatorsPath ?: arg
                    }
                    jgitEngine.stageFiles(root, relPaths)
                }
                res.fold(
                    onSuccess = { TerminalCommandOutput(stdout = "Staged ${targets.joinToString(" ")}.", gitModified = true) },
                    onFailure = { TerminalCommandOutput(stderr = it.message ?: "git add failed.", exitCode = 1) }
                )
            }
            "commit" -> {
                val stageAllModified = gitArgs.contains("-a") || gitArgs.contains("-am") || gitArgs.contains("-ma")
                val mIndex = gitArgs.indexOfFirst { it == "-m" || it == "-am" || it == "-ma" }
                val msg = if (mIndex >= 0) gitArgs.getOrNull(mIndex + 1) else null
                if (msg.isNullOrBlank()) {
                    TerminalCommandOutput(stderr = "Usage: git commit -m \"Your message\"", exitCode = 1)
                } else {
                    if (stageAllModified) {
                        jgitEngine.stageAll(root)
                    }
                    jgitEngine.commit(root, msg, authorName, authorEmail).fold(
                        onSuccess = { c ->
                            TerminalCommandOutput(
                                stdout = "[${c.shortHash}] ${c.message.lines().firstOrNull().orEmpty()}",
                                gitModified = true
                            )
                        },
                        onFailure = { TerminalCommandOutput(stderr = it.message ?: "git commit failed.", exitCode = 1) }
                    )
                }
            }
            "branch" -> {
                val opts = gitArgs.drop(1)
                when {
                    opts.isEmpty() || opts == listOf("-a") || opts == listOf("--all") -> {
                        val showAll = opts.isNotEmpty()
                        val st = jgitEngine.getStatus(root)
                        if (!st.isGitRepo) {
                            TerminalCommandOutput(stderr = "fatal: not a git repository", exitCode = 128)
                        } else {
                            val lines = st.branches
                                .filter { showAll || !it.isRemote }
                                .joinToString("\n") {
                                    when {
                                        it.isCurrent -> "* ${it.name}"
                                        it.isRemote -> "  remotes/${it.name}"
                                        else -> "  ${it.name}"
                                    }
                                }
                            TerminalCommandOutput(stdout = lines.ifBlank { "(no branches yet)" })
                        }
                    }
                    opts.first() == "-d" || opts.first() == "-D" -> {
                        val target = opts.getOrNull(1)
                            ?: return TerminalCommandOutput(stderr = "usage: git branch -d <branch>", exitCode = 1)
                        jgitEngine.deleteBranch(root, target, force = opts.first() == "-D").fold(
                            onSuccess = { TerminalCommandOutput(stdout = "Deleted branch $target.", gitModified = true) },
                            onFailure = { TerminalCommandOutput(stderr = it.message ?: "git branch delete failed.", exitCode = 1) }
                        )
                    }
                    opts.first() == "-m" && opts.size >= 3 -> {
                        jgitEngine.renameBranch(root, opts[1], opts[2]).fold(
                            onSuccess = { TerminalCommandOutput(stdout = "Renamed branch '${opts[1]}' to '${opts[2]}'.", gitModified = true) },
                            onFailure = { TerminalCommandOutput(stderr = it.message ?: "git branch rename failed.", exitCode = 1) }
                        )
                    }
                    else -> {
                        val newBranch = opts.first { !it.startsWith("-") }
                        jgitEngine.createBranch(root, newBranch, checkout = false).fold(
                            onSuccess = { TerminalCommandOutput(stdout = "Created branch '$newBranch'.", gitModified = true) },
                            onFailure = { TerminalCommandOutput(stderr = it.message ?: "git branch failed.", exitCode = 1) }
                        )
                    }
                }
            }
            "checkout", "switch" -> {
                val opts = gitArgs.drop(1)
                val createNew = opts.contains("-b") || opts.contains("-c")
                val target = opts.firstOrNull { !it.startsWith("-") }
                    ?: return TerminalCommandOutput(stderr = "usage: git $sub [-b|-c] <branch>", exitCode = 1)
                val res = if (createNew) {
                    jgitEngine.createBranch(root, target, checkout = true)
                } else {
                    jgitEngine.checkoutBranch(root, target)
                }
                res.fold(
                    onSuccess = {
                        TerminalCommandOutput(
                            stdout = "Switched to ${if (createNew) "a new " else ""}branch '$target'",
                            gitModified = true,
                            filesModified = true
                        )
                    },
                    onFailure = { TerminalCommandOutput(stderr = it.message ?: "git $sub failed.", exitCode = 1) }
                )
            }
            "diff" -> {
                val staged = gitArgs.contains("--staged") || gitArgs.contains("--cached")
                val pathFilter = gitArgs.drop(1).firstOrNull { !it.startsWith("-") }
                val diffs = jgitEngine.getWorkingTreeDiff(root, pathFilter = pathFilter, stagedOnly = staged)
                val text = diffs.joinToString("\n") { it.rawPatch }.trim()
                TerminalCommandOutput(stdout = text)
            }
            "show" -> {
                val hashArg = gitArgs.drop(1).firstOrNull { !it.startsWith("-") }
                val commits = jgitEngine.getLog(root, 20)
                val commit = if (hashArg == null || hashArg == "HEAD") {
                    commits.firstOrNull()
                } else {
                    commits.firstOrNull { it.hash.startsWith(hashArg) || it.shortHash == hashArg }
                }
                if (commit == null) {
                    TerminalCommandOutput(stderr = "fatal: bad object ${hashArg ?: "HEAD"}", exitCode = 128)
                } else {
                    val diffs = jgitEngine.getCommitDiff(root, commit.hash)
                    val out = buildString {
                        appendLine("commit ${commit.hash}")
                        appendLine("Author: ${commit.authorName} <${commit.authorEmail}>")
                        appendLine()
                        appendLine("    ${commit.message}")
                        if (diffs.isNotEmpty()) {
                            appendLine()
                            diffs.forEach { appendLine(it.rawPatch.trimEnd()) }
                        }
                    }.trim()
                    TerminalCommandOutput(stdout = out)
                }
            }
            "log" -> {
                val oneline = gitArgs.contains("--oneline")
                val nIdx = gitArgs.indexOf("-n")
                val count = if (nIdx >= 0) gitArgs.getOrNull(nIdx + 1)?.toIntOrNull()?.coerceIn(1, 100) ?: 15 else 15
                val commits = jgitEngine.getLog(root, count)
                val out = commits.joinToString("\n") { c ->
                    if (oneline) "${c.shortHash} ${c.message.lines().firstOrNull().orEmpty()}"
                    else "${c.shortHash} - ${c.message.lines().firstOrNull().orEmpty()} (${c.authorName})"
                }
                TerminalCommandOutput(stdout = out.ifBlank { "No commits yet." })
            }
            "remote" -> {
                val opts = gitArgs.drop(1)
                when (opts.firstOrNull()) {
                    null, "-v" -> {
                        val st = jgitEngine.getStatus(root)
                        if (!st.isGitRepo) {
                            TerminalCommandOutput(stderr = "fatal: not a git repository", exitCode = 128)
                        } else if (opts.contains("-v")) {
                            val out = st.remotes.joinToString("\n") { r ->
                                "${r.name}\t${r.fetchUrl} (fetch)\n${r.name}\t${r.pushUrl} (push)"
                            }
                            TerminalCommandOutput(stdout = out)
                        } else {
                            TerminalCommandOutput(stdout = st.remotes.joinToString("\n") { it.name })
                        }
                    }
                    "add", "set-url" -> {
                        val name = opts.getOrNull(1)
                        val url = opts.getOrNull(2)
                        if (name.isNullOrBlank() || url.isNullOrBlank()) {
                            TerminalCommandOutput(stderr = "usage: git remote ${opts.first()} <name> <url>", exitCode = 1)
                        } else {
                            jgitEngine.addOrUpdateRemote(root, name, url).fold(
                                onSuccess = { TerminalCommandOutput(stdout = "Remote '$name' set to $url", gitModified = true) },
                                onFailure = { TerminalCommandOutput(stderr = it.message ?: "git remote failed.", exitCode = 1) }
                            )
                        }
                    }
                    "remove", "rm" -> {
                        val name = opts.getOrNull(1)
                            ?: return TerminalCommandOutput(stderr = "usage: git remote remove <name>", exitCode = 1)
                        jgitEngine.removeRemote(root, name).fold(
                            onSuccess = { TerminalCommandOutput(stdout = "Removed remote '$name'.", gitModified = true) },
                            onFailure = { TerminalCommandOutput(stderr = it.message ?: "git remote remove failed.", exitCode = 1) }
                        )
                    }
                    else -> TerminalCommandOutput(stderr = "unknown git remote subcommand '${opts.first()}'", exitCode = 1)
                }
            }
            "tag" -> {
                val opts = gitArgs.drop(1)
                when {
                    opts.isEmpty() -> {
                        val st = jgitEngine.getStatus(root)
                        TerminalCommandOutput(stdout = st.tags.joinToString("\n") { it.name })
                    }
                    opts.first() == "-d" -> {
                        val name = opts.getOrNull(1) ?: return TerminalCommandOutput(stderr = "usage: git tag -d <tag>", exitCode = 1)
                        jgitEngine.deleteTag(root, name).fold(
                            onSuccess = { TerminalCommandOutput(stdout = "Deleted tag '$name'", gitModified = true) },
                            onFailure = { TerminalCommandOutput(stderr = it.message ?: "git tag delete failed.", exitCode = 1) }
                        )
                    }
                    else -> {
                        val name = opts.first { !it.startsWith("-") }
                        val mIdx = opts.indexOf("-m")
                        val msg = if (mIdx >= 0) opts.getOrNull(mIdx + 1).orEmpty() else ""
                        jgitEngine.createTag(root, name, msg).fold(
                            onSuccess = { TerminalCommandOutput(stdout = "Created tag '$name'", gitModified = true) },
                            onFailure = { TerminalCommandOutput(stderr = it.message ?: "git tag failed.", exitCode = 1) }
                        )
                    }
                }
            }
            "config" -> {
                val opts = gitArgs.drop(1).filter { it != "--global" && it != "--local" }
                when {
                    opts.contains("--list") || opts.contains("-l") -> {
                        TerminalCommandOutput(stdout = "user.name=$authorName\nuser.email=$authorEmail\ncore.autocrlf=input\ninit.defaultbranch=main")
                    }
                    opts.firstOrNull() == "user.name" && opts.size == 1 -> TerminalCommandOutput(stdout = authorName)
                    opts.firstOrNull() == "user.email" && opts.size == 1 -> TerminalCommandOutput(stdout = authorEmail)
                    opts.size >= 2 -> TerminalCommandOutput(stdout = "${opts[0]}=${opts[1]}")
                    else -> TerminalCommandOutput(stderr = "usage: git config [--list] [<key> [<value>]]", exitCode = 1)
                }
            }
            "rev-parse" -> {
                val st = jgitEngine.getStatus(root)
                if (!st.isGitRepo) {
                    TerminalCommandOutput(stderr = "fatal: not a git repository", exitCode = 128)
                } else {
                    val arg = gitArgs.drop(1).firstOrNull()
                    when (arg) {
                        "--show-toplevel" -> TerminalCommandOutput(stdout = root.canonicalPath)
                        "--abbrev-ref" -> TerminalCommandOutput(stdout = st.currentBranch)
                        else -> TerminalCommandOutput(stdout = jgitEngine.getLog(root, 1).firstOrNull()?.hash ?: st.currentBranch)
                    }
                }
            }
            "fetch" -> {
                val st = jgitEngine.getStatus(root)
                val remote = gitArgs.drop(1).firstOrNull { !it.startsWith("-") } ?: st.currentRemote ?: "origin"
                val account = st.remoteUrl?.let { credentialStore.resolveAccountForRemote(it) }
                val token = account?.let { credentialStore.getDecryptedToken(it.id) }
                val creds = jgitEngine.buildCredentialsProvider(account?.username, token)
                jgitEngine.fetch(root, remote, creds).fold(
                    onSuccess = { summary ->
                        TerminalCommandOutput(
                            stdout = "Fetch complete. Updated refs: ${summary.updatedRefs.size}, incoming commits: ${summary.incomingCommits.size}.",
                            gitModified = true
                        )
                    },
                    onFailure = { TerminalCommandOutput(stderr = it.message ?: "git fetch failed.", exitCode = 1) }
                )
            }
            "pull" -> {
                val st = jgitEngine.getStatus(root)
                val remote = gitArgs.drop(1).firstOrNull { !it.startsWith("-") } ?: st.currentRemote ?: "origin"
                val account = st.remoteUrl?.let { credentialStore.resolveAccountForRemote(it) }
                val token = account?.let { credentialStore.getDecryptedToken(it.id) }
                val creds = jgitEngine.buildCredentialsProvider(account?.username, token)
                jgitEngine.pull(root, remote, creds).fold(
                    onSuccess = { summary ->
                        if (summary.success) {
                            TerminalCommandOutput(stdout = summary.message, gitModified = true, filesModified = true)
                        } else {
                            TerminalCommandOutput(stderr = summary.message, gitModified = true, filesModified = true, exitCode = 1)
                        }
                    },
                    onFailure = { TerminalCommandOutput(stderr = it.message ?: "git pull failed.", exitCode = 1) }
                )
            }
            "push" -> {
                val st = jgitEngine.getStatus(root)
                val remote = gitArgs.drop(1).firstOrNull { !it.startsWith("-") } ?: st.currentRemote ?: "origin"
                val account = st.remoteUrl?.let { credentialStore.resolveAccountForRemote(it) }
                val token = account?.let { credentialStore.getDecryptedToken(it.id) }
                val creds = jgitEngine.buildCredentialsProvider(account?.username, token)
                jgitEngine.push(root, remote, creds).fold(
                    onSuccess = { msg -> TerminalCommandOutput(stdout = msg, gitModified = true) },
                    onFailure = { TerminalCommandOutput(stderr = it.message ?: "git push failed.", exitCode = 1) }
                )
            }
            "stash" -> {
                val action = gitArgs.getOrNull(1)
                when (action) {
                    "pop" -> jgitEngine.stashPop(root).fold(
                        onSuccess = { TerminalCommandOutput(stdout = "Applied and dropped top stash.", gitModified = true, filesModified = true) },
                        onFailure = { TerminalCommandOutput(stderr = it.message ?: "git stash pop failed.", exitCode = 1) }
                    )
                    "list" -> {
                        val st = jgitEngine.getStatus(root)
                        TerminalCommandOutput(stdout = st.stashEntries.joinToString("\n"))
                    }
                    else -> jgitEngine.stashSave(root).fold(
                        onSuccess = { TerminalCommandOutput(stdout = "Saved working changes to stash.", gitModified = true, filesModified = true) },
                        onFailure = { TerminalCommandOutput(stderr = it.message ?: "git stash failed.", exitCode = 1) }
                    )
                }
            }
            else -> TerminalCommandOutput(
                stderr = "git: '$sub' is not a supported git subcommand here. Try: init, clone, status, add, commit, branch, checkout, switch, diff, show, log, remote, tag, fetch, pull, push, stash.",
                exitCode = 1
            )
        }
    }
}
