package com.example.modules.lsp

import com.example.core.model.LspDiagnostic
import com.example.core.model.LspInstallStatus
import com.example.core.model.LspServerConfig
import com.example.settings.SettingsRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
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
    private val rescanCounter = MutableStateFlow(0)

    val defaultCatalog: List<LspServerConfig> = listOf(
        LspServerConfig(
            languageId = "typescript",
            displayName = "TypeScript / JavaScript Language Server",
            serverCommand = "typescript-language-server --stdio",
            notes = "Requires an Android-compatible Node.js runtime or optional Linux runtime.",
            blockerReasonEn = "No Node.js runtime or 'typescript-language-server' module was found in JCode's optional LSP directory. Android apps cannot run desktop npm binaries directly unless an ARM64 Node.js runtime is installed locally, and Google Play policy forbids dynamically downloading executable binaries.",
            blockerReasonId = "Runtime Node.js atau modul 'typescript-language-server' belum ditemukan di folder modul LSP JCode. Aplikasi Android tidak bisa menjalankan biner npm desktop secara langsung tanpa runtime Node.js ARM64 lokal, dan kebijakan keamanan Android/Google Play melarang pengunduhan file eksekusi secara otomatis.",
            setupStepsEn = "1. Install an Android-compatible Node.js runtime inside Optional Linux Runtime.\n2. Place the 'typescript-language-server' files in jcode_lsp_servers/typescript.\n3. Tap 'Re-check Storage' to unlock the toggle.",
            setupStepsId = "1. Pasang runtime Node.js yang kompatibel dengan Android ARM64 melalui Runtime Linux Opsional.\n2. Letakkan file 'typescript-language-server' ke folder jcode_lsp_servers/typescript.\n3. Tekan 'Cek Ulang Penyimpanan' untuk mengaktifkan sakelar."
        ),
        LspServerConfig(
            languageId = "python",
            displayName = "Pyright / Jedi Language Server",
            serverCommand = "pyright-langserver --stdio",
            notes = "Requires Python/Node runtime installed in optional tooling directory.",
            blockerReasonEn = "Neither Python 3 / Node.js nor 'pyright-langserver' binary is installed in optional tooling storage. Pyright is not bundled inside the base APK to keep the installer lightweight (~under 35 MB) and compliant with Android sandbox restrictions.",
            blockerReasonId = "Runtime Python 3 / Node.js maupun biner 'pyright-langserver' belum terpasang di penyimpanan modul opsional. Pyright tidak disertakan di dalam APK utama agar ukuran aplikasi tetap ringan dan mematuhi batasan sandbox Android.",
            setupStepsEn = "1. Provide an ARM64 Python or Node.js runtime in Optional Linux Runtime.\n2. Place the Pyright or Jedi LSP package in jcode_lsp_servers/python.\n3. Tap 'Re-check Storage' to enable diagnostics.",
            setupStepsId = "1. Sediakan runtime Python atau Node.js ARM64 di Runtime Linux Opsional.\n2. Letakkan paket Pyright atau Jedi LSP di folder jcode_lsp_servers/python.\n3. Tekan 'Cek Ulang Penyimpanan' untuk mengaktifkan."
        ),
        LspServerConfig(
            languageId = "kotlin",
            displayName = "Kotlin Language Server",
            serverCommand = "kotlin-language-server",
            notes = "Requires JVM runtime; disabled by default to preserve lightweight footprint.",
            blockerReasonEn = "Kotlin Language Server requires a full desktop JDK (17+) and ~200+ MB compiler dependencies, which are absent on standard Android devices and cannot run inside Android's ART runtime.",
            blockerReasonId = "Kotlin Language Server membutuhkan JDK desktop penuh (17+) dan dependensi compiler besar (>200 MB) yang tidak tersedia di Android standar serta tidak bisa berjalan langsung di runtime ART Android.",
            setupStepsEn = "1. Requires an external user-space Linux/ARM64 JDK runtime.\n2. Place 'kotlin-language-server' launcher files in jcode_lsp_servers/kotlin.\n3. Note: Basic Kotlin syntax highlighting & brackets work offline in CodeMirror without LSP.",
            setupStepsId = "1. Membutuhkan runtime JDK ARM64 eksternal di Linux user-space.\n2. Letakkan file peluncur 'kotlin-language-server' di folder jcode_lsp_servers/kotlin.\n3. Catatan: Pewarnaan sintaks & snippet Kotlin dasar sudah aktif offline di CodeMirror tanpa LSP."
        ),
        LspServerConfig(
            languageId = "cpp",
            displayName = "clangd (C / C++)",
            serverCommand = "clangd",
            notes = "Requires ARM64 clangd binary in optional modules storage.",
            blockerReasonEn = "The native ARM64 'clangd' executable is not present inside jcode_lsp_servers/cpp. Android W^X (Write-Xor-Execute) security rules on API 31+ also block executing untrusted binaries stored in writable app directories unless packaged or hosted in an approved user-space runtime.",
            blockerReasonId = "Biner native ARM64 'clangd' belum ada di folder jcode_lsp_servers/cpp. Aturan keamanan Android 12+ (API 31+, kebijakan W^X) juga membatasi eksekusi biner langsung dari folder penyimpanan tulis aplikasi tanpa runtime user-space yang kompatibel.",
            setupStepsEn = "1. Supply a compatible ARM64 clangd binary/runtime via Optional Linux Runtime.\n2. Place server files in jcode_lsp_servers/cpp.\n3. Tap 'Re-check Storage' to verify installation.",
            setupStepsId = "1. Sediakan biner/runtime clangd ARM64 melalui Runtime Linux Opsional.\n2. Tempatkan file server ke folder jcode_lsp_servers/cpp.\n3. Tekan 'Cek Ulang Penyimpanan' untuk memverifikasi."
        )
    )

    val configsFlow: Flow<List<LspServerConfig>> = combine(
        settingsRepository.lspConfigsFlow,
        rescanCounter
    ) { saved, _ ->
        val merged = defaultCatalog.map { template ->
            val override = saved.firstOrNull { it.languageId == template.languageId }
            val installedOnDisk = isBinaryPresent(template.languageId)
            val base = override ?: template
            base.copy(
                installStatus = if (installedOnDisk) LspInstallStatus.INSTALLED else LspInstallStatus.NOT_INSTALLED,
                isEnabled = if (installedOnDisk) base.isEnabled else false,
                blockerReasonEn = base.blockerReasonEn.ifBlank { template.blockerReasonEn },
                blockerReasonId = base.blockerReasonId.ifBlank { template.blockerReasonId },
                setupStepsEn = base.setupStepsEn.ifBlank { template.setupStepsEn },
                setupStepsId = base.setupStepsId.ifBlank { template.setupStepsId }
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
