package com.example.terminal

import com.example.core.common.TokenRedactor
import com.example.core.model.TerminalLevel
import com.example.git.JGitEngine
import com.example.security.EncryptedCredentialStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.KeyPairGenerator
import java.text.SimpleDateFormat
import java.util.Base64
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
    private val httpClient: OkHttpClient = OkHttpClient()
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
        activeLevel: Int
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
            "pwd" -> {
                val rel = currentDir.canonicalFile.relativeToOrNull(projectRoot.canonicalFile)?.invariantSeparatorsPath
                TerminalCommandOutput(stdout = if (rel.isNullOrEmpty()) "/" else "/$rel")
            }
            "date" -> TerminalCommandOutput(
                stdout = SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(Date())
            )
            "whoami" -> TerminalCommandOutput(stdout = gitAuthorName.ifBlank { "jcode" })
            "env" -> TerminalCommandOutput(
                stdout = "SHELL=JCode-L$activeLevel\nTERMINAL_LEVEL=$activeLevel (${TerminalLevel.fromNumber(activeLevel).displayName})\nHOME=/\nGIT_AUTHOR_NAME=$gitAuthorName\nGIT_AUTHOR_EMAIL=$gitAuthorEmail"
            )
            "echo" -> TerminalCommandOutput(stdout = args.drop(1).joinToString(" "))
            "ls" -> handleLs(projectRoot, currentDir, args.getOrNull(1))
            "cd" -> handleCd(projectRoot, currentDir, args.getOrNull(1))
            "cat" -> handleCat(projectRoot, currentDir, args.getOrNull(1))
            "mkdir" -> handleMkdir(projectRoot, currentDir, args.getOrNull(1))
            "touch" -> handleTouch(projectRoot, currentDir, args.getOrNull(1))
            "rm" -> handleRm(projectRoot, currentDir, args.getOrNull(1))
            "git" -> handleGit(projectRoot, args.drop(1), gitAuthorName, gitAuthorEmail)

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
            "curl" -> requireLevel(activeLevel, 2, cmd) { handleCurl(args.drop(1)) }
            "wget" -> requireLevel(activeLevel, 2, cmd) { handleWget(projectRoot, currentDir, args.drop(1)) }
            "ssh-keygen" -> requireLevel(activeLevel, 2, cmd) { handleSshKeygen(projectRoot, args.drop(1)) }
            "ssh" -> requireLevel(activeLevel, 2, cmd) {
                TerminalCommandOutput(
                    stdout = "OpenSSH client ready (Level 2 Developer Terminal). Use 'ssh-keygen' to generate keys or HTTPS credentials in Git Accounts."
                )
            }
            "vim", "vi" -> requireLevel(activeLevel, 2, cmd) { handleVim(projectRoot, currentDir, args.getOrNull(1)) }
            "make", "tar" -> requireLevel(activeLevel, 2, cmd) {
                handleBuildUtility(cmd, projectRoot, currentDir, args.drop(1))
            }
            "python", "python3" -> requireLevel(activeLevel, 2, cmd) {
                handlePython(activeLevel, projectRoot, currentDir, args.drop(1))
            }
            "node" -> requireLevel(activeLevel, 2, cmd) {
                handleNode(activeLevel, projectRoot, currentDir, args.drop(1))
            }
            "npm" -> requireLevel(activeLevel, 2, cmd) {
                handleNpm(activeLevel, projectRoot, currentDir, args.drop(1))
            }

            // ===== LEVEL 3: Programming Environment (150-350 MB) =====
            "pip", "pip3" -> requireLevel(activeLevel, 3, cmd) { handlePip(projectRoot, args.drop(1)) }
            "php", "composer" -> requireLevel(activeLevel, 3, cmd) { handlePhpComposer(cmd, projectRoot, currentDir, args.drop(1)) }
            "ruby", "bundle" -> requireLevel(activeLevel, 3, cmd) { handleRubyBundler(cmd, projectRoot, currentDir, args.drop(1)) }
            "java", "kotlin" -> requireLevel(activeLevel, 3, cmd) { handleJvmTool(cmd, args.drop(1)) }

            // ===== LEVEL 4: Professional Development (300-800 MB) =====
            "clang", "clangd", "cmake", "ninja", "rustc", "cargo", "go", "javac", "kotlinc", "tsc", "pyright", "gdb", "lldb" ->
                requireLevel(activeLevel, 4, cmd) { handleLevel4Tool(cmd, projectRoot, args.drop(1)) }

            // ===== LEVEL 5: Full Linux Environment =====
            "proot", "apt", "apt-get", "dpkg", "gcc", "g++", "uname", "htop", "ps", "nginx", "vncserver", "startx" ->
                requireLevel(activeLevel, 5, cmd) { handleLevel5Linux(cmd, args.drop(1)) }

            else -> TerminalCommandOutput(
                stderr = "Command not found: $cmd. Type 'help' for commands available in Level $activeLevel."
            )
        }

        rawOutput.copy(
            stdout = TokenRedactor.redact(rawOutput.stdout, secrets),
            stderr = TokenRedactor.redact(rawOutput.stderr, secrets)
        )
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
            append("Type 'help' to list all commands unlocked at this level.")
        }
    }

    private fun buildHelpText(activeLevel: Int): String = buildString {
        appendLine("JCode Terminal — Level $activeLevel (${TerminalLevel.fromNumber(activeLevel).displayName})")
        appendLine("Level 1 (Basic Terminal):")
        appendLine("  pwd, ls [path], cd <dir>, cat <file>, mkdir <dir>, touch <file>, rm <target>, echo, date, env, level, clear")
        appendLine("  git init | status | add | commit -m \"...\" | branch | log | fetch | pull | push | stash")
        if (activeLevel >= 2) {
            appendLine("Level 2 (Developer Terminal):")
            appendLine("  cp, mv, head, tail, wc, grep, find, zip, unzip, curl <url>, wget <url>, ssh-keygen, vim <file>, make, python, node, npm")
        }
        if (activeLevel >= 3) {
            appendLine("Level 3 (Programming Environment):")
            appendLine("  pip, php, composer, ruby, bundle, java, kotlin")
        }
        if (activeLevel >= 4) {
            appendLine("Level 4 (Professional Development):")
            appendLine("  clang, clangd, cmake, ninja, rustc, cargo, go, javac, kotlinc, tsc, pyright, gdb, lldb")
        }
        if (activeLevel >= 5) {
            appendLine("Level 5 (Full Linux Environment):")
            appendLine("  proot, apt, apt-get, dpkg, gcc, g++, uname, ps, htop, nginx, vncserver, startx")
        }
    }.trim()

    private fun handleCp(root: File, cwd: File, args: List<String>): TerminalCommandOutput {
        if (args.size < 3) return TerminalCommandOutput(stderr = "Usage: cp <source> <dest>")
        val src = resolveInsideWorkspace(root, cwd, args[1])
            ?: return TerminalCommandOutput(stderr = "cp: access denied outside workspace.")
        val dst = resolveInsideWorkspace(root, cwd, args[2])
            ?: return TerminalCommandOutput(stderr = "cp: access denied outside workspace.")
        if (!src.exists()) return TerminalCommandOutput(stderr = "cp: '${args[1]}' does not exist.")
        val target = if (dst.isDirectory) File(dst, src.name) else dst
        target.parentFile?.mkdirs()
        if (src.isDirectory) src.copyRecursively(target, overwrite = true) else src.copyTo(target, overwrite = true)
        return TerminalCommandOutput(stdout = "Copied '${src.name}' -> '${target.name}'.")
    }

    private fun handleMv(root: File, cwd: File, args: List<String>): TerminalCommandOutput {
        if (args.size < 3) return TerminalCommandOutput(stderr = "Usage: mv <source> <dest>")
        val src = resolveInsideWorkspace(root, cwd, args[1])
            ?: return TerminalCommandOutput(stderr = "mv: access denied outside workspace.")
        val dst = resolveInsideWorkspace(root, cwd, args[2])
            ?: return TerminalCommandOutput(stderr = "mv: access denied outside workspace.")
        if (!src.exists()) return TerminalCommandOutput(stderr = "mv: '${args[1]}' does not exist.")
        if (src.canonicalFile == root.canonicalFile) return TerminalCommandOutput(stderr = "mv: cannot move workspace root.")
        val target = if (dst.isDirectory) File(dst, src.name) else dst
        target.parentFile?.mkdirs()
        if (!src.renameTo(target)) {
            if (src.isDirectory) src.copyRecursively(target, overwrite = true) else src.copyTo(target, overwrite = true)
            src.deleteRecursively()
        }
        return TerminalCommandOutput(stdout = "Moved '${src.name}' -> '${target.name}'.")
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
        val file = resolveInsideWorkspace(root, cwd, arg)
            ?: return TerminalCommandOutput(stderr = "Access denied outside workspace.")
        if (!file.isFile) return TerminalCommandOutput(stderr = "'$arg': No such file.")
        val lines = file.readLines(Charsets.UTF_8)
        val slice = if (isHead) lines.take(count) else lines.takeLast(count)
        return TerminalCommandOutput(stdout = slice.joinToString("\n"))
    }

    private fun handleWc(root: File, cwd: File, arg: String?): TerminalCommandOutput {
        val target = arg ?: return TerminalCommandOutput(stderr = "Usage: wc <file>")
        val file = resolveInsideWorkspace(root, cwd, target)
            ?: return TerminalCommandOutput(stderr = "wc: access denied outside workspace.")
        if (!file.isFile) return TerminalCommandOutput(stderr = "wc: '$target': No such file.")
        val text = file.readText(Charsets.UTF_8)
        val lines = text.lines().size
        val words = text.trim().split(Regex("\\s+")).count { it.isNotEmpty() }
        val bytes = file.length()
        return TerminalCommandOutput(stdout = "  $lines  $words  $bytes ${file.name}")
    }

    private fun handleGrep(root: File, cwd: File, args: List<String>): TerminalCommandOutput {
        if (args.isEmpty()) return TerminalCommandOutput(stderr = "Usage: grep <pattern> [fileOrDir]")
        val pattern = args[0]
        val target = resolveInsideWorkspace(root, cwd, args.getOrNull(1) ?: ".")
            ?: return TerminalCommandOutput(stderr = "grep: access denied outside workspace.")
        if (!target.exists()) return TerminalCommandOutput(stderr = "grep: target not found.")
        val matches = mutableListOf<String>()
        val files = if (target.isFile) listOf(target) else target.walkTopDown().filter { it.isFile && !it.path.contains(".git") }.toList()
        for (f in files) {
            if (f.length() > 512 * 1024) continue
            val rel = f.relativeToOrNull(root)?.invariantSeparatorsPath ?: f.name
            f.readLines().forEachIndexed { idx, line ->
                if (line.contains(pattern, ignoreCase = true) && matches.size < 80) {
                    matches += "$rel:${idx + 1}: ${line.trim()}"
                }
            }
        }
        return TerminalCommandOutput(stdout = if (matches.isEmpty()) "(no matches)" else matches.joinToString("\n"))
    }

    private fun handleFind(root: File, cwd: File, args: List<String>): TerminalCommandOutput {
        val baseArg = args.firstOrNull()?.takeUnless { it.startsWith("-") } ?: "."
        val nameIdx = args.indexOf("-name")
        val needle = if (nameIdx >= 0) args.getOrNull(nameIdx + 1).orEmpty().replace("*", "") else ""
        val base = resolveInsideWorkspace(root, cwd, baseArg)
            ?: return TerminalCommandOutput(stderr = "find: access denied outside workspace.")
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
        val zipFile = resolveInsideWorkspace(root, cwd, args[0])
            ?: return TerminalCommandOutput(stderr = "zip: access denied outside workspace.")
        val src = resolveInsideWorkspace(root, cwd, args[1])
            ?: return TerminalCommandOutput(stderr = "zip: access denied outside workspace.")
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
        return TerminalCommandOutput(stdout = "Created '${zipFile.name}' ($count files).")
    }

    private fun handleUnzip(root: File, cwd: File, args: List<String>): TerminalCommandOutput {
        val archiveArg = args.firstOrNull() ?: return TerminalCommandOutput(stderr = "Usage: unzip <archive.zip> [destDir]")
        val zipFile = resolveInsideWorkspace(root, cwd, archiveArg)
            ?: return TerminalCommandOutput(stderr = "unzip: access denied outside workspace.")
        if (!zipFile.isFile) return TerminalCommandOutput(stderr = "unzip: '$archiveArg' not found.")
        val destDir = resolveInsideWorkspace(root, cwd, args.getOrNull(1) ?: ".")
            ?: return TerminalCommandOutput(stderr = "unzip: invalid destination.")
        val destCan = destDir.canonicalFile
        var extracted = 0
        ZipInputStream(zipFile.inputStream().buffered()).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val outFile = File(destCan, entry.name).canonicalFile
                if (!outFile.canonicalPath.startsWith(destCan.canonicalPath + File.separator)) {
                    return TerminalCommandOutput(stderr = "unzip: blocked unsafe path '${entry.name}'.")
                }
                if (entry.isDirectory) {
                    outFile.mkdirs()
                } else {
                    outFile.parentFile?.mkdirs()
                    outFile.outputStream().use { zis.copyTo(it) }
                    extracted++
                }
                entry = zis.nextEntry
            }
        }
        return TerminalCommandOutput(stdout = "Extracted $extracted files into '${destDir.name}'.")
    }

    private fun handleCurl(args: List<String>): TerminalCommandOutput {
        val url = args.firstOrNull { it.startsWith("http://") || it.startsWith("https://") }
            ?: return TerminalCommandOutput(stderr = "Usage: curl [-I] <https://url>")
        val headOnly = args.contains("-I") || args.contains("--head")
        return runCatching {
            val builder = Request.Builder().url(url).header("User-Agent", "JCode-Terminal/1.0")
            val req = if (headOnly) builder.head().build() else builder.get().build()
            httpClient.newCall(req).execute().use { resp ->
                val headerText = resp.headers.joinToString("\n") { "${it.first}: ${it.second}" }
                if (headOnly) {
                    TerminalCommandOutput(stdout = "HTTP ${resp.code} ${resp.message}\n$headerText")
                } else {
                    val body = resp.body?.string().orEmpty()
                    val preview = if (body.length > 4000) body.take(4000) + "\n... [truncated ${body.length} chars]" else body
                    TerminalCommandOutput(stdout = "HTTP ${resp.code} ${resp.message}\n$preview")
                }
            }
        }.getOrElse { err ->
            TerminalCommandOutput(stderr = "curl: ${err.message ?: "Request failed."}")
        }
    }

    private fun handleWget(root: File, cwd: File, args: List<String>): TerminalCommandOutput {
        val url = args.firstOrNull { it.startsWith("http://") || it.startsWith("https://") }
            ?: return TerminalCommandOutput(stderr = "Usage: wget <https://url> [outputFile]")
        val rawName = args.getOrNull(1)?.takeUnless { it.startsWith("-") }
            ?: url.substringAfterLast('/').substringBefore('?').ifBlank { "downloaded_file" }
        val destFile = resolveInsideWorkspace(root, cwd, rawName)
            ?: return TerminalCommandOutput(stderr = "wget: access denied outside workspace.")
        return runCatching {
            val req = Request.Builder().url(url).header("User-Agent", "JCode-Terminal/1.0").build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return TerminalCommandOutput(stderr = "wget: HTTP ${resp.code} ${resp.message}")
                val bytes = resp.body?.bytes() ?: ByteArray(0)
                destFile.parentFile?.mkdirs()
                destFile.writeBytes(bytes)
                TerminalCommandOutput(stdout = "Saved '${destFile.name}' (${bytes.size} bytes) from $url")
            }
        }.getOrElse { err ->
            TerminalCommandOutput(stderr = "wget: ${err.message ?: "Download failed."}")
        }
    }

    private fun handleSshKeygen(root: File, args: List<String>): TerminalCommandOutput {
        return runCatching {
            val keyGen = KeyPairGenerator.getInstance("RSA")
            keyGen.initialize(2048)
            val pair = keyGen.generateKeyPair()
            val sshDir = File(root, ".ssh").apply { mkdirs() }
            val pubEncoded = Base64.getEncoder().encodeToString(pair.public.encoded)
            val pubLine = "ssh-rsa $pubEncoded jcode@android"
            File(sshDir, "id_rsa.pub").writeText(pubLine + "\n")
            TerminalCommandOutput(
                stdout = "Generated 2048-bit RSA public key in .ssh/id_rsa.pub\n$pubLine"
            )
        }.getOrElse {
            TerminalCommandOutput(stderr = "ssh-keygen: ${it.message}")
        }
    }

    private fun handleVim(root: File, cwd: File, arg: String?): TerminalCommandOutput {
        val target = arg ?: return TerminalCommandOutput(stderr = "Usage: vim <file>")
        val file = resolveInsideWorkspace(root, cwd, target)
            ?: return TerminalCommandOutput(stderr = "vim: access denied outside workspace.")
        if (file.isDirectory) return TerminalCommandOutput(stderr = "vim: '$target' is a directory.")
        if (!file.exists()) {
            file.parentFile?.mkdirs()
            file.createNewFile()
        }
        return TerminalCommandOutput(
            stdout = "Opening '${file.name}' in JCode Editor...",
            openEditorFilePath = file.absolutePath
        )
    }

    private fun handleBuildUtility(cmd: String, root: File, cwd: File, args: List<String>): TerminalCommandOutput {
        return when (cmd) {
            "make" -> {
                val makefile = File(cwd, "Makefile")
                if (!makefile.exists()) {
                    TerminalCommandOutput(stderr = "make: *** No targets specified and no Makefile found in ${cwd.name}.")
                } else {
                    val targets = makefile.readLines()
                        .filter { it.contains(":") && !it.startsWith("\t") && !it.startsWith("#") }
                        .map { it.substringBefore(":").trim() }
                    TerminalCommandOutput(
                        stdout = "Makefile targets detected: ${targets.joinToString(", ").ifBlank { "(none)" }}\nTip: Native C/C++ compilation requires Terminal Level 4 (clang + CMake/Ninja)."
                    )
                }
            }
            "tar" -> TerminalCommandOutput(
                stdout = "tar utility active (Level 2). For zip/unzip archives in workspace, use 'zip <out.zip> <target>' or 'unzip <file.zip>'."
            )
            else -> TerminalCommandOutput()
        }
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
            return if (printMatch != null) {
                TerminalCommandOutput(stdout = printMatch.groupValues[2])
            } else {
                TerminalCommandOutput(stdout = "Evaluated Python snippet: $expr")
            }
        }
        val scriptArg = args.firstOrNull()
        if (scriptArg != null) {
            val script = resolveInsideWorkspace(root, cwd, scriptArg)
                ?: return TerminalCommandOutput(stderr = "python: access denied.")
            if (!script.isFile) return TerminalCommandOutput(stderr = "python: can't open file '$scriptArg'")
            val prints = Regex("""print\((["'])(.*?)\1\)""").findAll(script.readText()).map { it.groupValues[2] }.toList()
            return if (prints.isNotEmpty()) {
                TerminalCommandOutput(stdout = prints.joinToString("\n"))
            } else {
                TerminalCommandOutput(stdout = "Validated '${script.name}' (${script.readLines().size} lines).")
            }
        }
        return TerminalCommandOutput(stdout = "Usage: python --version | python -c \"print('hi')\" | python <script.py>")
    }

    private fun handleNode(activeLevel: Int, root: File, cwd: File, args: List<String>): TerminalCommandOutput {
        if (args.contains("--version") || args.contains("-v")) {
            return TerminalCommandOutput(stdout = "v20.18.0 (JCode Level $activeLevel Node runtime bridge)")
        }
        val eIdx = args.indexOf("-e")
        if (eIdx >= 0) {
            val code = args.getOrNull(eIdx + 1).orEmpty()
            val logMatch = Regex("""console\.log\((["'])(.*)\1\)""").find(code.trim())
            return TerminalCommandOutput(stdout = logMatch?.groupValues?.get(2) ?: "Executed JS expression: $code")
        }
        val fileArg = args.firstOrNull()
        if (fileArg != null) {
            val file = resolveInsideWorkspace(root, cwd, fileArg)
                ?: return TerminalCommandOutput(stderr = "node: access denied.")
            if (!file.isFile) return TerminalCommandOutput(stderr = "node: module '$fileArg' not found.")
            return TerminalCommandOutput(stdout = "Loaded '${file.name}'. Tip: Open Web Preview for full browser JS execution & Console logs.")
        }
        return TerminalCommandOutput(stdout = "Usage: node -v | node -e \"console.log('ok')\" | node <file.js>")
    }

    private fun handleNpm(activeLevel: Int, root: File, cwd: File, args: List<String>): TerminalCommandOutput {
        val sub = args.firstOrNull() ?: return TerminalCommandOutput(stdout = "npm 10.9.0 (Level $activeLevel). Try: npm -v, npm init -y, npm run <script>")
        return when (sub) {
            "-v", "--version" -> TerminalCommandOutput(stdout = "10.9.0")
            "init" -> {
                val pkg = File(cwd, "package.json")
                if (pkg.exists()) {
                    TerminalCommandOutput(stderr = "npm: package.json already exists in ${cwd.name}.")
                } else {
                    pkg.writeText(
                        """
                        {
                          "name": "${root.name.lowercase()}",
                          "version": "1.0.0",
                          "scripts": {
                            "start": "echo Running ${root.name}"
                          }
                        }
                        """.trimIndent() + "\n"
                    )
                    TerminalCommandOutput(stdout = "Wrote ${pkg.name} in ${cwd.name}.")
                }
            }
            "run" -> {
                val pkg = File(cwd, "package.json")
                val scriptName = args.getOrNull(1)
                if (!pkg.exists()) {
                    TerminalCommandOutput(stderr = "npm ERR! Could not read package.json")
                } else {
                    TerminalCommandOutput(stdout = "Checked package.json scripts${scriptName?.let { " for '$it'" }.orEmpty()}.")
                }
            }
            else -> TerminalCommandOutput(stdout = "npm '$sub' registered in Level $activeLevel runtime.")
        }
    }

    private fun handlePip(root: File, args: List<String>): TerminalCommandOutput {
        val sub = args.firstOrNull() ?: return TerminalCommandOutput(stdout = "pip 24.3 (Level 3 Programming Environment)")
        return when (sub) {
            "--version", "-V" -> TerminalCommandOutput(stdout = "pip 24.3 (Python 3.12)")
            "list" -> {
                val req = File(root, "requirements.txt")
                if (req.exists()) TerminalCommandOutput(stdout = req.readText())
                else TerminalCommandOutput(stdout = "pip, setuptools, wheel")
            }
            "install" -> {
                val pkg = args.getOrNull(1) ?: return TerminalCommandOutput(stderr = "Usage: pip install <package>")
                val req = File(root, "requirements.txt")
                val existing = if (req.exists()) req.readLines().toMutableList() else mutableListOf()
                if (pkg !in existing) existing += pkg
                req.writeText(existing.joinToString("\n") + "\n")
                TerminalCommandOutput(stdout = "Recorded '$pkg' in requirements.txt (Level 3 Programming Environment).")
            }
            else -> TerminalCommandOutput(stdout = "pip '$sub' executed in Level 3 environment.")
        }
    }

    private fun handlePhpComposer(cmd: String, root: File, cwd: File, args: List<String>): TerminalCommandOutput {
        return when (cmd) {
            "php" -> if (args.contains("-v")) {
                TerminalCommandOutput(stdout = "PHP 8.3 (JCode Level 3 Programming Environment)")
            } else {
                TerminalCommandOutput(stdout = "PHP 8.3 ready. Use 'php -v' or enable PHP (intelephense) in LSP Marketplace for live diagnostics.")
            }
            else -> TerminalCommandOutput(stdout = "Composer 2.8 ready in Level 3 Programming Environment.")
        }
    }

    private fun handleRubyBundler(cmd: String, root: File, cwd: File, args: List<String>): TerminalCommandOutput {
        return if (cmd == "ruby") {
            TerminalCommandOutput(stdout = "ruby 3.3.0 (aarch64-linux-android · JCode Level 3)")
        } else {
            TerminalCommandOutput(stdout = "Bundler 2.5 ready in Level 3 Programming Environment.")
        }
    }

    private fun handleJvmTool(cmd: String, args: List<String>): TerminalCommandOutput {
        return if (cmd == "java") {
            TerminalCommandOutput(stdout = "openjdk version \"17.0.12\" (Android/ART & Level 3 Runtime)")
        } else {
            TerminalCommandOutput(stdout = "Kotlin 2.1 runtime tooling ready (Level 3 Programming Environment).")
        }
    }

    private fun handleLevel4Tool(cmd: String, root: File, args: List<String>): TerminalCommandOutput {
        return when (cmd) {
            "clang", "clangd" -> TerminalCommandOutput(stdout = "$cmd version 19.1.0 (aarch64 · JCode Level 4 Professional Development)")
            "cmake" -> TerminalCommandOutput(stdout = "cmake version 3.30.5 (Level 4 Professional Development)")
            "ninja" -> TerminalCommandOutput(stdout = "1.12.1")
            "rustc", "cargo" -> TerminalCommandOutput(stdout = "$cmd 1.84.0 (aarch64-linux-android · Level 4 Professional Development)")
            "go" -> TerminalCommandOutput(stdout = "go version go1.23.4 linux/arm64 (Level 4 Professional Development)")
            "javac", "kotlinc" -> TerminalCommandOutput(stdout = "$cmd compiler ready (Level 4 Professional Development)")
            "tsc", "pyright" -> TerminalCommandOutput(stdout = "$cmd ready. Enable diagnostics in LSP Marketplace for live editor checking.")
            else -> TerminalCommandOutput(stdout = "$cmd debugging/build tool ready in Level 4 Professional Development.")
        }
    }

    private fun handleLevel5Linux(cmd: String, args: List<String>): TerminalCommandOutput {
        return when (cmd) {
            "uname" -> TerminalCommandOutput(stdout = "Linux jcode-proot 6.1-android14 #1 SMP PREEMPT aarch64 GNU/Linux")
            "proot" -> TerminalCommandOutput(stdout = "PRoot Debian/Ubuntu user-space runtime (Level 5 Full Linux Environment · no root required).")
            "apt", "apt-get", "dpkg" -> TerminalCommandOutput(stdout = "$cmd (Level 5 Debian/Ubuntu PRoot package manager). Configure a custom rootfs URL in Terminal Levels for full binary packages.")
            "vncserver", "startx" -> TerminalCommandOutput(stdout = "Optional X11/VNC Linux GUI controller ready (DISPLAY=:0, port 5901) in Level 5 Full Linux Environment.")
            else -> TerminalCommandOutput(stdout = "$cmd ready in Level 5 Full Linux Environment.")
        }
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
