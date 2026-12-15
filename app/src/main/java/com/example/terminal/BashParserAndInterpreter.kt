package com.example.terminal

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File

data class BashExecutionResult(
    val stdout: String = "",
    val stderr: String = "",
    val exitCode: Int = 0,
    val clearScreen: Boolean = false,
    val exitOverlay: Boolean = false,
    val requestSafStorageSetup: Boolean = false,
    val openEditorFilePath: String? = null,
    val filesModified: Boolean = false,
    val gitModified: Boolean = false,
    val newWorkingDir: File? = null
)

typealias ExternalCommandExecutor = suspend (
    cmd: String,
    args: List<String>,
    stdin: String,
    session: BashShellState,
    envOverrides: Map<String, String>
) -> BashExecutionResult

private enum class OpKind {
    SEMI, DOUBLE_SEMI, NEWLINE, AND_IF, OR_IF, BG, PIPE,
    REDIR_OUT, REDIR_APPEND, REDIR_IN, REDIR_ERR, REDIR_ERR_APPEND,
    REDIR_ERR_TO_OUT, REDIR_BOTH, REDIR_BOTH_APPEND, HERE_STRING,
    LBRACE, RBRACE, LPAREN, RPAREN
}

private sealed interface LexToken {
    data class Word(val raw: String) : LexToken
    data class Op(val kind: OpKind) : LexToken
}

private class ControlSignal(val kind: String, val code: Int = 0) : Throwable()

/**
 * Full Bash-compatible command interpreter supporting variable expansion, quoting,
 * escaping, command substitution $(...), arithmetic $((...)), pipes |, redirections,
 * chaining && || ;, globbing, functions, aliases, loops, conditionals, $?, and &.
 */
class BashParserAndInterpreter(
    private val sharedStorage: AndroidSharedStorageResolver?,
    private val pathResolver: (session: BashShellState, rawPath: String) -> File?,
    private val canReadPath: (session: BashShellState, rawPath: String) -> Boolean = { _, _ -> true },
    private val externalExecutor: ExternalCommandExecutor
) {
    private val bgScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    suspend fun ensureStartupLoaded(session: BashShellState) {
        if (session.startupLoaded) return
        session.startupLoaded = true
        val bashrcSys = File(session.prefixDir, "etc/bash.bashrc")
        if (bashrcSys.isFile) {
            runCatching { executeScript(bashrcSys.readText(Charsets.UTF_8), session, recordHist = false) }
        }
        val bashrcUser = File(session.homeDir, ".bashrc")
        if (bashrcUser.isFile) {
            runCatching { executeScript(bashrcUser.readText(Charsets.UTF_8), session, recordHist = false) }
        }
    }

    suspend fun executeLine(
        commandLine: String,
        session: BashShellState,
        recordHist: Boolean = true
    ): BashExecutionResult {
        ensureStartupLoaded(session)
        session.interruptRequested.set(false)
        val trimmed = commandLine.trim()
        if (trimmed.isEmpty()) return BashExecutionResult(exitCode = session.lastExitCode)
        if (recordHist) session.recordHistory(trimmed)
        return executeScript(trimmed, session, recordHist = false)
    }

    suspend fun executeScript(
        script: String,
        session: BashShellState,
        recordHist: Boolean = false
    ): BashExecutionResult {
        if (recordHist && script.isNotBlank()) session.recordHistory(script)
        val tokens = lex(script)
        if (tokens.isEmpty()) return BashExecutionResult(exitCode = session.lastExitCode)
        return try {
            val result = evalTokenStream(tokens, session, stdin = "")
            session.lastExitCode = result.exitCode
            result
        } catch (ctrl: ControlSignal) {
            BashExecutionResult(exitCode = ctrl.code)
        }
    }

    private suspend fun evalTokenStream(
        tokens: List<LexToken>,
        session: BashShellState,
        stdin: String
    ): BashExecutionResult {
        val stdoutBuf = StringBuilder()
        val stderrBuf = StringBuilder()
        var lastCode = session.lastExitCode
        var clearScreen = false
        var exitOverlay = false
        var requestSaf = false
        var openEditorPath: String? = null
        var filesMod = false
        var gitMod = false
        var newCwd: File? = null

        fun mergeMeta(res: BashExecutionResult) {
            if (res.stdout.isNotEmpty()) {
                if (stdoutBuf.isNotEmpty() && !stdoutBuf.endsWith("\n")) stdoutBuf.append('\n')
                stdoutBuf.append(res.stdout)
            }
            if (res.stderr.isNotEmpty()) {
                if (stderrBuf.isNotEmpty() && !stderrBuf.endsWith("\n")) stderrBuf.append('\n')
                stderrBuf.append(res.stderr)
            }
            lastCode = res.exitCode
            session.lastExitCode = lastCode
            if (res.clearScreen) clearScreen = true
            if (res.exitOverlay) exitOverlay = true
            if (res.requestSafStorageSetup) requestSaf = true
            if (res.openEditorFilePath != null) openEditorPath = res.openEditorFilePath
            if (res.filesModified) filesMod = true
            if (res.gitModified) gitMod = true
            if (res.newWorkingDir != null) newCwd = res.newWorkingDir
        }

        // Split by top-level ;, \n, & into sequence units while preserving && and ||
        val statements = splitTopLevelStatements(tokens)
        for ((stmtTokens, background) in statements) {
            if (session.interruptRequested.get()) {
                return BashExecutionResult(stdoutBuf.toString(), stderrBuf.toString(), 130)
            }
            if (stmtTokens.isEmpty()) continue
            if (background) {
                val cmdLabel = stmtTokens.joinToString(" ") { tokenToText(it) }
                val jobRec = session.allocateJobRecord(cmdLabel)
                val sub = session.forkSubshell()
                val job = bgScope.launch {
                    val bgRes = evalAndOrChain(stmtTokens, sub, "")
                    jobRec.exitCode = bgRes.exitCode
                    jobRec.outputSummary = bgRes.stdout.ifBlank { bgRes.stderr }.take(300)
                    jobRec.status = if (sub.interruptRequested.get()) BashJobStatus.KILLED else BashJobStatus.DONE
                }
                jobRec.job = job
                mergeMeta(BashExecutionResult(stdout = "[${jobRec.jobId}] ${jobRec.pid}", exitCode = 0))
            } else {
                val res = evalAndOrChain(stmtTokens, session, stdin)
                mergeMeta(res)
                if (res.exitOverlay) break
            }
        }

        return BashExecutionResult(
            stdout = stdoutBuf.toString().trimEnd('\n'),
            stderr = stderrBuf.toString().trimEnd('\n'),
            exitCode = lastCode,
            clearScreen = clearScreen,
            exitOverlay = exitOverlay,
            requestSafStorageSetup = requestSaf,
            openEditorFilePath = openEditorPath,
            filesModified = filesMod,
            gitModified = gitMod,
            newWorkingDir = newCwd
        )
    }

    private suspend fun evalAndOrChain(
        tokens: List<LexToken>,
        session: BashShellState,
        stdin: String
    ): BashExecutionResult {
        val parts = splitAndOr(tokens)
        var accStdout = StringBuilder()
        var accStderr = StringBuilder()
        var lastRes = BashExecutionResult(exitCode = 0)
        var shouldRun = true

        var i = 0
        while (i < parts.size) {
            val (pipeTokens, nextOp) = parts[i]
            if (shouldRun && pipeTokens.isNotEmpty()) {
                val res = evalPipeline(pipeTokens, session, stdin)
                if (res.stdout.isNotEmpty()) {
                    if (accStdout.isNotEmpty() && !accStdout.endsWith("\n")) accStdout.append('\n')
                    accStdout.append(res.stdout)
                }
                if (res.stderr.isNotEmpty()) {
                    if (accStderr.isNotEmpty() && !accStderr.endsWith("\n")) accStderr.append('\n')
                    accStderr.append(res.stderr)
                }
                lastRes = res
                session.lastExitCode = res.exitCode
            }
            shouldRun = when (nextOp) {
                OpKind.AND_IF -> lastRes.exitCode == 0
                OpKind.OR_IF -> lastRes.exitCode != 0
                else -> true
            }
            i++
        }

        return lastRes.copy(
            stdout = accStdout.toString().trimEnd('\n'),
            stderr = accStderr.toString().trimEnd('\n')
        )
    }

    private suspend fun evalPipeline(
        tokens: List<LexToken>,
        session: BashShellState,
        initialStdin: String
    ): BashExecutionResult {
        val stages = splitTopLevelBy(tokens, OpKind.PIPE)
        if (stages.size == 1) {
            return evalSingleCommandOrCompound(stages.first(), session, initialStdin)
        }
        var currentStdin = initialStdin
        val combinedErr = StringBuilder()
        var lastRes = BashExecutionResult(exitCode = 0)
        stages.forEachIndexed { idx, stageTokens ->
            val stageSession = if (idx < stages.lastIndex) session.forkSubshell() else session
            val res = evalSingleCommandOrCompound(stageTokens, stageSession, currentStdin)
            currentStdin = if (res.stdout.isNotEmpty()) res.stdout + "\n" else ""
            if (res.stderr.isNotEmpty()) {
                if (combinedErr.isNotEmpty()) combinedErr.append('\n')
                combinedErr.append(res.stderr)
            }
            lastRes = res
        }
        return lastRes.copy(stderr = combinedErr.toString().trimEnd('\n'))
    }

    private suspend fun evalSingleCommandOrCompound(
        rawTokens: List<LexToken>,
        session: BashShellState,
        stdin: String
    ): BashExecutionResult {
        val tokens = rawTokens.dropWhile { it is LexToken.Op && (it.kind == OpKind.NEWLINE || it.kind == OpKind.SEMI) }
        if (tokens.isEmpty()) return BashExecutionResult(exitCode = 0)

        // Subshell ( ... )
        val first = tokens.first()
        if (first is LexToken.Op && first.kind == OpKind.LPAREN) {
            val closeIdx = findMatchingDelim(tokens, 0, OpKind.LPAREN, OpKind.RPAREN)
            if (closeIdx > 0) {
                val inner = tokens.subList(1, closeIdx)
                val redirTail = tokens.subList(closeIdx + 1, tokens.size)
                val sub = session.forkSubshell()
                val res = evalTokenStream(inner, sub, stdin)
                return applyRedirections(redirTail, res, session)
            }
        }

        // Brace group { ...; }
        if (first is LexToken.Op && first.kind == OpKind.LBRACE) {
            val closeIdx = findMatchingDelim(tokens, 0, OpKind.LBRACE, OpKind.RBRACE)
            if (closeIdx > 0) {
                val inner = tokens.subList(1, closeIdx)
                val redirTail = tokens.subList(closeIdx + 1, tokens.size)
                val res = evalTokenStream(inner, session, stdin)
                return applyRedirections(redirTail, res, session)
            }
        }

        // Control keywords: if / for / while / until / case / function
        if (first is LexToken.Word) {
            when (first.raw) {
                "if" -> return evalIfStatement(tokens, session, stdin)
                "for" -> return evalForLoop(tokens, session, stdin)
                "while" -> return evalWhileLoop(tokens, session, stdin, invert = false)
                "until" -> return evalWhileLoop(tokens, session, stdin, invert = true)
                "case" -> return evalCaseStatement(tokens, session, stdin)
                "function" -> return evalFunctionDef(tokens, session)
            }
            // POSIX function definition: name() { ... }
            if (first.raw.endsWith("()") && tokens.size >= 2 && tokens[1] is LexToken.Op && (tokens[1] as LexToken.Op).kind == OpKind.LBRACE) {
                val fnName = first.raw.removeSuffix("()").trim()
                val closeIdx = findMatchingDelim(tokens, 1, OpKind.LBRACE, OpKind.RBRACE)
                if (fnName.isNotBlank() && closeIdx > 1) {
                    val bodySrc = tokens.subList(2, closeIdx).joinToString(" ") { tokenToText(it) }
                    session.functions[fnName] = BashFunctionDef(fnName, bodySrc)
                    return BashExecutionResult(exitCode = 0)
                }
            }
        }

        // Parse redirections from simple command
        val (cmdTokens, redirs, redirErr) = extractRedirections(tokens)
        if (redirErr != null) {
            return BashExecutionResult(stderr = redirErr, exitCode = 1)
        }

        // Resolve input redirection (< or <<<) before running command
        var effectiveStdin = stdin
        for (r in redirs) {
            when (r.op) {
                OpKind.REDIR_IN -> {
                    val expandedTarget = expandWordSingle(r.target, session)
                    val readRes = readTextFromPath(session, expandedTarget)
                    if (readRes.isFailure) {
                        return BashExecutionResult(
                            stderr = "bash: $expandedTarget: ${readRes.exceptionOrNull()?.message ?: "No such file or directory"}",
                            exitCode = 1
                        )
                    }
                    effectiveStdin = readRes.getOrThrow()
                }
                OpKind.HERE_STRING -> {
                    effectiveStdin = expandWordSingle(r.target, session) + "\n"
                }
                else -> Unit
            }
        }

        // Handle leading VAR=VALUE assignments
        val envAssigns = linkedMapOf<String, String>()
        var idx = 0
        while (idx < cmdTokens.size) {
            val w = (cmdTokens[idx] as? LexToken.Word)?.raw ?: break
            val eqIdx = w.indexOf('=')
            val key = if (eqIdx > 0) w.substring(0, eqIdx) else ""
            if (eqIdx > 0 && isValidVarName(key)) {
                envAssigns[key] = expandWordSingle(w.substring(eqIdx + 1), session)
                idx++
            } else break
        }

        if (idx >= cmdTokens.size) {
            // Pure variable assignment(s) without command -> persist in session
            envAssigns.forEach { (k, v) -> session.setVariable(k, v, export = k in session.env) }
            return applyResolvedRedirections(redirs, BashExecutionResult(exitCode = 0), session)
        }

        // Expand alias if first command word matches
        val remainingTokens = cmdTokens.subList(idx, cmdTokens.size).toMutableList()
        val firstWordRaw = (remainingTokens.firstOrNull() as? LexToken.Word)?.raw.orEmpty()
        val aliasExpansion = session.aliases[firstWordRaw]
        if (aliasExpansion != null) {
            val aliasTokens = lex(aliasExpansion)
            remainingTokens.removeAt(0)
            remainingTokens.addAll(0, aliasTokens)
        }

        // Expand all command words (with variable, command substitution, arithmetic, tilde, globbing)
        val expandedArgs = mutableListOf<String>()
        for (tok in remainingTokens) {
            if (tok is LexToken.Word) {
                expandedArgs += expandWordList(tok.raw, session)
            }
        }
        if (expandedArgs.isEmpty()) return BashExecutionResult(exitCode = 0)

        val cmd = expandedArgs.first()
        val args = expandedArgs.drop(1)

        // Apply temporary prefix env overrides if a command follows VAR=VAL
        val savedEnv = envAssigns.mapValues { (k, _) -> session.resolveVariable(k) }
        envAssigns.forEach { (k, v) -> session.exportVariable(k, v) }
        val execRes = try {
            dispatchCommand(cmd, args, effectiveStdin, session, envAssigns, firstWordRaw)
        } finally {
            if (envAssigns.isNotEmpty()) {
                envAssigns.keys.forEach { k ->
                    val prev = savedEnv[k]
                    if (prev == null) session.unsetVariable(k) else session.setVariable(k, prev, export = k in session.env)
                }
            }
        }

        return applyResolvedRedirections(redirs, execRes, session)
    }

    private suspend fun dispatchCommand(
        cmd: String,
        args: List<String>,
        stdin: String,
        session: BashShellState,
        envOverrides: Map<String, String>,
        rawFirstWord: String = cmd
    ): BashExecutionResult {
        // 1. User-defined shell function
        session.functions[cmd]?.let { fn ->
            val prevPos = session.positionalArgs.toList()
            session.positionalArgs.clear()
            session.positionalArgs.addAll(args)
            return try {
                executeScript(fn.bodySource, session)
            } catch (ret: ControlSignal) {
                if (ret.kind == "return") BashExecutionResult(exitCode = ret.code) else throw ret
            } finally {
                session.positionalArgs.clear()
                session.positionalArgs.addAll(prevPos)
            }
        }

        // 2. Bash Built-ins
        return when (cmd) {
            ":" , "true" -> BashExecutionResult(exitCode = 0)
            "false" -> BashExecutionResult(exitCode = 1)
            "echo" -> handleEcho(args)
            "printf" -> handlePrintf(args)
            "pwd" -> BashExecutionResult(stdout = session.cwdPath, exitCode = 0)
            "cd" -> handleCd(args, session)
            "export" -> handleExport(args, session)
            "local" -> handleExport(args, session, export = false)
            "unset" -> handleUnset(args, session)
            "source", "." -> handleSource(args, session)
            "alias" -> handleAlias(args, session)
            "unalias" -> handleUnalias(args, session)
            "history" -> handleHistory(args, session)
            "jobs" -> handleJobs(session)
            "kill" -> handleKill(args, session)
            "wait" -> {
                session.backgroundJobs.values.forEach { it.job?.join() }
                BashExecutionResult(exitCode = 0)
            }
            "fg" -> {
                val jobId = args.firstOrNull()?.removePrefix("%")?.toIntOrNull()
                    ?: session.backgroundJobs.keys.maxOrNull()
                val rec = jobId?.let { session.backgroundJobs[it] }
                if (rec == null) {
                    BashExecutionResult(stderr = "bash: fg: no such job", exitCode = 1)
                } else {
                    rec.job?.join()
                    BashExecutionResult(stdout = rec.outputSummary, exitCode = rec.exitCode)
                }
            }
            "sleep" -> {
                val sec = args.firstOrNull()?.toDoubleOrNull()?.coerceIn(0.0, 30.0) ?: 0.0
                delay((sec * 1000).toLong())
                BashExecutionResult(exitCode = 0)
            }
            "read" -> {
                val varName = args.lastOrNull { !it.startsWith("-") } ?: "REPLY"
                val line = stdin.lineSequence().firstOrNull().orEmpty()
                session.setVariable(varName, line)
                BashExecutionResult(exitCode = if (stdin.isEmpty()) 1 else 0)
            }
            "test", "[" -> handleTest(cmd, args, session)
            "return" -> throw ControlSignal("return", args.firstOrNull()?.toIntOrNull() ?: session.lastExitCode)
            "break" -> throw ControlSignal("break", 0)
            "continue" -> throw ControlSignal("continue", 0)
            "type", "command" -> {
                val target = args.lastOrNull() ?: return BashExecutionResult(exitCode = 0)
                when {
                    target in BUILTIN_NAMES -> BashExecutionResult(stdout = "$target is a shell builtin")
                    target in session.aliases -> BashExecutionResult(stdout = "$target is aliased to `${session.aliases[target]}'")
                    target in session.functions -> BashExecutionResult(stdout = "$target is a function")
                    else -> externalExecutor("which", listOf(target), stdin, session, envOverrides)
                }
            }
            "bash", "sh" -> handleSubShellScript(args, stdin, session)
            "clear", "cls" -> BashExecutionResult(clearScreen = true, exitCode = 0)
            "exit" -> if (session.scopeMode == TerminalScopeMode.TERMUX_SYSTEM) {
                BashExecutionResult(stdout = "Session backgrounded. Tap terminal icon to resume.", exitOverlay = true, exitCode = 0)
            } else {
                BashExecutionResult(stdout = "Use the close button to hide the bottom panel.", exitCode = 0)
            }
            else -> {
                val res = externalExecutor(cmd, args, stdin, session, envOverrides)
                if (res.exitCode == 127 && args.isEmpty() && isDirectDirNavigationToken(rawFirstWord, cmd) && isDirPath(session, cmd)) {
                    handleCd(listOf(cmd), session)
                } else {
                    res
                }
            }
        }
    }

    private fun isDirectDirNavigationToken(rawFirstWord: String, expandedCmd: String): Boolean {
        return rawFirstWord.contains('$') ||
            rawFirstWord.startsWith("~") ||
            rawFirstWord.startsWith("/") ||
            rawFirstWord.startsWith(".") ||
            expandedCmd.startsWith("/") ||
            expandedCmd == ".." ||
            expandedCmd.startsWith("./") ||
            expandedCmd.startsWith("../")
    }

    private fun handleEcho(args: List<String>): BashExecutionResult {
        var noNewline = false
        var interpretEscapes = false
        var idx = 0
        while (idx < args.size && args[idx].startsWith("-") && args[idx].length > 1) {
            val flags = args[idx].substring(1)
            if (flags.all { it == 'n' || it == 'e' || it == 'E' }) {
                if ('n' in flags) noNewline = true
                if ('e' in flags) interpretEscapes = true
                if ('E' in flags) interpretEscapes = false
                idx++
            } else break
        }
        var text = args.drop(idx).joinToString(" ")
        if (interpretEscapes) text = unescapeAnsiC(text)
        return BashExecutionResult(stdout = text, exitCode = 0)
    }

    private fun handlePrintf(args: List<String>): BashExecutionResult {
        if (args.isEmpty()) return BashExecutionResult(exitCode = 0)
        val fmt = unescapeAnsiC(args[0])
        val rest = args.drop(1)
        var argIdx = 0
        val out = StringBuilder()
        var i = 0
        while (i < fmt.length) {
            if (fmt[i] == '%' && i + 1 < fmt.length) {
                val spec = fmt[i + 1]
                when (spec) {
                    's' -> { out.append(rest.getOrNull(argIdx++).orEmpty()); i += 2 }
                    'd', 'i' -> { out.append(rest.getOrNull(argIdx++)?.toLongOrNull() ?: 0L); i += 2 }
                    '%' -> { out.append('%'); i += 2 }
                    else -> { out.append(fmt[i]); i++ }
                }
            } else {
                out.append(fmt[i])
                i++
            }
        }
        return BashExecutionResult(stdout = out.toString().trimEnd('\n'), exitCode = 0)
    }

    private fun handleCd(args: List<String>, session: BashShellState): BashExecutionResult {
        val rawTarget = args.firstOrNull()
        val destPath = when {
            rawTarget == null -> session.homeDir.absolutePath
            rawTarget == "-" -> session.oldPwdPath
            else -> rawTarget
        }

        // Virtual /sdcard / /storage/emulated/0 / ~/storage/* handling
        if (sharedStorage != null && session.scopeMode == TerminalScopeMode.TERMUX_SYSTEM) {
            val virtual = sharedStorage.canonicalVirtualPath(destPath, session.cwdPath)
            if (sharedStorage.isSharedStoragePath(virtual)) {
                return if (sharedStorage.isDirectory(virtual)) {
                    session.updateCwd(virtual)
                    val direct = sharedStorage.resolveDirectOsFile(virtual)
                    BashExecutionResult(
                        stdout = if (rawTarget == "-") virtual else "",
                        exitCode = 0,
                        newWorkingDir = direct ?: File(virtual)
                    )
                } else {
                    BashExecutionResult(stderr = "bash: cd: $destPath: No such file or directory", exitCode = 1)
                }
            }
        }

        val resolved = pathResolver(session, destPath)
            ?: return BashExecutionResult(
                stderr = if (session.scopeMode == TerminalScopeMode.TERMUX_SYSTEM) {
                    "bash: cd: $destPath: Permission denied outside permitted roots."
                } else {
                    "bash: cd: $destPath: Cannot navigate outside project root."
                },
                exitCode = 1
            )
        if (!resolved.exists() || !resolved.isDirectory) {
            return BashExecutionResult(stderr = "bash: cd: $destPath: No such file or directory", exitCode = 1)
        }
        session.updateCwd(resolved.canonicalPath)
        return BashExecutionResult(
            stdout = if (rawTarget == "-") resolved.canonicalPath else "",
            exitCode = 0,
            newWorkingDir = resolved.canonicalFile
        )
    }

    private fun handleExport(args: List<String>, session: BashShellState, export: Boolean = true): BashExecutionResult {
        if (args.isEmpty() || (args.size == 1 && args[0] == "-p")) {
            val out = session.env.entries.joinToString("\n") { (k, v) -> "declare -x $k=\"$v\"" }
            return BashExecutionResult(stdout = out, exitCode = 0)
        }
        for (arg in args) {
            if (arg.startsWith("-")) continue
            val eq = arg.indexOf('=')
            if (eq > 0) {
                val k = arg.substring(0, eq)
                val v = arg.substring(eq + 1)
                if (export) session.exportVariable(k, v) else session.setVariable(k, v, export = false)
            } else {
                if (export) session.exportVariable(arg, null)
            }
        }
        return BashExecutionResult(exitCode = 0)
    }

    private fun handleUnset(args: List<String>, session: BashShellState): BashExecutionResult {
        val isFunc = args.contains("-f")
        args.filterNot { it.startsWith("-") }.forEach { name ->
            if (isFunc) session.functions.remove(name) else session.unsetVariable(name)
        }
        return BashExecutionResult(exitCode = 0)
    }

    private suspend fun handleSource(args: List<String>, session: BashShellState): BashExecutionResult {
        val target = args.firstOrNull() ?: return BashExecutionResult(stderr = "bash: source: filename argument required", exitCode = 2)
        val res = readTextFromPath(session, target)
        return res.fold(
            onSuccess = { text -> executeScript(text, session) },
            onFailure = { BashExecutionResult(stderr = "bash: $target: ${it.message ?: "No such file or directory"}", exitCode = 1) }
        )
    }

    private fun handleAlias(args: List<String>, session: BashShellState): BashExecutionResult {
        if (args.isEmpty()) {
            val out = session.aliases.entries.joinToString("\n") { (k, v) -> "alias $k='$v'" }
            return BashExecutionResult(stdout = out, exitCode = 0)
        }
        val out = StringBuilder()
        var code = 0
        for (arg in args) {
            val eq = arg.indexOf('=')
            if (eq > 0) {
                val k = arg.substring(0, eq)
                val v = arg.substring(eq + 1)
                session.aliases[k] = v
            } else {
                val found = session.aliases[arg]
                if (found != null) {
                    if (out.isNotEmpty()) out.append('\n')
                    out.append("alias $arg='$found'")
                } else {
                    code = 1
                }
            }
        }
        return BashExecutionResult(stdout = out.toString(), exitCode = code)
    }

    private fun handleUnalias(args: List<String>, session: BashShellState): BashExecutionResult {
        if (args.contains("-a")) {
            session.aliases.clear()
            return BashExecutionResult(exitCode = 0)
        }
        args.filterNot { it.startsWith("-") }.forEach { session.aliases.remove(it) }
        return BashExecutionResult(exitCode = 0)
    }

    private fun handleHistory(args: List<String>, session: BashShellState): BashExecutionResult {
        if (args.contains("-c")) {
            session.clearHistory()
            return BashExecutionResult(exitCode = 0)
        }
        val out = session.history.mapIndexed { idx, line -> "${(idx + 1).toString().padStart(4)}  $line" }.joinToString("\n")
        return BashExecutionResult(stdout = out, exitCode = 0)
    }

    private fun handleJobs(session: BashShellState): BashExecutionResult {
        val out = session.backgroundJobs.values.sortedBy { it.jobId }.joinToString("\n") { rec ->
            "[${rec.jobId}]  ${rec.status.name.lowercase().replaceFirstChar { it.uppercase() }} (${rec.pid})  ${rec.command}"
        }
        return BashExecutionResult(stdout = out.ifBlank { "(no active jobs)" }, exitCode = 0)
    }

    private fun handleKill(args: List<String>, session: BashShellState): BashExecutionResult {
        val target = args.lastOrNull()?.removePrefix("%")?.toIntOrNull()
            ?: return BashExecutionResult(stderr = "Usage: kill [-9] <pid|%jobId>", exitCode = 1)
        val jobRec = session.backgroundJobs[target]
            ?: session.backgroundJobs.values.firstOrNull { it.pid == target }
        if (jobRec != null) {
            jobRec.job?.cancel()
            jobRec.status = BashJobStatus.KILLED
            return BashExecutionResult(stdout = "[${jobRec.jobId}] Terminated (${jobRec.pid})", exitCode = 0)
        }
        return BashExecutionResult(stderr = "bash: kill: ($target) - No such process", exitCode = 1)
    }

    private suspend fun handleSubShellScript(
        args: List<String>,
        stdin: String,
        session: BashShellState
    ): BashExecutionResult {
        val cIdx = args.indexOf("-c")
        if (cIdx >= 0) {
            val inlineScript = args.getOrNull(cIdx + 1).orEmpty()
            val sub = session.forkSubshell()
            return executeScript(inlineScript, sub)
        }
        val scriptPath = args.firstOrNull { !it.startsWith("-") }
        if (scriptPath != null) {
            val readRes = readTextFromPath(session, scriptPath)
            return readRes.fold(
                onSuccess = { text ->
                    val sub = session.forkSubshell()
                    sub.positionalArgs.clear()
                    sub.positionalArgs.addAll(args.dropWhile { it != scriptPath }.drop(1))
                    executeScript(text, sub)
                },
                onFailure = {
                    BashExecutionResult(stderr = "bash: $scriptPath: ${it.message ?: "No such file or directory"}", exitCode = 127)
                }
            )
        }
        if (stdin.isNotBlank()) {
            val sub = session.forkSubshell()
            return executeScript(stdin, sub)
        }
        return BashExecutionResult(stdout = "GNU bash, version 5.2.37 (aarch64-linux-android · JCode Bionic)", exitCode = 0)
    }

    private fun handleTest(cmd: String, args: List<String>, session: BashShellState): BashExecutionResult {
        val cleanArgs = if (cmd == "[" && args.lastOrNull() == "]") args.dropLast(1) else args
        if (cleanArgs.isEmpty()) return BashExecutionResult(exitCode = 1)
        val ok = when (cleanArgs.size) {
            1 -> cleanArgs[0].isNotEmpty()
            2 -> when (cleanArgs[0]) {
                "!" -> cleanArgs[1].isEmpty()
                "-z" -> cleanArgs[1].isEmpty()
                "-n" -> cleanArgs[1].isNotEmpty()
                "-e" -> pathExists(session, cleanArgs[1])
                "-f" -> isRegularFile(session, cleanArgs[1])
                "-d" -> isDirPath(session, cleanArgs[1])
                "-r" -> canReadPath(session, cleanArgs[1])
                "-s" -> (pathResolver(session, cleanArgs[1])?.length() ?: 0L) > 0L
                else -> true
            }
            3 -> {
                val (a, op, b) = Triple(cleanArgs[0], cleanArgs[1], cleanArgs[2])
                when (op) {
                    "=", "==" -> a == b
                    "!=" -> a != b
                    "-eq" -> (a.toLongOrNull() ?: 0L) == (b.toLongOrNull() ?: 0L)
                    "-ne" -> (a.toLongOrNull() ?: 0L) != (b.toLongOrNull() ?: 0L)
                    "-lt" -> (a.toLongOrNull() ?: 0L) < (b.toLongOrNull() ?: 0L)
                    "-le" -> (a.toLongOrNull() ?: 0L) <= (b.toLongOrNull() ?: 0L)
                    "-gt" -> (a.toLongOrNull() ?: 0L) > (b.toLongOrNull() ?: 0L)
                    "-ge" -> (a.toLongOrNull() ?: 0L) >= (b.toLongOrNull() ?: 0L)
                    else -> false
                }
            }
            else -> false
        }
        return BashExecutionResult(exitCode = if (ok) 0 else 1)
    }

    private suspend fun evalIfStatement(
        tokens: List<LexToken>,
        session: BashShellState,
        stdin: String
    ): BashExecutionResult {
        // Basic `if <cond>; then <body> [elif <cond>; then <body>]* [else <body>] fi`
        val fiIdx = findMatchingKeyword(tokens, "if", "fi")
        if (fiIdx < 0) return BashExecutionResult(stderr = "bash: syntax error: unexpected end of file (expected 'fi')", exitCode = 2)
        val inner = tokens.subList(1, fiIdx)
        val branches = parseIfBranches(inner)
        for ((cond, body) in branches.first) {
            val cRes = evalTokenStream(cond, session, stdin)
            if (cRes.exitCode == 0) {
                return evalTokenStream(body, session, stdin)
            }
        }
        branches.second?.let { elseBody ->
            return evalTokenStream(elseBody, session, stdin)
        }
        return BashExecutionResult(exitCode = 0)
    }

    private suspend fun evalForLoop(
        tokens: List<LexToken>,
        session: BashShellState,
        stdin: String
    ): BashExecutionResult {
        val doneIdx = findMatchingKeyword(tokens, "for", "done")
        if (doneIdx < 0) return BashExecutionResult(stderr = "bash: syntax error: expected 'done'", exitCode = 2)
        val varName = (tokens.getOrNull(1) as? LexToken.Word)?.raw
            ?: return BashExecutionResult(stderr = "bash: syntax error near `for'", exitCode = 2)
        val inIdx = tokens.indexOfFirst { it is LexToken.Word && it.raw == "in" }
        val doIdx = tokens.indexOfFirst { it is LexToken.Word && it.raw == "do" }
        if (doIdx < 0 || doIdx >= doneIdx) return BashExecutionResult(stderr = "bash: syntax error: expected 'do'", exitCode = 2)

        val itemTokens = if (inIdx in 2 until doIdx) {
            tokens.subList(inIdx + 1, doIdx).takeWhile {
                !(it is LexToken.Op && (it.kind == OpKind.SEMI || it.kind == OpKind.NEWLINE))
            }
        } else emptyList()
        val items = itemTokens.flatMap { tok ->
            if (tok is LexToken.Word) expandWordList(tok.raw, session) else emptyList()
        }
        val body = tokens.subList(doIdx + 1, doneIdx)
        val out = StringBuilder()
        val err = StringBuilder()
        var lastCode = 0
        for (item in items) {
            if (session.interruptRequested.get()) break
            session.setVariable(varName, item)
            try {
                val res = evalTokenStream(body, session, stdin)
                if (res.stdout.isNotEmpty()) { if (out.isNotEmpty()) out.append('\n'); out.append(res.stdout) }
                if (res.stderr.isNotEmpty()) { if (err.isNotEmpty()) err.append('\n'); err.append(res.stderr) }
                lastCode = res.exitCode
            } catch (sig: ControlSignal) {
                when (sig.kind) {
                    "break" -> break
                    "continue" -> continue
                    else -> throw sig
                }
            }
        }
        return BashExecutionResult(stdout = out.toString(), stderr = err.toString(), exitCode = lastCode)
    }

    private suspend fun evalWhileLoop(
        tokens: List<LexToken>,
        session: BashShellState,
        stdin: String,
        invert: Boolean
    ): BashExecutionResult {
        val startKw = (tokens.first() as LexToken.Word).raw
        val doneIdx = findMatchingKeyword(tokens, startKw, "done")
        val doIdx = tokens.indexOfFirst { it is LexToken.Word && it.raw == "do" }
        if (doneIdx < 0 || doIdx < 0 || doIdx >= doneIdx) {
            return BashExecutionResult(stderr = "bash: syntax error near `$startKw'", exitCode = 2)
        }
        val cond = tokens.subList(1, doIdx)
        val body = tokens.subList(doIdx + 1, doneIdx)
        val out = StringBuilder()
        val err = StringBuilder()
        var lastCode = 0
        var guard = 0
        while (guard++ < 500 && !session.interruptRequested.get()) {
            val cRes = evalTokenStream(cond, session, stdin)
            val runBody = if (invert) cRes.exitCode != 0 else cRes.exitCode == 0
            if (!runBody) break
            try {
                val bRes = evalTokenStream(body, session, stdin)
                if (bRes.stdout.isNotEmpty()) { if (out.isNotEmpty()) out.append('\n'); out.append(bRes.stdout) }
                if (bRes.stderr.isNotEmpty()) { if (err.isNotEmpty()) err.append('\n'); err.append(bRes.stderr) }
                lastCode = bRes.exitCode
            } catch (sig: ControlSignal) {
                when (sig.kind) {
                    "break" -> break
                    "continue" -> continue
                    else -> throw sig
                }
            }
        }
        return BashExecutionResult(stdout = out.toString(), stderr = err.toString(), exitCode = lastCode)
    }

    private suspend fun evalCaseStatement(
        tokens: List<LexToken>,
        session: BashShellState,
        stdin: String
    ): BashExecutionResult {
        val esacIdx = findMatchingKeyword(tokens, "case", "esac")
        if (esacIdx < 0) return BashExecutionResult(stderr = "bash: syntax error: expected 'esac'", exitCode = 2)
        val wordTok = (tokens.getOrNull(1) as? LexToken.Word)?.raw
            ?: return BashExecutionResult(stderr = "bash: syntax error near `case'", exitCode = 2)
        val inIdx = tokens.indexOfFirst { it is LexToken.Word && it.raw == "in" }
        if (inIdx < 2 || inIdx >= esacIdx) {
            return BashExecutionResult(stderr = "bash: syntax error near `in'", exitCode = 2)
        }
        val subject = expandWordSingle(wordTok, session)
        val inner = tokens.subList(inIdx + 1, esacIdx)

        // Parse arms delimited by top-level ;;
        val arms = mutableListOf<List<LexToken>>()
        var cur = mutableListOf<LexToken>()
        var dCase = 0
        var dIf = 0
        var dLoop = 0
        for (tok in inner) {
            if (tok is LexToken.Word) {
                when (tok.raw) {
                    "case" -> dCase++
                    "esac" -> if (dCase > 0) dCase--
                    "if" -> dIf++
                    "fi" -> if (dIf > 0) dIf--
                    "for", "while", "until" -> dLoop++
                    "done" -> if (dLoop > 0) dLoop--
                }
            }
            if (tok is LexToken.Op && tok.kind == OpKind.DOUBLE_SEMI && dCase == 0 && dIf == 0 && dLoop == 0) {
                if (cur.isNotEmpty()) {
                    arms += cur.toList()
                    cur.clear()
                }
            } else {
                cur += tok
            }
        }
        if (cur.isNotEmpty()) arms += cur.toList()

        for (rawArm in arms) {
            val arm = rawArm.dropWhile { it is LexToken.Op && (it.kind == OpKind.NEWLINE || it.kind == OpKind.SEMI) }
            if (arm.isEmpty()) continue
            val patStart = if (arm.firstOrNull() is LexToken.Op && (arm.first() as LexToken.Op).kind == OpKind.LPAREN) 1 else 0
            val rparenIdx = (patStart until arm.size).firstOrNull { idx ->
                val t = arm[idx]
                t is LexToken.Op && t.kind == OpKind.RPAREN
            } ?: continue
            val patternTokens = arm.subList(patStart, rparenIdx)
            val bodyTokens = arm.subList(rparenIdx + 1, arm.size)

            val patterns = mutableListOf<String>()
            for (pt in patternTokens) {
                if (pt is LexToken.Word) {
                    patterns += expandWordSingle(pt.raw, session)
                }
            }
            val matched = patterns.any { pat -> globToRegex(pat).matches(subject) }
            if (matched) {
                return evalTokenStream(bodyTokens, session, stdin)
            }
        }
        return BashExecutionResult(exitCode = 0)
    }

    private fun evalFunctionDef(tokens: List<LexToken>, session: BashShellState): BashExecutionResult {
        val fnName = (tokens.getOrNull(1) as? LexToken.Word)?.raw?.removeSuffix("()")
            ?: return BashExecutionResult(stderr = "bash: syntax error near `function'", exitCode = 2)
        val lbraceIdx = tokens.indexOfFirst { it is LexToken.Op && it.kind == OpKind.LBRACE }
        if (lbraceIdx < 0) return BashExecutionResult(stderr = "bash: syntax error: expected '{'", exitCode = 2)
        val rbraceIdx = findMatchingDelim(tokens, lbraceIdx, OpKind.LBRACE, OpKind.RBRACE)
        if (rbraceIdx < 0) return BashExecutionResult(stderr = "bash: syntax error: expected '}'", exitCode = 2)
        val bodySrc = tokens.subList(lbraceIdx + 1, rbraceIdx).joinToString(" ") { tokenToText(it) }
        session.functions[fnName] = BashFunctionDef(fnName, bodySrc)
        return BashExecutionResult(exitCode = 0)
    }

    // ===== Expansion Engine =====

    private suspend fun expandWordList(raw: String, session: BashShellState): List<String> {
        // Quoted segments disable globbing
        val hasQuotes = raw.contains('\'') || raw.contains('"') || raw.contains("\\")
        val expanded = expandWordSingle(raw, session)
        if (!hasQuotes && (expanded.contains('*') || expanded.contains('?') || (expanded.contains('[') && expanded.contains(']')))) {
            val globbed = expandGlob(expanded, session)
            if (globbed.isNotEmpty()) return globbed
        }
        return listOf(expanded)
    }

    suspend fun expandWordSingle(raw: String, session: BashShellState): String {
        val out = StringBuilder()
        var i = 0
        var inSingle = false
        var inDouble = false

        // Handle leading tilde if unquoted
        if (raw == "~") return session.homeDir.absolutePath
        if (raw.startsWith("~/")) {
            return session.homeDir.absolutePath + "/" + expandWordSingle(raw.removePrefix("~/"), session)
        }

        while (i < raw.length) {
            val c = raw[i]
            when {
                inSingle -> {
                    if (c == '\'') inSingle = false else out.append(c)
                    i++
                }
                c == '\'' && !inDouble -> {
                    inSingle = true
                    i++
                }
                c == '"' -> {
                    inDouble = !inDouble
                    i++
                }
                c == '\\' -> {
                    if (i + 1 < raw.length) {
                        val next = raw[i + 1]
                        if (inDouble && next !in charArrayOf('"', '\\', '$', '`')) {
                            out.append('\\').append(next)
                        } else {
                            out.append(next)
                        }
                        i += 2
                    } else {
                        out.append('\\')
                        i++
                    }
                }
                c == '$' && !inDouble && i + 1 < raw.length && raw[i + 1] == '\'' -> {
                    // ANSI-C quoting $'...'
                    val endIdx = findAnsiQuoteEnd(raw, i + 2)
                    val inner = raw.substring(i + 2, endIdx)
                    out.append(unescapeAnsiC(inner))
                    i = (endIdx + 1).coerceAtMost(raw.length)
                }
                c == '$' -> {
                    val (valStr, nextIdx) = expandDollar(raw, i, session)
                    out.append(valStr)
                    i = nextIdx
                }
                c == '`' -> {
                    val endIdx = raw.indexOf('`', i + 1)
                    if (endIdx > i) {
                        val subCmd = raw.substring(i + 1, endIdx)
                        val subRes = executeScript(subCmd, session.forkSubshell())
                        out.append(subRes.stdout.trimEnd('\n'))
                        i = endIdx + 1
                    } else {
                        out.append('`')
                        i++
                    }
                }
                else -> {
                    out.append(c)
                    i++
                }
            }
        }
        return out.toString()
    }

    private suspend fun expandDollar(raw: String, start: Int, session: BashShellState): Pair<String, Int> {
        if (start + 1 >= raw.length) return "$" to (start + 1)
        val next = raw[start + 1]
        if (next == '(' && start + 2 < raw.length && raw[start + 2] == '(') {
            val closeIdx = raw.indexOf("))", start + 3)
            if (closeIdx > 0) {
                val expr = raw.substring(start + 3, closeIdx)
                val valNum = evalArithmetic(expr, session)
                return valNum.toString() to (closeIdx + 2)
            }
        }
        if (next == '(') {
            val closeIdx = findMatchingCmdSubEnd(raw, start + 2)
            val subCmd = raw.substring(start + 2, closeIdx)
            val sub = session.forkSubshell()
            val subRes = executeScript(subCmd, sub)
            session.lastExitCode = subRes.exitCode
            return subRes.stdout.trimEnd('\n') to (closeIdx + 1).coerceAtMost(raw.length)
        }
        if (next == '{') {
            val closeIdx = findBraceVarEnd(raw, start + 2)
            val body = raw.substring(start + 2, closeIdx)
            return expandBraceParam(body, session) to (closeIdx + 1).coerceAtMost(raw.length)
        }
        if (next in charArrayOf('?', '$', '#', '@', '*', '0', '1', '2', '3', '4', '5', '6', '7', '8', '9')) {
            return (session.resolveVariable(next.toString()) ?: "") to (start + 2)
        }
        if (next.isLetter() || next == '_') {
            var end = start + 2
            while (end < raw.length && (raw[end].isLetterOrDigit() || raw[end] == '_')) end++
            val name = raw.substring(start + 1, end)
            return (session.resolveVariable(name) ?: "") to end
        }
        return "$" to (start + 1)
    }

    private fun expandBraceParam(body: String, session: BashShellState): String {
        if (body.startsWith("#") && body.length > 1) {
            val name = body.substring(1)
            return (session.resolveVariable(name) ?: "").length.toString()
        }
        val colonMinus = body.indexOf(":-")
        if (colonMinus > 0) {
            val name = body.substring(0, colonMinus)
            val defVal = body.substring(colonMinus + 2)
            val v = session.resolveVariable(name)
            return if (!v.isNullOrEmpty()) v else defVal
        }
        val colonEq = body.indexOf(":=")
        if (colonEq > 0) {
            val name = body.substring(0, colonEq)
            val defVal = body.substring(colonEq + 2)
            val v = session.resolveVariable(name)
            return if (!v.isNullOrEmpty()) v else {
                session.setVariable(name, defVal)
                defVal
            }
        }
        val colonPlus = body.indexOf(":+")
        if (colonPlus > 0) {
            val name = body.substring(0, colonPlus)
            val alt = body.substring(colonPlus + 2)
            val v = session.resolveVariable(name)
            return if (!v.isNullOrEmpty()) alt else ""
        }
        return session.resolveVariable(body) ?: ""
    }

    private fun evalArithmetic(rawExpr: String, session: BashShellState): Long {
        val replaced = Regex("""\$?[A-Za-z_][A-Za-z0-9_]*""").replace(rawExpr) { m ->
            val key = m.value.removePrefix("$")
            (session.resolveVariable(key)?.toLongOrNull() ?: 0L).toString()
        }.replace(" ", "")
        return parseArithAddSub(replaced, intArrayOf(0))
    }

    private fun parseArithAddSub(s: String, pos: IntArray): Long {
        var v = parseArithMulDiv(s, pos)
        while (pos[0] < s.length && (s[pos[0]] == '+' || s[pos[0]] == '-')) {
            val op = s[pos[0]++]
            val rhs = parseArithMulDiv(s, pos)
            v = if (op == '+') v + rhs else v - rhs
        }
        return v
    }

    private fun parseArithMulDiv(s: String, pos: IntArray): Long {
        var v = parseArithAtom(s, pos)
        while (pos[0] < s.length && (s[pos[0]] == '*' || s[pos[0]] == '/' || s[pos[0]] == '%')) {
            val op = s[pos[0]++]
            val rhs = parseArithAtom(s, pos)
            v = when (op) {
                '*' -> v * rhs
                '/' -> if (rhs != 0L) v / rhs else 0L
                else -> if (rhs != 0L) v % rhs else 0L
            }
        }
        return v
    }

    private fun parseArithAtom(s: String, pos: IntArray): Long {
        if (pos[0] >= s.length) return 0L
        if (s[pos[0]] == '(') {
            pos[0]++
            val v = parseArithAddSub(s, pos)
            if (pos[0] < s.length && s[pos[0]] == ')') pos[0]++
            return v
        }
        var sign = 1L
        if (s[pos[0]] == '-') {
            sign = -1L
            pos[0]++
        }
        val start = pos[0]
        while (pos[0] < s.length && s[pos[0]].isDigit()) pos[0]++
        return sign * (s.substring(start, pos[0]).toLongOrNull() ?: 0L)
    }

    private fun expandGlob(pattern: String, session: BashShellState): List<String> {
        val slash = pattern.lastIndexOf('/')
        val dirPrefix = if (slash >= 0) pattern.substring(0, slash + 1) else ""
        val filePat = if (slash >= 0) pattern.substring(slash + 1) else pattern
        val targetDirPath = if (dirPrefix.isBlank()) session.cwdPath else dirPrefix.trimEnd('/').ifBlank { "/" }

        val regex = globToRegex(filePat)
        val entries: List<String> = if (sharedStorage != null && sharedStorage.isSharedStoragePath(targetDirPath)) {
            sharedStorage.listEntries(targetDirPath).getOrNull()?.map { it.name }.orEmpty()
        } else {
            val dir = pathResolver(session, targetDirPath) ?: return emptyList()
            dir.listFiles()?.map { it.name }.orEmpty()
        }
        val matched = entries
            .filter { name -> (!name.startsWith(".") || filePat.startsWith(".")) && regex.matches(name) }
            .sorted()
            .map { dirPrefix + it }
        return matched
    }

    // ===== Redirections =====

    private data class Redirection(val op: OpKind, val target: String)

    private fun extractRedirections(tokens: List<LexToken>): Triple<List<LexToken>, List<Redirection>, String?> {
        val cmdTokens = mutableListOf<LexToken>()
        val redirs = mutableListOf<Redirection>()
        var i = 0
        while (i < tokens.size) {
            val tok = tokens[i]
            if (tok is LexToken.Op && tok.kind in REDIR_OPS) {
                if (tok.kind == OpKind.REDIR_ERR_TO_OUT) {
                    redirs += Redirection(tok.kind, "&1")
                    i++
                } else {
                    val targetWord = (tokens.getOrNull(i + 1) as? LexToken.Word)?.raw
                        ?: return Triple(emptyList(), emptyList(), "bash: syntax error near unexpected token `newline'")
                    redirs += Redirection(tok.kind, targetWord)
                    i += 2
                }
            } else {
                cmdTokens += tok
                i++
            }
        }
        return Triple(cmdTokens, redirs, null)
    }

    private suspend fun applyRedirections(
        tail: List<LexToken>,
        res: BashExecutionResult,
        session: BashShellState
    ): BashExecutionResult {
        val (_, redirs, err) = extractRedirections(tail)
        if (err != null) return res.copy(stderr = err, exitCode = 1)
        return applyResolvedRedirections(redirs, res, session)
    }

    private suspend fun applyResolvedRedirections(
        redirs: List<Redirection>,
        result: BashExecutionResult,
        session: BashShellState
    ): BashExecutionResult {
        if (redirs.isEmpty()) return result
        var stdout = result.stdout
        var stderr = result.stderr
        var code = result.exitCode
        var modified = result.filesModified

        for (r in redirs) {
            val targetPath = if (r.target == "&1") "&1" else expandWordSingle(r.target, session)
            val isNullSink = isVirtualDevicePath(targetPath)
            when (r.op) {
                OpKind.REDIR_OUT, OpKind.REDIR_APPEND -> {
                    val append = r.op == OpKind.REDIR_APPEND
                    val payload = if (stdout.isEmpty()) "" else "$stdout\n"
                    val wr = writeTextToPath(session, targetPath, payload, append)
                    if (wr.isFailure) {
                        return result.copy(stderr = "bash: $targetPath: ${wr.exceptionOrNull()?.message}", exitCode = 1)
                    }
                    stdout = ""
                    if (!isNullSink) modified = true
                }
                OpKind.REDIR_ERR, OpKind.REDIR_ERR_APPEND -> {
                    val append = r.op == OpKind.REDIR_ERR_APPEND
                    val payload = if (stderr.isEmpty()) "" else "$stderr\n"
                    val wr = writeTextToPath(session, targetPath, payload, append)
                    if (wr.isFailure) {
                        return result.copy(stderr = "bash: $targetPath: ${wr.exceptionOrNull()?.message}", exitCode = 1)
                    }
                    stderr = ""
                    if (!isNullSink) modified = true
                }
                OpKind.REDIR_ERR_TO_OUT -> {
                    if (stderr.isNotEmpty()) {
                        stdout = if (stdout.isEmpty()) stderr else "$stdout\n$stderr"
                        stderr = ""
                    }
                }
                OpKind.REDIR_BOTH, OpKind.REDIR_BOTH_APPEND -> {
                    val append = r.op == OpKind.REDIR_BOTH_APPEND
                    val combined = listOf(stdout, stderr).filter { it.isNotEmpty() }.joinToString("\n")
                    val payload = if (combined.isEmpty()) "" else "$combined\n"
                    val wr = writeTextToPath(session, targetPath, payload, append)
                    if (wr.isFailure) {
                        return result.copy(stderr = "bash: $targetPath: ${wr.exceptionOrNull()?.message}", exitCode = 1)
                    }
                    stdout = ""
                    stderr = ""
                    if (!isNullSink) modified = true
                }
                else -> Unit
            }
        }
        return result.copy(stdout = stdout, stderr = stderr, exitCode = code, filesModified = modified)
    }

    private fun isVirtualDevicePath(rawPath: String): Boolean {
        val clean = rawPath.trim()
        return clean in VIRTUAL_DEVICE_PATHS
    }

    private fun readTextFromPath(session: BashShellState, rawPath: String): Result<String> {
        if (isVirtualDevicePath(rawPath)) {
            return Result.success("")
        }
        if (sharedStorage != null && session.scopeMode == TerminalScopeMode.TERMUX_SYSTEM) {
            val v = sharedStorage.canonicalVirtualPath(rawPath, session.cwdPath)
            if (sharedStorage.isSharedStoragePath(v)) {
                return sharedStorage.readBytes(v).map { it.toString(Charsets.UTF_8) }
            }
        }
        val f = pathResolver(session, rawPath)
            ?: return Result.failure(IllegalStateException("Permission denied"))
        if (!f.isFile) return Result.failure(IllegalStateException("No such file or directory"))
        return runCatching { f.readText(Charsets.UTF_8) }
    }

    private fun writeTextToPath(session: BashShellState, rawPath: String, text: String, append: Boolean): Result<Unit> {
        if (isVirtualDevicePath(rawPath)) {
            return Result.success(Unit)
        }
        if (sharedStorage != null && session.scopeMode == TerminalScopeMode.TERMUX_SYSTEM) {
            val v = sharedStorage.canonicalVirtualPath(rawPath, session.cwdPath)
            if (sharedStorage.isSharedStoragePath(v)) {
                return sharedStorage.writeBytes(v, text.toByteArray(Charsets.UTF_8), append)
            }
        }
        val f = pathResolver(session, rawPath)
            ?: return Result.failure(IllegalStateException("Permission denied"))
        return runCatching {
            f.parentFile?.mkdirs()
            if (append) f.appendText(text, Charsets.UTF_8) else f.writeText(text, Charsets.UTF_8)
        }
    }

    private fun pathExists(session: BashShellState, rawPath: String): Boolean {
        if (isVirtualDevicePath(rawPath)) return true
        if (sharedStorage != null && session.scopeMode == TerminalScopeMode.TERMUX_SYSTEM) {
            val v = sharedStorage.canonicalVirtualPath(rawPath, session.cwdPath)
            if (sharedStorage.isSharedStoragePath(v)) return sharedStorage.exists(v)
        }
        return pathResolver(session, rawPath)?.exists() == true
    }

    private fun isRegularFile(session: BashShellState, rawPath: String): Boolean {
        if (isVirtualDevicePath(rawPath)) return false
        if (sharedStorage != null && session.scopeMode == TerminalScopeMode.TERMUX_SYSTEM) {
            val v = sharedStorage.canonicalVirtualPath(rawPath, session.cwdPath)
            if (sharedStorage.isSharedStoragePath(v)) return sharedStorage.exists(v) && !sharedStorage.isDirectory(v)
        }
        return pathResolver(session, rawPath)?.isFile == true
    }

    private fun isDirPath(session: BashShellState, rawPath: String): Boolean {
        if (sharedStorage != null && session.scopeMode == TerminalScopeMode.TERMUX_SYSTEM) {
            val v = sharedStorage.canonicalVirtualPath(rawPath, session.cwdPath)
            if (sharedStorage.isSharedStoragePath(v)) return sharedStorage.isDirectory(v)
        }
        return pathResolver(session, rawPath)?.isDirectory == true
    }

    // ===== Lexer & Structural Helpers =====

    private fun lex(input: String): List<LexToken> {
        val tokens = mutableListOf<LexToken>()
        var i = 0
        val n = input.length

        while (i < n) {
            val c = input[i]
            when {
                c == ' ' || c == '\t' || c == '\r' -> i++
                c == '#' -> {
                    while (i < n && input[i] != '\n') i++
                }
                c == '\n' -> { tokens += LexToken.Op(OpKind.NEWLINE); i++ }
                input.startsWith(";;", i) -> { tokens += LexToken.Op(OpKind.DOUBLE_SEMI); i += 2 }
                c == ';' -> { tokens += LexToken.Op(OpKind.SEMI); i++ }
                c == '{' -> { tokens += LexToken.Op(OpKind.LBRACE); i++ }
                c == '}' -> { tokens += LexToken.Op(OpKind.RBRACE); i++ }
                c == '(' -> { tokens += LexToken.Op(OpKind.LPAREN); i++ }
                c == ')' -> { tokens += LexToken.Op(OpKind.RPAREN); i++ }
                input.startsWith("&&", i) -> { tokens += LexToken.Op(OpKind.AND_IF); i += 2 }
                input.startsWith("||", i) -> { tokens += LexToken.Op(OpKind.OR_IF); i += 2 }
                input.startsWith("&>>", i) -> { tokens += LexToken.Op(OpKind.REDIR_BOTH_APPEND); i += 3 }
                input.startsWith("&>", i) -> { tokens += LexToken.Op(OpKind.REDIR_BOTH); i += 2 }
                input.startsWith("2>&1", i) -> { tokens += LexToken.Op(OpKind.REDIR_ERR_TO_OUT); i += 4 }
                input.startsWith("2>>", i) -> { tokens += LexToken.Op(OpKind.REDIR_ERR_APPEND); i += 3 }
                input.startsWith("2>", i) -> { tokens += LexToken.Op(OpKind.REDIR_ERR); i += 2 }
                input.startsWith("1>>", i) -> { tokens += LexToken.Op(OpKind.REDIR_APPEND); i += 3 }
                input.startsWith("1>", i) -> { tokens += LexToken.Op(OpKind.REDIR_OUT); i += 2 }
                input.startsWith(">>", i) -> { tokens += LexToken.Op(OpKind.REDIR_APPEND); i += 2 }
                input.startsWith("<<<", i) -> { tokens += LexToken.Op(OpKind.HERE_STRING); i += 3 }
                c == '&' -> { tokens += LexToken.Op(OpKind.BG); i++ }
                c == '|' -> { tokens += LexToken.Op(OpKind.PIPE); i++ }
                c == '>' -> { tokens += LexToken.Op(OpKind.REDIR_OUT); i++ }
                c == '<' -> { tokens += LexToken.Op(OpKind.REDIR_IN); i++ }
                else -> {
                    val wordStart = i
                    var inSingle = false
                    var inDouble = false
                    var cmdSubDepth = 0
                    while (i < n) {
                        val ch = input[i]
                        if (inSingle) {
                            if (ch == '\'') inSingle = false
                            i++
                        } else if (ch == '\\') {
                            i += if (i + 1 < n) 2 else 1
                        } else if (inDouble) {
                            if (ch == '"') inDouble = false
                            else if (ch == '$' && i + 1 < n && input[i + 1] == '(') {
                                val end = findMatchingCmdSubEnd(input, i + 2)
                                i = end
                            }
                            i++
                        } else {
                            when {
                                ch == '\'' -> { inSingle = true; i++ }
                                ch == '"' -> { inDouble = true; i++ }
                                ch == '$' && i + 1 < n && input[i + 1] == '(' -> {
                                    val end = findMatchingCmdSubEnd(input, i + 2)
                                    i = (end + 1).coerceAtMost(n)
                                }
                                ch == '$' && i + 1 < n && input[i + 1] == '{' -> {
                                    val end = findBraceVarEnd(input, i + 2)
                                    i = (end + 1).coerceAtMost(n)
                                }
                                ch == '`' -> {
                                    val end = input.indexOf('`', i + 1)
                                    i = if (end > i) end + 1 else n
                                }
                                cmdSubDepth == 0 && (ch.isWhitespace() || ch in charArrayOf(';', '|', '&', '>', '<', '{', '}')) -> break
                                ch == '(' && i > wordStart -> {
                                    if (i + 1 < n && input[i + 1] == ')') {
                                        i += 2
                                    } else break
                                }
                                ch == '(' || ch == ')' -> break
                                else -> i++
                            }
                        }
                    }
                    tokens += LexToken.Word(input.substring(wordStart, i))
                }
            }
        }
        return tokens
    }

    private fun splitTopLevelStatements(tokens: List<LexToken>): List<Pair<List<LexToken>, Boolean>> {
        val result = mutableListOf<Pair<List<LexToken>, Boolean>>()
        val current = mutableListOf<LexToken>()
        var depthParen = 0
        var depthBrace = 0
        var depthIf = 0
        var depthLoop = 0
        var depthCase = 0

        for (tok in tokens) {
            if (tok is LexToken.Op) {
                when (tok.kind) {
                    OpKind.LPAREN -> depthParen++
                    OpKind.RPAREN -> if (depthParen > 0) depthParen--
                    OpKind.LBRACE -> depthBrace++
                    OpKind.RBRACE -> if (depthBrace > 0) depthBrace--
                    OpKind.SEMI, OpKind.NEWLINE -> {
                        if (depthParen == 0 && depthBrace == 0 && depthIf == 0 && depthLoop == 0 && depthCase == 0) {
                            if (current.isNotEmpty()) {
                                result += current.toList() to false
                                current.clear()
                            }
                            continue
                        }
                    }
                    OpKind.BG -> {
                        if (depthParen == 0 && depthBrace == 0 && depthIf == 0 && depthLoop == 0 && depthCase == 0) {
                            if (current.isNotEmpty()) {
                                result += current.toList() to true
                                current.clear()
                            }
                            continue
                        }
                    }
                    else -> Unit
                }
            } else if (tok is LexToken.Word) {
                when (tok.raw) {
                    "if" -> depthIf++
                    "fi" -> if (depthIf > 0) depthIf--
                    "for", "while", "until" -> depthLoop++
                    "done" -> if (depthLoop > 0) depthLoop--
                    "case" -> depthCase++
                    "esac" -> if (depthCase > 0) depthCase--
                }
            }
            current += tok
        }
        if (current.isNotEmpty()) result += current.toList() to false
        return result
    }

    private fun splitAndOr(tokens: List<LexToken>): List<Pair<List<LexToken>, OpKind?>> {
        val result = mutableListOf<Pair<List<LexToken>, OpKind?>>()
        val current = mutableListOf<LexToken>()
        var depthParen = 0
        var depthBrace = 0
        var depthIf = 0
        var depthLoop = 0
        var depthCase = 0

        for (tok in tokens) {
            if (tok is LexToken.Op) {
                when (tok.kind) {
                    OpKind.LPAREN -> depthParen++
                    OpKind.RPAREN -> if (depthParen > 0) depthParen--
                    OpKind.LBRACE -> depthBrace++
                    OpKind.RBRACE -> if (depthBrace > 0) depthBrace--
                    OpKind.AND_IF, OpKind.OR_IF -> {
                        if (depthParen == 0 && depthBrace == 0 && depthIf == 0 && depthLoop == 0 && depthCase == 0) {
                            result += current.toList() to tok.kind
                            current.clear()
                            continue
                        }
                    }
                    else -> Unit
                }
            } else if (tok is LexToken.Word) {
                when (tok.raw) {
                    "if" -> depthIf++
                    "fi" -> if (depthIf > 0) depthIf--
                    "for", "while", "until" -> depthLoop++
                    "done" -> if (depthLoop > 0) depthLoop--
                    "case" -> depthCase++
                    "esac" -> if (depthCase > 0) depthCase--
                }
            }
            current += tok
        }
        if (current.isNotEmpty()) result += current.toList() to null
        return result
    }

    private fun splitTopLevelBy(tokens: List<LexToken>, opKind: OpKind): List<List<LexToken>> {
        val result = mutableListOf<List<LexToken>>()
        val current = mutableListOf<LexToken>()
        var depthParen = 0
        var depthBrace = 0
        var depthIf = 0
        var depthLoop = 0
        var depthCase = 0
        for (tok in tokens) {
            if (tok is LexToken.Op) {
                when (tok.kind) {
                    OpKind.LPAREN -> depthParen++
                    OpKind.RPAREN -> if (depthParen > 0) depthParen--
                    OpKind.LBRACE -> depthBrace++
                    OpKind.RBRACE -> if (depthBrace > 0) depthBrace--
                    opKind -> if (depthParen == 0 && depthBrace == 0 && depthIf == 0 && depthLoop == 0 && depthCase == 0) {
                        result += current.toList()
                        current.clear()
                        continue
                    }
                    else -> Unit
                }
            } else if (tok is LexToken.Word) {
                when (tok.raw) {
                    "if" -> depthIf++
                    "fi" -> if (depthIf > 0) depthIf--
                    "for", "while", "until" -> depthLoop++
                    "done" -> if (depthLoop > 0) depthLoop--
                    "case" -> depthCase++
                    "esac" -> if (depthCase > 0) depthCase--
                }
            }
            current += tok
        }
        if (current.isNotEmpty()) result += current.toList()
        return result
    }

    private fun findMatchingDelim(tokens: List<LexToken>, startIdx: Int, open: OpKind, close: OpKind): Int {
        var depth = 0
        for (i in startIdx until tokens.size) {
            val op = (tokens[i] as? LexToken.Op)?.kind ?: continue
            if (op == open) depth++
            else if (op == close) {
                depth--
                if (depth == 0) return i
            }
        }
        return -1
    }

    private fun findMatchingKeyword(tokens: List<LexToken>, openKw: String, closeKw: String): Int {
        var depth = 0
        for (i in tokens.indices) {
            val w = (tokens[i] as? LexToken.Word)?.raw ?: continue
            if (w == openKw || (openKw in listOf("for", "while", "until") && w in listOf("for", "while", "until"))) depth++
            else if (w == closeKw) {
                depth--
                if (depth == 0) return i
            }
        }
        return -1
    }

    private fun parseIfBranches(inner: List<LexToken>): Pair<List<Pair<List<LexToken>, List<LexToken>>>, List<LexToken>?> {
        val branches = mutableListOf<Pair<List<LexToken>, List<LexToken>>>()
        var elseBody: List<LexToken>? = null
        var pos = 0
        while (pos < inner.size) {
            val thenIdx = findKeywordAtDepthZero(inner, pos, "then")
            if (thenIdx < 0) break
            val cond = inner.subList(pos, thenIdx)
            val nextElif = findKeywordAtDepthZero(inner, thenIdx + 1, "elif")
            val nextElse = findKeywordAtDepthZero(inner, thenIdx + 1, "else")
            when {
                nextElif >= 0 && (nextElse < 0 || nextElif < nextElse) -> {
                    branches += cond to inner.subList(thenIdx + 1, nextElif)
                    pos = nextElif + 1
                }
                nextElse >= 0 -> {
                    branches += cond to inner.subList(thenIdx + 1, nextElse)
                    elseBody = inner.subList(nextElse + 1, inner.size)
                    pos = inner.size
                }
                else -> {
                    branches += cond to inner.subList(thenIdx + 1, inner.size)
                    pos = inner.size
                }
            }
        }
        return branches to elseBody
    }

    private fun findKeywordAtDepthZero(tokens: List<LexToken>, start: Int, keyword: String): Int {
        var depth = 0
        for (i in start until tokens.size) {
            val w = (tokens[i] as? LexToken.Word)?.raw ?: continue
            if (w == "if") depth++
            else if (w == "fi" && depth > 0) depth--
            else if (depth == 0 && w == keyword) return i
        }
        return -1
    }

    private fun findMatchingCmdSubEnd(s: String, startAfterOpenParen: Int): Int {
        var depth = 1
        var i = startAfterOpenParen
        var inSingle = false
        var inDouble = false
        while (i < s.length) {
            val c = s[i]
            if (inSingle) {
                if (c == '\'') inSingle = false
            } else if (c == '\\') {
                i++
            } else if (inDouble) {
                if (c == '"') inDouble = false
                else if (c == '(') depth++
                else if (c == ')') { depth--; if (depth == 0) return i }
            } else {
                when (c) {
                    '\'' -> inSingle = true
                    '"' -> inDouble = true
                    '(' -> depth++
                    ')' -> { depth--; if (depth == 0) return i }
                }
            }
            i++
        }
        return s.length
    }

    private fun findBraceVarEnd(s: String, startAfterOpen: Int): Int {
        var depth = 1
        var i = startAfterOpen
        while (i < s.length) {
            when (s[i]) {
                '{' -> depth++
                '}' -> { depth--; if (depth == 0) return i }
            }
            i++
        }
        return s.length
    }

    private fun findAnsiQuoteEnd(s: String, start: Int): Int {
        var i = start
        while (i < s.length) {
            if (s[i] == '\\') { i += 2; continue }
            if (s[i] == '\'') return i
            i++
        }
        return s.length
    }

    private fun unescapeAnsiC(s: String): String {
        val sb = StringBuilder()
        var i = 0
        while (i < s.length) {
            if (s[i] == '\\' && i + 1 < s.length) {
                when (s[i + 1]) {
                    'n' -> { sb.append('\n'); i += 2 }
                    't' -> { sb.append('\t'); i += 2 }
                    'r' -> { sb.append('\r'); i += 2 }
                    '\\' -> { sb.append('\\'); i += 2 }
                    '\'' -> { sb.append('\''); i += 2 }
                    '"' -> { sb.append('"'); i += 2 }
                    'e' -> { sb.append('\u001B'); i += 2 }
                    else -> { sb.append(s[i + 1]); i += 2 }
                }
            } else {
                sb.append(s[i]); i++
            }
        }
        return sb.toString()
    }

    private fun globToRegex(glob: String): Regex {
        val sb = StringBuilder("^")
        for (ch in glob) {
            when (ch) {
                '*' -> sb.append(".*")
                '?' -> sb.append(".")
                '.', '(', ')', '+', '|', '^', '$', '\\', '{', '}' -> sb.append("\\").append(ch)
                else -> sb.append(ch)
            }
        }
        sb.append("$")
        return Regex(sb.toString())
    }

    private fun isValidVarName(s: String): Boolean =
        s.isNotEmpty() && (s[0].isLetter() || s[0] == '_') && s.all { it.isLetterOrDigit() || it == '_' }

    private fun tokenToText(tok: LexToken): String = when (tok) {
        is LexToken.Word -> tok.raw
        is LexToken.Op -> when (tok.kind) {
            OpKind.SEMI -> ";"
            OpKind.DOUBLE_SEMI -> ";;"
            OpKind.NEWLINE -> "\n"
            OpKind.AND_IF -> "&&"
            OpKind.OR_IF -> "||"
            OpKind.BG -> "&"
            OpKind.PIPE -> "|"
            OpKind.REDIR_OUT -> ">"
            OpKind.REDIR_APPEND -> ">>"
            OpKind.REDIR_IN -> "<"
            OpKind.REDIR_ERR -> "2>"
            OpKind.REDIR_ERR_APPEND -> "2>>"
            OpKind.REDIR_ERR_TO_OUT -> "2>&1"
            OpKind.REDIR_BOTH -> "&>"
            OpKind.REDIR_BOTH_APPEND -> "&>>"
            OpKind.HERE_STRING -> "<<<"
            OpKind.LBRACE -> "{"
            OpKind.RBRACE -> "}"
            OpKind.LPAREN -> "("
            OpKind.RPAREN -> ")"
        }
    }

    companion object {
        private val REDIR_OPS = setOf(
            OpKind.REDIR_OUT, OpKind.REDIR_APPEND, OpKind.REDIR_IN,
            OpKind.REDIR_ERR, OpKind.REDIR_ERR_APPEND, OpKind.REDIR_ERR_TO_OUT,
            OpKind.REDIR_BOTH, OpKind.REDIR_BOTH_APPEND, OpKind.HERE_STRING
        )
        private val BUILTIN_NAMES = setOf(
            "cd", "export", "unset", "source", ".", "alias", "unalias", "history",
            "jobs", "fg", "kill", "wait", "echo", "printf", "pwd", "test", "[",
            "true", "false", "local", "read", "sleep", "type", "command", "bash",
            "sh", "clear", "cls", "exit", "return", "break", "continue"
        )
        private val VIRTUAL_DEVICE_PATHS = setOf(
            "/dev/null", "/dev/zero", "/dev/tty", "/dev/stdin", "/dev/stdout", "/dev/stderr"
        )
    }
}
