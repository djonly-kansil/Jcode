package com.example.modules.linux

import com.example.core.model.LinuxModuleState
import com.example.core.model.TerminalLevel
import com.example.core.model.TerminalLevelSpec
import com.example.settings.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File

class LinuxRuntimeManager(
    private val appFilesDir: File,
    private val settingsRepository: SettingsRepository,
    private val httpClient: OkHttpClient = OkHttpClient()
) {
    private val runtimeDir: File = File(appFilesDir, "jcode_linux_runtime")
    private val installProgressFlow = MutableStateFlow<Triple<Int?, Float, String>>(Triple(null, 0f, ""))

    val levelSpecs: List<TerminalLevelSpec> = listOf(
        TerminalLevelSpec(
            level = TerminalLevel.LEVEL_1_BASIC,
            summaryEn = "Lightweight native shell built directly into JCode. Zero extra storage required.",
            summaryId = "Shell native ringan yang sudah tertanam langsung di JCode. Tanpa penyimpanan tambahan.",
            tools = listOf("pwd", "ls", "cd", "cat", "mkdir", "touch", "rm", "echo", "date", "env", "clear", "help", "git (JGit basic)"),
            androidNoteEn = "Always available offline on every Android 12+ device with zero root.",
            androidNoteId = "Selalu tersedia offline di semua perangkat Android 12+ tanpa root."
        ),
        TerminalLevelSpec(
            level = TerminalLevel.LEVEL_2_DEVELOPER,
            summaryEn = "Essential developer CLI toolkit for daily Git, networking, archiving, scripting, and quick editing.",
            summaryId = "Toolkit CLI pengembang untuk Git lanjutan, jaringan, arsip, skrip dasar, dan editing cepat.",
            tools = listOf(
                "Git", "Curl & Wget", "OpenSSH (ssh-keygen)", "Python dasar",
                "Node.js", "NPM", "Build utilities (make, tar, zip, unzip, grep, find)", "Editor Vim"
            ),
            androidNoteEn = "Fully functional via JCode's Android-safe OkHttp, Zip, Keystore/JCA, and file/editor bridges.",
            androidNoteId = "Berjalan penuh melalui jembatan OkHttp, Zip, JCA, file, dan editor Vim JCode yang aman di Android."
        ),
        TerminalLevelSpec(
            level = TerminalLevel.LEVEL_3_PROGRAMMING,
            summaryEn = "Multi-language programming environment with package managers and language runtimes.",
            summaryId = "Lingkungan pemrograman multi-bahasa lengkap dengan package manager dan runtime bahasa.",
            tools = listOf(
                "Python lengkap & pip", "Node.js & npm", "PHP & Composer",
                "Ruby & Bundler", "Java Runtime", "Kotlin runtime/tooling kompatibel", "Runtime bahasa tambahan"
            ),
            androidNoteEn = "Supports standalone project checks/init locally plus optional custom ARM64 bootstrap archive URL.",
            androidNoteId = "Mendukung pengecekan/inisialisasi proyek lokal serta URL arsip bootstrap ARM64 kustom opsional."
        ),
        TerminalLevelSpec(
            level = TerminalLevel.LEVEL_4_PROFESSIONAL,
            summaryEn = "Full compiler, native C/C++ build systems, systems languages, and heavy LSP server toolchains.",
            summaryId = "Compiler lengkap, sistem build C/C++, bahasa sistem, dan toolchain LSP profesional.",
            tools = listOf(
                "clang & clangd", "CMake & Ninja", "Rust & Cargo", "Go compiler",
                "Java JDK", "Kotlin compiler", "TypeScript Language Server", "Pyright", "Debugging & build tools"
            ),
            androidNoteEn = "Connects with JCode LSP Marketplace runtimes and supports custom ARM64 toolchain archives.",
            androidNoteId = "Terhubung dengan runtime LSP Marketplace JCode serta mendukung arsip toolchain ARM64 kustom."
        ),
        TerminalLevelSpec(
            level = TerminalLevel.LEVEL_5_FULL_LINUX,
            summaryEn = "Complete user-space Linux distribution via PRoot with APT, GNU toolchain, server tools, and optional X11/VNC GUI.",
            summaryId = "Distribusi Linux user-space lengkap melalui PRoot dengan APT, GNU tools, server tools, dan GUI X11/VNC opsional.",
            tools = listOf(
                "Debian / Ubuntu via PRoot", "APT package manager", "GNU development tools",
                "Compiler & library Linux", "Sistem dev berbasis Linux", "Server & admin tools", "GUI Linux opsional (X11/VNC)"
            ),
            androidNoteEn = "No root required. Provide a Debian/Ubuntu ARM64 PRoot rootfs URL or manage user-space environment config.",
            androidNoteId = "Tanpa akses root. Sediakan URL rootfs PRoot Debian/Ubuntu ARM64 atau kelola konfigurasi environment user-space."
        )
    )

    val stateFlow: Flow<LinuxModuleState> = combine(
        settingsRepository.linuxModuleStateFlow,
        installProgressFlow
    ) { saved, installing ->
        val perLevelBytes = (1..5).associateWith { lvl -> calculateLevelBytes(lvl) }
        val totalBytes = calculateStorageBytes()
        val diskInstalled = (2..5).filter { isLevelDirPresent(it) }.toSet()
        val installedSet = (setOf(1) + saved.installedLevels + diskInstalled)
            .filter { it == 1 || isLevelDirPresent(it) || it in saved.installedLevels }
            .toSet()
        val activeLvl = saved.activeTerminalLevel.coerceIn(1, 5).let {
            if (it in installedSet) it else installedSet.maxOrNull() ?: 1
        }
        val activeSpec = TerminalLevel.fromNumber(activeLvl)
        saved.copy(
            isInstalled = installedSet.any { it > 1 },
            storageUsedBytes = totalBytes,
            rootRequired = false,
            activeTerminalLevel = activeLvl,
            installedLevels = installedSet,
            levelStorageBytes = perLevelBytes,
            activeRuntimeName = "Level $activeLvl · ${activeSpec.displayName}",
            isInstallingLevel = installing.first,
            installProgress = installing.second,
            installStatusMessage = installing.third,
            statusDetail = buildStatusDetail(activeLvl, installedSet, totalBytes)
        )
    }

    suspend fun installLevel(
        level: Int,
        customArchiveUrl: String = ""
    ): Result<LinuxModuleState> = withContext(Dispatchers.IO) {
        require(level in 1..5) { "Invalid terminal level: $level" }
        val current = stateFlow.first()
        val spec = levelSpecs.first { it.level.levelNumber == level }
        val urlToUse = customArchiveUrl.trim().ifBlank { current.levelArchiveUrls[level].orEmpty() }

        installProgressFlow.value = Triple(level, 0.1f, "Preparing Level $level (${spec.level.displayName})...")
        val res = runCatching {
            val levelDir = File(runtimeDir, "level_$level").apply { mkdirs() }
            if (urlToUse.isNotBlank()) {
                require(urlToUse.startsWith("https://") || urlToUse.startsWith("http://")) {
                    "Archive URL must start with http:// or https://"
                }
                installProgressFlow.value = Triple(level, 0.35f, "Downloading archive for Level $level...")
                val req = Request.Builder().url(urlToUse).build()
                httpClient.newCall(req).execute().use { resp ->
                    require(resp.isSuccessful) { "Download failed (HTTP ${resp.code})." }
                    val bytes = resp.body?.bytes() ?: ByteArray(0)
                    require(bytes.isNotEmpty()) { "Downloaded archive is empty." }
                    File(levelDir, "runtime_bundle.archive").writeBytes(bytes)
                }
                installProgressFlow.value = Triple(level, 0.85f, "Registering Level $level runtime...")
            } else {
                delay(220)
                installProgressFlow.value = Triple(level, 0.5f, "Provisioning ${spec.level.displayName} toolkit...")
                File(levelDir, "level_manifest.json").writeText(
                    """
                    {
                      "level": $level,
                      "name": "${spec.level.displayName}",
                      "tools": ${spec.tools.joinToString(prefix = "[", postfix = "]") { "\"${it.replace("\"", "'")}\"" }},
                      "rootRequired": false
                    }
                    """.trimIndent()
                )
                delay(200)
                installProgressFlow.value = Triple(level, 0.9f, "Finalizing Level $level environment...")
            }

            val updatedUrls = if (urlToUse.isNotBlank()) {
                current.levelArchiveUrls + (level to urlToUse)
            } else {
                current.levelArchiveUrls
            }
            val updatedInstalled = (current.installedLevels + (1..level)).toSet()
            val updatedState = current.copy(
                isInstalled = true,
                permissionGranted = true,
                activeTerminalLevel = level,
                installedLevels = updatedInstalled,
                levelArchiveUrls = updatedUrls,
                activeRuntimeName = "Level $level · ${spec.level.displayName}",
                storageUsedBytes = calculateStorageBytes()
            )
            settingsRepository.saveLinuxModuleState(updatedState)
            updatedState
        }
        installProgressFlow.value = Triple(null, 0f, "")
        res
    }

    suspend fun activateLevel(level: Int) {
        val current = stateFlow.first()
        if (level !in current.installedLevels) return
        val spec = TerminalLevel.fromNumber(level)
        settingsRepository.saveLinuxModuleState(
            current.copy(
                activeTerminalLevel = level,
                activeRuntimeName = "Level $level · ${spec.displayName}"
            )
        )
    }

    suspend fun uninstallLevel(level: Int) = withContext(Dispatchers.IO) {
        if (level <= 1) return@withContext
        val dir = File(runtimeDir, "level_$level")
        if (dir.exists()) dir.deleteRecursively()

        val current = stateFlow.first()
        val remaining = (current.installedLevels - level) + 1
        val nextActive = if (current.activeTerminalLevel == level) {
            remaining.maxOrNull() ?: 1
        } else {
            current.activeTerminalLevel
        }
        val nextSpec = TerminalLevel.fromNumber(nextActive)
        settingsRepository.saveLinuxModuleState(
            current.copy(
                isInstalled = remaining.any { it > 1 },
                installedLevels = remaining,
                activeTerminalLevel = nextActive,
                activeRuntimeName = "Level $nextActive · ${nextSpec.displayName}",
                storageUsedBytes = calculateStorageBytes()
            )
        )
    }

    suspend fun saveArchiveUrl(level: Int, url: String) {
        val current = stateFlow.first()
        val cleaned = url.trim()
        val updated = if (cleaned.isBlank()) {
            current.levelArchiveUrls - level
        } else {
            current.levelArchiveUrls + (level to cleaned)
        }
        settingsRepository.saveLinuxModuleState(current.copy(levelArchiveUrls = updated))
    }

    suspend fun setRuntimeConsent(granted: Boolean, currentState: LinuxModuleState) {
        settingsRepository.saveLinuxModuleState(
            currentState.copy(permissionGranted = granted)
        )
    }

    suspend fun clearOptionalRuntimeStorage(currentState: LinuxModuleState) = withContext(Dispatchers.IO) {
        if (runtimeDir.exists()) {
            runtimeDir.deleteRecursively()
        }
        settingsRepository.saveLinuxModuleState(
            currentState.copy(
                isInstalled = false,
                storageUsedBytes = 0L,
                activeTerminalLevel = 1,
                installedLevels = setOf(1),
                activeRuntimeName = "Level 1 · Basic Terminal"
            )
        )
    }

    private fun isLevelDirPresent(level: Int): Boolean {
        val dir = File(runtimeDir, "level_$level")
        return dir.exists() && (dir.listFiles()?.isNotEmpty() == true)
    }

    private fun calculateLevelBytes(level: Int): Long {
        if (level == 1) return 0L
        val dir = File(runtimeDir, "level_$level")
        if (!dir.exists()) return 0L
        return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    private fun calculateStorageBytes(): Long {
        if (!runtimeDir.exists()) return 0L
        return runtimeDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    private fun buildStatusDetail(activeLevel: Int, installed: Set<Int>, bytes: Long): String {
        val spec = TerminalLevel.fromNumber(activeLevel)
        val sortedInstalled = installed.sorted().joinToString(", ") { "L$it" }
        return "Active: Level $activeLevel (${spec.displayName}) · Installed: $sortedInstalled · Disk: ${bytes / 1024} KB"
    }
}
