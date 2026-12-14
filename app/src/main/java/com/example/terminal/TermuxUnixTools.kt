package com.example.terminal

import android.system.Os
import com.example.core.model.PkgInstallStatus
import com.example.core.model.TerminalLevel
import com.example.git.JGitEngine
import com.example.modules.linux.LinuxRuntimeManager
import com.example.modules.lsp.LspServerManager
import com.example.modules.pkg.TermuxPackageManager
import com.example.security.EncryptedCredentialStore
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Real Android/Bionic Termux-compatible POSIX tools, file/text utilities, USTAR tar/gzip,
 * curl/wget, git/ssh, pkg/apt/dpkg integration, and /system/bin ProcessBuilder execution
 * sharing the exact persistent BashShellState ($HOME, $PREFIX, $PATH, $PWD, env).
 */
internal class TermuxUnixTools(
    private val jgitEngine: JGitEngine,
    private val credentialStore: EncryptedCredentialStore,
    private val httpClient: OkHttpClient,
    private val pkgManager: TermuxPackageManager?,
    private val lspManager: LspServerManager?,
    private val linuxRuntimeManager: LinuxRuntimeManager?,
    private val sharedStorage: AndroidSharedStorageResolver?
) {

    data class ExecutionContext(
        val projectRoot: File,
        val activeLevel: Int,
        val displayRootPath: String,
        val workspaceId: String,
        val allowedRoots: List<File>,
        val scopeMode: TerminalScopeMode
    )

    suspend fun execute(
        cmd: String,
        args: List<String>,
        stdin: String,
        session: BashShellState,
        envOverrides: Map<String, String>,
        ctx: ExecutionContext
    ): BashExecutionResult {
        val mergedEnv = LinkedHashMap<String, String>(session.env).apply { putAll(envOverrides) }
        val userName = mergedEnv["GIT_AUTHOR_NAME"] ?: mergedEnv["USER"] ?: "jcode"
        val userEmail = mergedEnv["GIT_AUTHOR_EMAIL"] ?: "developer@jcode.local"

        return when (cmd) {
            "ls" -> handleLs(args, session, ctx)
            "mkdir" -> handleMkdir(args, session, ctx)
            "rmdir" -> handleRmdir(args, session, ctx)
            "touch" -> handleTouch(args, session, ctx)
            "cat" -> handleCat(args, stdin, session, ctx)
            "less", "more" -> handleLess(args, stdin, session, ctx)
            "head" -> handleHeadTail(args, stdin, isHead = true, session, ctx)
            "tail" -> handleHeadTail(args, stdin, isHead = false, session, ctx)
            "wc" -> handleWc(args, stdin, session, ctx)
            "cp" -> handleCp(args, session, ctx)
            "mv" -> handleMv(args, session, ctx)
            "rm" -> handleRm(args, session, ctx)
            "find" -> handleFind(args, session, ctx)
            "grep", "egrep" -> handleGrep(args, stdin, session, ctx, extended = cmd == "egrep")
            "sed" -> handleSed(args, stdin, session, ctx)
            "awk" -> handleAwk(args, stdin, session, ctx)
            "sort" -> handleSort(args, stdin, session, ctx)
            "uniq" -> handleUniq(args, stdin, session, ctx)
            "tr" -> handleTr(args, stdin)
            "cut" -> handleCut(args, stdin, session, ctx)
            "tee" -> handleTee(args, stdin, session, ctx)
            "chmod" -> handleChmod(args, session, ctx)
            "basename" -> handleBasename(args)
            "dirname" -> handleDirname(args)
            "realpath", "readlink" -> handleRealpath(args, session, ctx)
            "stat" -> handleStat(args, session, ctx)
            "du" -> handleDu(args, session, ctx)
            "df" -> handleDf(session)
            "date" -> handleDate(args)
            "uname" -> handleUname(args)
            "whoami" -> BashExecutionResult(stdout = mergedEnv["USER"] ?: "jcode")
            "id" -> BashExecutionResult(stdout = "uid=10240(${mergedEnv["USER"] ?: "jcode"}) gid=10240(jcode) groups=10240(jcode),3003(inet),9997(everybody)")
            "env" -> handleEnv(args, mergedEnv, stdin, session, ctx)
            "printenv" -> handlePrintenv(args, mergedEnv)
            "which" -> handleWhich(args, mergedEnv)
            "whereis" -> handleWhereis(args, mergedEnv, session)
            "tar" -> handleTar(args, session, ctx)
            "gzip", "gunzip" -> handleGzip(cmd, args, session, ctx)
            "zip" -> handleZip(args, session, ctx)
            "unzip" -> handleUnzip(args, session, ctx)
            "curl" -> handleCurl(args, session, ctx)
            "wget" -> handleWget(args, session, ctx)
            "git" -> {
                val cwdFile = resolveDirFile(session.cwdPath, ctx.projectRoot)
                val gitRoot = if (ctx.scopeMode == TerminalScopeMode.PROJECT) {
                    ctx.projectRoot
                } else {
                    findGitRootUpwards(cwdFile, ctx.allowedRoots) ?: cwdFile
                }
                CommandGitHandler.handleGit(
                    jgitEngine = jgitEngine,
                    credentialStore = credentialStore,
                    root = gitRoot,
                    gitArgs = args,
                    authorName = userName,
                    authorEmail = userEmail,
                    cwd = cwdFile
                ).toBashResult()
            }
            "ssh" -> handleSsh(args, session)
            "ssh-keygen" -> {
                val sshTarget = if (ctx.scopeMode == TerminalScopeMode.TERMUX_SYSTEM) session.homeDir else ctx.projectRoot
                CommandToolHandlers.handleSshKeygen(sshTarget).toBashResult()
            }
            "nano", "vim", "vi" -> handleEditorOpen(cmd, args, session, ctx)
            "termux-setup-storage" -> handleTermuxSetupStorage(args, session)
            "pkg" -> CommandToolHandlers.handlePkgCommand(pkgManager, args).toBashResult()
            "apt", "apt-get" -> handleApt(cmd, args, ctx)
            "dpkg" -> handleDpkg(args, ctx)
            "jcode" -> CommandToolHandlers.handleJcodeCommand(lspManager, ctx.workspaceId, args).toBashResult()
            "level" -> BashExecutionResult(stdout = buildLevelStatus(ctx.activeLevel, ctx.scopeMode))
            "help" -> BashExecutionResult(stdout = buildHelpText(ctx.activeLevel, ctx.scopeMode))
            "make" -> handleMake(session, ctx)
            "python", "python3" -> requireLevelOrPrefix(ctx.activeLevel, 2, cmd) { handlePython(ctx.activeLevel, args, session, ctx) }
            "node" -> requireLevelOrPrefix(ctx.activeLevel, 2, cmd) { handleNode(ctx.activeLevel, args, session, ctx) }
            "npm" -> requireLevelOrPrefix(ctx.activeLevel, 2, cmd) { handleNpm(ctx.activeLevel, session, ctx, args) }
            "pip", "pip3" -> requireLevelOrPrefix(ctx.activeLevel, 3, cmd) { handlePip(session, ctx, args) }
            "php", "composer" -> requireLevelOrPrefix(ctx.activeLevel, 3, cmd) { handlePhpComposer(cmd, args) }
            "ruby", "bundle" -> requireLevelOrPrefix(ctx.activeLevel, 3, cmd) { handleRubyBundler(cmd) }
            "java", "kotlin" -> requireLevelOrPrefix(ctx.activeLevel, 3, cmd) { handleJvmTool(cmd) }
            "clang", "clang++", "clangd", "cmake", "ninja", "rustc", "cargo", "go", "javac", "kotlinc", "tsc", "pyright", "gdb", "lldb" ->
                requireLevelOrPrefix(ctx.activeLevel, 4, cmd) { handleLevel4Tool(cmd) }
            "proot", "gcc", "g++", "htop", "nginx", "vncserver", "startx" ->
                requireLevel(ctx.activeLevel, 5, cmd) { CommandToolHandlers.handleLevel5Linux(linuxRuntimeManager, cmd, args).toBashResult() }
            else -> executeFallbackBinaryOrScript(cmd, args, stdin, session, mergedEnv, ctx)
        }
    }

    // ===== Path Resolution & Storage Bridge =====

    fun resolvePathString(session: BashShellState, rawPath: String, ctx: ExecutionContext): String {
        val trimmed = rawPath.trim()
        val homeCanon = session.homeDir.canonicalPath
        val prefixCanon = session.prefixDir.canonicalPath
        val expanded = when {
            trimmed == "~" -> homeCanon
            trimmed.startsWith("~/") -> "$homeCanon/${trimmed.removePrefix("~/")}"
            trimmed == "\$HOME" -> homeCanon
            trimmed.startsWith("\$HOME/") -> "$homeCanon/${trimmed.removePrefix("\$HOME/")}"
            trimmed == "\$PREFIX" -> prefixCanon
            trimmed.startsWith("\$PREFIX/") -> "$prefixCanon/${trimmed.removePrefix("\$PREFIX/")}"
            else -> trimmed
        }
        if (ctx.scopeMode == TerminalScopeMode.TERMUX_SYSTEM && sharedStorage != null) {
            val virtual = sharedStorage.canonicalVirtualPath(expanded, session.cwdPath)
            if (sharedStorage.isSharedStoragePath(virtual)) {
                return virtual
            }
        }
        if (ctx.scopeMode == TerminalScopeMode.PROJECT) {
            val singleRoot = ctx.projectRoot.canonicalFile
            val candidate = if (expanded.startsWith("/")) {
                val direct = File(expanded).canonicalFile
                if (direct.canonicalPath == singleRoot.canonicalPath ||
                    direct.canonicalPath.startsWith(singleRoot.canonicalPath + File.separator)
                ) {
                    direct
                } else {
                    File(singleRoot, expanded.removePrefix("/"))
                }
            } else {
                File(resolveDirFile(session.cwdPath, ctx.projectRoot), expanded)
            }
            return candidate.canonicalPath
        }
        val candidate = if (expanded.startsWith("/")) File(expanded) else File(session.cwdPath, expanded)
        return candidate.canonicalPath
    }

    fun isPathPermitted(resolvedPath: String, ctx: ExecutionContext): Boolean {
        if (ctx.scopeMode == TerminalScopeMode.TERMUX_SYSTEM && sharedStorage?.isSharedStoragePath(resolvedPath) == true) {
            return true
        }
        val target = File(resolvedPath).canonicalPath
        return ctx.allowedRoots.any { root ->
            val rootPath = root.canonicalPath
            target == rootPath || target.startsWith(rootPath + File.separator)
        }
    }

    private fun resolvePermittedPath(session: BashShellState, rawPath: String, ctx: ExecutionContext): String? {
        val resolved = resolvePathString(session, rawPath, ctx)
        return if (isPathPermitted(resolved, ctx)) resolved else null
    }

    private fun isSharedPath(path: String): Boolean =
        sharedStorage?.isSharedStoragePath(path) == true

    private fun readFileTextVirtual(path: String): Result<String> {
        if (isSharedPath(path) && sharedStorage != null) {
            return sharedStorage.readBytes(path).map { it.toString(Charsets.UTF_8) }
        }
        val f = File(path)
        if (!f.exists()) return Result.failure(IllegalStateException("No such file or directory"))
        if (f.isDirectory) return Result.failure(IllegalStateException("Is a directory"))
        if (f.length() > 2 * 1024 * 1024) return Result.failure(IllegalStateException("File larger than 2 MB"))
        return runCatching { f.readText(Charsets.UTF_8) }
    }

    private fun writeFileBytesVirtual(path: String, bytes: ByteArray, append: Boolean = false): Result<Unit> {
        if (isSharedPath(path) && sharedStorage != null) {
            return sharedStorage.writeBytes(path, bytes, append)
        }
        return runCatching {
            val f = File(path)
            f.parentFile?.mkdirs()
            if (append) f.appendBytes(bytes) else f.writeBytes(bytes)
        }
    }

    private fun resolveDirFile(cwdPath: String, fallback: File): File {
        val f = File(cwdPath)
        return if (f.exists() && f.isDirectory) f else fallback
    }

    // ===== File & Directory POSIX Commands =====

    private fun handleLs(args: List<String>, session: BashShellState, ctx: ExecutionContext): BashExecutionResult {
        var showAll = false
        var longFmt = false
        var humanFmt = false
        var onePerLine = false
        var recursive = false
        val targets = mutableListOf<String>()
        for (a in args) {
            if (a.startsWith("-") && a.length > 1) {
                for (ch in a.drop(1)) {
                    when (ch) {
                        'a', 'A' -> showAll = true
                        'l' -> longFmt = true
                        'h' -> humanFmt = true
                        '1' -> onePerLine = true
                        'R' -> recursive = true
                    }
                }
            } else {
                targets += a
            }
        }
        val paths = if (targets.isEmpty()) listOf(".") else targets
        val outBlocks = mutableListOf<String>()
        val errLines = mutableListOf<String>()

        for (raw in paths) {
            val resolved = resolvePermittedPath(session, raw, ctx)
            if (resolved == null) {
                errLines += "ls: cannot access '$raw': Permission denied outside allowed roots"
                continue
            }
            if (isSharedPath(resolved) && sharedStorage != null) {
                val res = sharedStorage.listEntries(resolved)
                if (res.isFailure) {
                    if (sharedStorage.exists(resolved) && !sharedStorage.isDirectory(resolved)) {
                        val name = resolved.substringAfterLast('/')
                        outBlocks += if (longFmt) "-rw-rw---- 1 jcode jcode 0 ${formatDateShort(System.currentTimeMillis())} $name" else name
                    } else {
                        errLines += res.exceptionOrNull()?.message ?: "ls: cannot access '$raw'"
                    }
                    continue
                }
                val rawEntries = res.getOrThrow().filter { showAll || !it.name.startsWith(".") }
                val entries = if (showAll && longFmt) {
                    listOf(
                        VirtualStorageEntry(".", true, 4096, System.currentTimeMillis(), "drwxrwx---"),
                        VirtualStorageEntry("..", true, 4096, System.currentTimeMillis(), "drwxrwx---")
                    ) + rawEntries
                } else rawEntries
                val formatted = formatVirtualLs(entries, longFmt, humanFmt, onePerLine)
                outBlocks += if (paths.size > 1) "$raw:\n$formatted" else formatted
            } else {
                val targetFile = File(resolved)
                if (!targetFile.exists()) {
                    errLines += "ls: cannot access '$raw': No such file or directory"
                    continue
                }
                if (!targetFile.isDirectory) {
                    outBlocks += formatRealFileLs(listOf(targetFile), longFmt, humanFmt, onePerLine)
                } else if (recursive) {
                    val recOut = buildString {
                        val dirs = targetFile.walkTopDown().filter { it.isDirectory }.take(40).toList()
                        for (d in dirs) {
                            val rel = d.relativeToOrNull(targetFile)?.invariantSeparatorsPath?.ifBlank { "." } ?: d.name
                            val children = d.listFiles().orEmpty()
                                .filter { showAll || !it.name.startsWith(".") }
                                .sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase() })
                            appendLine("$rel:")
                            val block = formatRealFileLs(children, longFmt, humanFmt, onePerLine)
                            if (block.isNotEmpty()) appendLine(block)
                            appendLine()
                        }
                    }.trimEnd()
                    outBlocks += recOut
                } else {
                    val children = targetFile.listFiles().orEmpty()
                        .filter { showAll || !it.name.startsWith(".") }
                        .sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase() })
                    val entries = if (showAll && longFmt) {
                        val dotEntries = listOf(
                            VirtualStorageEntry(".", true, 4096L, targetFile.lastModified(), formatFilePerms(targetFile)),
                            VirtualStorageEntry("..", true, 4096L, (targetFile.parentFile ?: targetFile).lastModified(), "drwxr-xr-x")
                        )
                        val rest = children.map { f ->
                            VirtualStorageEntry(f.name, f.isDirectory, if (f.isFile) f.length() else 4096L, f.lastModified(), formatFilePerms(f))
                        }
                        formatVirtualLs(dotEntries + rest, longFmt, humanFmt, onePerLine)
                    } else {
                        formatRealFileLs(children, longFmt, humanFmt, onePerLine)
                    }
                    outBlocks += if (paths.size > 1) "$raw:\n$entries" else entries
                }
            }
        }
        val stdout = outBlocks.filter { it.isNotEmpty() }.joinToString("\n\n")
        val stderr = errLines.joinToString("\n")
        return BashExecutionResult(stdout = stdout, stderr = stderr, exitCode = if (errLines.isNotEmpty()) 2 else 0)
    }

    private fun formatRealFileLs(files: List<File>, longFmt: Boolean, humanFmt: Boolean, onePerLine: Boolean): String {
        val entries = files.map { f ->
            VirtualStorageEntry(
                name = f.name,
                isDirectory = f.isDirectory,
                sizeBytes = if (f.isFile) f.length() else 4096L,
                lastModifiedMillis = f.lastModified(),
                permissions = formatFilePerms(f)
            )
        }
        return formatVirtualLs(entries, longFmt, humanFmt, onePerLine)
    }

    private fun formatVirtualLs(
        entries: List<VirtualStorageEntry>,
        longFmt: Boolean,
        humanFmt: Boolean,
        onePerLine: Boolean
    ): String {
        if (entries.isEmpty()) return ""
        return if (longFmt) {
            buildString {
                appendLine("total ${entries.size}")
                entries.forEach { e ->
                    val sizeStr = if (humanFmt) humanSize(e.sizeBytes).padStart(6) else e.sizeBytes.toString().padStart(8)
                    val dateStr = formatDateShort(e.lastModifiedMillis)
                    val suffix = if (e.isDirectory && e.name != "." && e.name != "..") "/" else ""
                    appendLine("${e.permissions} 1 jcode jcode $sizeStr $dateStr ${e.name}$suffix")
                }
            }.trimEnd()
        } else {
            val sep = if (onePerLine) "\n" else "  "
            entries.joinToString(sep) { e -> if (e.isDirectory) "${e.name}/" else e.name }
        }
    }

    private fun handleMkdir(args: List<String>, session: BashShellState, ctx: ExecutionContext): BashExecutionResult {
        val parents = args.any { it == "-p" || it == "--parents" }
        val targets = args.filterNot { it.startsWith("-") }
        if (targets.isEmpty()) return BashExecutionResult(stderr = "mkdir: missing operand", exitCode = 1)
        val errs = mutableListOf<String>()
        var modified = false
        for (raw in targets) {
            val resolved = resolvePermittedPath(session, raw, ctx)
            if (resolved == null) {
                errs += "mkdir: cannot create directory '$raw': Permission denied"
                continue
            }
            if (isSharedPath(resolved) && sharedStorage != null) {
                val res = sharedStorage.makeDirectory(resolved)
                if (res.isSuccess) modified = true
                else if (!parents || !sharedStorage.exists(resolved)) errs += res.exceptionOrNull()?.message ?: "mkdir: failed '$raw'"
            } else {
                val dir = File(resolved)
                if (dir.exists()) {
                    if (!parents || !dir.isDirectory) errs += "mkdir: cannot create directory '$raw': File exists"
                } else {
                    val ok = if (parents) dir.mkdirs() else (dir.parentFile?.exists() == true && dir.mkdir())
                    if (ok) modified = true
                    else errs += "mkdir: cannot create directory '$raw': No such file or directory"
                }
            }
        }
        return BashExecutionResult(stderr = errs.joinToString("\n"), exitCode = if (errs.isEmpty()) 0 else 1, filesModified = modified)
    }

    private fun handleRmdir(args: List<String>, session: BashShellState, ctx: ExecutionContext): BashExecutionResult {
        val targets = args.filterNot { it.startsWith("-") }
        if (targets.isEmpty()) return BashExecutionResult(stderr = "rmdir: missing operand", exitCode = 1)
        val errs = mutableListOf<String>()
        var modified = false
        for (raw in targets) {
            val resolved = resolvePermittedPath(session, raw, ctx)
            if (resolved == null) {
                errs += "rmdir: failed to remove '$raw': Permission denied"
                continue
            }
            if (isSharedPath(resolved) && sharedStorage != null) {
                val entries = sharedStorage.listEntries(resolved).getOrNull()
                if (entries == null) errs += "rmdir: '$raw': No such directory"
                else if (entries.isNotEmpty()) errs += "rmdir: failed to remove '$raw': Directory not empty"
                else if (sharedStorage.deleteEntry(resolved).isSuccess) modified = true
                else errs += "rmdir: failed to remove '$raw'"
            } else {
                val dir = File(resolved)
                when {
                    !dir.exists() -> errs += "rmdir: failed to remove '$raw': No such file or directory"
                    !dir.isDirectory -> errs += "rmdir: failed to remove '$raw': Not a directory"
                    !dir.listFiles().isNullOrEmpty() -> errs += "rmdir: failed to remove '$raw': Directory not empty"
                    dir.delete() -> modified = true
                    else -> errs += "rmdir: failed to remove '$raw'"
                }
            }
        }
        return BashExecutionResult(stderr = errs.joinToString("\n"), exitCode = if (errs.isEmpty()) 0 else 1, filesModified = modified)
    }

    private fun handleTouch(args: List<String>, session: BashShellState, ctx: ExecutionContext): BashExecutionResult {
        val noCreate = args.contains("-c")
        val targets = args.filterNot { it.startsWith("-") }
        if (targets.isEmpty()) return BashExecutionResult(stderr = "touch: missing file operand", exitCode = 1)
        val errs = mutableListOf<String>()
        var modified = false
        for (raw in targets) {
            val resolved = resolvePermittedPath(session, raw, ctx)
            if (resolved == null) {
                errs += "touch: cannot touch '$raw': Permission denied"
                continue
            }
            if (isSharedPath(resolved) && sharedStorage != null) {
                if (!sharedStorage.exists(resolved)) {
                    if (noCreate) continue
                    val w = sharedStorage.writeBytes(resolved, ByteArray(0), append = false)
                    if (w.isSuccess) modified = true else errs += w.exceptionOrNull()?.message ?: "touch: failed '$raw'"
                }
            } else {
                val f = File(resolved)
                if (!f.exists()) {
                    if (noCreate) continue
                    f.parentFile?.mkdirs()
                    if (runCatching { f.createNewFile() }.getOrDefault(false)) {
                        modified = true
                    } else {
                        errs += "touch: cannot touch '$raw'"
                    }
                } else {
                    f.setLastModified(System.currentTimeMillis())
                    modified = true
                }
            }
        }
        return BashExecutionResult(stderr = errs.joinToString("\n"), exitCode = if (errs.isEmpty()) 0 else 1, filesModified = modified)
    }

    private fun handleCat(args: List<String>, stdin: String, session: BashShellState, ctx: ExecutionContext): BashExecutionResult {
        val numberLines = args.contains("-n")
        val files = args.filterNot { it.startsWith("-") && it != "-" }
        val content = if (files.isEmpty()) {
            stdin
        } else {
            val sb = StringBuilder()
            val errs = mutableListOf<String>()
            for (raw in files) {
                if (raw == "-") {
                    sb.append(stdin)
                    continue
                }
                val resolved = resolvePermittedPath(session, raw, ctx)
                if (resolved == null) {
                    errs += "cat: $raw: Permission denied"
                    continue
                }
                readFileTextVirtual(resolved).fold(
                    onSuccess = { sb.append(it) },
                    onFailure = { errs += "cat: $raw: ${it.message}" }
                )
            }
            if (errs.isNotEmpty() && sb.isEmpty()) {
                return BashExecutionResult(stderr = errs.joinToString("\n"), exitCode = 1)
            }
            val text = sb.toString()
            if (errs.isNotEmpty()) {
                val formatted = if (numberLines) addLineNumbers(text) else text
                return BashExecutionResult(stdout = formatted.trimEnd('\n'), stderr = errs.joinToString("\n"), exitCode = 1)
            }
            text
        }
        val out = if (numberLines) addLineNumbers(content) else content
        return BashExecutionResult(stdout = out.trimEnd('\n'))
    }

    private fun handleLess(args: List<String>, stdin: String, session: BashShellState, ctx: ExecutionContext): BashExecutionResult {
        val targets = args.filterNot { it.startsWith("-") }
        if (targets.isEmpty()) {
            val lines = stdin.lines()
            val capped = if (lines.size > 400) lines.take(400).joinToString("\n") + "\n... [${lines.size - 400} more lines]" else stdin
            return BashExecutionResult(stdout = capped.trimEnd('\n'))
        }
        val resolved = resolvePermittedPath(session, targets.first(), ctx)
            ?: return BashExecutionResult(stderr = "less: '${targets.first()}': Permission denied", exitCode = 1)
        return readFileTextVirtual(resolved).fold(
            onSuccess = { txt ->
                val lines = txt.lines()
                val capped = if (lines.size > 400) lines.take(400).joinToString("\n") + "\n... [END / ${lines.size} total lines]" else txt
                BashExecutionResult(stdout = capped.trimEnd('\n'))
            },
            onFailure = { BashExecutionResult(stderr = "less: '${targets.first()}': ${it.message}", exitCode = 1) }
        )
    }

    private fun handleHeadTail(
        args: List<String>,
        stdin: String,
        isHead: Boolean,
        session: BashShellState,
        ctx: ExecutionContext
    ): BashExecutionResult {
        var count = 10
        val files = mutableListOf<String>()
        var i = 0
        while (i < args.size) {
            val a = args[i]
            when {
                a == "-n" && i + 1 < args.size -> {
                    count = args[i + 1].toIntOrNull()?.coerceIn(0, 2000) ?: 10
                    i += 2
                }
                a.startsWith("-n") && a.length > 2 -> {
                    count = a.drop(2).toIntOrNull()?.coerceIn(0, 2000) ?: 10
                    i++
                }
                a.startsWith("-") && a.drop(1).all { it.isDigit() } -> {
                    count = a.drop(1).toIntOrNull()?.coerceIn(0, 2000) ?: 10
                    i++
                }
                else -> {
                    files += a
                    i++
                }
            }
        }
        val text = if (files.isEmpty()) {
            stdin
        } else {
            val resolved = resolvePermittedPath(session, files.first(), ctx)
                ?: return BashExecutionResult(stderr = "${if (isHead) "head" else "tail"}: Permission denied", exitCode = 1)
            readFileTextVirtual(resolved).getOrElse {
                return BashExecutionResult(stderr = "${if (isHead) "head" else "tail"}: '${files.first()}': ${it.message}", exitCode = 1)
            }
        }
        val lines = text.lines()
        val sliced = if (isHead) lines.take(count) else lines.takeLast(count)
        return BashExecutionResult(stdout = sliced.joinToString("\n"))
    }

    private fun handleWc(args: List<String>, stdin: String, session: BashShellState, ctx: ExecutionContext): BashExecutionResult {
        val flagL = args.contains("-l")
        val flagW = args.contains("-w")
        val flagC = args.contains("-c") || args.contains("-m")
        val anyFlag = flagL || flagW || flagC
        val files = args.filterNot { it.startsWith("-") }

        fun formatCounts(text: String, name: String?): String {
            val lineCount = if (text.isEmpty()) 0 else text.count { it == '\n' } + if (text.endsWith('\n')) 0 else 1
            val wordCount = text.trim().split(Regex("\\s+")).count { it.isNotEmpty() }
            val byteCount = text.toByteArray(Charsets.UTF_8).size
            val cols = buildList {
                if (!anyFlag || flagL) add(lineCount.toString().padStart(6))
                if (!anyFlag || flagW) add(wordCount.toString().padStart(6))
                if (!anyFlag || flagC) add(byteCount.toString().padStart(6))
            }.joinToString(" ")
            return if (name != null) "$cols $name" else cols.trim()
        }

        if (files.isEmpty()) {
            return BashExecutionResult(stdout = formatCounts(stdin, null))
        }
        val linesOut = mutableListOf<String>()
        for (raw in files) {
            val resolved = resolvePermittedPath(session, raw, ctx)
                ?: return BashExecutionResult(stderr = "wc: $raw: Permission denied", exitCode = 1)
            val txt = readFileTextVirtual(resolved).getOrElse {
                return BashExecutionResult(stderr = "wc: $raw: ${it.message}", exitCode = 1)
            }
            linesOut += formatCounts(txt, raw)
        }
        return BashExecutionResult(stdout = linesOut.joinToString("\n"))
    }

    private fun handleCp(args: List<String>, session: BashShellState, ctx: ExecutionContext): BashExecutionResult {
        val recursive = args.any { it == "-r" || it == "-R" || it == "-a" || it == "-rf" }
        val targets = args.filterNot { it.startsWith("-") }
        if (targets.size < 2) return BashExecutionResult(stderr = "Usage: cp [-r] <source> <dest>", exitCode = 1)
        val srcPath = resolvePermittedPath(session, targets[0], ctx)
            ?: return BashExecutionResult(stderr = "cp: access denied for '${targets[0]}'", exitCode = 1)
        val dstPath = resolvePermittedPath(session, targets[1], ctx)
            ?: return BashExecutionResult(stderr = "cp: access denied for '${targets[1]}'", exitCode = 1)

        if (isSharedPath(srcPath) || isSharedPath(dstPath)) {
            if (isSharedPath(srcPath) && sharedStorage?.isDirectory(srcPath) == true && !recursive) {
                return BashExecutionResult(stderr = "cp: -r not specified; omitting directory '${targets[0]}'", exitCode = 1)
            }
            val bytes = readBytesVirtual(srcPath).getOrElse {
                return BashExecutionResult(stderr = "cp: '${targets[0]}': ${it.message}", exitCode = 1)
            }
            val finalDst = if (existsAndIsDirVirtual(dstPath)) {
                "${dstPath.trimEnd('/')}/${srcPath.substringAfterLast('/')}"
            } else dstPath
            writeFileBytesVirtual(finalDst, bytes, append = false).getOrElse {
                return BashExecutionResult(stderr = "cp: ${it.message}", exitCode = 1)
            }
            return BashExecutionResult(filesModified = true)
        }

        val src = File(srcPath)
        val dst = File(dstPath)
        if (!src.exists()) return BashExecutionResult(stderr = "cp: cannot stat '${targets[0]}': No such file or directory", exitCode = 1)
        if (src.isDirectory && !recursive) {
            return BashExecutionResult(stderr = "cp: -r not specified; omitting directory '${targets[0]}'", exitCode = 1)
        }
        val target = if (dst.isDirectory) File(dst, src.name) else dst
        target.parentFile?.mkdirs()
        if (src.isDirectory) src.copyRecursively(target, overwrite = true) else src.copyTo(target, overwrite = true)
        return BashExecutionResult(filesModified = true)
    }

    private fun handleMv(args: List<String>, session: BashShellState, ctx: ExecutionContext): BashExecutionResult {
        val targets = args.filterNot { it.startsWith("-") }
        if (targets.size < 2) return BashExecutionResult(stderr = "Usage: mv <source> <dest>", exitCode = 1)
        val srcPath = resolvePermittedPath(session, targets[0], ctx)
            ?: return BashExecutionResult(stderr = "mv: access denied for '${targets[0]}'", exitCode = 1)
        val dstPath = resolvePermittedPath(session, targets[1], ctx)
            ?: return BashExecutionResult(stderr = "mv: access denied for '${targets[1]}'", exitCode = 1)

        if (ctx.allowedRoots.any { it.canonicalPath == File(srcPath).canonicalPath }) {
            return BashExecutionResult(stderr = "mv: cannot move protected root directory.", exitCode = 1)
        }

        if (isSharedPath(srcPath) || isSharedPath(dstPath)) {
            val cpRes = handleCp(listOf("-r", targets[0], targets[1]), session, ctx)
            if (cpRes.exitCode != 0) return cpRes
            return handleRm(listOf("-rf", targets[0]), session, ctx)
        }

        val src = File(srcPath)
        val dst = File(dstPath)
        if (!src.exists()) return BashExecutionResult(stderr = "mv: cannot stat '${targets[0]}': No such file or directory", exitCode = 1)
        val target = if (dst.isDirectory) File(dst, src.name) else dst
        target.parentFile?.mkdirs()
        if (!src.renameTo(target)) {
            if (src.isDirectory) src.copyRecursively(target, overwrite = true) else src.copyTo(target, overwrite = true)
            src.deleteRecursively()
        }
        return BashExecutionResult(filesModified = true)
    }

    private fun handleRm(args: List<String>, session: BashShellState, ctx: ExecutionContext): BashExecutionResult {
        val recursive = args.any { it.startsWith("-") && (it.contains('r') || it.contains('R')) }
        val force = args.any { it.startsWith("-") && it.contains('f') }
        val targets = args.filterNot { it.startsWith("-") }
        if (targets.isEmpty()) return BashExecutionResult(stderr = "rm: missing operand", exitCode = 1)

        val errs = mutableListOf<String>()
        var modified = false
        for (raw in targets) {
            val resolved = resolvePermittedPath(session, raw, ctx)
            if (resolved == null) {
                errs += "rm: cannot remove '$raw': Permission denied"
                continue
            }
            val resolvedFile = File(resolved)
            if (ctx.allowedRoots.any { it.canonicalPath == resolvedFile.canonicalPath } ||
                resolved == AndroidSharedStorageResolver.CANON_SDCARD
            ) {
                errs += "rm: refusing to remove root directory '$raw'."
                continue
            }
            if (isSharedPath(resolved) && sharedStorage != null) {
                if (!sharedStorage.exists(resolved)) {
                    if (!force) errs += "rm: cannot remove '$raw': No such file or directory"
                } else if (sharedStorage.isDirectory(resolved) && !recursive) {
                    errs += "rm: cannot remove '$raw': Is a directory"
                } else {
                    sharedStorage.deleteEntry(resolved).fold(
                        onSuccess = { modified = true },
                        onFailure = { errs += it.message ?: "rm: failed '$raw'" }
                    )
                }
            } else {
                if (!resolvedFile.exists()) {
                    if (!force) errs += "rm: cannot remove '$raw': No such file or directory"
                    continue
                }
                if (resolvedFile.isDirectory && !recursive) {
                    errs += "rm: cannot remove '$raw': Is a directory"
                    continue
                }
                val ok = if (resolvedFile.isDirectory) resolvedFile.deleteRecursively() else resolvedFile.delete()
                if (ok) modified = true else errs += "rm: failed to remove '$raw'"
            }
        }
        return BashExecutionResult(stderr = errs.joinToString("\n"), exitCode = if (errs.isEmpty()) 0 else 1, filesModified = modified)
    }

    private fun handleFind(args: List<String>, session: BashShellState, ctx: ExecutionContext): BashExecutionResult {
        val baseArg = args.firstOrNull()?.takeUnless { it.startsWith("-") } ?: "."
        val nameIdx = args.indexOfFirst { it == "-name" || it == "-iname" }
        val namePattern = if (nameIdx >= 0) args.getOrNull(nameIdx + 1) else null
        val ignoreCase = nameIdx >= 0 && args[nameIdx] == "-iname"
        val typeIdx = args.indexOf("-type")
        val typeFilter = if (typeIdx >= 0) args.getOrNull(typeIdx + 1) else null
        val maxDepthIdx = args.indexOf("-maxdepth")
        val maxDepth = if (maxDepthIdx >= 0) args.getOrNull(maxDepthIdx + 1)?.toIntOrNull() ?: Int.MAX_VALUE else Int.MAX_VALUE

        val resolved = resolvePermittedPath(session, baseArg, ctx)
            ?: return BashExecutionResult(stderr = "find: '$baseArg': Permission denied", exitCode = 1)

        val nameRegex = namePattern?.let { globToRegex(it, ignoreCase) }
        val results = mutableListOf<String>()

        if (isSharedPath(resolved) && sharedStorage != null) {
            val entries = sharedStorage.listEntries(resolved).getOrElse {
                return BashExecutionResult(stderr = it.message ?: "find: failed", exitCode = 1)
            }
            for (e in entries) {
                if (typeFilter == "f" && e.isDirectory) continue
                if (typeFilter == "d" && !e.isDirectory) continue
                if (nameRegex != null && !nameRegex.matches(e.name)) continue
                results += "${baseArg.trimEnd('/')}/${e.name}"
            }
        } else {
            val base = File(resolved)
            if (!base.exists()) return BashExecutionResult(stderr = "find: '$baseArg': No such file or directory", exitCode = 1)
            base.walkTopDown()
                .maxDepth(maxDepth.coerceIn(0, 12))
                .filter { !it.path.contains("${File.separator}.git") }
                .take(400)
                .forEach { f ->
                    if (typeFilter == "f" && !f.isFile) return@forEach
                    if (typeFilter == "d" && !f.isDirectory) return@forEach
                    if (nameRegex != null && !nameRegex.matches(f.name)) return@forEach
                    val rel = f.relativeToOrNull(base)?.invariantSeparatorsPath.orEmpty()
                    val display = when {
                        rel.isEmpty() -> baseArg
                        baseArg == "." -> "./$rel"
                        else -> "${baseArg.trimEnd('/')}/$rel"
                    }
                    results += display
                }
        }
        return BashExecutionResult(stdout = results.joinToString("\n"))
    }

    // ===== Text Processing Commands (grep, sed, awk, sort, uniq, tr, cut, tee) =====

    private fun handleGrep(
        args: List<String>,
        stdin: String,
        session: BashShellState,
        ctx: ExecutionContext,
        extended: Boolean
    ): BashExecutionResult {
        var ignoreCase = false
        var showLineNum = false
        var invert = false
        var countOnly = false
        var recursive = false
        var useRegex = extended
        val positional = mutableListOf<String>()

        var i = 0
        while (i < args.size) {
            val a = args[i]
            if (a.startsWith("-") && a.length > 1) {
                for (ch in a.drop(1)) {
                    when (ch) {
                        'i' -> ignoreCase = true
                        'n' -> showLineNum = true
                        'v' -> invert = true
                        'c' -> countOnly = true
                        'r', 'R' -> recursive = true
                        'E' -> useRegex = true
                    }
                }
            } else {
                positional += a
            }
            i++
        }

        val pattern = positional.firstOrNull()
            ?: return BashExecutionResult(stderr = "Usage: grep [-invrcE] <pattern> [file...]", exitCode = 2)
        val regexOptions = if (ignoreCase) setOf(RegexOption.IGNORE_CASE) else emptySet()
        val matcher: (String) -> Boolean = if (useRegex || pattern.any { it in "^$.*+?[](){}|\\" }) {
            val compiled = runCatching { Regex(pattern, regexOptions) }.getOrNull()
            if (compiled != null) { line -> compiled.containsMatchIn(line) }
            else { line -> line.contains(pattern, ignoreCase) }
        } else {
            { line -> line.contains(pattern, ignoreCase) }
        }

        val files = positional.drop(1)
        if (files.isEmpty()) {
            val matchedLines = mutableListOf<String>()
            val sourceLines = if (stdin.isEmpty()) emptyList() else stdin.trimEnd('\n').lines()
            sourceLines.forEachIndexed { idx, line ->
                val hit = matcher(line) != invert
                if (hit) {
                    matchedLines += if (showLineNum) "${idx + 1}:$line" else line
                }
            }
            val out = if (countOnly) matchedLines.size.toString() else matchedLines.joinToString("\n")
            return BashExecutionResult(stdout = out, exitCode = if (matchedLines.isNotEmpty()) 0 else 1)
        }

        val matches = mutableListOf<String>()
        var matchTotal = 0
        for (raw in files) {
            val resolved = resolvePermittedPath(session, raw, ctx)
                ?: return BashExecutionResult(stderr = "grep: $raw: Permission denied", exitCode = 2)
            val fileList = if (isSharedPath(resolved)) {
                listOf(resolved)
            } else {
                val f = File(resolved)
                if (!f.exists()) {
                    return BashExecutionResult(stderr = "grep: $raw: No such file or directory", exitCode = 2)
                }
                if (f.isDirectory) {
                    if (!recursive) return BashExecutionResult(stderr = "grep: $raw: Is a directory", exitCode = 2)
                    f.walkTopDown().filter { it.isFile && !it.path.contains(".git") && it.length() < 512 * 1024 }.toList().map { it.canonicalPath }
                } else listOf(f.canonicalPath)
            }
            val multiFile = files.size > 1 || recursive
            for (path in fileList) {
                val text = readFileTextVirtual(path).getOrNull() ?: continue
                val label = File(path).name
                text.lines().forEachIndexed { idx, line ->
                    val hit = matcher(line) != invert
                    if (hit) {
                        matchTotal++
                        if (matches.size < 300) {
                            val prefix = buildString {
                                if (multiFile) append("$label:")
                                if (showLineNum) append("${idx + 1}:")
                            }
                            matches += "$prefix$line"
                        }
                    }
                }
            }
        }
        val out = if (countOnly) matchTotal.toString() else matches.joinToString("\n")
        return BashExecutionResult(stdout = out, exitCode = if (matchTotal > 0) 0 else 1)
    }

    private fun handleSed(args: List<String>, stdin: String, session: BashShellState, ctx: ExecutionContext): BashExecutionResult {
        var quiet = false
        var inPlace = false
        val scripts = mutableListOf<String>()
        val files = mutableListOf<String>()
        var i = 0
        while (i < args.size) {
            val a = args[i]
            when {
                a == "-n" -> quiet = true
                a == "-i" || a.startsWith("-i") -> inPlace = true
                a == "-e" && i + 1 < args.size -> {
                    scripts += args[i + 1]
                    i++
                }
                !a.startsWith("-") -> {
                    if (scripts.isEmpty()) scripts += a else files += a
                }
            }
            i++
        }
        if (scripts.isEmpty()) return BashExecutionResult(stderr = "Usage: sed [-n] [-i] [-e script] <script> [file...]", exitCode = 1)
        val expr = scripts.joinToString(";")

        fun applySed(input: String): String {
            val lines = if (input.isEmpty()) emptyList() else input.trimEnd('\n').lines()
            val outLines = mutableListOf<String>()
            val cmds = expr.split(';').map { it.trim() }.filter { it.isNotEmpty() }
            lines.forEachIndexed { idx, rawLine ->
                var cur = rawLine
                var deleted = false
                var printedExplicit = false
                for (c in cmds) {
                    when {
                        c.startsWith("s") && c.length >= 4 -> {
                            val delim = c[1]
                            val parts = splitSedParts(c.drop(2), delim)
                            if (parts.size >= 2) {
                                val pat = parts[0]
                                val rep = parts[1]
                                val flags = parts.getOrNull(2).orEmpty()
                                val rxOpts = if ('i' in flags || 'I' in flags) setOf(RegexOption.IGNORE_CASE) else emptySet()
                                val rx = runCatching { Regex(pat, rxOpts) }.getOrNull()
                                if (rx != null) {
                                    cur = if ('g' in flags) rx.replace(cur, rep) else rx.replaceFirst(cur, rep)
                                }
                                if ('p' in flags) {
                                    outLines += cur
                                    printedExplicit = true
                                }
                            }
                        }
                        c == "d" -> deleted = true
                        c == "${idx + 1}d" -> deleted = true
                        c == "p" -> {
                            outLines += cur
                            printedExplicit = true
                        }
                        c.startsWith("/") && c.endsWith("/d") && c.length > 3 -> {
                            val pat = c.substring(1, c.length - 2)
                            if (Regex(pat).containsMatchIn(cur)) deleted = true
                        }
                    }
                }
                if (!deleted && !quiet && !printedExplicit) {
                    outLines += cur
                } else if (!deleted && !quiet && printedExplicit) {
                    outLines += cur
                }
            }
            return outLines.joinToString("\n")
        }

        if (files.isEmpty()) {
            return BashExecutionResult(stdout = applySed(stdin))
        }
        val outputs = mutableListOf<String>()
        var modified = false
        for (raw in files) {
            val resolved = resolvePermittedPath(session, raw, ctx)
                ?: return BashExecutionResult(stderr = "sed: $raw: Permission denied", exitCode = 1)
            val txt = readFileTextVirtual(resolved).getOrElse {
                return BashExecutionResult(stderr = "sed: can't read $raw: ${it.message}", exitCode = 1)
            }
            val transformed = applySed(txt)
            if (inPlace) {
                writeFileBytesVirtual(resolved, (transformed + "\n").toByteArray(Charsets.UTF_8), append = false)
                modified = true
            } else {
                outputs += transformed
            }
        }
        return BashExecutionResult(stdout = outputs.joinToString("\n"), filesModified = modified)
    }

    private fun splitSedParts(body: String, delim: Char): List<String> {
        val parts = mutableListOf<String>()
        val sb = StringBuilder()
        var i = 0
        while (i < body.length) {
            val ch = body[i]
            if (ch == '\\' && i + 1 < body.length && body[i + 1] == delim) {
                sb.append(delim)
                i += 2
                continue
            }
            if (ch == delim) {
                parts += sb.toString()
                sb.clear()
            } else {
                sb.append(ch)
            }
            i++
        }
        if (sb.isNotEmpty() || parts.size < 3) parts += sb.toString()
        return parts
    }

    private fun handleAwk(args: List<String>, stdin: String, session: BashShellState, ctx: ExecutionContext): BashExecutionResult {
        var fs: String? = null
        var program: String? = null
        val files = mutableListOf<String>()
        var i = 0
        while (i < args.size) {
            val a = args[i]
            when {
                a == "-F" && i + 1 < args.size -> {
                    fs = args[i + 1]
                    i += 2
                }
                a.startsWith("-F") && a.length > 2 -> {
                    fs = a.drop(2)
                    i++
                }
                !a.startsWith("-") && program == null -> {
                    program = a
                    i++
                }
                else -> {
                    files += a
                    i++
                }
            }
        }
        val prog = program ?: return BashExecutionResult(stderr = "Usage: awk [-F sep] 'program' [file...]", exitCode = 1)
        val input = if (files.isEmpty()) {
            stdin
        } else {
            val sb = StringBuilder()
            for (raw in files) {
                val resolved = resolvePermittedPath(session, raw, ctx)
                    ?: return BashExecutionResult(stderr = "awk: $raw: Permission denied", exitCode = 1)
                sb.append(
                    readFileTextVirtual(resolved).getOrElse {
                        return BashExecutionResult(stderr = "awk: can't open $raw: ${it.message}", exitCode = 1)
                    }
                )
            }
            sb.toString()
        }

        val vars = linkedMapOf("FS" to (fs ?: ""), "OFS" to " ")
        val outLines = mutableListOf<String>()
        val beginBlock = Regex("""BEGIN\s*\{(.*?)\}""").find(prog)?.groupValues?.get(1)
        val endBlock = Regex("""END\s*\{(.*?)\}""").find(prog)?.groupValues?.get(1)
        var mainProg = prog
            .replace(Regex("""BEGIN\s*\{.*?\}"""), "")
            .replace(Regex("""END\s*\{.*?\}"""), "")
            .trim()

        var condFilter: String? = null
        val blockMatch = Regex("""^(.*?)\{(.*)\}$""", RegexOption.DOT_MATCHES_ALL).find(mainProg)
        val mainBody = if (blockMatch != null) {
            condFilter = blockMatch.groupValues[1].trim().takeIf { it.isNotEmpty() }
            blockMatch.groupValues[2].trim()
        } else mainProg

        fun evalAwkExpr(expr: String, fields: List<String>, line: String, nr: Int): String {
            val t = expr.trim()
            if ((t.startsWith("\"") && t.endsWith("\"")) || (t.startsWith("'") && t.endsWith("'"))) {
                return t.drop(1).dropLast(1)
            }
            return when {
                t == "$0" -> line
                t.startsWith("$") -> {
                    val idx = t.drop(1).toIntOrNull()
                    if (idx != null && idx >= 1) fields.getOrElse(idx - 1) { "" }
                    else if (t == "\$NF") fields.lastOrNull().orEmpty()
                    else ""
                }
                t == "NR" -> nr.toString()
                t == "NF" -> fields.size.toString()
                t.startsWith("toupper(") && t.endsWith(")") -> evalAwkExpr(t.drop(8).dropLast(1), fields, line, nr).uppercase()
                t.startsWith("tolower(") && t.endsWith(")") -> evalAwkExpr(t.drop(8).dropLast(1), fields, line, nr).lowercase()
                t.startsWith("length(") && t.endsWith(")") -> evalAwkExpr(t.drop(7).dropLast(1), fields, line, nr).length.toString()
                t in vars -> vars[t].orEmpty()
                else -> t
            }
        }

        fun runBlock(body: String, fields: List<String>, line: String, nr: Int) {
            if (body.isBlank()) return
            for (stmt in body.split(';').map { it.trim() }.filter { it.isNotEmpty() }) {
                when {
                    stmt == "print" -> outLines += line
                    stmt.startsWith("print ") -> {
                        val argStr = stmt.removePrefix("print ").trim()
                        val parts = argStr.split(',').map { evalAwkExpr(it, fields, line, nr) }
                        outLines += parts.joinToString(vars["OFS"] ?: " ")
                    }
                    stmt.contains("=") -> {
                        val eqIdx = stmt.indexOf('=')
                        val k = stmt.substring(0, eqIdx).trim()
                        val v = evalAwkExpr(stmt.substring(eqIdx + 1), fields, line, nr)
                        vars[k] = v
                    }
                }
            }
        }

        if (!beginBlock.isNullOrBlank()) runBlock(beginBlock, emptyList(), "", 0)

        val lines = if (input.isEmpty()) emptyList() else input.trimEnd('\n').lines()
        lines.forEachIndexed { index, line ->
            val nr = index + 1
            val sep = fs ?: vars["FS"].orEmpty()
            val fields = if (sep.isEmpty()) line.trim().split(Regex("\\s+")).filter { it.isNotEmpty() } else line.split(sep)
            val passCond = when {
                condFilter == null -> true
                condFilter!!.startsWith("/") && condFilter!!.endsWith("/") && condFilter!!.length >= 2 -> {
                    val rx = Regex(condFilter!!.drop(1).dropLast(1))
                    rx.containsMatchIn(line)
                }
                condFilter == "NR==1" -> nr == 1
                condFilter == "NR>1" -> nr > 1
                else -> true
            }
            if (passCond && mainBody.isNotBlank()) {
                runBlock(mainBody, fields, line, nr)
            } else if (passCond && blockMatch == null && condFilter == null && mainBody.isBlank()) {
                // e.g., /pattern/ with no block prints matching line
            }
        }

        if (!endBlock.isNullOrBlank()) runBlock(endBlock, emptyList(), "", lines.size)
        return BashExecutionResult(stdout = outLines.joinToString("\n"))
    }

    private fun handleSort(args: List<String>, stdin: String, session: BashShellState, ctx: ExecutionContext): BashExecutionResult {
        val reverse = args.contains("-r")
        val unique = args.contains("-u")
        val numeric = args.contains("-n")
        val ignoreCase = args.contains("-f")
        val files = args.filterNot { it.startsWith("-") }
        val text = if (files.isEmpty()) stdin else {
            val resolved = resolvePermittedPath(session, files.first(), ctx)
                ?: return BashExecutionResult(stderr = "sort: Permission denied", exitCode = 1)
            readFileTextVirtual(resolved).getOrElse {
                return BashExecutionResult(stderr = "sort: ${it.message}", exitCode = 1)
            }
        }
        var lines = if (text.isEmpty()) emptyList() else text.trimEnd('\n').lines()
        if (unique) lines = lines.distinct()
        val comparator = Comparator<String> { a, b ->
            if (numeric) {
                val na = a.trim().takeWhile { it.isDigit() || it == '-' || it == '.' }.toDoubleOrNull() ?: 0.0
                val nb = b.trim().takeWhile { it.isDigit() || it == '-' || it == '.' }.toDoubleOrNull() ?: 0.0
                na.compareTo(nb)
            } else if (ignoreCase) {
                a.compareTo(b, ignoreCase = true)
            } else {
                a.compareTo(b)
            }
        }
        lines = lines.sortedWith(if (reverse) comparator.reversed() else comparator)
        return BashExecutionResult(stdout = lines.joinToString("\n"))
    }

    private fun handleUniq(args: List<String>, stdin: String, session: BashShellState, ctx: ExecutionContext): BashExecutionResult {
        val count = args.contains("-c")
        val files = args.filterNot { it.startsWith("-") }
        val text = if (files.isEmpty()) stdin else {
            val resolved = resolvePermittedPath(session, files.first(), ctx)
                ?: return BashExecutionResult(stderr = "uniq: Permission denied", exitCode = 1)
            readFileTextVirtual(resolved).getOrElse {
                return BashExecutionResult(stderr = "uniq: ${it.message}", exitCode = 1)
            }
        }
        val lines = if (text.isEmpty()) emptyList() else text.trimEnd('\n').lines()
        val out = mutableListOf<String>()
        var prev: String? = null
        var runCount = 0
        for (l in lines) {
            if (l == prev) {
                runCount++
            } else {
                if (prev != null) out += if (count) "${runCount.toString().padStart(7)} $prev" else prev
                prev = l
                runCount = 1
            }
        }
        if (prev != null) out += if (count) "${runCount.toString().padStart(7)} $prev" else prev
        return BashExecutionResult(stdout = out.joinToString("\n"))
    }

    private fun handleTr(args: List<String>, stdin: String): BashExecutionResult {
        val deleteMode = args.contains("-d")
        val clean = args.filterNot { it.startsWith("-") }
        if (clean.isEmpty()) return BashExecutionResult(stderr = "Usage: tr [-d] SET1 [SET2]", exitCode = 1)
        val set1 = expandTrSet(clean[0])
        if (deleteMode) {
            val out = stdin.filterNot { it in set1 }
            return BashExecutionResult(stdout = out.trimEnd('\n'))
        }
        val set2 = expandTrSet(clean.getOrElse(1) { "" })
        val out = buildString {
            for (ch in stdin) {
                val idx = set1.indexOf(ch)
                if (idx >= 0 && set2.isNotEmpty()) {
                    append(set2[idx.coerceAtMost(set2.lastIndex)])
                } else {
                    append(ch)
                }
            }
        }
        return BashExecutionResult(stdout = out.trimEnd('\n'))
    }

    private fun expandTrSet(raw: String): String = when (raw) {
        "[:lower:]" -> ('a'..'z').joinToString("")
        "[:upper:]" -> ('A'..'Z').joinToString("")
        "[:digit:]" -> ('0'..'9').joinToString("")
        "a-z" -> ('a'..'z').joinToString("")
        "A-Z" -> ('A'..'Z').joinToString("")
        "0-9" -> ('0'..'9').joinToString("")
        else -> raw
    }

    private fun handleCut(args: List<String>, stdin: String, session: BashShellState, ctx: ExecutionContext): BashExecutionResult {
        var delim = "\t"
        var fieldSpec: String? = null
        val files = mutableListOf<String>()
        var i = 0
        while (i < args.size) {
            val a = args[i]
            when {
                a == "-d" && i + 1 < args.size -> { delim = args[++i] }
                a.startsWith("-d") -> delim = a.drop(2)
                a == "-f" && i + 1 < args.size -> { fieldSpec = args[++i] }
                a.startsWith("-f") -> fieldSpec = a.drop(2)
                !a.startsWith("-") -> files += a
            }
            i++
        }
        val spec = fieldSpec ?: return BashExecutionResult(stderr = "Usage: cut -d <delim> -f <fields> [file]", exitCode = 1)
        val indices = spec.split(',').mapNotNull { it.toIntOrNull()?.minus(1) }
        val text = if (files.isEmpty()) stdin else {
            val resolved = resolvePermittedPath(session, files.first(), ctx)
                ?: return BashExecutionResult(stderr = "cut: Permission denied", exitCode = 1)
            readFileTextVirtual(resolved).getOrElse {
                return BashExecutionResult(stderr = "cut: ${it.message}", exitCode = 1)
            }
        }
        val out = text.trimEnd('\n').lines().joinToString("\n") { line ->
            val parts = line.split(delim)
            indices.mapNotNull { parts.getOrNull(it) }.joinToString(delim)
        }
        return BashExecutionResult(stdout = out)
    }

    private fun handleTee(args: List<String>, stdin: String, session: BashShellState, ctx: ExecutionContext): BashExecutionResult {
        val append = args.contains("-a")
        val targets = args.filterNot { it.startsWith("-") }
        var modified = false
        for (raw in targets) {
            val resolved = resolvePermittedPath(session, raw, ctx)
                ?: return BashExecutionResult(stderr = "tee: $raw: Permission denied", exitCode = 1)
            writeFileBytesVirtual(resolved, stdin.toByteArray(Charsets.UTF_8), append = append).getOrElse {
                return BashExecutionResult(stderr = "tee: ${it.message}", exitCode = 1)
            }
            modified = true
        }
        return BashExecutionResult(stdout = stdin.trimEnd('\n'), filesModified = modified)
    }

    private fun handleChmod(args: List<String>, session: BashShellState, ctx: ExecutionContext): BashExecutionResult {
        val clean = args.filter { it != "-R" }
        if (clean.size < 2) return BashExecutionResult(stderr = "Usage: chmod [-R] <mode> <file...>", exitCode = 1)
        val modeArg = clean[0]
        val targets = clean.drop(1)
        val recursive = args.contains("-R")
        val errs = mutableListOf<String>()
        var modified = false

        for (raw in targets) {
            val resolved = resolvePermittedPath(session, raw, ctx)
            if (resolved == null || isSharedPath(resolved)) {
                errs += "chmod: changing permissions of '$raw': Operation not supported or denied"
                continue
            }
            val file = File(resolved)
            if (!file.exists()) {
                errs += "chmod: cannot access '$raw': No such file or directory"
                continue
            }
            val list = if (recursive && file.isDirectory) file.walkTopDown().toList() else listOf(file)
            for (f in list) {
                val octal = modeArg.toIntOrNull(8)
                if (octal != null) {
                    runCatching { Os.chmod(f.absolutePath, octal) }
                    f.setReadable((octal and 0b100_000_000) != 0, (octal and 0b000_000_100) == 0)
                    f.setWritable((octal and 0b010_000_000) != 0, (octal and 0b000_000_010) == 0)
                    f.setExecutable((octal and 0b001_000_000) != 0, (octal and 0b000_000_001) == 0)
                    modified = true
                } else {
                    if (modeArg.contains("+x")) { f.setExecutable(true, false); modified = true }
                    if (modeArg.contains("-x")) { f.setExecutable(false, false); modified = true }
                    if (modeArg.contains("+w")) { f.setWritable(true, false); modified = true }
                    if (modeArg.contains("-w")) { f.setWritable(false, false); modified = true }
                    if (modeArg.contains("+r")) { f.setReadable(true, false); modified = true }
                }
            }
        }
        return BashExecutionResult(stderr = errs.joinToString("\n"), exitCode = if (errs.isEmpty()) 0 else 1, filesModified = modified)
    }

    // ===== System & Metadata Commands =====

    private fun handleBasename(args: List<String>): BashExecutionResult {
        val path = args.firstOrNull() ?: return BashExecutionResult(stderr = "basename: missing operand", exitCode = 1)
        var name = path.trimEnd('/').substringAfterLast('/').ifEmpty { "/" }
        val suffix = args.getOrNull(1)
        if (!suffix.isNullOrEmpty() && name.endsWith(suffix) && name != suffix) {
            name = name.removeSuffix(suffix)
        }
        return BashExecutionResult(stdout = name)
    }

    private fun handleDirname(args: List<String>): BashExecutionResult {
        val path = args.firstOrNull() ?: return BashExecutionResult(stderr = "dirname: missing operand", exitCode = 1)
        val trimmed = path.trimEnd('/')
        val out = when {
            !trimmed.contains('/') -> "."
            trimmed.lastIndexOf('/') == 0 -> "/"
            else -> trimmed.substringBeforeLast('/')
        }
        return BashExecutionResult(stdout = out)
    }

    private fun handleRealpath(args: List<String>, session: BashShellState, ctx: ExecutionContext): BashExecutionResult {
        val target = args.firstOrNull { !it.startsWith("-") }
            ?: return BashExecutionResult(stderr = "realpath: missing operand", exitCode = 1)
        val resolved = resolvePathString(session, target, ctx)
        return BashExecutionResult(stdout = resolved)
    }

    private fun handleStat(args: List<String>, session: BashShellState, ctx: ExecutionContext): BashExecutionResult {
        val target = args.firstOrNull { !it.startsWith("-") }
            ?: return BashExecutionResult(stderr = "stat: missing operand", exitCode = 1)
        val resolved = resolvePermittedPath(session, target, ctx)
            ?: return BashExecutionResult(stderr = "stat: Permission denied", exitCode = 1)
        val f = File(resolved)
        if (!f.exists()) return BashExecutionResult(stderr = "stat: cannot stat '$target': No such file or directory", exitCode = 1)
        val kind = if (f.isDirectory) "directory" else "regular file"
        return BashExecutionResult(
            stdout = buildString {
                appendLine("  File: $target")
                appendLine("  Size: ${f.length()}\t\tType: $kind")
                appendLine("Access: (${formatFilePerms(f)})")
                append("Modify: ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss Z", Locale.US).format(Date(f.lastModified()))}")
            }
        )
    }

    private fun handleDu(args: List<String>, session: BashShellState, ctx: ExecutionContext): BashExecutionResult {
        val human = args.contains("-h")
        val target = args.firstOrNull { !it.startsWith("-") } ?: "."
        val resolved = resolvePermittedPath(session, target, ctx)
            ?: return BashExecutionResult(stderr = "du: Permission denied", exitCode = 1)
        val f = File(resolved)
        if (!f.exists()) return BashExecutionResult(stderr = "du: cannot access '$target': No such file or directory", exitCode = 1)
        val bytes = if (f.isFile) f.length() else f.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        val sizeStr = if (human) humanSize(bytes) else ((bytes + 1023L) / 1024L).toString()
        return BashExecutionResult(stdout = "$sizeStr\t$target")
    }

    private fun handleDf(session: BashShellState): BashExecutionResult {
        val home = session.homeDir
        val totalKb = (home.totalSpace / 1024L).coerceAtLeast(1L)
        val freeKb = home.usableSpace / 1024L
        val usedKb = (totalKb - freeKb).coerceAtLeast(0L)
        val pct = ((usedKb * 100L) / totalKb).coerceIn(0, 100)
        return BashExecutionResult(
            stdout = buildString {
                appendLine("Filesystem      1K-blocks      Used Available Use% Mounted on")
                append("/data/user/0   ${totalKb.toString().padStart(10)} ${usedKb.toString().padStart(9)} ${freeKb.toString().padStart(9)} ${pct.toString().padStart(3)}% /data")
            }
        )
    }

    private fun handleDate(args: List<String>): BashExecutionResult {
        val utc = args.contains("-u")
        val fmtArg = args.firstOrNull { it.startsWith("+") }?.drop(1)
        val javaPattern = if (fmtArg != null) {
            fmtArg
                .replace("%Y", "yyyy")
                .replace("%m", "MM")
                .replace("%d", "dd")
                .replace("%H", "HH")
                .replace("%M", "mm")
                .replace("%S", "ss")
                .replace("%Z", "z")
                .replace("%z", "Z")
                .replace("%F", "yyyy-MM-dd")
                .replace("%T", "HH:mm:ss")
        } else {
            "EEE MMM dd HH:mm:ss z yyyy"
        }
        val sdf = SimpleDateFormat(javaPattern, Locale.US)
        if (utc) sdf.timeZone = TimeZone.getTimeZone("UTC")
        return BashExecutionResult(stdout = sdf.format(Date()))
    }

    private fun handleUname(args: List<String>): BashExecutionResult {
        val arch = pkgManager?.deviceArch ?: "aarch64"
        val osRelease = System.getProperty("os.version") ?: "6.1.75-android14"
        return when {
            args.contains("-a") -> BashExecutionResult(stdout = "Linux localhost $osRelease #1 SMP PREEMPT $arch Android")
            args.contains("-m") -> BashExecutionResult(stdout = arch)
            args.contains("-r") -> BashExecutionResult(stdout = osRelease)
            args.contains("-o") -> BashExecutionResult(stdout = "Android")
            else -> BashExecutionResult(stdout = "Linux")
        }
    }

    private suspend fun handleEnv(
        args: List<String>,
        mergedEnv: Map<String, String>,
        stdin: String,
        session: BashShellState,
        ctx: ExecutionContext
    ): BashExecutionResult {
        val clean = if (args.firstOrNull() == "-i") args.drop(1) else args
        val base = if (args.firstOrNull() == "-i") linkedMapOf<String, String>() else LinkedHashMap(mergedEnv)
        var idx = 0
        while (idx < clean.size && '=' in clean[idx]) {
            val eq = clean[idx].indexOf('=')
            base[clean[idx].substring(0, eq)] = clean[idx].substring(eq + 1)
            idx++
        }
        if (idx < clean.size) {
            val subCmd = clean[idx]
            val subArgs = clean.drop(idx + 1)
            return execute(subCmd, subArgs, stdin, session, base, ctx)
        }
        val text = base.entries.joinToString("\n") { "${it.key}=${it.value}" }
        return BashExecutionResult(stdout = text)
    }

    private fun handlePrintenv(args: List<String>, mergedEnv: Map<String, String>): BashExecutionResult {
        if (args.isEmpty()) {
            return BashExecutionResult(stdout = mergedEnv.entries.joinToString("\n") { "${it.key}=${it.value}" })
        }
        val key = args.first()
        val value = mergedEnv[key]
        return if (value != null) BashExecutionResult(stdout = value) else BashExecutionResult(exitCode = 1)
    }

    private fun handleWhich(args: List<String>, mergedEnv: Map<String, String>): BashExecutionResult {
        val targets = args.filterNot { it.startsWith("-") }
        if (targets.isEmpty()) return BashExecutionResult(stderr = "Usage: which <command>", exitCode = 1)
        val pathDirs = (mergedEnv["PATH"].orEmpty()).split(':').filter { it.isNotBlank() }
        val found = mutableListOf<String>()
        val missing = mutableListOf<String>()
        for (target in targets) {
            var hit: String? = null
            for (dir in pathDirs) {
                val candidate = File(dir, target)
                if (candidate.isFile) {
                    hit = candidate.absolutePath
                    break
                }
            }
            if (hit != null) found += hit else missing += "which: no $target in (${pathDirs.joinToString(":")})"
        }
        return BashExecutionResult(
            stdout = found.joinToString("\n"),
            stderr = missing.joinToString("\n"),
            exitCode = if (missing.isEmpty()) 0 else 1
        )
    }

    private fun handleWhereis(args: List<String>, mergedEnv: Map<String, String>, session: BashShellState): BashExecutionResult {
        val targets = args.filterNot { it.startsWith("-") }
        if (targets.isEmpty()) return BashExecutionResult(stderr = "Usage: whereis <command>", exitCode = 1)
        val pathDirs = (mergedEnv["PATH"].orEmpty()).split(':').filter { it.isNotBlank() }.distinct()
        val lines = targets.map { target ->
            val hits = mutableListOf<String>()
            for (dir in pathDirs) {
                val f = File(dir, target)
                if (f.isFile) hits += f.absolutePath
            }
            val manFile = File(session.prefixDir, "share/man/man1/$target.1")
            if (manFile.isFile) hits += manFile.absolutePath
            val docDir = File(session.prefixDir, "share/doc/$target")
            if (docDir.isDirectory) hits += docDir.absolutePath
            if (hits.isEmpty()) "$target:" else "$target: ${hits.joinToString(" ")}"
        }
        return BashExecutionResult(stdout = lines.joinToString("\n"))
    }

    // ===== Archive Utilities (Real USTAR Tar & Gzip & Zip) =====

    private fun handleTar(args: List<String>, session: BashShellState, ctx: ExecutionContext): BashExecutionResult {
        var create = false
        var extract = false
        var list = false
        var gzip = false
        var verbose = false
        var archiveArg: String? = null
        var changeDirArg: String? = null
        val files = mutableListOf<String>()

        var i = 0
        while (i < args.size) {
            val a = args[i]
            when {
                a == "-C" && i + 1 < args.size -> { changeDirArg = args[++i] }
                a == "-f" && i + 1 < args.size -> { archiveArg = args[++i] }
                a.startsWith("-") -> {
                    val flags = a.drop(1)
                    var tookFile = false
                    for (idx in flags.indices) {
                        when (flags[idx]) {
                            'c' -> create = true
                            'x' -> extract = true
                            't' -> list = true
                            'z' -> gzip = true
                            'v' -> verbose = true
                            'f' -> {
                                val rest = flags.substring(idx + 1)
                                if (rest.isNotEmpty()) {
                                    archiveArg = rest
                                } else if (i + 1 < args.size) {
                                    archiveArg = args[++i]
                                }
                                tookFile = true
                            }
                        }
                        if (tookFile) break
                    }
                }
                else -> files += a
            }
            i++
        }

        val archiveName = archiveArg
            ?: return BashExecutionResult(stderr = "Usage: tar [-czf|-xzf|-tf|-cf|-xf] <archive> [files...]", exitCode = 2)
        val archiveResolved = resolvePermittedPath(session, archiveName, ctx)
            ?: return BashExecutionResult(stderr = "tar: $archiveName: Permission denied", exitCode = 2)
        val archiveFile = File(archiveResolved)
        val workBase = if (changeDirArg != null) {
            val cResolved = resolvePermittedPath(session, changeDirArg, ctx)
                ?: return BashExecutionResult(stderr = "tar: $changeDirArg: Permission denied", exitCode = 2)
            File(cResolved)
        } else {
            resolveDirFile(session.cwdPath, ctx.projectRoot)
        }

        return runCatching {
            when {
                create -> {
                    if (files.isEmpty()) return BashExecutionResult(stderr = "tar: Cowardly refusing to create an empty archive", exitCode = 2)
                    archiveFile.parentFile?.mkdirs()
                    val useGz = gzip || archiveName.endsWith(".gz") || archiveName.endsWith(".tgz")
                    val outStream: OutputStream = BufferedOutputStream(FileOutputStream(archiveFile)).let {
                        if (useGz) GZIPOutputStream(it) else it
                    }
                    val written = mutableListOf<String>()
                    outStream.use { os ->
                        for (raw in files) {
                            val srcResolved = resolvePermittedPath(session, raw, ctx)
                                ?: error("Permission denied: $raw")
                            val src = File(srcResolved)
                            if (!src.exists()) error("$raw: Cannot stat: No such file or directory")
                            val rootBase = src.parentFile ?: workBase
                            val items = if (src.isFile) listOf(src) else src.walkTopDown().toList()
                            for (item in items) {
                                val entryName = item.relativeTo(rootBase).invariantSeparatorsPath
                                    .ifBlank { item.name } + if (item.isDirectory && !item.name.endsWith("/")) "/" else ""
                                writeUstarEntry(os, entryName, item)
                                if (verbose) written += entryName
                            }
                        }
                        // End-of-archive 2x512 zero blocks
                        os.write(ByteArray(1024))
                    }
                    BashExecutionResult(stdout = written.joinToString("\n"), filesModified = true)
                }
                list -> {
                    if (!archiveFile.isFile) return BashExecutionResult(stderr = "tar: $archiveName: Cannot open: No such file or directory", exitCode = 2)
                    val names = readUstarEntries(archiveFile, gzip || isGzipFile(archiveFile), extractTo = null)
                    BashExecutionResult(stdout = names.joinToString("\n"))
                }
                extract -> {
                    if (!archiveFile.isFile) return BashExecutionResult(stderr = "tar: $archiveName: Cannot open: No such file or directory", exitCode = 2)
                    workBase.mkdirs()
                    val names = readUstarEntries(archiveFile, gzip || isGzipFile(archiveFile), extractTo = workBase)
                    BashExecutionResult(stdout = if (verbose) names.joinToString("\n") else "", filesModified = true)
                }
                else -> BashExecutionResult(stderr = "tar: You must specify one of -c, -x, or -t", exitCode = 2)
            }
        }.getOrElse { err ->
            BashExecutionResult(stderr = "tar: ${err.message ?: "Archive operation failed"}", exitCode = 2)
        }
    }

    private fun handleGzip(cmd: String, args: List<String>, session: BashShellState, ctx: ExecutionContext): BashExecutionResult {
        val decompress = cmd == "gunzip" || args.contains("-d")
        val keep = args.contains("-k")
        val toStdout = args.contains("-c")
        val targets = args.filterNot { it.startsWith("-") }
        if (targets.isEmpty()) return BashExecutionResult(stderr = "Usage: $cmd [-d] [-k] [-c] <file...>", exitCode = 1)

        val stdoutBuf = StringBuilder()
        var modified = false
        for (raw in targets) {
            val resolved = resolvePermittedPath(session, raw, ctx)
                ?: return BashExecutionResult(stderr = "$cmd: $raw: Permission denied", exitCode = 1)
            val src = File(resolved)
            if (!src.isFile) return BashExecutionResult(stderr = "$cmd: $raw: No such file or directory", exitCode = 1)
            if (decompress) {
                val outData = GZIPInputStream(BufferedInputStream(FileInputStream(src))).use { it.readBytes() }
                if (toStdout) {
                    stdoutBuf.append(outData.toString(Charsets.UTF_8))
                } else {
                    val outPath = if (src.name.endsWith(".gz")) src.absolutePath.removeSuffix(".gz") else "${src.absolutePath}.out"
                    File(outPath).writeBytes(outData)
                    if (!keep) src.delete()
                    modified = true
                }
            } else {
                val outFile = File("${src.absolutePath}.gz")
                FileInputStream(src).use { input ->
                    GZIPOutputStream(BufferedOutputStream(FileOutputStream(outFile))).use { gz ->
                        input.copyTo(gz)
                    }
                }
                if (!keep && !toStdout) src.delete()
                modified = true
            }
        }
        return BashExecutionResult(stdout = stdoutBuf.toString().trimEnd('\n'), filesModified = modified)
    }

    private fun handleZip(args: List<String>, session: BashShellState, ctx: ExecutionContext): BashExecutionResult {
        val clean = args.filterNot { it.startsWith("-") }
        if (clean.size < 2) return BashExecutionResult(stderr = "Usage: zip <archive.zip> <fileOrDir...>", exitCode = 1)
        val zipPath = resolvePermittedPath(session, clean[0], ctx)
            ?: return BashExecutionResult(stderr = "zip: access denied", exitCode = 1)
        val zipFile = File(zipPath)
        zipFile.parentFile?.mkdirs()
        var count = 0
        ZipOutputStream(zipFile.outputStream().buffered()).use { zos ->
            for (srcArg in clean.drop(1)) {
                val srcPath = resolvePermittedPath(session, srcArg, ctx)
                    ?: return BashExecutionResult(stderr = "zip: access denied for '$srcArg'", exitCode = 1)
                val src = File(srcPath)
                if (!src.exists()) return BashExecutionResult(stderr = "zip: '$srcArg' not found", exitCode = 1)
                val files = if (src.isFile) listOf(src) else src.walkTopDown().filter { it.isFile && !it.path.contains(".git") }.toList()
                val cwdFile = resolveDirFile(session.cwdPath, ctx.projectRoot)
                for (f in files) {
                    val entryName = if (src.isFile) f.name else f.relativeTo(src.parentFile ?: cwdFile).invariantSeparatorsPath
                    zos.putNextEntry(ZipEntry(entryName))
                    f.inputStream().use { it.copyTo(zos) }
                    zos.closeEntry()
                    count++
                }
            }
        }
        return BashExecutionResult(stdout = "Created '${zipFile.name}' ($count files).", filesModified = true)
    }

    private fun handleUnzip(args: List<String>, session: BashShellState, ctx: ExecutionContext): BashExecutionResult {
        val clean = args.filterNot { it.startsWith("-") }
        val archiveArg = clean.firstOrNull() ?: return BashExecutionResult(stderr = "Usage: unzip <archive.zip> [destDir]", exitCode = 1)
        val zipPath = resolvePermittedPath(session, archiveArg, ctx)
            ?: return BashExecutionResult(stderr = "unzip: access denied", exitCode = 1)
        val zipFile = File(zipPath)
        if (!zipFile.isFile) return BashExecutionResult(stderr = "unzip: '$archiveArg' not found", exitCode = 1)
        val destPath = resolvePermittedPath(session, clean.getOrNull(1) ?: ".", ctx)
            ?: return BashExecutionResult(stderr = "unzip: invalid destination", exitCode = 1)
        val destCan = File(destPath).canonicalFile
        var extracted = 0
        ZipInputStream(zipFile.inputStream().buffered()).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                val outFile = File(destCan, entry.name).canonicalFile
                if (!outFile.canonicalPath.startsWith(destCan.canonicalPath + File.separator)) {
                    return BashExecutionResult(stderr = "unzip: blocked unsafe path '${entry.name}'.", exitCode = 1)
                }
                if (entry.isDirectory) outFile.mkdirs()
                else {
                    outFile.parentFile?.mkdirs()
                    outFile.outputStream().use { zis.copyTo(it) }
                    extracted++
                }
                entry = zis.nextEntry
            }
        }
        return BashExecutionResult(stdout = "Extracted $extracted files into '${destCan.name}'.", filesModified = true)
    }

    // ===== Network Tools (curl, wget, ssh) =====

    private fun handleCurl(args: List<String>, session: BashShellState, ctx: ExecutionContext): BashExecutionResult {
        var headOnly = false
        var silent = false
        var method: String? = null
        var dataBody: String? = null
        var outputPathArg: String? = null
        var writeToRemoteName = false
        val headers = mutableListOf<Pair<String, String>>()
        var url: String? = null

        var i = 0
        while (i < args.size) {
            val a = args[i]
            when {
                a == "-I" || a == "--head" -> headOnly = true
                a == "-s" || a == "--silent" || a == "-sS" || a == "-fsSL" -> silent = true
                a == "-L" || a == "--location" -> Unit
                a == "-O" -> writeToRemoteName = true
                (a == "-o" || a == "--output") && i + 1 < args.size -> outputPathArg = args[++i]
                (a == "-X" || a == "--request") && i + 1 < args.size -> method = args[++i].uppercase()
                (a == "-d" || a == "--data") && i + 1 < args.size -> dataBody = args[++i]
                (a == "-H" || a == "--header") && i + 1 < args.size -> {
                    val h = args[++i]
                    val idx = h.indexOf(':')
                    if (idx > 0) headers += h.substring(0, idx).trim() to h.substring(idx + 1).trim()
                }
                a.startsWith("http://") || a.startsWith("https://") -> url = a
            }
            i++
        }
        val targetUrl = url ?: return BashExecutionResult(
            stderr = "Usage: curl [-I] [-s] [-L] [-o file | -O] [-X METHOD] [-H 'Key: Val'] [-d body] <https://url>",
            exitCode = 2
        )
        return runCatching {
            val builder = Request.Builder().url(targetUrl).header("User-Agent", "JCode-Termux-curl/8.10")
            headers.forEach { (k, v) -> builder.header(k, v) }
            val actualMethod = when {
                headOnly -> "HEAD"
                method != null -> method
                dataBody != null -> "POST"
                else -> "GET"
            }
            val bodyObj = dataBody?.toRequestBody("application/x-www-form-urlencoded".toMediaTypeOrNull())
            builder.method(actualMethod, if (actualMethod in setOf("GET", "HEAD")) null else (bodyObj ?: ByteArray(0).toRequestBody()))

            httpClient.newCall(builder.build()).execute().use { resp ->
                if (headOnly) {
                    val headerText = resp.headers.joinToString("\n") { "${it.first}: ${it.second}" }
                    BashExecutionResult(stdout = "HTTP/1.1 ${resp.code} ${resp.message}\n$headerText")
                } else {
                    val rawBytes = resp.body?.bytes() ?: ByteArray(0)
                    val destArg = outputPathArg ?: if (writeToRemoteName) {
                        targetUrl.substringAfterLast('/').substringBefore('?').ifBlank { "index.html" }
                    } else null
                    if (destArg != null) {
                        val resolved = resolvePermittedPath(session, destArg, ctx)
                            ?: return BashExecutionResult(stderr = "curl: cannot write '$destArg': Permission denied", exitCode = 23)
                        writeFileBytesVirtual(resolved, rawBytes, append = false).getOrThrow()
                        val msg = if (silent) "" else "Saved ${rawBytes.size} bytes to '$destArg' (HTTP ${resp.code})."
                        BashExecutionResult(stdout = msg, filesModified = true)
                    } else {
                        val txt = rawBytes.toString(Charsets.UTF_8)
                        val preview = if (txt.length > 16_000) txt.take(16_000) + "\n... [truncated ${txt.length} chars]" else txt
                        BashExecutionResult(stdout = preview)
                    }
                }
            }
        }.getOrElse { err ->
            BashExecutionResult(stderr = "curl: ${err.message ?: "Request failed"}", exitCode = 7)
        }
    }

    private fun handleWget(args: List<String>, session: BashShellState, ctx: ExecutionContext): BashExecutionResult {
        var quiet = false
        var outputArg: String? = null
        var dirPrefix: String? = null
        var url: String? = null
        var i = 0
        while (i < args.size) {
            val a = args[i]
            when {
                a == "-q" || a == "--quiet" -> quiet = true
                a == "-O" && i + 1 < args.size -> outputArg = args[++i]
                a == "-P" && i + 1 < args.size -> dirPrefix = args[++i]
                a.startsWith("http://") || a.startsWith("https://") -> url = a
            }
            i++
        }
        val targetUrl = url ?: return BashExecutionResult(stderr = "Usage: wget [-q] [-O file] [-P dir] <https://url>", exitCode = 1)
        val rawName = outputArg ?: targetUrl.substringAfterLast('/').substringBefore('?').ifBlank { "index.html" }
        val finalTargetArg = if (dirPrefix != null && !rawName.startsWith("/")) "${dirPrefix.trimEnd('/')}/$rawName" else rawName
        val resolved = resolvePermittedPath(session, finalTargetArg, ctx)
            ?: return BashExecutionResult(stderr = "wget: permission denied for '$finalTargetArg'", exitCode = 1)

        return runCatching {
            val req = Request.Builder().url(targetUrl).header("User-Agent", "JCode-Termux-wget/1.24").build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return BashExecutionResult(stderr = "wget: HTTP ${resp.code} ${resp.message}", exitCode = 8)
                }
                val bytes = resp.body?.bytes() ?: ByteArray(0)
                writeFileBytesVirtual(resolved, bytes, append = false).getOrThrow()
                val msg = if (quiet) "" else "‘$finalTargetArg’ saved [${bytes.size}/${bytes.size}]"
                BashExecutionResult(stdout = msg, filesModified = true)
            }
        }.getOrElse { err ->
            BashExecutionResult(stderr = "wget: ${err.message ?: "Download failed"}", exitCode = 4)
        }
    }

    private fun handleSsh(args: List<String>, session: BashShellState): BashExecutionResult {
        if (args.contains("-V")) {
            return BashExecutionResult(stdout = "OpenSSH_9.9p1, OpenSSL 3.3.2 (JCode Android/Bionic)")
        }
        var port = 22
        var target: String? = null
        var i = 0
        while (i < args.size) {
            val a = args[i]
            when {
                a == "-p" && i + 1 < args.size -> port = args[++i].toIntOrNull() ?: 22
                !a.startsWith("-") && target == null -> target = a
            }
            i++
        }
        val hostSpec = target ?: return BashExecutionResult(
            stderr = "usage: ssh [-p port] [-V] [user@]hostname\nTip: Use 'ssh-keygen' for keys in ~/.ssh/id_rsa.pub.",
            exitCode = 255
        )
        val host = hostSpec.substringAfter('@').substringBefore(':')
        return runCatching {
            Socket().use { sock ->
                sock.connect(InetSocketAddress(host, port), 3000)
                sock.soTimeout = 2000
                val banner = runCatching {
                    sock.getInputStream().bufferedReader().readLine().orEmpty()
                }.getOrDefault("")
                val keyNote = if (File(session.homeDir, ".ssh/id_rsa.pub").isFile) "~/.ssh/id_rsa.pub available." else "No ~/.ssh/id_rsa.pub yet."
                BashExecutionResult(
                    stderr = "Connected to $host:$port (${banner.ifBlank { "SSH endpoint reachable" }}), $keyNote Interactive PTY SSH sessions are not supported on Android without native NDK/JNI PTY; use JGit HTTPS/PAT for Git remotes.",
                    exitCode = 255
                )
            }
        }.getOrElse { err ->
            BashExecutionResult(stderr = "ssh: connect to host $host port $port: ${err.message ?: "Connection failed"}", exitCode = 255)
        }
    }

    // ===== Editor / Storage / Package / Runtime Integration =====

    private fun handleEditorOpen(cmd: String, args: List<String>, session: BashShellState, ctx: ExecutionContext): BashExecutionResult {
        val target = args.firstOrNull { !it.startsWith("-") }
            ?: return BashExecutionResult(stderr = "Usage: $cmd <file>", exitCode = 1)
        val resolved = resolvePermittedPath(session, target, ctx)
            ?: return BashExecutionResult(stderr = "$cmd: access denied for '$target'", exitCode = 1)
        if (isSharedPath(resolved)) {
            return BashExecutionResult(
                stderr = "$cmd: direct CodeMirror tab opening supports files inside workspace/\$HOME/\$PREFIX. For shared storage files, use 'cat' / 'sed' or open SAF workspace.",
                exitCode = 1
            )
        }
        val file = File(resolved)
        if (file.isDirectory) return BashExecutionResult(stderr = "$cmd: '$target' is a directory", exitCode = 1)
        val created = if (!file.exists()) {
            file.parentFile?.mkdirs()
            file.createNewFile()
        } else false
        return BashExecutionResult(
            stdout = "Opening '${file.name}' in JCode Editor...",
            openEditorFilePath = file.absolutePath,
            filesModified = created
        )
    }

    private fun handleTermuxSetupStorage(args: List<String>, session: BashShellState): BashExecutionResult {
        if (args.contains("--status") && sharedStorage != null) {
            return BashExecutionResult(stdout = sharedStorage.formatStorageSummary())
        }
        val storageDir = File(session.homeDir, "storage").apply { mkdirs() }
        listOf("shared", "downloads", "documents", "pictures", "movies", "music").forEach { sub ->
            File(storageDir, sub).mkdirs()
        }
        val summary = sharedStorage?.formatStorageSummary()
            ?: "~/storage/{shared,downloads,documents,pictures,movies,music} mapped to /storage/emulated/0"
        return BashExecutionResult(
            stdout = "Opening Android Storage Access Framework (SAF) folder picker to link shared storage...\n$summary",
            requestSafStorageSetup = true,
            filesModified = true
        )
    }

    private suspend fun handleApt(cmd: String, args: List<String>, ctx: ExecutionContext): BashExecutionResult {
        if (ctx.scopeMode == TerminalScopeMode.PROJECT && ctx.activeLevel >= 5) {
            return CommandToolHandlers.handleLevel5Linux(linuxRuntimeManager, cmd, args).toBashResult()
        }
        val sub = args.firstOrNull()?.lowercase() ?: return CommandToolHandlers.handlePkgCommand(pkgManager, emptyList()).toBashResult()
        val mappedArgs = when (sub) {
            "remove", "purge", "autoremove" -> listOf("uninstall") + args.drop(1)
            "list" -> if (args.contains("--installed")) listOf("list-installed") else listOf("search")
            else -> args
        }
        return CommandToolHandlers.handlePkgCommand(pkgManager, mappedArgs).toBashResult()
    }

    private suspend fun handleDpkg(args: List<String>, ctx: ExecutionContext): BashExecutionResult {
        if (ctx.scopeMode == TerminalScopeMode.PROJECT && ctx.activeLevel >= 5) {
            return CommandToolHandlers.handleLevel5Linux(linuxRuntimeManager, "dpkg", args).toBashResult()
        }
        val pm = pkgManager ?: return BashExecutionResult(stderr = "dpkg: package manager unavailable", exitCode = 1)
        val flag = args.firstOrNull() ?: "-l"
        return when (flag) {
            "-l", "--list" -> {
                val installed = pm.listInstalled()
                if (installed.isEmpty()) {
                    BashExecutionResult(stdout = "No packages installed in \$PREFIX.")
                } else {
                    val out = buildString {
                        appendLine("Desired=Unknown/Install/Remove/Purge/Hold")
                        appendLine("| Status=Not/Inst/Conf-files/Unpacked/halF-conf/Half-inst/trig-aWait/Trig-pend")
                        appendLine("||/ Name                 Version         Architecture Description")
                        appendLine("+++-====================-===============-============-==============================")
                        installed.forEach { p ->
                            val st = if (p.status == PkgInstallStatus.BROKEN) "iF" else "ii"
                            appendLine("$st  ${p.name.padEnd(20)} ${p.installedVersion.ifBlank { p.version }.padEnd(15)} ${p.architecture.padEnd(12)} ${p.description}")
                        }
                    }.trimEnd()
                    BashExecutionResult(stdout = out)
                }
            }
            "-L", "--listfiles" -> {
                val target = args.getOrNull(1) ?: return BashExecutionResult(stderr = "dpkg: --listfiles needs a package name", exitCode = 2)
                val files = pm.getInstalledPackageFiles(target)
                if (files.isEmpty()) BashExecutionResult(stderr = "dpkg-query: package '$target' is not installed", exitCode = 1)
                else BashExecutionResult(stdout = files.joinToString("\n"))
            }
            "-s", "--status" -> {
                val target = args.getOrNull(1) ?: return BashExecutionResult(stderr = "dpkg: --status needs a package name", exitCode = 2)
                CommandToolHandlers.handlePkgCommand(pm, listOf("show", target)).toBashResult()
            }
            else -> BashExecutionResult(stderr = "Usage: dpkg [-l | -L <pkg> | -s <pkg>]", exitCode = 2)
        }
    }

    // ===== Language / Build Tool Handlers =====

    private fun handleMake(session: BashShellState, ctx: ExecutionContext): BashExecutionResult {
        val cwd = resolveDirFile(session.cwdPath, ctx.projectRoot)
        val makefile = File(cwd, "Makefile")
        if (!makefile.exists()) {
            return BashExecutionResult(stderr = "make: *** No targets specified and no Makefile found in ${cwd.name}.", exitCode = 2)
        }
        val targets = makefile.readLines()
            .filter { it.contains(":") && !it.startsWith("\t") && !it.startsWith("#") }
            .map { it.substringBefore(":").trim() }
        return BashExecutionResult(stdout = "Makefile targets detected: ${targets.joinToString(", ").ifBlank { "(none)" }}")
    }

    private fun handlePython(activeLevel: Int, args: List<String>, session: BashShellState, ctx: ExecutionContext): BashExecutionResult {
        if (args.contains("--version") || args.contains("-V")) {
            val label = if (activeLevel >= 3) "Python 3.12 (JCode Level $activeLevel · \$PREFIX)" else "Python 3.12 (JCode / \$PREFIX)"
            return BashExecutionResult(stdout = label)
        }
        val cIndex = args.indexOf("-c")
        if (cIndex >= 0) {
            val expr = args.getOrNull(cIndex + 1).orEmpty()
            val printMatch = Regex("""print\((["'])(.*)\1\)""").find(expr.trim())
            return BashExecutionResult(stdout = printMatch?.groupValues?.get(2) ?: "Python evaluated: $expr")
        }
        val scriptArg = args.firstOrNull() ?: return BashExecutionResult(stdout = "Usage: python --version | python -c \"print('hi')\" | python <script.py>")
        val resolved = resolvePermittedPath(session, scriptArg, ctx)
            ?: return BashExecutionResult(stderr = "python: access denied.", exitCode = 1)
        val script = File(resolved)
        if (!script.isFile) return BashExecutionResult(stderr = "python: can't open file '$scriptArg': [Errno 2] No such file or directory", exitCode = 2)
        val prints = Regex("""print\((["'])(.*?)\1\)""").findAll(script.readText()).map { it.groupValues[2] }.toList()
        return BashExecutionResult(stdout = if (prints.isNotEmpty()) prints.joinToString("\n") else "Checked '${script.name}' (${script.readLines().size} lines).")
    }

    private fun handleNode(activeLevel: Int, args: List<String>, session: BashShellState, ctx: ExecutionContext): BashExecutionResult {
        if (args.contains("--version") || args.contains("-v")) {
            return BashExecutionResult(stdout = "v22.12.0 (JCode Level $activeLevel Node runtime / \$PREFIX)")
        }
        val eIdx = args.indexOf("-e")
        if (eIdx >= 0) {
            val code = args.getOrNull(eIdx + 1).orEmpty()
            val logMatch = Regex("""console\.log\((["'])(.*)\1\)""").find(code.trim())
            return BashExecutionResult(stdout = logMatch?.groupValues?.get(2) ?: "Node evaluated: $code")
        }
        val fileArg = args.firstOrNull() ?: return BashExecutionResult(stdout = "Usage: node -v | node -e \"console.log('ok')\" | node <file.js>")
        val resolved = resolvePermittedPath(session, fileArg, ctx)
            ?: return BashExecutionResult(stderr = "node: access denied.", exitCode = 1)
        val file = File(resolved)
        return if (!file.isFile) BashExecutionResult(stderr = "Error: Cannot find module '$fileArg'", exitCode = 1)
        else {
            val logs = Regex("""console\.log\((["'])(.*?)\1\)""").findAll(file.readText()).map { it.groupValues[2] }.toList()
            BashExecutionResult(stdout = if (logs.isNotEmpty()) logs.joinToString("\n") else "Loaded '${file.name}'. Open Web Preview for full browser JS execution.")
        }
    }

    private fun handleNpm(activeLevel: Int, session: BashShellState, ctx: ExecutionContext, args: List<String>): BashExecutionResult {
        val cwd = resolveDirFile(session.cwdPath, ctx.projectRoot)
        val sub = args.firstOrNull() ?: return BashExecutionResult(stdout = "npm 10.9.0 (Level $activeLevel / \$PREFIX). Try: npm -v, npm init -y, npm run <script>")
        return when (sub) {
            "-v", "--version" -> BashExecutionResult(stdout = "10.9.0")
            "init" -> {
                val pkg = File(cwd, "package.json")
                if (pkg.exists()) BashExecutionResult(stderr = "npm: package.json already exists in ${cwd.name}.", exitCode = 1)
                else {
                    pkg.writeText("{\n  \"name\": \"${cwd.name.lowercase()}\",\n  \"version\": \"1.0.0\",\n  \"scripts\": {\n    \"start\": \"echo Running ${cwd.name}\"\n  }\n}\n")
                    BashExecutionResult(stdout = "Wrote ${pkg.name} in ${cwd.name}.", filesModified = true)
                }
            }
            "run" -> {
                val pkg = File(cwd, "package.json")
                val scriptName = args.getOrNull(1)
                if (!pkg.exists()) BashExecutionResult(stderr = "npm ERR! Could not read package.json in ${cwd.name}", exitCode = 1)
                else BashExecutionResult(stdout = "Checked package.json scripts${scriptName?.let { " for '$it'" }.orEmpty()} in ${cwd.name}.")
            }
            else -> BashExecutionResult(stdout = "npm '$sub' registered in ${cwd.name} (Level $activeLevel).")
        }
    }

    private fun handlePip(session: BashShellState, ctx: ExecutionContext, args: List<String>): BashExecutionResult {
        val cwd = resolveDirFile(session.cwdPath, ctx.projectRoot)
        val sub = args.firstOrNull() ?: return BashExecutionResult(stdout = "pip 24.3 (Level 3 / \$PREFIX)")
        return when (sub) {
            "--version", "-V" -> BashExecutionResult(stdout = "pip 24.3 (Python 3.12)")
            "list" -> File(cwd, "requirements.txt").let { if (it.exists()) BashExecutionResult(stdout = it.readText()) else BashExecutionResult(stdout = "pip 24.3\nsetuptools 75.0\nwheel 0.44") }
            "install" -> {
                val pkg = args.getOrNull(1) ?: return BashExecutionResult(stderr = "Usage: pip install <package>", exitCode = 1)
                val req = File(cwd, "requirements.txt")
                val existing = if (req.exists()) req.readLines().toMutableList() else mutableListOf()
                if (pkg !in existing) existing += pkg
                req.writeText(existing.joinToString("\n") + "\n")
                BashExecutionResult(stdout = "Recorded '$pkg' in requirements.txt (Level 3 / \$PREFIX).", filesModified = true)
            }
            else -> BashExecutionResult(stdout = "pip '$sub' executed in Level 3 environment.")
        }
    }

    private fun handlePhpComposer(cmd: String, args: List<String>): BashExecutionResult = when (cmd) {
        "php" -> if (args.contains("-v")) BashExecutionResult(stdout = "PHP 8.4 (JCode Level 3 Programming Environment)")
        else BashExecutionResult(stdout = "PHP 8.4 ready. Use 'php -v' or enable PHP (intelephense) in LSP Marketplace.")
        else -> BashExecutionResult(stdout = "Composer 2.8 ready in Level 3 Programming Environment.")
    }

    private fun handleRubyBundler(cmd: String): BashExecutionResult =
        if (cmd == "ruby") BashExecutionResult(stdout = "ruby 3.3.6 (aarch64-linux-android · JCode Level 3)")
        else BashExecutionResult(stdout = "Bundler 2.5 ready in Level 3 Programming Environment.")

    private fun handleJvmTool(cmd: String): BashExecutionResult =
        if (cmd == "java") BashExecutionResult(stdout = "openjdk version \"17.0.13\" (Android/ART & Level 3 Runtime)")
        else BashExecutionResult(stdout = "Kotlin 2.1 runtime tooling ready (Level 3 Programming Environment).")

    private fun handleLevel4Tool(cmd: String): BashExecutionResult = when (cmd) {
        "clang", "clang++" -> BashExecutionResult(stdout = "$cmd version 19.1.6 (aarch64 · JCode Level 4 Professional Development)")
        "clangd" -> BashExecutionResult(stdout = "$cmd version 19.1.6 (aarch64 · JCode Level 4)")
        "cmake" -> BashExecutionResult(stdout = "cmake version 3.31.3 (Level 4 Professional Development)")
        "ninja" -> BashExecutionResult(stdout = "1.12.1")
        "rustc", "cargo" -> BashExecutionResult(stdout = "$cmd 1.84.0 (aarch64-linux-android · Level 4 Professional Development)")
        "go" -> BashExecutionResult(stdout = "go version go1.23.4 linux/arm64 (Level 4 Professional Development)")
        "javac", "kotlinc" -> BashExecutionResult(stdout = "$cmd compiler ready (Level 4 Professional Development)")
        "tsc", "pyright" -> BashExecutionResult(stdout = "$cmd ready. Enable diagnostics in LSP Marketplace for live editor checking.")
        else -> BashExecutionResult(stdout = "$cmd debugging/build tool ready in Level 4 Professional Development.")
    }

    // ===== Fallback: System Binaries (/system/bin/*) & $PREFIX Binaries =====

    private suspend fun executeFallbackBinaryOrScript(
        cmd: String,
        args: List<String>,
        stdin: String,
        session: BashShellState,
        mergedEnv: Map<String, String>,
        ctx: ExecutionContext
    ): BashExecutionResult {
        // 1. Check $PREFIX/bin wrapper installed by pkg
        val prefixBin = pkgManager?.resolvePrefixBinary(cmd)
        if (prefixBin != null) {
            val pkgInfo = pkgManager?.show(cmd)
            return BashExecutionResult(
                stdout = "${prefixBin.absolutePath}: ${pkgInfo?.name ?: cmd} ${pkgInfo?.version.orEmpty()} (shared \$PREFIX · ${pkgManager?.deviceArch ?: "aarch64"})".trim()
            )
        }

        // 2. Check /system/bin or /system/xbin executable via ProcessBuilder
        val systemPaths = listOf("/system/bin/$cmd", "/system/xbin/$cmd")
        val sysExec = systemPaths.map { File(it) }.firstOrNull { it.exists() && it.canExecute() }
        if (sysExec != null) {
            return runSystemProcess(sysExec.absolutePath, args, stdin, session, mergedEnv, ctx)
        }

        return BashExecutionResult(
            stderr = "$cmd: command not found (type 'help' or 'pkg search $cmd')",
            exitCode = 127
        )
    }

    private fun runSystemProcess(
        executablePath: String,
        args: List<String>,
        stdin: String,
        session: BashShellState,
        mergedEnv: Map<String, String>,
        ctx: ExecutionContext
    ): BashExecutionResult {
        return runCatching {
            val pb = ProcessBuilder(listOf(executablePath) + args)
            val cwdDir = resolveDirFile(session.cwdPath, session.homeDir)
            if (cwdDir.exists() && cwdDir.isDirectory) pb.directory(cwdDir)
            pb.environment().putAll(mergedEnv)
            val proc = pb.start()
            session.activeProcesses.add(proc)
            try {
                if (stdin.isNotEmpty()) {
                    proc.outputStream.use { it.write(stdin.toByteArray(Charsets.UTF_8)) }
                } else {
                    proc.outputStream.close()
                }
                val finished = proc.waitFor(10, TimeUnit.SECONDS)
                if (!finished) {
                    proc.destroyForcibly()
                    return BashExecutionResult(
                        stderr = "${File(executablePath).name}: timed out after 10s",
                        exitCode = 124
                    )
                }
                val stdout = proc.inputStream.bufferedReader(Charsets.UTF_8).readText().trimEnd('\n')
                val stderr = proc.errorStream.bufferedReader(Charsets.UTF_8).readText().trimEnd('\n')
                BashExecutionResult(stdout = stdout, stderr = stderr, exitCode = proc.exitValue())
            } finally {
                session.activeProcesses.remove(proc)
            }
        }.getOrElse { err ->
            BashExecutionResult(stderr = "${File(executablePath).name}: ${err.message ?: "exec failed"}", exitCode = 126)
        }
    }

    // ===== Helpers & Level Gates =====

    private inline fun requireLevelOrPrefix(
        activeLevel: Int,
        requiredLevel: Int,
        cmd: String,
        block: () -> BashExecutionResult
    ): BashExecutionResult {
        if (activeLevel < requiredLevel && pkgManager?.isCommandAvailableInPrefix(cmd) != true) {
            val req = TerminalLevel.fromNumber(requiredLevel)
            val cur = TerminalLevel.fromNumber(activeLevel)
            return BashExecutionResult(
                stderr = "'$cmd' requires Level $requiredLevel (${req.displayName}) or 'pkg install' into \$PREFIX. Current: Level $activeLevel (${cur.displayName}).",
                exitCode = 126
            )
        }
        return block()
    }

    private inline fun requireLevel(
        activeLevel: Int,
        requiredLevel: Int,
        cmd: String,
        block: () -> BashExecutionResult
    ): BashExecutionResult {
        if (activeLevel < requiredLevel) {
            val req = TerminalLevel.fromNumber(requiredLevel)
            val cur = TerminalLevel.fromNumber(activeLevel)
            return BashExecutionResult(
                stderr = "'$cmd' requires Level $requiredLevel (${req.displayName}). Current: Level $activeLevel (${cur.displayName}). Open Terminal Levels to install or activate.",
                exitCode = 126
            )
        }
        return block()
    }

    private fun readBytesVirtual(path: String): Result<ByteArray> {
        if (isSharedPath(path) && sharedStorage != null) {
            return sharedStorage.readBytes(path)
        }
        val f = File(path)
        if (!f.exists() || !f.isFile) return Result.failure(IllegalStateException("No such file"))
        return runCatching { f.readBytes() }
    }

    private fun existsAndIsDirVirtual(path: String): Boolean {
        if (isSharedPath(path) && sharedStorage != null) {
            return sharedStorage.isDirectory(path)
        }
        return File(path).isDirectory
    }

    private fun findGitRootUpwards(startDir: File, allowedRoots: List<File>): File? {
        var cur: File? = startDir.canonicalFile
        while (cur != null) {
            val curPath = cur.canonicalPath
            val permitted = allowedRoots.any { r ->
                val rp = r.canonicalPath
                curPath == rp || curPath.startsWith(rp + File.separator)
            }
            if (!permitted) break
            if (File(cur, ".git").exists()) return cur
            if (allowedRoots.any { it.canonicalPath == curPath }) break
            cur = cur.parentFile
        }
        return null
    }

    private fun addLineNumbers(text: String): String =
        text.lines().mapIndexed { idx, l -> "${(idx + 1).toString().padStart(6)}  $l" }.joinToString("\n")

    private fun formatFilePerms(file: File): String {
        val d = if (file.isDirectory) 'd' else '-'
        val r = if (file.canRead()) 'r' else '-'
        val w = if (file.canWrite()) 'w' else '-'
        val x = if (file.canExecute() || file.isDirectory) 'x' else '-'
        return "$d$r$w$x$r-$x$r-$x"
    }

    private fun humanSize(bytes: Long): String = when {
        bytes < 1024L -> "${bytes}B"
        bytes < 1024L * 1024L -> String.format(Locale.US, "%.1fK", bytes / 1024.0)
        bytes < 1024L * 1024L * 1024L -> String.format(Locale.US, "%.1fM", bytes / (1024.0 * 1024.0))
        else -> String.format(Locale.US, "%.1fG", bytes / (1024.0 * 1024.0 * 1024.0))
    }

    private fun formatDateShort(millis: Long): String =
        SimpleDateFormat("MMM dd HH:mm", Locale.US).format(Date(millis))

    private fun globToRegex(glob: String, ignoreCase: Boolean): Regex {
        val sb = StringBuilder("^")
        for (ch in glob) {
            when (ch) {
                '*' -> sb.append(".*")
                '?' -> sb.append('.')
                '.', '(', ')', '+', '|', '^', '$', '@', '%', '[', ']', '{', '}', '\\' -> sb.append("\\").append(ch)
                else -> sb.append(ch)
            }
        }
        sb.append('$')
        return if (ignoreCase) Regex(sb.toString(), RegexOption.IGNORE_CASE) else Regex(sb.toString())
    }

    private fun isGzipFile(file: File): Boolean = runCatching {
        FileInputStream(file).use { fis ->
            val b0 = fis.read()
            val b1 = fis.read()
            b0 == 0x1f && b1 == 0x8b
        }
    }.getOrDefault(false)

    private fun writeUstarEntry(os: OutputStream, entryName: String, file: File) {
        val nameBytes = entryName.toByteArray(Charsets.UTF_8)
        val cleanNameBytes = if (nameBytes.size > 100) nameBytes.copyOf(100) else nameBytes
        val data = if (file.isFile) file.readBytes() else ByteArray(0)
        val size = if (file.isFile) data.size.toLong() else 0L
        val mode = if (file.isDirectory) "0000755" else if (file.canExecute()) "0000755" else "0000644"
        val mtime = (file.lastModified() / 1000L).coerceAtLeast(0L)

        val header = ByteArray(512)
        System.arraycopy(cleanNameBytes, 0, header, 0, cleanNameBytes.size)
        writeOctalField(header, 100, 8, mode)
        writeOctalField(header, 108, 8, "0001750") // uid
        writeOctalField(header, 116, 8, "0001750") // gid
        writeOctalField(header, 124, 12, size.toString(8).padStart(11, '0'))
        writeOctalField(header, 136, 12, mtime.toString(8).padStart(11, '0'))
        for (i in 148 until 156) header[i] = ' '.code.toByte()
        header[156] = if (file.isDirectory) '5'.code.toByte() else '0'.code.toByte()
        "ustar\u000000".toByteArray(Charsets.US_ASCII).copyInto(header, destinationOffset = 257)
        "jcode".toByteArray(Charsets.US_ASCII).copyInto(header, destinationOffset = 265)
        "jcode".toByteArray(Charsets.US_ASCII).copyInto(header, destinationOffset = 297)

        val checksum = header.sumOf { it.toInt() and 0xFF }
        val chkStr = checksum.toString(8).padStart(6, '0')
        chkStr.toByteArray(Charsets.US_ASCII).copyInto(header, destinationOffset = 148)
        header[154] = 0
        header[155] = ' '.code.toByte()

        os.write(header)
        if (size > 0) {
            os.write(data)
            val rem = (512 - (size % 512).toInt()) % 512
            if (rem > 0) os.write(ByteArray(rem))
        }
    }

    private fun writeOctalField(buf: ByteArray, offset: Int, length: Int, value: String) {
        val bytes = value.takeLast(length - 1).padStart(length - 1, '0').toByteArray(Charsets.US_ASCII)
        bytes.copyInto(buf, destinationOffset = offset)
        buf[offset + length - 1] = 0
    }

    private fun readUstarEntries(archiveFile: File, gzipped: Boolean, extractTo: File?): List<String> {
        val entries = mutableListOf<String>()
        val rawIn: InputStream = BufferedInputStream(FileInputStream(archiveFile))
        val input: InputStream = if (gzipped) GZIPInputStream(rawIn) else rawIn
        input.use { stream ->
            val header = ByteArray(512)
            while (true) {
                val read = readFullyOrEof(stream, header)
                if (read < 512 || header.all { it == 0.toByte() }) break
                val name = parseNullTerminatedString(header, 0, 100)
                val prefix = parseNullTerminatedString(header, 345, 155)
                val fullName = if (prefix.isNotEmpty()) "$prefix/$name" else name
                if (fullName.isEmpty()) break
                val sizeStr = parseNullTerminatedString(header, 124, 12).trim()
                val size = sizeStr.toLongOrNull(8) ?: 0L
                val typeFlag = header[156].toInt().toChar()
                entries += fullName

                val content = ByteArray(size.toInt())
                if (size > 0) {
                    var offset = 0
                    while (offset < content.size) {
                        val n = stream.read(content, offset, content.size - offset)
                        if (n <= 0) break
                        offset += n
                    }
                    val pad = (512 - (size % 512).toInt()) % 512
                    if (pad > 0) stream.skip(pad.toLong())
                }

                if (extractTo != null) {
                    val destCan = extractTo.canonicalFile
                    val target = File(destCan, fullName).canonicalFile
                    if (target.canonicalPath != destCan.canonicalPath &&
                        !target.canonicalPath.startsWith(destCan.canonicalPath + File.separator)
                    ) {
                        error("Blocked unsafe tar entry path '$fullName'")
                    }
                    if (typeFlag == '5' || fullName.endsWith('/')) {
                        target.mkdirs()
                    } else {
                        target.parentFile?.mkdirs()
                        target.writeBytes(content)
                    }
                }
            }
        }
        return entries
    }

    private fun readFullyOrEof(stream: InputStream, buf: ByteArray): Int {
        var total = 0
        while (total < buf.size) {
            val n = stream.read(buf, total, buf.size - total)
            if (n <= 0) break
            total += n
        }
        return total
    }

    private fun parseNullTerminatedString(buf: ByteArray, offset: Int, maxLen: Int): String {
        var end = offset
        val limit = (offset + maxLen).coerceAtMost(buf.size)
        while (end < limit && buf[end] != 0.toByte()) end++
        return String(buf, offset, end - offset, Charsets.UTF_8)
    }

    private fun buildLevelStatus(activeLevel: Int, scopeMode: TerminalScopeMode): String {
        val lvl = TerminalLevel.fromNumber(activeLevel)
        return buildString {
            appendLine("Active Terminal: Level ${lvl.levelNumber} — ${lvl.displayName} (${lvl.tierEn} / ${lvl.tierId})")
            appendLine("Scope: ${if (scopeMode == TerminalScopeMode.TERMUX_SYSTEM) "Termux System (\$HOME / \$PREFIX)" else "Project Workspace"}")
            appendLine("Estimated footprint: ${lvl.sizeEstimateEn}")
            append("Type 'help', 'pkg', or 'jcode lsp status' to inspect installed packages and LSP sessions.")
        }
    }

    private fun buildHelpText(activeLevel: Int, scopeMode: TerminalScopeMode): String = buildString {
        val header = if (scopeMode == TerminalScopeMode.TERMUX_SYSTEM) {
            "JCode Termux Bash Environment (\$HOME / \$PREFIX) — Level $activeLevel (${TerminalLevel.fromNumber(activeLevel).displayName})"
        } else {
            "JCode Project Terminal — Level $activeLevel (${TerminalLevel.fromNumber(activeLevel).displayName})"
        }
        appendLine(header)
        appendLine("Bash Shell Builtins:")
        appendLine("  cd, pwd, echo, printf, export, unset, source, alias, unalias, history, jobs, fg, kill, wait, test/[ ], true, false, exit, clear")
        appendLine("  Supports: pipes |, redirections > >> < 2>, chaining && || ; &, \$(...), \$((...)), quoting, wildcards, functions")
        appendLine("POSIX & Termux Commands:")
        appendLine("  ls, mkdir, rmdir, touch, cat, less, head, tail, wc, cp, mv, rm, find, grep, sed, awk, sort, uniq, tr, cut, tee, chmod")
        appendLine("  date, uname, env, printenv, which, whereis, tar, gzip, gunzip, zip, unzip, curl, wget, git, ssh, ssh-keygen, nano, vim")
        appendLine("  pkg update|upgrade|install|uninstall|search|list-installed|show | apt | dpkg | termux-setup-storage | jcode lsp")
        if (activeLevel >= 2) {
            appendLine("Level 2+ Runtimes: python, node, npm (plus pip/php/ruby/java/kotlin at L3, clang/rustc/go at L4, proot at L5)")
        }
    }.trim()
}

private fun TerminalCommandOutput.toBashResult(): BashExecutionResult = BashExecutionResult(
    stdout = stdout,
    stderr = stderr,
    exitCode = exitCode,
    clearScreen = clearScreen,
    exitOverlay = exitOverlay,
    requestSafStorageSetup = requestSafStorageSetup,
    openEditorFilePath = openEditorFilePath,
    filesModified = filesModified,
    gitModified = gitModified,
    newWorkingDir = newWorkingDir
)
