package com.example.modules.lsp

import com.example.core.model.LspDiagnostic
import com.example.core.model.LspInstallStatus
import com.example.core.model.LspServerConfig
import com.example.settings.SettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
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

class LspServerManager(
    private val appFilesDir: File,
    private val settingsRepository: SettingsRepository
) {
    private val lspRootDir: File = File(appFilesDir, "jcode_lsp_servers")

    val defaultCatalog: List<LspServerConfig> = listOf(
        LspServerConfig(
            languageId = "typescript",
            displayName = "TypeScript / JavaScript Language Server",
            serverCommand = "typescript-language-server --stdio",
            notes = "Requires an Android-compatible Node.js runtime or optional Linux runtime."
        ),
        LspServerConfig(
            languageId = "python",
            displayName = "Pyright / Jedi Language Server",
            serverCommand = "pyright-langserver --stdio",
            notes = "Requires Python/Node runtime installed in optional tooling directory."
        ),
        LspServerConfig(
            languageId = "kotlin",
            displayName = "Kotlin Language Server",
            serverCommand = "kotlin-language-server",
            notes = "Requires JVM runtime; disabled by default to preserve lightweight footprint."
        ),
        LspServerConfig(
            languageId = "cpp",
            displayName = "clangd (C / C++)",
            serverCommand = "clangd",
            notes = "Requires ARM64 clangd binary in optional modules storage."
        )
    )

    val configsFlow: Flow<List<LspServerConfig>> = settingsRepository.lspConfigsFlow.map { saved ->
        val merged = defaultCatalog.map { template ->
            val override = saved.firstOrNull { it.languageId == template.languageId }
            val installedOnDisk = isBinaryPresent(template.languageId)
            val base = override ?: template
            base.copy(
                installStatus = if (installedOnDisk) LspInstallStatus.INSTALLED else LspInstallStatus.NOT_INSTALLED,
                isEnabled = if (installedOnDisk) base.isEnabled else false
            )
        }
        val extra = saved.filter { s -> defaultCatalog.none { it.languageId == s.languageId } }
        merged + extra
    }

    fun isBinaryPresent(languageId: String): Boolean {
        val serverDir = File(lspRootDir, languageId)
        return serverDir.exists() && (serverDir.listFiles()?.isNotEmpty() == true)
    }

    suspend fun toggleServer(languageId: String, enabled: Boolean, currentList: List<LspServerConfig>) {
        val updated = currentList.map { cfg ->
            if (cfg.languageId == languageId) {
                if (enabled && cfg.installStatus != LspInstallStatus.INSTALLED) {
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

    fun getDiagnosticsForActiveFile(languageId: String): List<LspDiagnostic> {
        if (!isBinaryPresent(languageId)) return emptyList()
        return emptyList()
    }

    fun getModuleStorageBytes(): Long {
        if (!lspRootDir.exists()) return 0L
        return lspRootDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }
}
