package com.example.terminal

import com.example.core.common.TokenRedactor
import com.example.git.JGitEngine
import com.example.modules.linux.LinuxRuntimeManager
import com.example.modules.lsp.LspServerManager
import com.example.modules.pkg.TermuxPackageManager
import com.example.security.EncryptedCredentialStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File
import java.util.concurrent.ConcurrentHashMap

enum class TerminalScopeMode {
    PROJECT,
    TERMUX_SYSTEM
}

data class TerminalCommandOutput(
    val stdout: String = "",
    val stderr: String = "",
    val exitCode: Int = 0,
    val clearScreen: Boolean = false,
    val exitOverlay: Boolean = false,
    val requestSafStorageSetup: Boolean = false,
    val newWorkingDir: File? = null,
    val newWorkingDirPath: String? = null,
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
    private val linuxRuntimeManager: LinuxRuntimeManager? = null,
    private val termuxHomeDir: File? = null,
    private val internalWorkspacesBaseDir: File? = null,
    private val externalAppDataBaseDir: File? = null,
    private val sharedStorageResolver: AndroidSharedStorageResolver? = null,
    private val nativeLibraryDir: File? = null
) : TerminalRuntime {

    override val runtimeName: String = "JCode Bionic Shell"

    private val unixTools = TermuxUnixTools(
        jgitEngine = jgitEngine,
        credentialStore = credentialStore,
        httpClient = httpClient,
        pkgManager = pkgManager,
        lspManager = lspManager,
        linuxRuntimeManager = linuxRuntimeManager,
        sharedStorage = sharedStorageResolver,
        nativeLibraryDir = nativeLibraryDir
    )

    private var systemSession: BashShellState? = null
    private val projectSessions = ConcurrentHashMap<String, BashShellState>()

    @Synchronized
    fun getOrCreateSystemSession(
        fallbackRoot: File,
        gitAuthorName: String = "jcode",
        gitAuthorEmail: String = "developer@jcode.local"
    ): BashShellState {
        val homeDir = resolveHomeDir(fallbackRoot)
        val prefixDir = resolvePrefixDir(fallbackRoot)
        val existing = systemSession
        if (existing != null && existing.homeDir.canonicalPath == homeDir.canonicalPath) {
            return existing
        }
        val created = BashShellState(
            homeDir = homeDir,
            prefixDir = prefixDir,
            initialCwdPath = homeDir.canonicalPath,
            scopeMode = TerminalScopeMode.TERMUX_SYSTEM,
            gitAuthorName = gitAuthorName,
            gitAuthorEmail = gitAuthorEmail,
            pkgManager = pkgManager,
            nativeLibraryDir = nativeLibraryDir
        )
        systemSession = created
        return created
    }

    fun getSystemSessionCwdPath(fallbackRoot: File): String =
        getOrCreateSystemSession(fallbackRoot).cwdPath

    fun interruptSystemSession() {
        systemSession?.interruptForeground()
    }

    fun sendSystemInteractiveInput(line: String): Boolean =
        systemSession?.sendInteractiveInput(line) ?: false

    fun sendSystemInteractiveEof(): Boolean =
        systemSession?.sendEof() ?: false

    fun isSystemSessionRunning(): Boolean =
        systemSession?.isProcessRunning() == true

    fun closeSystemSession() {
        systemSession?.cleanupSession()
        systemSession = null
    }

    fun interruptProjectSession(projectRoot: File) {
        projectSessions[projectRoot.canonicalPath]?.interruptForeground()
    }

    fun sendProjectInteractiveInput(projectRoot: File, line: String): Boolean =
        projectSessions[projectRoot.canonicalPath]?.sendInteractiveInput(line) ?: false

    fun sendProjectInteractiveEof(projectRoot: File): Boolean =
        projectSessions[projectRoot.canonicalPath]?.sendEof() ?: false

    fun isProjectSessionRunning(projectRoot: File): Boolean =
        projectSessions[projectRoot.canonicalPath]?.isProcessRunning() == true

    fun completeSystemTab(currentInput: String): TabCompletionResult {
        val session = systemSession ?: return TabCompletionResult(currentInput)
        return session.completeTabInput(currentInput, sharedStorageResolver)
    }

    fun completeProjectTab(projectRoot: File, currentDir: File, currentInput: String): TabCompletionResult {
        val session = projectSessions[projectRoot.canonicalPath]
            ?: return TabCompletionResult(currentInput)
        session.updateCwd(currentDir.canonicalPath)
        return session.completeTabInput(currentInput, null)
    }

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
        workspaceId: String = projectRoot.absolutePath,
        scopeMode: TerminalScopeMode = TerminalScopeMode.PROJECT,
        workspacesSubdir: String = "workspaces"
    ): TerminalCommandOutput = withContext(Dispatchers.IO) {
        val trimmed = commandLine.trim()
        if (trimmed.isEmpty()) return@withContext TerminalCommandOutput()

        val secrets = credentialStore.getAllActiveSecretsForRedaction()
        val homeDir = resolveHomeDir(projectRoot)
        val prefixDir = resolvePrefixDir(projectRoot)
        val allowedRoots = buildAllowedRoots(scopeMode, projectRoot, homeDir, prefixDir, workspacesSubdir)

        val session = if (scopeMode == TerminalScopeMode.TERMUX_SYSTEM) {
            getOrCreateSystemSession(projectRoot, gitAuthorName, gitAuthorEmail).also { s ->
                if (!s.env.containsKey("GIT_AUTHOR_NAME_LOCKED")) {
                    if (gitAuthorName.isNotBlank()) s.env["GIT_AUTHOR_NAME"] = gitAuthorName
                    if (gitAuthorEmail.isNotBlank()) s.env["GIT_AUTHOR_EMAIL"] = gitAuthorEmail
                }
            }
        } else {
            val projKey = projectRoot.canonicalPath
            projectSessions.getOrPut(projKey) {
                BashShellState(
                    homeDir = homeDir,
                    prefixDir = prefixDir,
                    initialCwdPath = currentDir.canonicalPath,
                    scopeMode = TerminalScopeMode.PROJECT,
                    gitAuthorName = gitAuthorName,
                    gitAuthorEmail = gitAuthorEmail,
                    pkgManager = pkgManager,
                    nativeLibraryDir = nativeLibraryDir
                )
            }.also { s ->
                s.updateCwd(currentDir.canonicalPath)
                if (gitAuthorName.isNotBlank()) s.env["GIT_AUTHOR_NAME"] = gitAuthorName
                if (gitAuthorEmail.isNotBlank()) s.env["GIT_AUTHOR_EMAIL"] = gitAuthorEmail
            }
        }

        val execCtx = TermuxUnixTools.ExecutionContext(
            projectRoot = projectRoot,
            activeLevel = activeLevel,
            displayRootPath = displayRootPath,
            workspaceId = workspaceId,
            allowedRoots = allowedRoots,
            scopeMode = scopeMode
        )

        val interpreter = BashParserAndInterpreter(
            sharedStorage = if (scopeMode == TerminalScopeMode.TERMUX_SYSTEM) sharedStorageResolver else null,
            pathResolver = { shellSession, rawPath ->
                val resolvedPath = unixTools.resolvePathString(shellSession, rawPath, execCtx)
                if (unixTools.isPathPermitted(resolvedPath, execCtx)) File(resolvedPath) else null
            },
            canReadPath = { shellSession, rawPath ->
                val resolvedPath = unixTools.resolvePathString(shellSession, rawPath, execCtx)
                if (unixTools.isVirtualDevicePath(resolvedPath)) {
                    true
                } else if (!unixTools.isPathPermitted(resolvedPath, execCtx)) {
                    false
                } else if (scopeMode == TerminalScopeMode.TERMUX_SYSTEM && sharedStorageResolver?.isSharedStoragePath(resolvedPath) == true) {
                    sharedStorageResolver.exists(resolvedPath)
                } else {
                    File(resolvedPath).canRead()
                }
            },
            externalExecutor = { cmd, args, stdin, shellSession, envOverrides ->
                unixTools.execute(cmd, args, stdin, shellSession, envOverrides, execCtx)
            }
        )

        val res = interpreter.executeLine(trimmed, session, recordHist = true)

        val rawStdout = if (scopeMode == TerminalScopeMode.PROJECT &&
            displayRootPath.isNotBlank() &&
            trimmed == "pwd" &&
            res.exitCode == 0
        ) {
            formatProjectPwd(projectRoot, File(session.cwdPath), displayRootPath)
        } else {
            res.stdout
        }

        val normalizedStdout = AnsiTerminalParser.normalize(rawStdout)
        val normalizedStderr = AnsiTerminalParser.normalize(res.stderr)

        TerminalCommandOutput(
            stdout = TokenRedactor.redact(normalizedStdout.text, secrets),
            stderr = TokenRedactor.redact(normalizedStderr.text, secrets),
            exitCode = res.exitCode,
            clearScreen = res.clearScreen || normalizedStdout.clearRequested,
            exitOverlay = res.exitOverlay,
            requestSafStorageSetup = res.requestSafStorageSetup,
            newWorkingDir = res.newWorkingDir,
            newWorkingDirPath = res.newWorkingDir?.path ?: session.cwdPath.takeIf { it != currentDir.canonicalPath },
            gitModified = res.gitModified,
            filesModified = res.filesModified,
            openEditorFilePath = res.openEditorFilePath
        )
    }

    private fun resolveHomeDir(fallbackRoot: File): File =
        (termuxHomeDir ?: File(fallbackRoot.parentFile ?: fallbackRoot, "home")).apply { mkdirs() }

    private fun resolvePrefixDir(fallbackRoot: File): File =
        (pkgManager?.getPrefixDir() ?: File(fallbackRoot.parentFile ?: fallbackRoot, "usr")).apply { mkdirs() }

    private fun formatProjectPwd(projectRoot: File, currentDir: File, displayRootPath: String): String {
        val cwdCan = currentDir.canonicalFile
        val rel = cwdCan.relativeToOrNull(projectRoot.canonicalFile)?.invariantSeparatorsPath.orEmpty()
        val base = displayRootPath.trimEnd('/')
        return if (rel.isEmpty()) base else "$base/$rel"
    }

    private fun buildAllowedRoots(
        scopeMode: TerminalScopeMode,
        projectRoot: File,
        homeDir: File,
        prefixDir: File,
        workspacesSubdir: String
    ): List<File> {
        if (scopeMode == TerminalScopeMode.PROJECT) {
            return listOf(projectRoot.canonicalFile)
        }
        val cleanSub = workspacesSubdir.trim().replace("..", "").trim('/').ifBlank { "workspaces" }
            .let { if (it == "." || it == "home" || it == "usr" || it.startsWith("jcode_")) "workspaces" else it }
        val roots = mutableListOf(homeDir.canonicalFile, prefixDir.canonicalFile, projectRoot.canonicalFile)
        internalWorkspacesBaseDir?.let { roots += File(it, cleanSub).apply { mkdirs() }.canonicalFile }
        externalAppDataBaseDir?.let { roots += File(it, cleanSub).apply { mkdirs() }.canonicalFile }
        nativeLibraryDir?.takeIf { it.isDirectory }?.let { roots += it.canonicalFile }
        return roots.distinctBy { it.absolutePath }
    }
}
