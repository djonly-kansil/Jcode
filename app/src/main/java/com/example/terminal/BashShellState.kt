package com.example.terminal

import com.example.modules.pkg.TermuxPackageManager
import kotlinx.coroutines.Job
import java.io.BufferedWriter
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random

data class BashFunctionDef(
    val name: String,
    val bodySource: String
)

enum class BashJobStatus {
    RUNNING,
    DONE,
    KILLED
}

data class BashJobRecord(
    val jobId: Int,
    val pid: Int,
    val command: String,
    @Volatile var status: BashJobStatus = BashJobStatus.RUNNING,
    @Volatile var exitCode: Int = 0,
    @Volatile var outputSummary: String = "",
    var job: Job? = null
)

data class TabCompletionResult(
    val updatedText: String,
    val matches: List<String> = emptyList()
)

/**
 * Holds persistent per-terminal Bash session state: current/previous working directory,
 * environment variables, local shell variables, aliases, functions, exit status $?,
 * persistent .bash_history, and active foreground/background processes for signal handling.
 */
class BashShellState(
    val homeDir: File,
    val prefixDir: File,
    val initialCwdPath: String,
    val scopeMode: TerminalScopeMode,
    gitAuthorName: String = "jcode",
    gitAuthorEmail: String = "developer@jcode.local",
    private val pkgManager: TermuxPackageManager? = null,
    private val nativeLibraryDir: File? = null
) {
    private val prefixBinDir: File = File(prefixDir, "bin")
    private val tmpDir: File = File(prefixDir, "tmp")

    @Volatile
    var cwdPath: String = initialCwdPath

    @Volatile
    var oldPwdPath: String = initialCwdPath

    @Volatile
    var lastExitCode: Int = 0

    @Volatile
    var startupLoaded: Boolean = false

    val env: LinkedHashMap<String, String> = linkedMapOf()
    val shellVars: LinkedHashMap<String, String> = linkedMapOf()
    val aliases: LinkedHashMap<String, String> = linkedMapOf()
    val functions: LinkedHashMap<String, BashFunctionDef> = linkedMapOf()
    val history: MutableList<String> = mutableListOf()
    val positionalArgs: MutableList<String> = mutableListOf()

    val backgroundJobs = ConcurrentHashMap<Int, BashJobRecord>()
    val activeProcesses = CopyOnWriteArrayList<Process>()
    val interruptRequested = AtomicBoolean(false)

    @Volatile
    var activeExecutionJob: Job? = null

    @Volatile
    var activeProcessStdin: BufferedWriter? = null

    private val nextJobId = AtomicInteger(1)
    private val nextPid = AtomicInteger(2100)
    val shellPid: Int = 2001

    init {
        homeDir.mkdirs()
        prefixDir.mkdirs()
        prefixBinDir.mkdirs()
        tmpDir.mkdirs()

        val homePath = TermuxEnvironmentInitializer.canonicalTermuxAppPath(homeDir.absolutePath)
        val prefixPath = TermuxEnvironmentInitializer.canonicalTermuxAppPath(prefixDir.absolutePath)
        val localBinPath = File(homeDir, ".local/bin").absolutePath
        val prefixAppletsPath = File(prefixBinDir, "applets").absolutePath
        val nativeLibPath = nativeLibraryDir?.takeIf { it.isDirectory }?.absolutePath
        val user = sanitizeUser(gitAuthorName)

        val basePathDirs = mutableListOf(
            prefixBinDir.absolutePath,
            prefixAppletsPath,
            localBinPath
        )
        if (!nativeLibPath.isNullOrBlank()) {
            basePathDirs += nativeLibPath
        }
        basePathDirs += "/system/bin"
        basePathDirs += "/system/xbin"
        if (isAndroidDeviceRuntime()) {
            System.getenv("PATH")
                ?.split(':')
                ?.map { it.trim() }
                ?.filter { it.isNotBlank() && it !in basePathDirs && File(it).isDirectory }
                ?.let { basePathDirs.addAll(it) }
        }

        val ldLibraryPaths = buildList {
            add(File(prefixDir, "lib").absolutePath)
            if (!nativeLibPath.isNullOrBlank()) add(nativeLibPath)
        }.distinct().joinToString(":")

        val bashExe = "${prefixBinDir.absolutePath}/bash"
        env["HOME"] = homePath
        env["PREFIX"] = prefixPath
        env["PATH"] = basePathDirs.distinct().joinToString(":")
        env["TMPDIR"] = tmpDir.absolutePath
        env["SHELL"] = bashExe
        env["BASH"] = bashExe
        env["BASH_VERSION"] = "5.2.37(1)-release"
        env["JCODE_PACKAGE_ID"] = TermuxEnvironmentInitializer.JCODE_APP_PACKAGE_ID
        env["TERM"] = "xterm-256color"
        env["LANG"] = "en_US.UTF-8"
        env["PWD"] = initialCwdPath
        env["OLDPWD"] = initialCwdPath
        env["LD_LIBRARY_PATH"] = ldLibraryPaths
        env["USER"] = user
        env["LOGNAME"] = user
        env["HOSTTYPE"] = pkgManager?.deviceArch ?: "aarch64"
        env["OSTYPE"] = "linux-android"
        env["TERMUX_VERSION"] = "0.118.1-jcode"
        env["GIT_AUTHOR_NAME"] = gitAuthorName.ifBlank { "JCode Developer" }
        env["GIT_AUTHOR_EMAIL"] = gitAuthorEmail.ifBlank { "developer@jcode.local" }
        env["PS1"] = "\\[\\e[32m\\]\\w\\[\\e[0m\\] \\$ "

        loadPersistentHistory()
    }

    @Synchronized
    fun updateCwd(newPath: String) {
        if (newPath != cwdPath) {
            oldPwdPath = cwdPath
            cwdPath = newPath
        }
        env["PWD"] = cwdPath
        env["OLDPWD"] = oldPwdPath
    }

    @Synchronized
    fun setVariable(name: String, value: String, export: Boolean = false) {
        if (export || name in env) {
            env[name] = value
            shellVars.remove(name)
        } else {
            shellVars[name] = value
        }
    }

    @Synchronized
    fun exportVariable(name: String, value: String? = null) {
        if (value != null) {
            env[name] = value
            shellVars.remove(name)
        } else {
            val existing = env[name] ?: shellVars.remove(name) ?: ""
            env[name] = existing
        }
    }

    @Synchronized
    fun unsetVariable(name: String) {
        env.remove(name)
        shellVars.remove(name)
    }

    @Synchronized
    fun resolveVariable(name: String): String? {
        return when (name) {
            "?" -> lastExitCode.toString()
            "$" -> shellPid.toString()
            "#" -> positionalArgs.size.toString()
            "@", "*" -> positionalArgs.joinToString(" ")
            "0" -> env["SHELL"] ?: "${prefixBinDir.absolutePath}/bash"
            "PWD" -> cwdPath
            "OLDPWD" -> oldPwdPath
            "RANDOM" -> Random.nextInt(0, 32768).toString()
            else -> {
                val idx = name.toIntOrNull()
                if (idx != null && idx >= 1) {
                    positionalArgs.getOrNull(idx - 1) ?: ""
                } else {
                    shellVars[name] ?: env[name]
                }
            }
        }
    }

    @Synchronized
    fun recordHistory(commandLine: String) {
        val clean = commandLine.trim()
        if (clean.isBlank()) return
        if (history.lastOrNull() != clean) {
            history.add(clean)
            if (history.size > 500) history.removeAt(0)
            runCatching {
                val histFile = File(homeDir, ".bash_history")
                histFile.parentFile?.mkdirs()
                histFile.appendText("$clean\n", Charsets.UTF_8)
            }
        }
    }

    @Synchronized
    fun clearHistory() {
        history.clear()
        runCatching {
            val histFile = File(homeDir, ".bash_history")
            if (histFile.exists()) histFile.writeText("", Charsets.UTF_8)
        }
    }

    fun allocateJobRecord(command: String): BashJobRecord {
        val id = nextJobId.getAndIncrement()
        val pid = nextPid.getAndIncrement()
        val rec = BashJobRecord(jobId = id, pid = pid, command = command)
        backgroundJobs[id] = rec
        return rec
    }

    fun sendInteractiveInput(line: String): Boolean {
        val writer = activeProcessStdin ?: return false
        return runCatching {
            writer.write(line)
            writer.newLine()
            writer.flush()
            true
        }.getOrDefault(false)
    }

    fun sendEof(): Boolean {
        val writer = activeProcessStdin ?: return false
        return runCatching {
            writer.flush()
            writer.close()
            activeProcessStdin = null
            true
        }.getOrDefault(false)
    }

    fun isProcessRunning(): Boolean =
        activeProcesses.isNotEmpty() || activeExecutionJob?.isActive == true

    fun interruptForeground() {
        interruptRequested.set(true)
        runCatching { activeProcessStdin?.close() }
        activeProcessStdin = null
        activeProcesses.forEach { proc ->
            runCatching { proc.destroyForcibly() }
        }
        activeProcesses.clear()
        activeExecutionJob?.cancel()
        lastExitCode = 130
    }

    fun cleanupSession() {
        interruptForeground()
        backgroundJobs.values.forEach { rec ->
            rec.job?.cancel()
            rec.status = BashJobStatus.KILLED
        }
        backgroundJobs.clear()
    }

    fun forkSubshell(): BashShellState {
        val child = BashShellState(
            homeDir = homeDir,
            prefixDir = prefixDir,
            initialCwdPath = cwdPath,
            scopeMode = scopeMode,
            pkgManager = pkgManager,
            nativeLibraryDir = nativeLibraryDir
        )
        child.oldPwdPath = oldPwdPath
        child.lastExitCode = lastExitCode
        child.startupLoaded = true
        child.env.clear()
        child.env.putAll(env)
        child.shellVars.putAll(shellVars)
        child.aliases.putAll(aliases)
        child.functions.putAll(functions)
        return child
    }

    fun completeTabInput(
        currentInput: String,
        sharedStorage: AndroidSharedStorageResolver? = null
    ): TabCompletionResult {
        if (currentInput.isEmpty()) return TabCompletionResult(currentInput)
        val hasTrailingSpace = currentInput.last().isWhitespace()
        val lastSpace = currentInput.lastIndexOfAny(charArrayOf(' ', '\t', ';', '|', '&'))
        val prefix = if (hasTrailingSpace) currentInput else currentInput.substring(0, lastSpace + 1)
        val token = if (hasTrailingSpace) "" else currentInput.substring(lastSpace + 1)
        val isCommandPosition = !hasTrailingSpace && (lastSpace == -1 || currentInput.substring(0, lastSpace + 1).trimEnd().let {
            it.endsWith("&&") || it.endsWith("||") || it.endsWith("|") || it.endsWith(";")
        })

        val candidates: List<String> = if (isCommandPosition && !token.contains('/')) {
            val builtinsAndTools = listOf(
                "ls", "cd", "pwd", "mkdir", "rmdir", "touch", "cat", "less", "head", "tail",
                "cp", "mv", "rm", "find", "grep", "sed", "awk", "chmod", "date", "uname",
                "env", "printenv", "which", "whereis", "tar", "gzip", "gunzip", "curl", "wget",
                "nano", "vim", "pkg", "apt", "apt-get", "dpkg", "echo",
                "printf", "export", "unset", "source", "alias", "unalias", "history", "jobs",
                "kill", "fg", "wait", "clear", "help", "jcode-setup-storage", "termux-setup-storage", "jcode"
            )
            val prefixBins = prefixBinDir.listFiles()
                ?.filter { it.isFile && it.canExecute() }
                ?.map { it.name }
                .orEmpty()
            (builtinsAndTools + prefixBins + aliases.keys + functions.keys)
                .distinct()
                .filter { it.startsWith(token) }
                .sorted()
        } else {
            // Complete path relative to cwdPath
            val slashIdx = token.lastIndexOf('/')
            val dirPart = if (slashIdx >= 0) token.substring(0, slashIdx + 1) else ""
            val namePart = if (slashIdx >= 0) token.substring(slashIdx + 1) else token
            val baseDirPath = when {
                dirPart == "~/" -> homeDir.absolutePath
                dirPart.startsWith("~/") -> homeDir.absolutePath + "/" + dirPart.removePrefix("~/")
                dirPart.startsWith("\$HOME/") -> homeDir.absolutePath + "/" + dirPart.removePrefix("\$HOME/")
                dirPart.startsWith("\$PREFIX/") -> prefixDir.absolutePath + "/" + dirPart.removePrefix("\$PREFIX/")
                dirPart.startsWith("/") -> dirPart
                dirPart.isNotEmpty() -> "$cwdPath/$dirPart"
                else -> cwdPath
            }
            val names: List<Pair<String, Boolean>> = if (sharedStorage != null && sharedStorage.isSharedStoragePath(baseDirPath)) {
                sharedStorage.listEntries(baseDirPath).getOrNull()?.map { it.name to it.isDirectory }.orEmpty()
            } else {
                File(baseDirPath).listFiles()?.map { it.name to it.isDirectory }.orEmpty()
            }
            names.filter { (name, _) -> name.startsWith(namePart) }
                .sortedBy { it.first.lowercase() }
                .map { (name, isDir) -> dirPart + name + if (isDir) "/" else "" }
        }

        if (candidates.isEmpty()) return TabCompletionResult(currentInput)
        if (candidates.size == 1) {
            val match = candidates.single()
            val suffix = if (match.endsWith("/")) "" else " "
            return TabCompletionResult(prefix + match + suffix, candidates)
        }
        val common = longestCommonPrefix(candidates)
        return if (common.length > token.length) {
            TabCompletionResult(prefix + common, candidates)
        } else {
            TabCompletionResult(currentInput, candidates)
        }
    }

    private fun longestCommonPrefix(items: List<String>): String {
        if (items.isEmpty()) return ""
        var prefix = items.first()
        for (item in items.drop(1)) {
            while (!item.startsWith(prefix)) {
                if (prefix.isEmpty()) return ""
                prefix = prefix.dropLast(1)
            }
        }
        return prefix
    }

    private fun loadPersistentHistory() {
        val histFile = File(homeDir, ".bash_history")
        if (histFile.isFile) {
            runCatching {
                histFile.readLines(Charsets.UTF_8)
                    .filter { it.isNotBlank() }
                    .takeLast(300)
                    .forEach { history.add(it) }
            }
        }
    }

    private fun sanitizeUser(raw: String): String {
        val clean = raw.trim().lowercase().replace(Regex("[^a-z0-9_-]"), "")
        return clean.ifBlank { "jcode" }.take(16)
    }
}

internal fun isAndroidDeviceRuntime(): Boolean {
    val vmName = System.getProperty("java.vm.name").orEmpty()
    val runtimeName = System.getProperty("java.runtime.name").orEmpty()
    val fingerprint = runCatching { android.os.Build.FINGERPRINT }.getOrNull().orEmpty()
    return (vmName.contains("Dalvik", ignoreCase = true) || runtimeName.contains("Android", ignoreCase = true)) &&
        !fingerprint.equals("robolectric", ignoreCase = true)
}
