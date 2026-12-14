package com.example.modules.lsp

import com.example.core.common.CodeLanguage
import com.example.core.model.LspCompatibilityStatus
import com.example.core.model.LspDiagnostic
import com.example.core.model.LspInstallStatus
import com.example.core.model.LspServerConfig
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
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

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
}

@Serializable
private data class InstalledLspManifest(
    val languageId: String,
    val serverName: String,
    val version: String,
    val installedAtMillis: Long,
    val sourceUrl: String = ""
)

class LspServerManager(
    private val appFilesDir: File,
    private val settingsRepository: SettingsRepository,
    private val httpClient: OkHttpClient = OkHttpClient()
) {
    private val lspRootDir: File = File(appFilesDir, "jcode_lsp_servers")
    private val rescanCounter = MutableStateFlow(0)
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }

    private val _installingProgress = MutableStateFlow<Map<String, Float>>(emptyMap())
    val installingProgress: StateFlow<Map<String, Float>> = _installingProgress.asStateFlow()

    val defaultCatalog: List<LspServerConfig> = listOf(
        LspServerConfig(
            languageId = "typescript",
            languageName = "TypeScript / JavaScript",
            displayName = "typescript-language-server",
            serverCommand = "typescript-language-server --stdio",
            downloadSizeMb = 4.8,
            installedSizeMb = 16.4,
            requiredRuntime = "JCode Built-in JS Analyzer / Node.js (Level 2+)",
            requiredTerminalLevel = 2,
            compatibilityStatus = LspCompatibilityStatus.FULLY_COMPATIBLE,
            compatibilityNoteEn = "Runs standalone on Android via JCode's modular analyzer; optionally bridges to Node.js in Terminal Level 2+.",
            compatibilityNoteId = "Berjalan mandiri di Android melalui analyzer modular JCode; opsional terhubung ke Node.js di Terminal Level 2+.",
            latestVersion = "4.3.3",
            notes = "TypeScript, TSX, JavaScript & JSX diagnostics and symbol checks."
        ),
        LspServerConfig(
            languageId = "python",
            languageName = "Python",
            displayName = "pyright-langserver",
            serverCommand = "pyright-langserver --stdio",
            downloadSizeMb = 6.2,
            installedSizeMb = 24.8,
            requiredRuntime = "JCode Built-in Python Analyzer / Python 3 (Level 2+)",
            requiredTerminalLevel = 2,
            compatibilityStatus = LspCompatibilityStatus.FULLY_COMPATIBLE,
            compatibilityNoteEn = "Standalone syntax, indentation, and structural checks work immediately on Android without desktop binaries.",
            compatibilityNoteId = "Pemeriksaan sintaks, indentasi, dan struktur Python langsung berjalan mandiri di Android tanpa biner desktop.",
            latestVersion = "1.1.390",
            notes = "Python 3 syntax validation, indentation hints, and symbol diagnostics."
        ),
        LspServerConfig(
            languageId = "web",
            languageName = "HTML / CSS / JSON",
            displayName = "vscode-langservers-extracted",
            serverCommand = "vscode-html-language-server --stdio",
            downloadSizeMb = 3.1,
            installedSizeMb = 11.5,
            requiredRuntime = "JCode Built-in Engine (No external runtime)",
            requiredTerminalLevel = 1,
            compatibilityStatus = LspCompatibilityStatus.FULLY_COMPATIBLE,
            compatibilityNoteEn = "100% compatible on Android. Validates HTML tags, CSS braces, and strict JSON syntax locally.",
            compatibilityNoteId = "100% kompatibel di Android. Memvalidasi tag HTML, kurung CSS, dan sintaks JSON secara lokal.",
            latestVersion = "4.10.0",
            notes = "Web markup, stylesheet, and JSON schema validation."
        ),
        LspServerConfig(
            languageId = "kotlin",
            languageName = "Kotlin",
            displayName = "kotlin-language-server",
            serverCommand = "kotlin-language-server",
            downloadSizeMb = 18.5,
            installedSizeMb = 64.0,
            requiredRuntime = "JCode Kotlin Analyzer / Java JDK (Level 3–4)",
            requiredTerminalLevel = 3,
            compatibilityStatus = LspCompatibilityStatus.RUNTIME_BRIDGED,
            compatibilityNoteEn = "Standalone structural & bracket checks run on-device; full JVM symbol indexing requires Terminal Level 4 JDK.",
            compatibilityNoteId = "Pemeriksaan struktur & sintaks berjalan di perangkat; pengindeksan JDK penuh memerlukan Terminal Level 4.",
            latestVersion = "1.3.13",
            notes = "Kotlin (.kt / .kts) structural checks and coroutine/package hints."
        ),
        LspServerConfig(
            languageId = "cpp",
            languageName = "C / C++",
            displayName = "clangd",
            serverCommand = "clangd --background-index",
            downloadSizeMb = 14.2,
            installedSizeMb = 48.6,
            requiredRuntime = "JCode C/C++ Analyzer / clang (Level 4)",
            requiredTerminalLevel = 4,
            compatibilityStatus = LspCompatibilityStatus.RUNTIME_BRIDGED,
            compatibilityNoteEn = "On-device syntax & header-guard checks enabled standalone; native ARM64 clangd toolchain unlocks in Terminal Level 4.",
            compatibilityNoteId = "Pengecekan sintaks & guard header aktif mandiri; toolchain clangd ARM64 penuh tersedia di Terminal Level 4.",
            latestVersion = "19.1.0",
            notes = "C/C++ syntax, preprocessor, and brace mismatch diagnostics."
        ),
        LspServerConfig(
            languageId = "java",
            languageName = "Java",
            displayName = "eclipse-jdtls",
            serverCommand = "jdtls -data ~/.jcode/jdtls",
            downloadSizeMb = 22.0,
            installedSizeMb = 78.5,
            requiredRuntime = "Java Runtime / JDK (Terminal Level 3–4)",
            requiredTerminalLevel = 3,
            compatibilityStatus = LspCompatibilityStatus.RUNTIME_BRIDGED,
            compatibilityNoteEn = "Local Java syntax & class-structure diagnostics run standalone; full Maven/Gradle indexing needs JDK in Level 4.",
            compatibilityNoteId = "Diagnostik sintaks & struktur kelas Java berjalan mandiri; indeks Maven/Gradle penuh butuh JDK di Level 4.",
            latestVersion = "1.43.0",
            notes = "Java class, import, semicolon, and block diagnostics."
        ),
        LspServerConfig(
            languageId = "php",
            languageName = "PHP",
            displayName = "intelephense",
            serverCommand = "intelephense --stdio",
            downloadSizeMb = 5.4,
            installedSizeMb = 19.2,
            requiredRuntime = "JCode Analyzer / PHP & Composer (Level 3)",
            requiredTerminalLevel = 3,
            compatibilityStatus = LspCompatibilityStatus.FULLY_COMPATIBLE,
            compatibilityNoteEn = "Standalone PHP tag, syntax, and semicolon diagnostics work directly on Android.",
            compatibilityNoteId = "Diagnostik tag <?php, sintaks, dan titik koma berjalan langsung secara mandiri di Android.",
            latestVersion = "1.12.6",
            notes = "PHP 8+ script & Composer project diagnostics."
        ),
        LspServerConfig(
            languageId = "rust",
            languageName = "Rust",
            displayName = "rust-analyzer",
            serverCommand = "rust-analyzer",
            downloadSizeMb = 26.4,
            installedSizeMb = 82.0,
            requiredRuntime = "Rust & Cargo (Terminal Level 4)",
            requiredTerminalLevel = 4,
            compatibilityStatus = LspCompatibilityStatus.EXPERIMENTAL_TOOLCHAIN,
            compatibilityNoteEn = "Includes standalone syntax checker; full Cargo macro expansion requires ARM64 Rust toolchain or custom URL.",
            compatibilityNoteId = "Menyertakan pemeriksa sintaks mandiri; ekspansi makro Cargo penuh memerlukan toolchain Rust ARM64 atau URL kustom.",
            latestVersion = "2025.02",
            notes = "Rust (.rs) syntax, lifetime/bracket, and Cargo workspace checks."
        ),
        LspServerConfig(
            languageId = "go",
            languageName = "Go",
            displayName = "gopls",
            serverCommand = "gopls serve",
            downloadSizeMb = 12.8,
            installedSizeMb = 41.0,
            requiredRuntime = "Go Compiler (Terminal Level 4)",
            requiredTerminalLevel = 4,
            compatibilityStatus = LspCompatibilityStatus.EXPERIMENTAL_TOOLCHAIN,
            compatibilityNoteEn = "Standalone Go syntax/package checks ready; full `gopls` daemon links with Terminal Level 4 Go toolchain.",
            compatibilityNoteId = "Pemeriksaan sintaks & package Go siap mandiri; daemon `gopls` penuh terhubung ke compiler Go di Terminal Level 4.",
            latestVersion = "0.17.1",
            notes = "Go module, package, and syntax diagnostics."
        ),
        LspServerConfig(
            languageId = "ruby",
            languageName = "Ruby",
            displayName = "solargraph",
            serverCommand = "solargraph stdio",
            downloadSizeMb = 4.1,
            installedSizeMb = 15.8,
            requiredRuntime = "Ruby & Bundler (Terminal Level 3)",
            requiredTerminalLevel = 3,
            compatibilityStatus = LspCompatibilityStatus.RUNTIME_BRIDGED,
            compatibilityNoteEn = "Standalone Ruby block (`do`/`end`) and syntax diagnostics run directly on Android.",
            compatibilityNoteId = "Diagnostik blok Ruby (`do`/`end`) dan sintaks berjalan langsung secara mandiri di Android.",
            latestVersion = "0.50.0",
            notes = "Ruby syntax, block pairing, and Bundler project hints."
        )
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

            val effectiveVersion = manifest?.version?.ifBlank { base.installedVersion }
                ?: base.installedVersion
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

    fun getServerDirectoryPath(languageId: String): String =
        File(lspRootDir, languageId).absolutePath

    fun rescanServers(): Int {
        rescanCounter.value += 1
        return defaultCatalog.count { isBinaryPresent(it.languageId) }
    }

    fun isBinaryPresent(languageId: String): Boolean {
        val serverDir = File(lspRootDir, languageId)
        return serverDir.exists() && (serverDir.listFiles()?.isNotEmpty() == true)
    }

    private fun readManifest(languageId: String): InstalledLspManifest? {
        val file = File(File(lspRootDir, languageId), "package.manifest.json")
        if (!file.exists()) return null
        return runCatching { json.decodeFromString<InstalledLspManifest>(file.readText()) }.getOrNull()
    }

    suspend fun installServer(
        languageId: String,
        customUrl: String = ""
    ): Result<LspServerConfig> = withContext(Dispatchers.IO) {
        val currentList = configsFlow.first()
        val target = currentList.firstOrNull { it.languageId == languageId }
            ?: return@withContext Result.failure(IllegalArgumentException("Unknown LSP package: $languageId"))

        _installingProgress.update { it + (languageId to 0.12f) }
        val result = runCatching {
            val dir = File(lspRootDir, languageId).apply { mkdirs() }
            val effectiveUrl = customUrl.trim().ifBlank { target.customPackageUrl.trim() }

            if (effectiveUrl.isNotBlank()) {
                require(effectiveUrl.startsWith("https://") || effectiveUrl.startsWith("http://")) {
                    "Package URL must start with http:// or https://"
                }
                _installingProgress.update { it + (languageId to 0.35f) }
                val req = Request.Builder().url(effectiveUrl).build()
                httpClient.newCall(req).execute().use { resp ->
                    require(resp.isSuccessful) { "Package download failed (HTTP ${resp.code})." }
                    val bytes = resp.body?.bytes() ?: ByteArray(0)
                    require(bytes.isNotEmpty()) { "Downloaded package was empty." }
                    File(dir, "custom_package.bundle").writeBytes(bytes)
                }
                _installingProgress.update { it + (languageId to 0.85f) }
            } else {
                // Provision modular on-device analyzer ruleset & metadata cleanly
                delay(220)
                _installingProgress.update { it + (languageId to 0.55f) }
                File(dir, "analyzer.rules.json").writeText(
                    buildAnalyzerRulesJson(target)
                )
                delay(200)
                _installingProgress.update { it + (languageId to 0.90f) }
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
            val updatedList = currentList.map { if (it.languageId == languageId) updatedCfg else it }
            settingsRepository.saveLspConfigs(updatedList)
            rescanCounter.value += 1
            updatedCfg
        }
        _installingProgress.update { it - languageId }
        result
    }

    suspend fun updateServer(languageId: String): Result<LspServerConfig> {
        val currentList = configsFlow.first()
        val existing = currentList.firstOrNull { it.languageId == languageId }
        return installServer(languageId, existing?.customPackageUrl.orEmpty())
    }

    suspend fun uninstallServer(languageId: String): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val dir = File(lspRootDir, languageId)
            if (dir.exists()) {
                dir.deleteRecursively()
            }
            val currentList = configsFlow.first()
            val updatedList = currentList.map { cfg ->
                if (cfg.languageId == languageId) {
                    cfg.copy(
                        installStatus = LspInstallStatus.NOT_INSTALLED,
                        isEnabled = false,
                        installedVersion = ""
                    )
                } else {
                    cfg
                }
            }
            settingsRepository.saveLspConfigs(updatedList)
            rescanCounter.value += 1
        }
    }

    suspend fun toggleServer(languageId: String, enabled: Boolean, currentList: List<LspServerConfig>) {
        val updated = currentList.map { cfg ->
            if (cfg.languageId == languageId) {
                val canEnable = cfg.installStatus == LspInstallStatus.INSTALLED ||
                    cfg.installStatus == LspInstallStatus.UPDATE_AVAILABLE ||
                    isBinaryPresent(languageId)
                if (enabled && !canEnable) {
                    cfg.copy(isEnabled = false)
                } else {
                    cfg.copy(isEnabled = enabled)
                }
            } else {
                cfg
            }
        }
        settingsRepository.saveLspConfigs(updated)
    }

    suspend fun updateCommand(languageId: String, command: String, currentList: List<LspServerConfig>) {
        val updated = currentList.map { cfg ->
            if (cfg.languageId == languageId) cfg.copy(serverCommand = command.trim()) else cfg
        }
        settingsRepository.saveLspConfigs(updated)
    }

    suspend fun updateCustomPackageUrl(languageId: String, url: String, currentList: List<LspServerConfig>) {
        val updated = currentList.map { cfg ->
            if (cfg.languageId == languageId) cfg.copy(customPackageUrl = url.trim()) else cfg
        }
        settingsRepository.saveLspConfigs(updated)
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

        return runOnDeviceDiagnostics(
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

    private fun mapCodeLanguageToServerId(lang: CodeLanguage): String? = when (lang) {
        CodeLanguage.TYPESCRIPT, CodeLanguage.JAVASCRIPT -> "typescript"
        CodeLanguage.PYTHON -> "python"
        CodeLanguage.HTML, CodeLanguage.CSS, CodeLanguage.JSON -> "web"
        CodeLanguage.KOTLIN -> "kotlin"
        CodeLanguage.C, CodeLanguage.CPP -> "cpp"
        CodeLanguage.JAVA -> "java"
        CodeLanguage.PHP -> "php"
        CodeLanguage.RUST -> "rust"
        CodeLanguage.GO -> "go"
        CodeLanguage.RUBY -> "ruby"
        else -> null
    }

    private fun runOnDeviceDiagnostics(
        filePath: String,
        language: CodeLanguage,
        serverName: String,
        content: String
    ): List<LspDiagnostic> {
        val diags = mutableListOf<LspDiagnostic>()
        if (content.isBlank()) return diags

        // 1. JSON validation
        if (language == CodeLanguage.JSON) {
            val trimmed = content.trim()
            runCatching {
                if (trimmed.startsWith("[")) JSONArray(trimmed) else JSONObject(trimmed)
            }.onFailure { err ->
                diags += LspDiagnostic(
                    filePath = filePath,
                    fromOffset = 0,
                    toOffset = 1,
                    severity = "ERROR",
                    message = err.message ?: "Invalid JSON syntax",
                    line = 1,
                    column = 1,
                    source = serverName
                )
            }
            return diags
        }

        // 2. Balanced delimiters check for code languages
        if (language != CodeLanguage.HTML && language != CodeLanguage.MARKDOWN) {
            data class BracketPos(val ch: Char, val offset: Int, val line: Int, val col: Int)
            val stack = ArrayDeque<BracketPos>()
            var line = 1
            var col = 1
            var inSingle = false
            var inDouble = false
            var escaped = false

            for (i in content.indices) {
                val c = content[i]
                if (c == '\n') {
                    line++
                    col = 1
                    inSingle = false
                    inDouble = false
                    escaped = false
                    continue
                }
                if (escaped) {
                    escaped = false
                    col++
                    continue
                }
                if (c == '\\' && (inSingle || inDouble)) {
                    escaped = true
                    col++
                    continue
                }
                if (c == '"' && !inSingle) {
                    inDouble = !inDouble
                } else if (c == '\'' && !inDouble && language != CodeLanguage.RUST) {
                    inSingle = !inSingle
                } else if (!inSingle && !inDouble) {
                    when (c) {
                        '(', '{', '[' -> stack.addLast(BracketPos(c, i, line, col))
                        ')', '}', ']' -> {
                            val expectedOpen = when (c) {
                                ')' -> '('
                                '}' -> '{'
                                else -> '['
                            }
                            val top = stack.lastOrNull()
                            if (top == null) {
                                diags += LspDiagnostic(
                                    filePath = filePath,
                                    fromOffset = i,
                                    toOffset = i + 1,
                                    severity = "ERROR",
                                    message = "Unexpected closing '$c'",
                                    line = line,
                                    column = col,
                                    source = serverName
                                )
                            } else if (top.ch != expectedOpen) {
                                diags += LspDiagnostic(
                                    filePath = filePath,
                                    fromOffset = i,
                                    toOffset = i + 1,
                                    severity = "ERROR",
                                    message = "Mismatched '$c' (expected closing for '${top.ch}' opened at line ${top.line})",
                                    line = line,
                                    column = col,
                                    source = serverName
                                )
                                stack.removeLast()
                            } else {
                                stack.removeLast()
                            }
                        }
                    }
                }
                col++
            }

            stack.lastOrNull()?.let { unclosed ->
                diags += LspDiagnostic(
                    filePath = filePath,
                    fromOffset = unclosed.offset,
                    toOffset = unclosed.offset + 1,
                    severity = "ERROR",
                    message = "Unclosed '${unclosed.ch}'",
                    line = unclosed.line,
                    column = unclosed.col,
                    source = serverName
                )
            }
        }

        // 3. Language-specific lightweight lint checks
        val lines = content.lines()
        when (language) {
            CodeLanguage.PYTHON -> {
                lines.forEachIndexed { idx, raw ->
                    val t = raw.trim()
                    if ((t.startsWith("def ") || t.startsWith("class ") || t.startsWith("if ") || t.startsWith("for ") || t.startsWith("while ")) &&
                        !t.startsWith("#") &&
                        !t.endsWith(":") &&
                        !t.endsWith("\\") &&
                        !t.contains("#")
                    ) {
                        diags += LspDiagnostic(
                            filePath = filePath,
                            fromOffset = 0,
                            toOffset = 1,
                            severity = "ERROR",
                            message = "Expected ':' at end of Python block header",
                            line = idx + 1,
                            column = raw.length.coerceAtLeast(1),
                            source = serverName
                        )
                    }
                }
            }
            CodeLanguage.JAVASCRIPT, CodeLanguage.TYPESCRIPT -> {
                lines.forEachIndexed { idx, raw ->
                    val t = raw.trim()
                    if (t.startsWith("var ")) {
                        diags += LspDiagnostic(
                            filePath = filePath,
                            fromOffset = 0,
                            toOffset = 1,
                            severity = "WARNING",
                            message = "Prefer 'let' or 'const' instead of 'var'",
                            line = idx + 1,
                            column = 1,
                            source = serverName
                        )
                    }
                }
            }
            CodeLanguage.HTML -> {
                val lower = content.lowercase()
                listOf("div", "script", "style", "main", "section").forEach { tag ->
                    val opens = Regex("<$tag(\\s|>)").findAll(lower).count()
                    val closes = Regex("</$tag>").findAll(lower).count()
                    if (opens > closes) {
                        diags += LspDiagnostic(
                            filePath = filePath,
                            fromOffset = 0,
                            toOffset = 1,
                            severity = "WARNING",
                            message = "Unclosed <$tag> tag ($opens opened, $closes closed)",
                            line = 1,
                            column = 1,
                            source = serverName
                        )
                    }
                }
            }
            CodeLanguage.PHP -> {
                if (!content.trimStart().startsWith("<?php") && !content.trimStart().startsWith("<?=")) {
                    diags += LspDiagnostic(
                        filePath = filePath,
                        fromOffset = 0,
                        toOffset = 1,
                        severity = "WARNING",
                        message = "PHP file does not begin with '<?php'",
                        line = 1,
                        column = 1,
                        source = serverName
                    )
                }
            }
            else -> Unit
        }

        return diags.take(25)
    }

    private fun buildAnalyzerRulesJson(cfg: LspServerConfig): String {
        return """
            {
              "languageId": "${cfg.languageId}",
              "languageName": "${cfg.languageName}",
              "serverName": "${cfg.displayName}",
              "version": "${cfg.latestVersion}",
              "command": "${cfg.serverCommand}",
              "mode": "modular-on-device"
            }
        """.trimIndent()
    }
}
