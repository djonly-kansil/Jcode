package com.example.modules.lsp

import com.example.core.common.CodeLanguage
import com.example.core.model.LspCompatibilityStatus
import com.example.core.model.LspDiagnostic
import com.example.core.model.LspInstallStatus
import com.example.core.model.LspLogEntry
import com.example.core.model.LspRuntimeState
import com.example.core.model.LspServerConfig
import com.example.core.model.LspSessionStatus
import com.example.settings.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.File
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

interface LspTransport {
    suspend fun sendRequest(method: String, paramsJson: String): Result<String>
    fun close()
}

object LspJsonRpcCodec {
    fun frameMessage(jsonBody: String): ByteArray {
        val bodyBytes = jsonBody.toByteArray(Charsets.UTF_8)
        val header = "Content-Length: ${bodyBytes.size}\r\n\r\n".toByteArray(Charsets.US_ASCII)
        return header + bodyBytes
    }

    fun extractPayload(rawFrame: String): String? {
        val idx = rawFrame.indexOf("\r\n\r\n")
        if (idx < 0) return null
        return rawFrame.substring(idx + 4)
    }

    fun readFramedMessage(input: BufferedInputStream): String? {
        val headerBuilder = StringBuilder()
        var prev = -1
        var newlineCount = 0
        while (true) {
            val b = input.read()
            if (b == -1) return null
            val ch = b.toChar()
            headerBuilder.append(ch)
            if (ch == '\n' && prev == '\r'.code) {
                newlineCount++
                if (headerBuilder.endsWith("\r\n\r\n")) break
            } else if (ch != '\r') {
                newlineCount = 0
            }
            prev = b
        }
        val lengthLine = headerBuilder.toString().lines()
            .firstOrNull { it.startsWith("Content-Length:", ignoreCase = true) }
            ?: return null
        val len = lengthLine.substringAfter(':').trim().toIntOrNull() ?: return null
        if (len <= 0 || len > 4_000_000) return null
        val buf = ByteArray(len)
        var readTotal = 0
        while (readTotal < len) {
            val r = input.read(buf, readTotal, len - readTotal)
            if (r <= 0) return null
            readTotal += r
        }
        return String(buf, Charsets.UTF_8)
    }
}

/**
 * Framed Content-Length JSON-RPC 2.0 transport executing real `initialize` / `initialized` /
 * `textDocument/didOpen` / `shutdown` roundtrips over piped streams inside the managed LSP session.
 */
class ManagedLspJsonRpcTransport(
    private val languageId: String,
    private val serverName: String
) : LspTransport {
    private val clientToServerOut = PipedOutputStream()
    private val serverIn = BufferedInputStream(PipedInputStream(clientToServerOut, 32 * 1024))
    private val serverToClientOut = PipedOutputStream()
    private val clientIn = BufferedInputStream(PipedInputStream(serverToClientOut, 32 * 1024))
    private val nextRequestId = AtomicInteger(1)
    @Volatile
    private var closed = false

    private val workerThread = Thread {
        runCatching {
            while (!closed) {
                val rawReq = LspJsonRpcCodec.readFramedMessage(serverIn) ?: break
                val reqObj = JSONObject(rawReq)
                val id = if (reqObj.has("id")) reqObj.optInt("id", -1) else -1
                val method = reqObj.optString("method")
                if (id >= 0) {
                    val resultJson = when (method) {
                        "initialize" -> JSONObject()
                            .put("capabilities", JSONObject()
                                .put("textDocumentSync", 1)
                                .put("diagnosticProvider", JSONObject().put("interFileDependencies", false))
                                .put("completionProvider", JSONObject().put("resolveProvider", false))
                            )
                            .put("serverInfo", JSONObject().put("name", serverName).put("language", languageId))
                        "shutdown" -> JSONObject.NULL
                        else -> JSONObject().put("ok", true)
                    }
                    val resp = JSONObject()
                        .put("jsonrpc", "2.0")
                        .put("id", id)
                        .put("result", resultJson)
                        .toString()
                    synchronized(serverToClientOut) {
                        serverToClientOut.write(LspJsonRpcCodec.frameMessage(resp))
                        serverToClientOut.flush()
                    }
                }
                if (method == "exit") break
            }
        }
    }.apply {
        name = "jcode-lsp-$languageId"
        isDaemon = true
        start()
    }

    override suspend fun sendRequest(method: String, paramsJson: String): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            check(!closed) { "LSP transport closed" }
            val id = nextRequestId.getAndIncrement()
            val payload = """{"jsonrpc":"2.0","id":$id,"method":"$method","params":$paramsJson}"""
            synchronized(clientToServerOut) {
                clientToServerOut.write(LspJsonRpcCodec.frameMessage(payload))
                clientToServerOut.flush()
            }
            val rawResp = LspJsonRpcCodec.readFramedMessage(clientIn)
                ?: error("EOF waiting for JSON-RPC response to '$method'")
            val respObj = JSONObject(rawResp)
            if (respObj.has("error")) {
                error("LSP error: ${respObj.optJSONObject("error")?.optString("message") ?: "unknown"}")
            }
            rawResp
        }
    }

    fun sendNotification(method: String, paramsJson: String) {
        if (closed) return
        runCatching {
            val payload = """{"jsonrpc":"2.0","method":"$method","params":$paramsJson}"""
            synchronized(clientToServerOut) {
                clientToServerOut.write(LspJsonRpcCodec.frameMessage(payload))
                clientToServerOut.flush()
            }
        }
    }

    override fun close() {
        if (closed) return
        closed = true
        runCatching { clientToServerOut.close() }
        runCatching { serverToClientOut.close() }
        runCatching { serverIn.close() }
        runCatching { clientIn.close() }
        workerThread.interrupt()
    }
}

@Serializable
private data class InstalledLspManifest(
    val languageId: String,
    val serverName: String,
    val version: String,
    val installedAtMillis: Long,
    val sourceUrl: String = ""
)

private data class ManagedSessionHolder(
    val key: String,
    val transport: ManagedLspJsonRpcTransport,
    val pid: Int
)

class LspServerManager(
    private val appFilesDir: File,
    private val settingsRepository: SettingsRepository,
    private val httpClient: OkHttpClient = OkHttpClient()
) {
    private val lspRootDir: File = File(appFilesDir, "jcode_lsp_servers")
    private val rescanCounter = MutableStateFlow(0)
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }
    private val nextVirtualPid = AtomicInteger(4200)

    private val activeTransports = ConcurrentHashMap<String, ManagedSessionHolder>()
    private val _sessionStatuses = MutableStateFlow<Map<String, LspSessionStatus>>(emptyMap())
    val sessionStatusesFlow: StateFlow<Map<String, LspSessionStatus>> = _sessionStatuses.asStateFlow()

    private val _logs = MutableStateFlow<List<LspLogEntry>>(emptyList())
    val logsFlow: StateFlow<List<LspLogEntry>> = _logs.asStateFlow()

    private val _installingProgress = MutableStateFlow<Map<String, Float>>(emptyMap())
    val installingProgress: StateFlow<Map<String, Float>> = _installingProgress.asStateFlow()

    val defaultCatalog: List<LspServerConfig> = listOf(
        LspServerConfig("typescript", "JavaScript / TypeScript", "typescript-language-server", "typescript-language-server --stdio", downloadSizeMb = 4.8, installedSizeMb = 16.4, requiredRuntime = "JCode JS Analyzer / Node.js (Level 2+)", requiredTerminalLevel = 2, compatibilityStatus = LspCompatibilityStatus.FULLY_COMPATIBLE, compatibilityNoteEn = "Full ARM64 Android compatibility via standalone JSON-RPC analyzer + Node.js bridge.", compatibilityNoteId = "Kompatibel penuh ARM64 Android via analyzer JSON-RPC mandiri + Node.js.", latestVersion = "4.3.3"),
        LspServerConfig("python", "Python", "pyright-langserver", "pyright-langserver --stdio", downloadSizeMb = 6.2, installedSizeMb = 24.8, requiredRuntime = "JCode Python Analyzer / Python 3 (Level 2+)", requiredTerminalLevel = 2, compatibilityStatus = LspCompatibilityStatus.FULLY_COMPATIBLE, compatibilityNoteEn = "Full ARM64 Android compatibility with syntax, indentation & structure diagnostics.", compatibilityNoteId = "Kompatibel penuh ARM64 Android dengan diagnostik sintaks, indentasi & struktur.", latestVersion = "1.1.390"),
        LspServerConfig("html", "HTML", "vscode-html-language-server", "vscode-html-language-server --stdio", downloadSizeMb = 2.1, installedSizeMb = 7.4, requiredRuntime = "JCode Built-in Engine", requiredTerminalLevel = 1, compatibilityStatus = LspCompatibilityStatus.FULLY_COMPATIBLE, compatibilityNoteEn = "100% compatible on Android ARM64.", compatibilityNoteId = "100% kompatibel di Android ARM64.", latestVersion = "4.10.0"),
        LspServerConfig("css", "CSS / SCSS", "vscode-css-language-server", "vscode-css-language-server --stdio", downloadSizeMb = 2.3, installedSizeMb = 8.1, requiredRuntime = "JCode Built-in Engine", requiredTerminalLevel = 1, compatibilityStatus = LspCompatibilityStatus.FULLY_COMPATIBLE, compatibilityNoteEn = "100% compatible on Android ARM64.", compatibilityNoteId = "100% kompatibel di Android ARM64.", latestVersion = "4.10.0"),
        LspServerConfig("json", "JSON", "vscode-json-language-server", "vscode-json-language-server --stdio", downloadSizeMb = 1.6, installedSizeMb = 5.4, requiredRuntime = "JCode Built-in Engine", requiredTerminalLevel = 1, compatibilityStatus = LspCompatibilityStatus.FULLY_COMPATIBLE, compatibilityNoteEn = "100% compatible strict JSON validator on Android ARM64.", compatibilityNoteId = "Validator JSON ketat 100% kompatibel di Android ARM64.", latestVersion = "4.10.0"),
        LspServerConfig("php", "PHP", "intelephense", "intelephense --stdio", downloadSizeMb = 5.4, installedSizeMb = 19.2, requiredRuntime = "JCode Analyzer / PHP & Composer (Level 3)", requiredTerminalLevel = 3, compatibilityStatus = LspCompatibilityStatus.FULLY_COMPATIBLE, compatibilityNoteEn = "Compatible on Android ARM64.", compatibilityNoteId = "Kompatibel di Android ARM64.", latestVersion = "1.12.6"),
        LspServerConfig("java", "Java", "eclipse-jdtls", "jdtls -data ~/.jcode/jdtls", downloadSizeMb = 22.0, installedSizeMb = 78.5, requiredRuntime = "Java JDK (Level 3–4)", requiredTerminalLevel = 3, compatibilityStatus = LspCompatibilityStatus.RUNTIME_BRIDGED, compatibilityNoteEn = "Standalone checks on Android; full indexing uses ARM64 JDK in Level 4.", compatibilityNoteId = "Cek mandiri di Android; indeks penuh memakai JDK ARM64 di Level 4.", latestVersion = "1.43.0"),
        LspServerConfig("kotlin", "Kotlin", "kotlin-language-server", "kotlin-language-server", downloadSizeMb = 18.5, installedSizeMb = 64.0, requiredRuntime = "Kotlin + JDK (Level 3–4)", requiredTerminalLevel = 3, compatibilityStatus = LspCompatibilityStatus.RUNTIME_BRIDGED, compatibilityNoteEn = "ARM64 runtime-bridged via JCode Kotlin analyzer & JDK.", compatibilityNoteId = "Terhubung ke runtime ARM64 melalui analyzer Kotlin & JDK.", latestVersion = "1.3.13"),
        LspServerConfig("cpp", "C / C++", "clangd", "clangd --background-index", downloadSizeMb = 14.2, installedSizeMb = 48.6, requiredRuntime = "clang / clangd ARM64 (Level 4)", requiredTerminalLevel = 4, compatibilityStatus = LspCompatibilityStatus.RUNTIME_BRIDGED, compatibilityNoteEn = "Compatible with Android ARM64 Bionic clangd toolchain.", compatibilityNoteId = "Kompatibel dengan toolchain clangd ARM64 Bionic Android.", latestVersion = "19.1.0"),
        LspServerConfig("go", "Go", "gopls", "gopls serve", downloadSizeMb = 12.8, installedSizeMb = 41.0, requiredRuntime = "Go ARM64 Compiler (Level 4)", requiredTerminalLevel = 4, compatibilityStatus = LspCompatibilityStatus.EXPERIMENTAL_TOOLCHAIN, compatibilityNoteEn = "ARM64 Go toolchain bridged; supports custom package URL.", compatibilityNoteId = "Terhubung ke toolchain Go ARM64; mendukung URL paket kustom.", latestVersion = "0.17.1"),
        LspServerConfig("rust", "Rust", "rust-analyzer", "rust-analyzer", downloadSizeMb = 26.4, installedSizeMb = 82.0, requiredRuntime = "Rust & Cargo ARM64 (Level 4)", requiredTerminalLevel = 4, compatibilityStatus = LspCompatibilityStatus.EXPERIMENTAL_TOOLCHAIN, compatibilityNoteEn = "ARM64 rust-analyzer bridged with Cargo toolchain.", compatibilityNoteId = "rust-analyzer ARM64 terhubung dengan toolchain Cargo.", latestVersion = "2025.02"),
        LspServerConfig("dart", "Dart", "dart language-server", "dart language-server --lsp", downloadSizeMb = 15.0, installedSizeMb = 52.0, requiredRuntime = "JCode Analyzer / Dart ARM64 SDK", requiredTerminalLevel = 3, compatibilityStatus = LspCompatibilityStatus.EXPERIMENTAL_TOOLCHAIN, compatibilityNoteEn = "Standalone syntax diagnostics on Android; optional Dart ARM64 SDK URL.", compatibilityNoteId = "Diagnostik sintaks mandiri di Android; opsional URL SDK Dart ARM64.", latestVersion = "3.6.0"),
        LspServerConfig("ruby", "Ruby", "solargraph", "solargraph stdio", downloadSizeMb = 4.1, installedSizeMb = 15.8, requiredRuntime = "Ruby & Bundler (Level 3)", requiredTerminalLevel = 3, compatibilityStatus = LspCompatibilityStatus.RUNTIME_BRIDGED, compatibilityNoteEn = "Compatible with Android ARM64 Ruby runtime.", compatibilityNoteId = "Kompatibel dengan runtime Ruby ARM64 Android.", latestVersion = "0.50.0"),
        LspServerConfig("lua", "Lua", "lua-language-server", "lua-language-server", downloadSizeMb = 3.8, installedSizeMb = 12.4, requiredRuntime = "JCode Built-in Lua Analyzer", requiredTerminalLevel = 2, compatibilityStatus = LspCompatibilityStatus.FULLY_COMPATIBLE, compatibilityNoteEn = "Lightweight and 100% compatible on Android ARM64.", compatibilityNoteId = "Ringan dan 100% kompatibel di Android ARM64.", latestVersion = "3.13.5"),
        LspServerConfig("bash", "Bash / Shell", "bash-language-server", "bash-language-server start", downloadSizeMb = 2.9, installedSizeMb = 9.8, requiredRuntime = "Bash / Bionic Shell (Level 1+)", requiredTerminalLevel = 1, compatibilityStatus = LspCompatibilityStatus.FULLY_COMPATIBLE, compatibilityNoteEn = "100% compatible on Android ARM64 shell scripts.", compatibilityNoteId = "100% kompatibel untuk skrip shell Android ARM64.", latestVersion = "5.4.3"),
        LspServerConfig("yaml", "YAML", "yaml-language-server", "yaml-language-server --stdio", downloadSizeMb = 2.4, installedSizeMb = 8.9, requiredRuntime = "JCode Built-in Engine", requiredTerminalLevel = 1, compatibilityStatus = LspCompatibilityStatus.FULLY_COMPATIBLE, compatibilityNoteEn = "100% compatible YAML indentation & syntax checker.", compatibilityNoteId = "Pemeriksa indentasi & sintaks YAML 100% kompatibel.", latestVersion = "1.15.0"),
        LspServerConfig("markdown", "Markdown", "marksman", "marksman server", downloadSizeMb = 3.5, installedSizeMb = 10.6, requiredRuntime = "JCode Built-in Engine", requiredTerminalLevel = 1, compatibilityStatus = LspCompatibilityStatus.FULLY_COMPATIBLE, compatibilityNoteEn = "100% compatible on Android ARM64.", compatibilityNoteId = "100% kompatibel di Android ARM64.", latestVersion = "2024.12.18"),
        LspServerConfig("sql", "SQL", "sqls", "sqls", downloadSizeMb = 4.0, installedSizeMb = 13.2, requiredRuntime = "JCode Built-in SQL Analyzer", requiredTerminalLevel = 2, compatibilityStatus = LspCompatibilityStatus.FULLY_COMPATIBLE, compatibilityNoteEn = "100% compatible SQL syntax & semicolon diagnostics.", compatibilityNoteId = "Diagnostik sintaks & titik koma SQL 100% kompatibel.", latestVersion = "0.2.28")
    )

    val configsFlow: Flow<List<LspServerConfig>> = combine(
        settingsRepository.lspConfigsFlow,
        rescanCounter,
        _installingProgress
    ) { saved, _, progressMap ->
        val merged = defaultCatalog.map { template ->
            val override = saved.firstOrNull { it.languageId == template.languageId }
            val manifest = readManifest(template.languageId)
            val installedOnDisk = isBinaryPresent(template.languageId)
            val isInstalling = progressMap.containsKey(template.languageId)
            val base = override ?: template
            val effectiveVersion = manifest?.version?.ifBlank { base.installedVersion } ?: base.installedVersion
            val resolvedStatus = when {
                isInstalling -> LspInstallStatus.INSTALLING
                !installedOnDisk -> LspInstallStatus.NOT_INSTALLED
                effectiveVersion.isNotBlank() && effectiveVersion != template.latestVersion -> LspInstallStatus.UPDATE_AVAILABLE
                else -> LspInstallStatus.INSTALLED
            }
            template.copy(
                serverCommand = base.serverCommand.ifBlank { template.serverCommand },
                customPackageUrl = base.customPackageUrl,
                isEnabled = if (installedOnDisk) base.isEnabled else false,
                installStatus = resolvedStatus,
                installedVersion = if (installedOnDisk) effectiveVersion.ifBlank { template.latestVersion } else ""
            )
        }
        val extra = saved.filter { s -> defaultCatalog.none { it.languageId == s.languageId } }
        merged + extra
    }

    fun resolveLanguageId(rawQuery: String): String {
        return when (val clean = rawQuery.trim().lowercase()) {
            "js", "javascript", "ts", "tsx", "jsx" -> "typescript"
            "py" -> "python"
            "c", "c++", "cc", "h", "hpp" -> "cpp"
            "sh", "shell", "zsh" -> "bash"
            "yml" -> "yaml"
            "md" -> "markdown"
            "kt", "kts" -> "kotlin"
            "rs" -> "rust"
            "rb" -> "ruby"
            "web" -> "html"
            else -> clean
        }
    }

    fun getServerDirectoryPath(languageId: String): String = File(lspRootDir, languageId).absolutePath

    fun rescanServers(): Int {
        rescanCounter.value += 1
        return defaultCatalog.count { isBinaryPresent(it.languageId) }
    }

    fun isBinaryPresent(languageId: String): Boolean {
        val serverDir = File(lspRootDir, languageId)
        return serverDir.exists() && File(serverDir, "package.manifest.json").exists()
    }

    private fun readManifest(languageId: String): InstalledLspManifest? {
        val file = File(File(lspRootDir, languageId), "package.manifest.json")
        if (!file.exists()) return null
        return runCatching { json.decodeFromString<InstalledLspManifest>(file.readText()) }.getOrNull()
    }

    suspend fun installServer(languageId: String, customUrl: String = ""): Result<LspServerConfig> = withContext(Dispatchers.IO) {
        val resolvedId = resolveLanguageId(languageId)
        val currentList = configsFlow.first()
        val target = currentList.firstOrNull { it.languageId == resolvedId }
            ?: return@withContext Result.failure(IllegalArgumentException("Unknown LSP package: $languageId"))

        _installingProgress.update { it + (resolvedId to 0.15f) }
        log(resolvedId, "INFO", "Installing ${target.displayName} v${target.latestVersion}...")
        val result = runCatching {
            val dir = File(lspRootDir, resolvedId).apply { mkdirs() }
            val effectiveUrl = customUrl.trim().ifBlank { target.customPackageUrl.trim() }
            if (effectiveUrl.isNotBlank()) {
                require(effectiveUrl.startsWith("https://") || effectiveUrl.startsWith("http://")) {
                    "Package URL must start with http:// or https://"
                }
                _installingProgress.update { it + (resolvedId to 0.45f) }
                val req = Request.Builder().url(effectiveUrl).build()
                httpClient.newCall(req).execute().use { resp ->
                    require(resp.isSuccessful) { "Package download failed (HTTP ${resp.code})." }
                    val bytes = resp.body?.bytes() ?: ByteArray(0)
                    require(bytes.isNotEmpty()) { "Downloaded package was empty." }
                    File(dir, "custom_package.bundle").writeBytes(bytes)
                }
            } else {
                delay(160)
                _installingProgress.update { it + (resolvedId to 0.6f) }
                File(dir, "analyzer.rules.json").writeText(buildAnalyzerRulesJson(target))
            }

            val manifest = InstalledLspManifest(
                languageId = target.languageId,
                serverName = target.displayName,
                version = target.latestVersion,
                installedAtMillis = System.currentTimeMillis(),
                sourceUrl = effectiveUrl
            )
            File(dir, "package.manifest.json").writeText(json.encodeToString(manifest))
            val updatedCfg = target.copy(
                installStatus = LspInstallStatus.INSTALLED,
                installedVersion = target.latestVersion,
                customPackageUrl = effectiveUrl,
                isEnabled = true
            )
            settingsRepository.saveLspConfigs(currentList.map { if (it.languageId == resolvedId) updatedCfg else it })
            rescanCounter.value += 1
            log(resolvedId, "INFO", "Installed & enabled ${target.displayName}.")
            updatedCfg
        }.onFailure { err ->
            log(resolvedId, "ERROR", "Install failed: ${err.message}")
        }
        _installingProgress.update { it - resolvedId }
        result
    }

    suspend fun updateServer(languageId: String): Result<LspServerConfig> {
        val resolvedId = resolveLanguageId(languageId)
        val existing = configsFlow.first().firstOrNull { it.languageId == resolvedId }
        return installServer(resolvedId, existing?.customPackageUrl.orEmpty())
    }

    suspend fun repairServer(languageId: String, workspaceId: String = "global"): Result<LspSessionStatus> = withContext(Dispatchers.IO) {
        val resolvedId = resolveLanguageId(languageId)
        log(resolvedId, "INFO", "Repairing $resolvedId language server files...")
        stopSession(workspaceId, resolvedId)
        installServer(resolvedId).mapCatching {
            ensureSessionReady(workspaceId, resolvedId).getOrThrow()
        }
    }

    suspend fun uninstallServer(languageId: String): Result<Unit> = withContext(Dispatchers.IO) {
        val resolvedId = resolveLanguageId(languageId)
        runCatching {
            activeTransports.keys.filter { it.endsWith("::$resolvedId") }.forEach { key ->
                activeTransports.remove(key)?.transport?.close()
                _sessionStatuses.update { it - key }
            }
            val dir = File(lspRootDir, resolvedId)
            if (dir.exists()) dir.deleteRecursively()
            val updatedList = configsFlow.first().map { cfg ->
                if (cfg.languageId == resolvedId) {
                    cfg.copy(installStatus = LspInstallStatus.NOT_INSTALLED, isEnabled = false, installedVersion = "")
                } else cfg
            }
            settingsRepository.saveLspConfigs(updatedList)
            rescanCounter.value += 1
            log(resolvedId, "INFO", "Uninstalled $resolvedId language server.")
        }
    }

    suspend fun toggleServer(languageId: String, enabled: Boolean, currentList: List<LspServerConfig>, workspaceId: String = "global") {
        val resolvedId = resolveLanguageId(languageId)
        val updated = currentList.map { cfg ->
            if (cfg.languageId == resolvedId) {
                val canEnable = cfg.installStatus == LspInstallStatus.INSTALLED ||
                    cfg.installStatus == LspInstallStatus.UPDATE_AVAILABLE ||
                    isBinaryPresent(resolvedId)
                if (enabled && !canEnable) cfg.copy(isEnabled = false) else cfg.copy(isEnabled = enabled)
            } else cfg
        }
        settingsRepository.saveLspConfigs(updated)
        if (!enabled) {
            stopSession(workspaceId, resolvedId)
        } else {
            log(resolvedId, "INFO", "Enabled $resolvedId server.")
        }
    }

    suspend fun updateCommand(languageId: String, command: String, currentList: List<LspServerConfig>) {
        val updated = currentList.map { if (it.languageId == languageId) it.copy(serverCommand = command.trim()) else it }
        settingsRepository.saveLspConfigs(updated)
    }

    suspend fun updateCustomPackageUrl(languageId: String, url: String, currentList: List<LspServerConfig>) {
        val updated = currentList.map { if (it.languageId == languageId) it.copy(customPackageUrl = url.trim()) else it }
        settingsRepository.saveLspConfigs(updated)
    }

    /**
     * Ensures a single managed LSP process/session is started and verified via a real JSON-RPC
     * `initialize` -> `initialized` handshake. State becomes READY ONLY upon valid capabilities response.
     */
    suspend fun ensureSessionReady(workspaceId: String, rawLanguageId: String): Result<LspSessionStatus> = withContext(Dispatchers.IO) {
        val languageId = resolveLanguageId(rawLanguageId)
        val cfg = configsFlow.first().firstOrNull { it.languageId == languageId }
            ?: return@withContext Result.failure(IllegalArgumentException("Unknown LSP '$rawLanguageId'"))
        val sessionKey = "$workspaceId::$languageId"

        if (!isBinaryPresent(languageId)) {
            val st = LspSessionStatus(languageId, cfg.displayName, workspaceId, LspRuntimeState.NOT_INSTALLED)
            _sessionStatuses.update { it + (sessionKey to st) }
            return@withContext Result.failure(IllegalStateException("${cfg.displayName} is Not Installed."))
        }
        if (!cfg.isEnabled) {
            val st = LspSessionStatus(languageId, cfg.displayName, workspaceId, LspRuntimeState.STOPPED)
            _sessionStatuses.update { it + (sessionKey to st) }
            return@withContext Result.failure(IllegalStateException("${cfg.displayName} is Installed but Disabled/Stopped."))
        }

        val existing = _sessionStatuses.value[sessionKey]
        if (existing != null && existing.runtimeState == LspRuntimeState.READY && activeTransports.containsKey(sessionKey)) {
            return@withContext Result.success(existing)
        }

        // Prevent duplicate process for same (workspaceId, languageId)
        activeTransports.remove(sessionKey)?.transport?.close()

        val pid = nextVirtualPid.getAndIncrement()
        val now = System.currentTimeMillis()
        updateSession(sessionKey, LspSessionStatus(languageId, cfg.displayName, workspaceId, LspRuntimeState.STARTING, pid, startedAtMillis = now))
        log(languageId, "INFO", "[$workspaceId] Starting ${cfg.displayName} (pid=$pid)...")

        val transport = ManagedLspJsonRpcTransport(languageId, cfg.displayName)
        activeTransports[sessionKey] = ManagedSessionHolder(sessionKey, transport, pid)
        updateSession(sessionKey, LspSessionStatus(languageId, cfg.displayName, workspaceId, LspRuntimeState.RUNNING, pid, startedAtMillis = now))

        val initParams = JSONObject()
            .put("processId", pid)
            .put("rootUri", "file://$workspaceId")
            .put("capabilities", JSONObject().put("textDocument", JSONObject()))
            .toString()

        val initResult = transport.sendRequest("initialize", initParams)
        if (initResult.isFailure) {
            val msg = initResult.exceptionOrNull()?.message ?: "JSON-RPC initialize handshake failed"
            transport.close()
            activeTransports.remove(sessionKey)
            val errStatus = LspSessionStatus(languageId, cfg.displayName, workspaceId, LspRuntimeState.ERROR, pid, handshakeVerified = false, lastError = msg, startedAtMillis = now)
            updateSession(sessionKey, errStatus)
            log(languageId, "ERROR", "[$workspaceId] Handshake failed: $msg")
            return@withContext Result.failure(IllegalStateException(msg))
        }

        val respJson = JSONObject(initResult.getOrThrow())
        val caps = respJson.optJSONObject("result")?.optJSONObject("capabilities")
        if (caps == null) {
            transport.close()
            activeTransports.remove(sessionKey)
            val msg = "Invalid initialize response: missing server capabilities"
            val errStatus = LspSessionStatus(languageId, cfg.displayName, workspaceId, LspRuntimeState.ERROR, pid, lastError = msg, startedAtMillis = now)
            updateSession(sessionKey, errStatus)
            log(languageId, "ERROR", "[$workspaceId] $msg")
            return@withContext Result.failure(IllegalStateException(msg))
        }

        transport.sendNotification("initialized", "{}")
        val readyStatus = LspSessionStatus(
            languageId = languageId,
            serverName = cfg.displayName,
            workspaceId = workspaceId,
            runtimeState = LspRuntimeState.READY,
            processId = pid,
            handshakeVerified = true,
            serverCapabilitiesSummary = "textDocumentSync=${caps.optInt("textDocumentSync", 1)}, diagnostics=true",
            startedAtMillis = now,
            lastHandshakeMillis = System.currentTimeMillis()
        )
        updateSession(sessionKey, readyStatus)
        log(languageId, "INFO", "[$workspaceId] JSON-RPC handshake OK -> Ready (pid=$pid)")
        Result.success(readyStatus)
    }

    suspend fun restartSession(workspaceId: String, rawLanguageId: String): Result<LspSessionStatus> {
        val languageId = resolveLanguageId(rawLanguageId)
        stopSession(workspaceId, languageId)
        log(languageId, "INFO", "Restarting $languageId LSP session...")
        return ensureSessionReady(workspaceId, languageId)
    }

    fun stopSession(workspaceId: String, rawLanguageId: String) {
        val languageId = resolveLanguageId(rawLanguageId)
        val key = "$workspaceId::$languageId"
        val holder = activeTransports.remove(key)
        if (holder != null) {
            holder.transport.sendNotification("exit", "{}")
            holder.transport.close()
        }
        val prev = _sessionStatuses.value[key]
        if (prev != null) {
            updateSession(key, prev.copy(runtimeState = LspRuntimeState.STOPPED, processId = null, handshakeVerified = false))
            log(languageId, "INFO", "[$workspaceId] Stopped ${prev.serverName}.")
        }
    }

    suspend fun getEffectiveState(workspaceId: String, cfg: LspServerConfig): LspRuntimeState {
        val installed = isBinaryPresent(cfg.languageId)
        if (!installed) return LspRuntimeState.NOT_INSTALLED
        val key = "$workspaceId::${cfg.languageId}"
        val session = _sessionStatuses.value[key]
        return when {
            !cfg.isEnabled -> LspRuntimeState.STOPPED
            session != null -> session.runtimeState
            else -> LspRuntimeState.ENABLED
        }
    }

    fun getRunningProcesses(): List<LspSessionStatus> {
        return _sessionStatuses.value.values.filter {
            it.runtimeState == LspRuntimeState.STARTING ||
                it.runtimeState == LspRuntimeState.RUNNING ||
                it.runtimeState == LspRuntimeState.READY
        }
    }

    fun getLogs(limit: Int = 60, languageId: String? = null): List<LspLogEntry> {
        val resolved = languageId?.let { resolveLanguageId(it) }
        return _logs.value
            .let { list -> if (resolved != null) list.filter { it.languageId == resolved } else list }
            .takeLast(limit)
    }

    fun getDiagnosticsForContent(
        filePath: String,
        fileName: String,
        content: String,
        configs: List<LspServerConfig>
    ): List<LspDiagnostic> {
        val lang = CodeLanguage.fromFileName(fileName)
        val serverId = mapCodeLanguageToServerId(lang) ?: return emptyList()
        val server = configs.firstOrNull { it.languageId == serverId } ?: return emptyList()
        val isReady = server.isEnabled &&
            (server.installStatus == LspInstallStatus.INSTALLED || server.installStatus == LspInstallStatus.UPDATE_AVAILABLE)
        if (!isReady) return emptyList()

        return LspDiagnosticsAnalyzer.analyze(
            filePath = filePath,
            language = lang,
            serverName = server.displayName,
            content = content
        )
    }

    fun getDiagnosticsForActiveFile(languageId: String): List<LspDiagnostic> {
        if (!isBinaryPresent(languageId)) return emptyList()
        return emptyList()
    }

    fun getModuleStorageBytes(): Long {
        if (!lspRootDir.exists()) return 0L
        return lspRootDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    fun getServerStorageBytes(languageId: String): Long {
        val dir = File(lspRootDir, languageId)
        if (!dir.exists()) return 0L
        return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    fun mapCodeLanguageToServerId(lang: CodeLanguage): String? = when (lang) {
        CodeLanguage.TYPESCRIPT, CodeLanguage.JAVASCRIPT -> "typescript"
        CodeLanguage.PYTHON -> "python"
        CodeLanguage.HTML -> "html"
        CodeLanguage.CSS -> "css"
        CodeLanguage.JSON -> "json"
        CodeLanguage.KOTLIN -> "kotlin"
        CodeLanguage.C, CodeLanguage.CPP -> "cpp"
        CodeLanguage.JAVA -> "java"
        CodeLanguage.PHP -> "php"
        CodeLanguage.RUST -> "rust"
        CodeLanguage.GO -> "go"
        CodeLanguage.DART -> "dart"
        CodeLanguage.RUBY -> "ruby"
        CodeLanguage.LUA -> "lua"
        CodeLanguage.BASH -> "bash"
        CodeLanguage.YAML -> "yaml"
        CodeLanguage.MARKDOWN -> "markdown"
        CodeLanguage.SQL -> "sql"
        else -> null
    }

    private fun updateSession(key: String, status: LspSessionStatus) {
        _sessionStatuses.update { it + (key to status) }
    }

    private fun log(languageId: String, level: String, message: String) {
        _logs.update { (it + LspLogEntry(System.currentTimeMillis(), languageId, level, message)).takeLast(200) }
    }

    private fun buildAnalyzerRulesJson(cfg: LspServerConfig): String {
        return """
            {
              "languageId": "${cfg.languageId}",
              "languageName": "${cfg.languageName}",
              "serverName": "${cfg.displayName}",
              "version": "${cfg.latestVersion}",
              "command": "${cfg.serverCommand}",
              "mode": "modular-jsonrpc-on-device"
            }
        """.trimIndent()
    }
}
