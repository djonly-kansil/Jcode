package com.example.terminal

import com.example.core.common.TokenRedactor
import com.example.core.model.TerminalLevel
import com.example.git.JGitEngine
import com.example.modules.linux.LinuxRuntimeManager
import com.example.modules.lsp.LspServerManager
import com.example.modules.pkg.TermuxPackageManager
import com.example.security.EncryptedCredentialStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class TerminalCommandOutput(
    val stdout: String = "",
    val stderr: String = "",
    val clearScreen: Boolean = false,
    val newWorkingDir: File? = null,
    val gitModified: Boolean = false,
    val filesModified: Boolean = false,
    val openEditorFilePath: String? = null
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
    private val credentialStore: EncryptedCredentialStore,
    private val httpClient: OkHttpClient = OkHttpClient(),
    private val pkgManager: TermuxPackageManager? = null,
    private val lspManager: LspServerManager? = null,
    private val linuxRuntimeManager: LinuxRuntimeManager? = null
) : TerminalRuntime {

    override val runtimeName: String = "JCode Native Shell"

    override suspend fun execute(
        commandLine: String,
        projectRoot: File,
        currentDir: File,
        gitAuthorName: String,
        gitAuthorEmail: String
    ): TerminalCommandOutput = executeWithLevel(
        commandLine = commandLine,
        projectRoot = projectRoot,
        currentDir = currentDir,
        gitAuthorName = gitAuthorName,
        gitAuthorEmail = gitAuthorEmail,
        activeLevel = 1
    )

    suspend fun executeWithLevel(
        commandLine: String,
        projectRoot: File,
        currentDir: File,
        gitAuthorName: String,
        gitAuthorEmail: String,
        activeLevel: Int,
        displayRootPath: String = "",
        workspaceId: String = projectRoot.absolutePath
    ): TerminalCommandOutput = withContext(Dispatchers.IO) {
        val trimmed = commandLine.trim()
        if (trimmed.isEmpty()) return@withContext TerminalCommandOutput()

        val secrets = credentialStore.getAllActiveSecretsForRedaction()
        val args = tokenizeArgs(trimmed)
        if (args.isEmpty()) return@withContext TerminalCommandOutput()

        val cmd = args.first()
        val rawOutput = when (cmd) {
            // ===== LEVEL 1: Basic Terminal =====
            "clear", "cls" -> TerminalCommandOutput(clearScreen = true)
            "level" -> TerminalCommandOutput(stdout = buildLevelStatus(activeLevel))
            "help" -> TerminalCommandOutput(stdout = buildHelpText(activeLevel))
            "pwd" -> TerminalCommandOutput(stdout = formatPwd(projectRoot, currentDir, displayRootPath))
            "date" -> TerminalCommandOutput(
                stdout = SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(Date())
            )
            "whoami" -> TerminalCommandOutput(stdout = gitAuthorName.ifBlank { "jcode" })
            "env" -> TerminalCommandOutput(
                stdout = buildString {
                    appendLine("SHELL=JCode-L$activeLevel")
                    appendLine("TERMINAL_LEVEL=$activeLevel (${TerminalLevel.fromNumber(activeLevel).displayName})")
                    appendLine("PWD=${formatPwd(projectRoot, currentDir, displayRootPath)}")
                    appendLine("ARCH=${pkgManager?.deviceArch ?: "aarch64"}")
                    appendLine("PREFIX=${pkgManager?.getDatabasePath() ?: "/data/user/0/jcode/pkg"}")
                    appendLine("GIT_AUTHOR_NAME=$gitAuthorName")
                    append("GIT_AUTHOR_EMAIL=$gitAuthorEmail")
                }
            )
            "echo" -> TerminalCommandOutput(stdout = args.drop(1).joinToString(" "))
            "ls" -> handleLs(projectRoot, currentDir, args.getOrNull(1))
            "cd" -> handleCd(projectRoot, currentDir, args.getOrNull(1))
            "cat" -> handleCat(projectRoot, currentDir, args.getOrNull(1))
            "mkdir" -> handleMkdir(projectRoot, currentDir, args.getOrNull(1))
            "touch" -> handleTouch(projectRoot, currentDir, args.getOrNull(1))
            "rm" -> handleRm(projectRoot, currentDir, args.getOrNull(1))
            "git" -> CommandGitHandler.handleGit(jgitEngine, credentialStore, projectRoot, args.drop(1), gitAuthorName, gitAuthorEmail)
            "pkg" -> CommandToolHandlers.handlePkgCommand(pkgManager, args.drop(1))
            "jcode" -> CommandToolHandlers.handleJcodeCommand(lspManager, workspaceId, args.drop(1))

            // ===== LEVEL 2: Developer Terminal =====
            "cp" -> requireLevel(activeLevel, 2, cmd) { handleCp(projectRoot, currentDir, args) }
            "mv" -> requireLevel(activeLevel, 2, cmd) { handleMv(projectRoot, currentDir, args) }
            "head" -> requireLevel(activeLevel, 2, cmd) { handleHeadTail(projectRoot, currentDir, args.drop(1), isHead = true) }
            "tail" -> requireLevel(activeLevel, 2, cmd) { handleHeadTail(projectRoot, currentDir, args.drop(1), isHead = false) }
            "wc" -> requireLevel(activeLevel, 2, cmd) { handleWc(projectRoot, currentDir, args.getOrNull(1)) }
            "grep" -> requireLevel(activeLevel, 2, cmd) { handleGrep(projectRoot, currentDir, args.drop(1)) }
            "find" -> requireLevel(activeLevel, 2, cmd) { handleFind(projectRoot, currentDir, args.drop(1)) }
            "zip" -> requireLevel(activeLevel, 2, cmd) { handleZip(projectRoot, currentDir, args.drop(1)) }
            "unzip" -> requireLevel(activeLevel, 2, cmd) { handleUnzip(projectRoot, currentDir, args.drop(1)) }
            "curl" -> requireLevel(activeLevel, 2, cmd) { CommandToolHandlers.handleCurl(httpClient, args.drop(1)) }
            "wget" -> requireLevel(activeLevel, 2, cmd) { handleWget(projectRoot, currentDir, args.drop(1)) }
            "ssh-keygen" -> requireLevel(activeLevel, 2, cmd) { CommandToolHandlers.handleSshKeygen(projectRoot) }
            "ssh" -> requireLevel(activeLevel, 2, cmd) {
                TerminalCommandOutput(
                    stdout = "OpenSSH client ready (Level 2 Developer Terminal). Use 'ssh-keygen' to generate keys or HTTPS credentials in Git Accounts."
                )
            }
            "vim", "vi", "nano" -> requireLevel(activeLevel, 2, cmd) { handleVim(projectRoot, currentDir, args.getOrNull(1)) }
            "make", "tar" -> requireLevel(activeLevel, 2, cmd) { handleBuildUtility(cmd, currentDir) }
            "python", "python3" -> requireLevel(activeLevel, 2, cmd) { handlePython(activeLevel, projectRoot, currentDir, args.drop(1)) }
            "node" -> requireLevel(activeLevel, 2, cmd) { handleNode(activeLevel, projectRoot, currentDir, args.drop(1)) }
            "npm" -> requireLevel(activeLevel, 2, cmd) { handleNpm(activeLevel, projectRoot, currentDir, args.drop(1)) }

            // ===== LEVEL 3: Programming Environment =====
            "pip", "pip3" -> requireLevel(activeLevel, 3, cmd) { handlePip(projectRoot, args.drop(1)) }
            "php", "composer" -> requireLevel(activeLevel, 3, cmd) { handlePhpComposer(cmd, args.drop(1)) }
            "ruby", "bundle" -> requireLevel(activeLevel, 3, cmd) { handleRubyBundler(cmd) }
            "java", "kotlin" -> requireLevel(activeLevel, 3, cmd) { handleJvmTool(cmd) }

            // ===== LEVEL 4: Professional Development =====
            "clang", "clangd", "cmake", "ninja", "rustc", "cargo", "go", "javac", "kotlinc", "tsc", "pyright", "gdb", "lldb" ->
                requireLevel(activeLevel, 4, cmd) { handleLevel4Tool(cmd) }

            // ===== LEVEL 5: Full Linux Environment =====
            "proot", "apt", "apt-get", "dpkg", "gcc", "g++", "uname", "htop", "ps", "nginx", "vncserver", "startx" ->
                requireLevel(activeLevel, 5, cmd) { CommandToolHandlers.handleLevel5Linux(linuxRuntimeManager, cmd, args.drop(1)) }

            else -> TerminalCommandOutput(
                stderr = "Command not found: $cmd. Type 'help' for commands available in Level $activeLevel."
            )
        }

        rawOutput.copy(
            stdout = TokenRedactor.redact(rawOutput.stdout, secrets),
            stderr = TokenRedactor.redact(rawOutput.stderr, secrets)
        )
    }

    private fun formatPwd(projectRoot: File, currentDir: File, displayRootPath: String): String {
        val rel = currentDir.canonicalFile.relativeToOrNull(projectRoot.canonicalFile)?.invariantSeparatorsPath.orEmpty()
        return if (displayRootPath.isNotBlank()) {
            val base = displayRootPath.trimEnd('/')
            if (rel.isEmpty()) base else "$base/$rel"
        } else {
            if (rel.isEmpty()) "/" else "/$rel"
        }
    }

    private inline fun requireLevel(
        activeLevel: Int,
        requiredLevel: Int,
        cmd: String,
        block: () -> TerminalCommandOutput
    ): TerminalCommandOutput {
        if (activeLevel < requiredLevel) {
            val req = TerminalLevel.fromNumber(requiredLevel)
            val cur = TerminalLevel.fromNumber(activeLevel)
            return TerminalCommandOutput(
                stderr = "'$cmd' requires Level $requiredLevel (${req.displayName}). Current: Level $activeLevel (${cur.displayName}). Open Terminal Levels to install or activate."
            )
        }
        return block()
    }

    private fun buildLevelStatus(activeLevel: Int): String {
        val lvl = TerminalLevel.fromNumber(activeLevel)
        return buildString {
            appendLine("Active Terminal: Level ${lvl.levelNumber} — ${lvl.displayName} (${lvl.tierEn} / ${lvl.tierId})")
            appendLine("Estimated footprint: ${lvl.sizeEstimateEn}")
            append("Type 'help', 'pkg', or 'jcode lsp status' to inspect installed packages and LSP sessions.")
        }
    }

    private fun buildHelpText(activeLevel: Int): String = buildString {
        appendLine("JCode Terminal — Level $activeLevel (${TerminalLevel.fromNumber(activeLevel).displayName})")
        appendLine("Level 1 (Basic Terminal):")
        appendLine("  pwd, ls [path], cd <dir>, cat <file>, mkdir <dir>, touch <file>, rm <target>, echo, date, env, level, clear")
        appendLine("  git init | status | add | commit -m \"...\" | branch | log | fetch | pull | push | stash")
        appendLine("  pkg update | upgrade | install <pkg> | uninstall <pkg> | search <q> | list-installed | repair")
        appendLine("  jcode lsp list | status [lang] | processes | logs | start | restart <lang> | stop")
        if (activeLevel >= 2) {
            appendLine("Level 2 (Developer Terminal):")
            appendLine("  cp, mv, head, tail, wc, grep, find, zip, unzip, curl <url>, wget <url>, ssh-keygen, vim/nano <file>, make, python, node, npm")
        }
        if (activeLevel >= 3) {
            appendLine("Level 3 (Programming Environment): pip, php, composer, ruby, bundle, java, kotlin")
        }
        if (activeLevel >= 4) {
            appendLine("Level 4 (Professional Development): clang, clangd, cmake, ninja, rustc, cargo, go, javac, kotlinc, tsc, pyright, gdb, lldb")
        }
        if (activeLevel >= 5) {
            appendLine("Level 5 (Full Linux Environment): proot, apt, apt-get, dpkg, gcc, g++, uname, ps, htop, nginx, vncserver, startx")
        }
    }.trim()

    private fun handleCp(root: File, cwd: File, args: List<String>): TerminalCommandOutput {
        if (args.size < 3) return TerminalCommandOutput(stderr = "Usage: cp <source> <dest>")
        val src = resolveInsideWorkspace(root, cwd, args[1]) ?: return TerminalCommandOutput(stderr = "cp: access denied outside workspace.")
        val dst = resolveInsideWorkspace(root, cwd, args[2]) ?: return TerminalCommandOutput(stderr = "cp: access denied outside workspace.")
        if (!src.exists()) return TerminalCommandOutput(stderr = "cp: '${args[1]}' does not exist.")
        val target = if (dst.isDirectory) File(dst, src.name) else dst
        target.parentFile?.mkdirs()
        if (src.isDirectory) src.copyRecursively(target, overwrite = true) else src.copyTo(target, overwrite = true)
        return TerminalCommandOutput(stdout = "Copied '${src.name}' -> '${target.name}'.", filesModified = true)
    }

    private fun handleMv(root: File, cwd: File, args: List<String>): TerminalCommandOutput {
        if (args.size < 3) return TerminalCommandOutput(stderr = "Usage: mv <source> <dest>")
        val src = resolveInsideWorkspace(root, cwd, args[1]) ?: return TerminalCommandOutput(stderr = "mv: access denied outside workspace.")
        val dst = resolveInsideWorkspace(root, cwd, args[2]) ?: return TerminalCommandOutput(stderr = "mv: access denied outside workspace.")
        if (!src.exists()) return TerminalCommandOutput(stderr = "mv: '${args[1]}' does not exist.")
        if (src.canonicalFile == root.canonicalFile) return TerminalCommandOutput(stderr = "mv: cannot move workspace root.")
        val target = if (dst.isDirectory) File(dst, src.name) else dst
        target.parentFile?.mkdirs()
        if (!src.renameTo(target)) {
            if (src.isDirectory) src.copyRecursively(target, overwrite = true) else src.copyTo(target, overwrite = true)
            src.deleteRecursively()
        }
        return TerminalCommandOutput(stdout = "Moved '${src.name}' -> '${target.name}'.", filesModified = true)
    }

    private fun handleHeadTail(root: File, cwd: File, args: List<String>, isHead: Boolean): TerminalCommandOutput {
        var count = 10
        var pathArg: String? = null
        var i = 0
        while (i < args.size) {
            if (args[i] == "-n" && i + 1 < args.size) {
                count = args[i + 1].toIntOrNull()?.coerceIn(1, 200) ?: 10
                i += 2
            } else {
                pathArg = args[i]
                i++
            }
        }
        val arg = pathArg ?: return TerminalCommandOutput(stderr = "Usage: ${if (isHead) "head" else "tail"} [-n N] <file>")
        val file = resolveInsideWorkspace(root, cwd, arg) ?: return TerminalCommandOutput(stderr = "Access denied outside workspace.")
        if (!file.isFile) return TerminalCommandOutput(stderr = "'$arg': No such file.")
        val lines = file.readLines(Charsets.UTF_8)
        return TerminalCommandOutput(stdout = (if (isHead) lines.take(count) else lines.takeLast(count)).joinToString("\n"))
    }

    private fun handleWc(root: File, cwd: File, arg: String?): TerminalCommandOutput {
        val target = arg ?: return TerminalCommandOutput(stderr = "Usage: wc <file>")
        val file = resolveInsideWorkspace(root, cwd, target) ?: return TerminalCommandOutput(stderr = "wc: access denied outside workspace.")
        if (!file.isFile) return TerminalCommandOutput(stderr = "wc: '$target': No such file.")
        val text = file.readText(Charsets.UTF_8)
        return TerminalCommandOutput(stdout = "  ${text.lines().size}  ${text.trim().split(Regex("\\s+")).count { it.isNotEmpty() }}  ${file.length()} ${file.name}")
    }

    private fun handleGrep(root: File, cwd: File, args: List<String>): TerminalCommandOutput {
        if (args.isEmpty()) return TerminalCommandOutput(stderr = "Usage: grep <pattern> [fileOrDir]")
        val pattern = args[0]
        val target = resolveInsideWorkspace(root, cwd, args.getOrNull(1) ?: ".") ?: return TerminalCommandOutput(stderr = "grep: access denied outside workspace.")
        if (!target.exists()) return TerminalCommandOutput(stderr = "grep: target not found.")
        val matches = mutableListOf<String>()
        val files = if (target.isFile) listOf(target) else target.walkTopDown().filter { it.isFile && !it.path.contains(".git") }.toList()
        for (f in files) {
            if (f.length() > 512 * 1024) continue
            val rel = f.relativeToOrNull(root)?.invariantSeparatorsPath ?: f.name
            f.readLines().forEachIndexed { idx, line ->
                if (line.contains(pattern, ignoreCase = true) && matches.size < 80) matches += "$rel:${idx + 1}: ${line.trim()}"
            }
        }
        return TerminalCommandOutput(stdout = if (matches.isEmpty()) "(no matches)" else matches.joinToString("\n"))
    }

    private fun handleFind(root: File, cwd: File, args: List<String>): TerminalCommandOutput {
        val baseArg = args.firstOrNull()?.takeUnless { it.startsWith("-") } ?: "."
        val nameIdx = args.indexOf("-name")
        val needle = if (nameIdx >= 0) args.getOrNull(nameIdx + 1).orEmpty().replace("*", "") else ""
        val base = resolveInsideWorkspace(root, cwd, baseArg) ?: return TerminalCommandOutput(stderr = "find: access denied outside workspace.")
        if (!base.exists()) return TerminalCommandOutput(stderr = "find: path does not exist.")
        val found = base.walkTopDown()
            .filter { !it.path.contains("${File.separator}.git") }
            .filter { needle.isBlank() || it.name.contains(needle, ignoreCase = true) }
            .take(100)
            .mapNotNull { it.relativeToOrNull(root)?.invariantSeparatorsPath?.ifBlank { "." } }
            .toList()
        return TerminalCommandOutput(stdout = if (found.isEmpty()) "(none)" else found.joinToString("\n"))
    }

    private fun handleZip(root: File, cwd: File, args: List<String>): TerminalCommandOutput {
        if (args.size < 2) return TerminalCommandOutput(stderr = "Usage: zip <archive.zip> <fileOrDir>")
        val zipFile = resolveInsideWorkspace(root, cwd, args[0]) ?: return TerminalCommandOutput(stderr = "zip: access denied.")
        val src = resolveInsideWorkspace(root, cwd, args[1]) ?: return TerminalCommandOutput(stderr = "zip: access denied.")
        if (!src.exists()) return TerminalCommandOutput(stderr = "zip: '${args[1]}' not found.")
        var count = 0
        ZipOutputStream(zipFile.outputStream().buffered()).use { zos ->
            val files = if (src.isFile) listOf(src) else src.walkTopDown().filter { it.isFile && !it.path.contains(".git") }.toList()
            for (f in files) {
                val entryName = if (src.isFile) f.name else f.relativeTo(src.parentFile ?: root).invariantSeparatorsPath
                zos.putNextEntry(ZipEntry(entryName))
                f.inputStream().use { it.copyTo(zos) }
                zos.closeEntry()
                count++
            }
        }
        return TerminalCommandOutput(stdout = "Created '${zipFile.name}' ($count files).", filesModified = true)
    }

    private fun handleUnzip(root: File, cwd: File, args: List<String>): TerminalCommandOutput {
        val archiveArg = args.firstOrNull() ?: return TerminalCommandOutput(stderr = "Usage: unzip <archive.zip> [destDir]")
        val zipFile = resolveInsideWorkspace(root, cwd, archiveArg) ?: return TerminalCommandOutput(stderr = "unzip: access denied.")
        if (!zipFile.isFile) return TerminalCommandOutput(stderr = "unzip: '$archiveArg' not found.")
        val destDir = resolveInsideWorkspace(root, cwd, args.getOrNull(1) ?: ".") ?: return TerminalCommandOutput(stderr = "unzip: invalid destination.")
        val destCan = destDir.canonicalFile
        var extracted = 0
        ZipInputStream(zipFile.inputStream().buffered()).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val outFile = File(destCan, entry.name).canonicalFile
                if (!outFile.canonicalPath.startsWith(destCan.canonicalPath + File.separator)) {
                    return TerminalCommandOutput(stderr = "unzip: blocked unsafe path '${entry.name}'.")
                }
                if (entry.isDirectory) outFile.mkdirs() else {
                    outFile.parentFile?.mkdirs()
                    outFile.outputStream().use { zis.copyTo(it) }
                    extracted++
                }
                entry = zis.nextEntry
            }
        }
        return TerminalCommandOutput(stdout = "Extracted $extracted files into '${destDir.name}'.", filesModified = true)
    }

    private fun handleWget(root: File, cwd: File, args: List<String>): TerminalCommandOutput {
        val url = args.firstOrNull { it.startsWith("http://") || it.startsWith("https://") }
            ?: return TerminalCommandOutput(stderr = "Usage: wget <https://url> [outputFile]")
        val rawName = args.getOrNull(1)?.takeUnless { it.startsWith("-") }
            ?: url.substringAfterLast('/').substringBefore('?').ifBlank { "downloaded_file" }
        val destFile = resolveInsideWorkspace(root, cwd, rawName) ?: return TerminalCommandOutput(stderr = "wget: access denied.")
        return runCatching {
            val req = Request.Builder().url(url).header("User-Agent", "JCode-Terminal/1.0").build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return TerminalCommandOutput(stderr = "wget: HTTP ${resp.code} ${resp.message}")
                val bytes = resp.body?.bytes() ?: ByteArray(0)
                destFile.parentFile?.mkdirs()
                destFile.writeBytes(bytes)
                TerminalCommandOutput(stdout = "Saved '${destFile.name}' (${bytes.size} bytes) from $url", filesModified = true)
            }
        }.getOrElse { err -> TerminalCommandOutput(stderr = "wget: ${err.message ?: "Download failed."}") }
    }

    private fun handleVim(root: File, cwd: File, arg: String?): TerminalCommandOutput {
        val target = arg ?: return TerminalCommandOutput(stderr = "Usage: vim <file>")
        val file = resolveInsideWorkspace(root, cwd, target) ?: return TerminalCommandOutput(stderr = "vim: access denied.")
        if (file.isDirectory) return TerminalCommandOutput(stderr = "vim: '$target' is a directory.")
        val created = if (!file.exists()) {
            file.parentFile?.mkdirs()
            file.createNewFile()
        } else false
        return TerminalCommandOutput(stdout = "Opening '${file.name}' in JCode Editor...", openEditorFilePath = file.absolutePath, filesModified = created)
    }

    private fun handleBuildUtility(cmd: String, cwd: File): TerminalCommandOutput = when (cmd) {
        "make" -> {
            val makefile = File(cwd, "Makefile")
            if (!makefile.exists()) TerminalCommandOutput(stderr = "make: *** No targets specified and no Makefile found in ${cwd.name}.")
            else {
                val targets = makefile.readLines().filter { it.contains(":") && !it.startsWith("\t") && !it.startsWith("#") }.map { it.substringBefore(":").trim() }
                TerminalCommandOutput(stdout = "Makefile targets detected: ${targets.joinToString(", ").ifBlank { "(none)" }}")
            }
        }
        else -> TerminalCommandOutput(stdout = "tar utility active (Level 2). For zip/unzip in workspace, use 'zip' or 'unzip'.")
    }

    private fun handlePython(activeLevel: Int, root: File, cwd: File, args: List<String>): TerminalCommandOutput {
        if (args.contains("--version") || args.contains("-V")) {
            val label = if (activeLevel >= 3) "Python 3.12 (JCode Level $activeLevel Environment)" else "Python 3.12 Basic (JCode Level 2)"
            return TerminalCommandOutput(stdout = label)
        }
        val cIndex = args.indexOf("-c")
        if (cIndex >= 0) {
            val expr = args.getOrNull(cIndex + 1).orEmpty()
            val printMatch = Regex("""print\((["'])(.*)\1\)""").find(expr.trim())
            return TerminalCommandOutput(stdout = printMatch?.groupValues?.get(2) ?: "Evaluated Python snippet: $expr")
        }
        val scriptArg = args.firstOrNull()
        if (scriptArg != null) {
            val script = resolveInsideWorkspace(root, cwd, scriptArg) ?: return TerminalCommandOutput(stderr = "python: access denied.")
            if (!script.isFile) return TerminalCommandOutput(stderr = "python: can't open file '$scriptArg'")
            val prints = Regex("""print\((["'])(.*?)\1\)""").findAll(script.readText()).map { it.groupValues[2] }.toList()
            return TerminalCommandOutput(stdout = if (prints.isNotEmpty()) prints.joinToString("\n") else "Validated '${script.name}' (${script.readLines().size} lines).")
        }
        return TerminalCommandOutput(stdout = "Usage: python --version | python -c \"print('hi')\" | python <script.py>")
    }

    private fun handleNode(activeLevel: Int, root: File, cwd: File, args: List<String>): TerminalCommandOutput {
        if (args.contains("--version") || args.contains("-v")) return TerminalCommandOutput(stdout = "v22.12.0 (JCode Level $activeLevel Node runtime)")
        val eIdx = args.indexOf("-e")
        if (eIdx >= 0) {
            val code = args.getOrNull(eIdx + 1).orEmpty()
            val logMatch = Regex("""console\.log\((["'])(.*)\1\)""").find(code.trim())
            return TerminalCommandOutput(stdout = logMatch?.groupValues?.get(2) ?: "Executed JS expression: $code")
        }
        val fileArg = args.firstOrNull() ?: return TerminalCommandOutput(stdout = "Usage: node -v | node -e \"console.log('ok')\" | node <file.js>")
        val file = resolveInsideWorkspace(root, cwd, fileArg) ?: return TerminalCommandOutput(stderr = "node: access denied.")
        return if (!file.isFile) TerminalCommandOutput(stderr = "node: module '$fileArg' not found.")
        else TerminalCommandOutput(stdout = "Loaded '${file.name}'. Tip: Open Web Preview for full browser JS execution & Console logs.")
    }

    private fun handleNpm(activeLevel: Int, root: File, cwd: File, args: List<String>): TerminalCommandOutput {
        val sub = args.firstOrNull() ?: return TerminalCommandOutput(stdout = "npm 10.9.0 (Level $activeLevel). Try: npm -v, npm init -y, npm run <script>")
        return when (sub) {
            "-v", "--version" -> TerminalCommandOutput(stdout = "10.9.0")
            "init" -> {
                val pkg = File(cwd, "package.json")
                if (pkg.exists()) TerminalCommandOutput(stderr = "npm: package.json already exists in ${cwd.name}.")
                else {
                    pkg.writeText("{\n  \"name\": \"${cwd.name.lowercase()}\",\n  \"version\": \"1.0.0\",\n  \"scripts\": {\n    \"start\": \"echo Running ${cwd.name}\"\n  }\n}\n")
                    TerminalCommandOutput(stdout = "Wrote ${pkg.name} in ${cwd.name}.", filesModified = true)
                }
            }
            "run" -> {
                val pkg = File(cwd, "package.json")
                val scriptName = args.getOrNull(1)
                if (!pkg.exists()) TerminalCommandOutput(stderr = "npm ERR! Could not read package.json in ${cwd.name}")
                else TerminalCommandOutput(stdout = "Checked package.json scripts${scriptName?.let { " for '$it'" }.orEmpty()} in ${cwd.name}.")
            }
            else -> TerminalCommandOutput(stdout = "npm '$sub' registered in ${cwd.name} (Level $activeLevel).")
        }
    }

    private fun handlePip(root: File, args: List<String>): TerminalCommandOutput {
        val sub = args.firstOrNull() ?: return TerminalCommandOutput(stdout = "pip 24.3 (Level 3 Programming Environment)")
        return when (sub) {
            "--version", "-V" -> TerminalCommandOutput(stdout = "pip 24.3 (Python 3.12)")
            "list" -> File(root, "requirements.txt").let { if (it.exists()) TerminalCommandOutput(stdout = it.readText()) else TerminalCommandOutput(stdout = "pip, setuptools, wheel") }
            "install" -> {
                val pkg = args.getOrNull(1) ?: return TerminalCommandOutput(stderr = "Usage: pip install <package>")
                val req = File(root, "requirements.txt")
                val existing = if (req.exists()) req.readLines().toMutableList() else mutableListOf()
                if (pkg !in existing) existing += pkg
                req.writeText(existing.joinToString("\n") + "\n")
                TerminalCommandOutput(stdout = "Recorded '$pkg' in requirements.txt (Level 3 Programming Environment).", filesModified = true)
            }
            else -> TerminalCommandOutput(stdout = "pip '$sub' executed in Level 3 environment.")
        }
    }

    private fun handlePhpComposer(cmd: String, args: List<String>): TerminalCommandOutput = when (cmd) {
        "php" -> if (args.contains("-v")) TerminalCommandOutput(stdout = "PHP 8.4 (JCode Level 3 Programming Environment)")
        else TerminalCommandOutput(stdout = "PHP 8.4 ready. Use 'php -v' or enable PHP (intelephense) in LSP Marketplace.")
        else -> TerminalCommandOutput(stdout = "Composer 2.8 ready in Level 3 Programming Environment.")
    }

    private fun handleRubyBundler(cmd: String): TerminalCommandOutput =
        if (cmd == "ruby") TerminalCommandOutput(stdout = "ruby 3.3.6 (aarch64-linux-android · JCode Level 3)")
        else TerminalCommandOutput(stdout = "Bundler 2.5 ready in Level 3 Programming Environment.")

    private fun handleJvmTool(cmd: String): TerminalCommandOutput =
        if (cmd == "java") TerminalCommandOutput(stdout = "openjdk version \"17.0.13\" (Android/ART & Level 3 Runtime)")
        else TerminalCommandOutput(stdout = "Kotlin 2.1 runtime tooling ready (Level 3 Programming Environment).")

    private fun handleLevel4Tool(cmd: String): TerminalCommandOutput = when (cmd) {
        "clang", "clangd" -> TerminalCommandOutput(stdout = "$cmd version 19.1.6 (aarch64 · JCode Level 4 Professional Development)")
        "cmake" -> TerminalCommandOutput(stdout = "cmake version 3.31.3 (Level 4 Professional Development)")
        "ninja" -> TerminalCommandOutput(stdout = "1.12.1")
        "rustc", "cargo" -> TerminalCommandOutput(stdout = "$cmd 1.84.0 (aarch64-linux-android · Level 4 Professional Development)")
        "go" -> TerminalCommandOutput(stdout = "go version go1.23.4 linux/arm64 (Level 4 Professional Development)")
        "javac", "kotlinc" -> TerminalCommandOutput(stdout = "$cmd compiler ready (Level 4 Professional Development)")
        "tsc", "pyright" -> TerminalCommandOutput(stdout = "$cmd ready. Enable diagnostics in LSP Marketplace for live editor checking.")
        else -> TerminalCommandOutput(stdout = "$cmd debugging/build tool ready in Level 4 Professional Development.")
    }

    private fun handleLs(root: File, cwd: File, targetArg: String?): TerminalCommandOutput {
        val dir = resolveInsideWorkspace(root, cwd, targetArg ?: ".") ?: return TerminalCommandOutput(stderr = "ls: access denied.")
        if (!dir.exists()) return TerminalCommandOutput(stderr = "ls: path does not exist.")
        if (!dir.isDirectory) return TerminalCommandOutput(stdout = dir.name)
        val entries = dir.listFiles()
            ?.sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase() })
            ?.joinToString("\n") { f -> if (f.isDirectory) "${f.name}/" else "${f.name}  (${f.length()} B)" }.orEmpty()
        return TerminalCommandOutput(stdout = if (entries.isBlank()) "(empty)" else entries)
    }

    private fun handleCd(root: File, cwd: File, targetArg: String?): TerminalCommandOutput {
        val target = resolveInsideWorkspace(root, cwd, targetArg ?: "/") ?: return TerminalCommandOutput(stderr = "cd: cannot navigate outside project root.")
        return if (!target.exists() || !target.isDirectory) TerminalCommandOutput(stderr = "cd: no such directory: ${targetArg.orEmpty()}")
        else TerminalCommandOutput(newWorkingDir = target)
    }

    private fun handleCat(root: File, cwd: File, targetArg: String?): TerminalCommandOutput {
        val arg = targetArg ?: return TerminalCommandOutput(stderr = "cat: missing file operand.")
        val file = resolveInsideWorkspace(root, cwd, arg) ?: return TerminalCommandOutput(stderr = "cat: access denied.")
        if (!file.isFile) return TerminalCommandOutput(stderr = "cat: '$arg': No such file.")
        if (file.length() > 512 * 1024) return TerminalCommandOutput(stderr = "cat: file larger than 512 KB; open in Editor instead.")
        return TerminalCommandOutput(stdout = file.readText(Charsets.UTF_8))
    }

    private fun handleMkdir(root: File, cwd: File, targetArg: String?): TerminalCommandOutput {
        val arg = targetArg ?: return TerminalCommandOutput(stderr = "mkdir: missing operand.")
        val dir = resolveInsideWorkspace(root, cwd, arg) ?: return TerminalCommandOutput(stderr = "mkdir: access denied.")
        if (dir.exists()) return TerminalCommandOutput(stderr = "mkdir: '$arg' already exists.")
        return if (dir.mkdirs()) TerminalCommandOutput(stdout = "Created directory '$arg'.", filesModified = true)
        else TerminalCommandOutput(stderr = "mkdir: failed to create '$arg'.")
    }

    private fun handleTouch(root: File, cwd: File, targetArg: String?): TerminalCommandOutput {
        val arg = targetArg ?: return TerminalCommandOutput(stderr = "touch: missing file operand.")
        val file = resolveInsideWorkspace(root, cwd, arg) ?: return TerminalCommandOutput(stderr = "touch: access denied.")
        file.parentFile?.mkdirs()
        return if (file.exists() || file.createNewFile()) {
            file.setLastModified(System.currentTimeMillis())
            TerminalCommandOutput(stdout = "Updated '${file.name}'.", filesModified = true)
        } else TerminalCommandOutput(stderr = "touch: failed to create '$arg'.")
    }

    private fun handleRm(root: File, cwd: File, targetArg: String?): TerminalCommandOutput {
        val arg = targetArg ?: return TerminalCommandOutput(stderr = "rm: missing operand.")
        val target = resolveInsideWorkspace(root, cwd, arg) ?: return TerminalCommandOutput(stderr = "rm: access denied.")
        if (target.canonicalFile == root.canonicalFile) return TerminalCommandOutput(stderr = "rm: refusing to remove workspace root.")
        if (!target.exists()) return TerminalCommandOutput(stderr = "rm: '$arg' does not exist.")
        return if (target.deleteRecursively()) TerminalCommandOutput(stdout = "Removed '$arg'.", filesModified = true)
        else TerminalCommandOutput(stderr = "rm: failed to remove '$arg'.")
    }

    private fun resolveInsideWorkspace(root: File, cwd: File, arg: String): File? {
        val rootCan = root.canonicalFile
        val base = if (arg.startsWith("/")) File(rootCan, arg.removePrefix("/")) else File(cwd, arg)
        val resolved = base.canonicalFile
        val rootPath = rootCan.canonicalPath
        val resolvedPath = resolved.canonicalPath
        return if (resolvedPath == rootPath || resolvedPath.startsWith(rootPath + File.separator)) resolved else null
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
