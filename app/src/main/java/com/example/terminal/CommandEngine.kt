package com.example.terminal

import com.example.core.common.TokenRedactor
import com.example.git.JGitEngine
import com.example.security.EncryptedCredentialStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class TerminalCommandOutput(
    val stdout: String = "",
    val stderr: String = "",
    val clearScreen: Boolean = false,
    val newWorkingDir: File? = null,
    val gitModified: Boolean = false
)

interface TerminalRuntime {
    val runtimeName: String
    suspend fun execute(
        commandLine: String,
        projectRoot: File,
        currentDir: File,
        gitAuthorName: String,
        gitAuthorEmail: String
    ): TerminalCommandOutput
}

class NativeCommandEngine(
    private val jgitEngine: JGitEngine,
    private val credentialStore: EncryptedCredentialStore
) : TerminalRuntime {

    override val runtimeName: String = "JCode Native Shell"

    override suspend fun execute(
        commandLine: String,
        projectRoot: File,
        currentDir: File,
        gitAuthorName: String,
        gitAuthorEmail: String
    ): TerminalCommandOutput = withContext(Dispatchers.IO) {
        val trimmed = commandLine.trim()
        if (trimmed.isEmpty()) return@withContext TerminalCommandOutput()

        val secrets = credentialStore.getAllActiveSecretsForRedaction()
        val args = tokenizeArgs(trimmed)
        if (args.isEmpty()) return@withContext TerminalCommandOutput()

        val rawOutput = when (val cmd = args.first()) {
            "clear", "cls" -> TerminalCommandOutput(clearScreen = true)
            "help" -> TerminalCommandOutput(
                stdout = """
                    JCode Lightweight Command Engine (Not a full Linux shell)
                    Built-in file commands:
                      pwd, ls [path], cd <dir>, cat <file>, mkdir <dir>,
                      touch <file>, rm <target>, echo <text>, date, env, clear
                    Native JGit commands:
                      git init | git status | git branch | git log
                      git add <path|.> | git commit -m "<msg>"
                      git fetch | git pull | git push | git stash
                    For full POSIX utilities, inspect Settings -> Optional Linux Runtime.
                """.trimIndent()
            )
            "pwd" -> {
                val rel = currentDir.canonicalFile.relativeToOrNull(projectRoot.canonicalFile)?.invariantSeparatorsPath
                TerminalCommandOutput(stdout = if (rel.isNullOrEmpty()) "/" else "/$rel")
            }
            "date" -> TerminalCommandOutput(
                stdout = SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(Date())
            )
            "whoami" -> TerminalCommandOutput(stdout = gitAuthorName.ifBlank { "jcode" })
            "env" -> TerminalCommandOutput(
                stdout = "SHELL=$runtimeName\nHOME=/\nGIT_AUTHOR_NAME=$gitAuthorName\nGIT_AUTHOR_EMAIL=$gitAuthorEmail"
            )
            "echo" -> TerminalCommandOutput(stdout = args.drop(1).joinToString(" "))
            "ls" -> handleLs(projectRoot, currentDir, args.getOrNull(1))
            "cd" -> handleCd(projectRoot, currentDir, args.getOrNull(1))
            "cat" -> handleCat(projectRoot, currentDir, args.getOrNull(1))
            "mkdir" -> handleMkdir(projectRoot, currentDir, args.getOrNull(1))
            "touch" -> handleTouch(projectRoot, currentDir, args.getOrNull(1))
            "rm" -> handleRm(projectRoot, currentDir, args.getOrNull(1))
            "git" -> handleGit(projectRoot, args.drop(1), gitAuthorName, gitAuthorEmail)
            "python", "python3", "node", "npm", "gcc", "clang", "bash", "sh", "apt", "pkg" ->
                TerminalCommandOutput(
                    stderr = "'$cmd' is not bundled in JCode's lightweight APK. Install or connect an optional Linux runtime in Settings -> Linux Runtime."
                )
            else -> TerminalCommandOutput(
                stderr = "Command not found: $cmd. Type 'help' for supported built-in commands."
            )
        }

        rawOutput.copy(
            stdout = TokenRedactor.redact(rawOutput.stdout, secrets),
            stderr = TokenRedactor.redact(rawOutput.stderr, secrets)
        )
    }

    private fun handleLs(root: File, cwd: File, targetArg: String?): TerminalCommandOutput {
        val dir = resolveInsideWorkspace(root, cwd, targetArg ?: ".")
            ?: return TerminalCommandOutput(stderr = "ls: access denied outside workspace.")
        if (!dir.exists()) return TerminalCommandOutput(stderr = "ls: path does not exist.")
        if (!dir.isDirectory) return TerminalCommandOutput(stdout = dir.name)
        val entries = dir.listFiles()
            ?.sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase() })
            ?.joinToString("\n") { f ->
                if (f.isDirectory) "${f.name}/" else "${f.name}  (${f.length()} B)"
            }.orEmpty()
        return TerminalCommandOutput(stdout = if (entries.isBlank()) "(empty)" else entries)
    }

    private fun handleCd(root: File, cwd: File, targetArg: String?): TerminalCommandOutput {
        val target = resolveInsideWorkspace(root, cwd, targetArg ?: "/")
            ?: return TerminalCommandOutput(stderr = "cd: cannot navigate outside project root.")
        if (!target.exists() || !target.isDirectory) {
            return TerminalCommandOutput(stderr = "cd: no such directory: ${targetArg.orEmpty()}")
        }
        return TerminalCommandOutput(newWorkingDir = target)
    }

    private fun handleCat(root: File, cwd: File, targetArg: String?): TerminalCommandOutput {
        val arg = targetArg ?: return TerminalCommandOutput(stderr = "cat: missing file operand.")
        val file = resolveInsideWorkspace(root, cwd, arg)
            ?: return TerminalCommandOutput(stderr = "cat: access denied outside workspace.")
        if (!file.exists() || !file.isFile) return TerminalCommandOutput(stderr = "cat: '$arg': No such file.")
        if (file.length() > 512 * 1024) {
            return TerminalCommandOutput(stderr = "cat: file larger than 512 KB; open in Editor instead.")
        }
        return TerminalCommandOutput(stdout = file.readText(Charsets.UTF_8))
    }

    private fun handleMkdir(root: File, cwd: File, targetArg: String?): TerminalCommandOutput {
        val arg = targetArg ?: return TerminalCommandOutput(stderr = "mkdir: missing operand.")
        val dir = resolveInsideWorkspace(root, cwd, arg)
            ?: return TerminalCommandOutput(stderr = "mkdir: access denied outside workspace.")
        if (dir.exists()) return TerminalCommandOutput(stderr = "mkdir: '$arg' already exists.")
        return if (dir.mkdirs()) {
            TerminalCommandOutput(stdout = "Created directory '$arg'.")
        } else {
            TerminalCommandOutput(stderr = "mkdir: failed to create '$arg'.")
        }
    }

    private fun handleTouch(root: File, cwd: File, targetArg: String?): TerminalCommandOutput {
        val arg = targetArg ?: return TerminalCommandOutput(stderr = "touch: missing file operand.")
        val file = resolveInsideWorkspace(root, cwd, arg)
            ?: return TerminalCommandOutput(stderr = "touch: access denied outside workspace.")
        file.parentFile?.mkdirs()
        return if (file.exists() || file.createNewFile()) {
            file.setLastModified(System.currentTimeMillis())
            TerminalCommandOutput(stdout = "Updated '${file.name}'.")
        } else {
            TerminalCommandOutput(stderr = "touch: failed to create '$arg'.")
        }
    }

    private fun handleRm(root: File, cwd: File, targetArg: String?): TerminalCommandOutput {
        val arg = targetArg ?: return TerminalCommandOutput(stderr = "rm: missing operand.")
        val target = resolveInsideWorkspace(root, cwd, arg)
            ?: return TerminalCommandOutput(stderr = "rm: access denied outside workspace.")
        if (target.canonicalFile == root.canonicalFile) {
            return TerminalCommandOutput(stderr = "rm: refusing to remove workspace root.")
        }
        if (!target.exists()) return TerminalCommandOutput(stderr = "rm: '$arg' does not exist.")
        return if (target.deleteRecursively()) {
            TerminalCommandOutput(stdout = "Removed '$arg'.")
        } else {
            TerminalCommandOutput(stderr = "rm: failed to remove '$arg'.")
        }
    }

    private suspend fun handleGit(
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
                            TerminalCommandOutput(stdout = summary.message, gitModified = true)
                        } else {
                            TerminalCommandOutput(stderr = summary.message, gitModified = true)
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
                        onSuccess = { TerminalCommandOutput(stdout = "Applied and dropped top stash.", gitModified = true) },
                        onFailure = { TerminalCommandOutput(stderr = it.message ?: "git stash pop failed.") }
                    )
                } else {
                    jgitEngine.stashSave(root).fold(
                        onSuccess = { TerminalCommandOutput(stdout = "Saved working changes to stash.", gitModified = true) },
                        onFailure = { TerminalCommandOutput(stderr = it.message ?: "git stash failed.") }
                    )
                }
            }
            else -> TerminalCommandOutput(stderr = "git '$sub' is available via the Source Control UI or not yet supported in terminal.")
        }
    }

    private fun resolveInsideWorkspace(root: File, cwd: File, arg: String): File? {
        val rootCan = root.canonicalFile
        val base = if (arg.startsWith("/")) File(rootCan, arg.removePrefix("/")) else File(cwd, arg)
        val resolved = base.canonicalFile
        val rootPath = rootCan.canonicalPath
        val resolvedPath = resolved.canonicalPath
        return if (resolvedPath == rootPath || resolvedPath.startsWith(rootPath + File.separator)) {
            resolved
        } else {
            null
        }
    }

    private fun tokenizeArgs(line: String): List<String> {
        val out = mutableListOf<String>()
        val current = StringBuilder()
        var quote: Char? = null
        for (ch in line) {
            when {
                quote != null && ch == quote -> quote = null
                quote == null && (ch == '"' || ch == '\'') -> quote = ch
                quote == null && ch.isWhitespace() -> {
                    if (current.isNotEmpty()) {
                        out += current.toString()
                        current.clear()
                    }
                }
                else -> current.append(ch)
            }
        }
        if (current.isNotEmpty()) out += current.toString()
        return out
    }
}
