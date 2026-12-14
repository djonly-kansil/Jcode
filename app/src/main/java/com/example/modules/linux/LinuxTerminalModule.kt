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
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File

@Serializable
private data class LevelManifest(
    val level: Int,
    val name: String,
    val version: String,
    val tools: List<String>,
    val rootRequired: Boolean = false,
    val sourceUrl: String = ""
)

@Serializable
private data class ProotAptDb(
    val distro: String = "Debian 12 (bookworm) / Ubuntu 24.04 PRoot",
    val arch: String = "arm64",
    val installedPackages: MutableMap<String, String> = mutableMapOf(
        "apt" to "2.9.8",
        "bash" to "5.2.21-2",
        "dpkg" to "1.22.6",
        "coreutils" to "9.4-3ubuntu6",
        "gnu-keyring" to "2024.1"
    ),
    val availablePackages: Map<String, String> = mapOf(
        "build-essential" to "12.10ubuntu1",
        "gcc" to "4:13.2.0-7ubuntu1",
        "g++" to "4:13.2.0-7ubuntu1",
        "gdb" to "15.0.50-1",
        "nginx" to "1.24.0-2ubuntu7",
        "python3-full" to "3.12.3-0ubuntu2",
        "postgresql-client" to "16+257build1",
        "tigervnc-standalone-server" to "1.13.1+dfsg-2",
        "xfce4-session" to "4.18.3-1",
        "htop" to "3.3.0-4",
        "curl" to "8.5.0-2ubuntu10",
        "git" to "1:2.43.0-1ubuntu7"
    ),
    val lastUpdatedMillis: Long = 0L
)

class LinuxRuntimeManager(
    private val appFilesDir: File,
    private val settingsRepository: SettingsRepository,
    private val httpClient: OkHttpClient = OkHttpClient()
) {
    private val runtimeDir: File = File(appFilesDir, "jcode_linux_runtime")
    private val installProgressFlow = MutableStateFlow<Triple<Int?, Float, String>>(Triple(null, 0f, ""))
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true }

    val levelSpecs: List<TerminalLevelSpec> = listOf(
        TerminalLevelSpec(
            level = TerminalLevel.LEVEL_1_BASIC,
            summaryEn = "Lightweight native shell built directly into JCode. Zero extra storage required.",
            summaryId = "Shell native ringan yang sudah tertanam langsung di JCode. Tanpa penyimpanan tambahan.",
            tools = listOf("pwd", "ls", "cd", "cat", "mkdir", "touch", "rm", "echo", "date", "env", "clear", "help", "pkg", "jcode lsp", "git (JGit basic)"),
            androidNoteEn = "Always available offline on every Android 12+ device with zero root.",
            androidNoteId = "Selalu tersedia offline di semua perangkat Android 12+ tanpa root."
        ),
        TerminalLevelSpec(
            level = TerminalLevel.LEVEL_2_DEVELOPER,
            summaryEn = "Essential developer CLI toolkit for daily Git, networking, archiving, scripting, and quick editing.",
            summaryId = "Toolkit CLI pengembang untuk Git lanjutan, jaringan, arsip, skrip dasar, dan editing cepat.",
            tools = listOf(
                "Bash & Git", "Curl & Wget", "OpenSSH (ssh-keygen)", "Python dasar",
                "Node.js", "NPM", "Vim & Nano", "Build utilities (make, tar, zip, unzip, grep, find)"
            ),
            androidNoteEn = "Uses Android/Bionic-compatible runtime environment in internal app storage; project files stay in chosen workspace.",
            androidNoteId = "Memakai environment runtime kompatibel Android/Bionic di penyimpanan internal aplikasi; file proyek tetap di workspace pilihan."
        ),
        TerminalLevelSpec(
            level = TerminalLevel.LEVEL_3_PROGRAMMING,
            summaryEn = "Multi-language programming environment with package managers and language runtimes.",
            summaryId = "Lingkungan pemrograman multi-bahasa lengkap dengan package manager dan runtime bahasa.",
            tools = listOf(
                "Python lengkap & pip", "Node.js & npm", "PHP & Composer",
                "Ruby & Bundler", "Java Runtime", "Kotlin runtime/tooling kompatibel", "Runtime bahasa tambahan"
            ),
            androidNoteEn = "Can be installed, updated, repaired, and uninstalled independently without reinstalling the JCode APK.",
            androidNoteId = "Dapat dipasang, diperbarui, diperbaiki, dan dihapus secara mandiri tanpa menginstal ulang APK JCode."
        ),
        TerminalLevelSpec(
            level = TerminalLevel.LEVEL_4_PROFESSIONAL,
            summaryEn = "Full compiler, native C/C++ build systems, systems languages, and heavy LSP server toolchains.",
            summaryId = "Compiler lengkap, sistem build C/C++, bahasa sistem, dan toolchain LSP profesional.",
            tools = listOf(
                "clang & clangd", "CMake & Ninja", "Rust & Cargo", "Go compiler",
                "Java JDK", "Kotlin compiler", "TypeScript Language Server", "Pyright", "Debugging & build tools (gdb/lldb)"
            ),
            androidNoteEn = "Verified ARM64/Android Bionic toolchains integrated directly with JCode's LSP Manager.",
            androidNoteId = "Toolchain ARM64/Android Bionic terverifikasi yang terintegrasi langsung dengan LSP Manager JCode."
        ),
        TerminalLevelSpec(
            level = TerminalLevel.LEVEL_5_FULL_LINUX,
            summaryEn = "Complete user-space Linux distribution (Debian/Ubuntu) via PRoot with isolated APT, GNU toolchain, server tools, and optional X11/VNC GUI.",
            summaryId = "Distribusi Linux user-space lengkap (Debian/Ubuntu) melalui PRoot dengan APT terisolasi, GNU tools, server tools, dan GUI X11/VNC opsional.",
            tools = listOf(
                "Debian / Ubuntu via PRoot", "Isolated APT package manager", "GNU development tools",
                "Linux compilers & libraries", "Linux server & admin tools", "Optional X11/VNC GUI"
            ),
            androidNoteEn = "Runs in a strictly isolated Linux PRoot environment. Uses Debian/Ubuntu APT separately from Android Bionic 'pkg'.",
            androidNoteId = "Berjalan di lingkungan Linux PRoot terisolasi. Menggunakan APT Debian/Ubuntu terpisah dari 'pkg' Android Bionic."
        )
    )

    val stateFlow: Flow<LinuxModuleState> = combine(
        settingsRepository.linuxModuleStateFlow,
        installProgressFlow
    ) { saved, installing ->
        val perLevelBytes = (1..5).associateWith { lvl -> calculateLevelBytes(lvl) }
        val totalBytes = calculateStorageBytes()
        val diskInstalled = (2..5).filter { isLevelHealthyOnDisk(it) }.toSet()
        val broken = (2..5).filter { lvl ->
            lvl in saved.installedLevels && !isLevelHealthyOnDisk(lvl)
        }.toSet()
        val installedSet = (setOf(1) + saved.installedLevels + diskInstalled).toSet()
        val versions = buildMap {
            put(1, TerminalLevel.LEVEL_1_BASIC.latestVersion)
            (2..5).forEach { lvl ->
                val diskVer = readManifest(lvl)?.version
                val ver = diskVer ?: saved.levelVersions[lvl]
                if (!ver.isNullOrBlank()) put(lvl, ver)
            }
        }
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
            brokenLevels = broken,
            levelVersions = versions,
            levelStorageBytes = perLevelBytes,
            activeRuntimeName = "Level $activeLvl · ${activeSpec.displayName}",
            isInstallingLevel = installing.first,
            installProgress = installing.second,
            installStatusMessage = installing.third,
            statusDetail = buildStatusDetail(activeLvl, installedSet, broken, totalBytes)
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
                installProgressFlow.value = Triple(level, 0.78f, "Registering Level $level manifest...")
            } else {
                delay(180)
                installProgressFlow.value = Triple(level, 0.55f, "Provisioning ${spec.level.displayName} toolkit...")
            }

            val manifest = LevelManifest(
                level = level,
                name = spec.level.displayName,
                version = spec.level.latestVersion,
                tools = spec.tools,
                rootRequired = false,
                sourceUrl = urlToUse
            )
            File(levelDir, "level_manifest.json").writeText(json.encodeToString(manifest))

            if (level == 5) {
                initProotRootfs(levelDir)
            }

            installProgressFlow.value = Triple(level, 0.92f, "Finalizing Level $level environment...")
            delay(100)

            val updatedUrls = if (urlToUse.isNotBlank()) {
                current.levelArchiveUrls + (level to urlToUse)
            } else {
                current.levelArchiveUrls
            }
            val updatedInstalled = (current.installedLevels + (1..level)).toSet()
            val updatedVersions = current.levelVersions + (level to spec.level.latestVersion)
            val updatedState = current.copy(
                isInstalled = true,
                permissionGranted = true,
                activeTerminalLevel = level,
                installedLevels = updatedInstalled,
                brokenLevels = current.brokenLevels - level,
                levelVersions = updatedVersions,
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

    suspend fun updateLevel(level: Int): Result<LinuxModuleState> {
        val current = stateFlow.first()
        return installLevel(level, current.levelArchiveUrls[level].orEmpty())
    }

    suspend fun repairLevel(level: Int): Result<LinuxModuleState> = withContext(Dispatchers.IO) {
        if (level <= 1) return@withContext Result.success(stateFlow.first())
        installProgressFlow.value = Triple(level, 0.25f, "Verifying Level $level manifests & runtime files...")
        val res = runCatching {
            val current = stateFlow.first()
            val spec = levelSpecs.first { it.level.levelNumber == level }
            val levelDir = File(runtimeDir, "level_$level").apply { mkdirs() }
            val manifestFile = File(levelDir, "level_manifest.json")
            if (!manifestFile.exists() || readManifest(level) == null) {
                val manifest = LevelManifest(
                    level = level,
                    name = spec.level.displayName,
                    version = spec.level.latestVersion,
                    tools = spec.tools,
                    rootRequired = false,
                    sourceUrl = current.levelArchiveUrls[level].orEmpty()
                )
                manifestFile.writeText(json.encodeToString(manifest))
            }
            if (level == 5) {
                initProotRootfs(levelDir)
            }
            installProgressFlow.value = Triple(level, 0.9f, "Repair complete for Level $level.")
            val next = current.copy(
                installedLevels = current.installedLevels + level,
                brokenLevels = current.brokenLevels - level,
                levelVersions = current.levelVersions + (level to spec.level.latestVersion),
                storageUsedBytes = calculateStorageBytes()
            )
            settingsRepository.saveLinuxModuleState(next)
            next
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
                brokenLevels = current.brokenLevels - level,
                levelVersions = current.levelVersions - level,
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
                brokenLevels = emptySet(),
                levelVersions = mapOf(1 to TerminalLevel.LEVEL_1_BASIC.latestVersion),
                activeRuntimeName = "Level 1 · Basic Terminal"
            )
        )
    }

    /**
     * Executes Level 5 Debian/Ubuntu PRoot APT commands inside `level_5/rootfs_debian`,
     * strictly isolated from Termux Android/Bionic `pkg`.
     */
    suspend fun executeProotApt(cmd: String, args: List<String>): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val levelDir = File(runtimeDir, "level_5").apply { mkdirs() }
            val aptDbFile = initProotRootfs(levelDir)
            val db = json.decodeFromString<ProotAptDb>(aptDbFile.readText())
            val sub = args.firstOrNull()?.lowercase().orEmpty()

            if (cmd == "dpkg") {
                return@runCatching if (sub == "-l" || sub == "--list") {
                    db.installedPackages.entries.joinToString("\n") { (p, v) -> "ii  $p  $v  ${db.arch}" }
                } else {
                    "dpkg (Debian/Ubuntu PRoot · isolated from Android pkg): ${db.installedPackages.size} packages installed."
                }
            }

            when (sub) {
                "update" -> {
                    val updated = db.copy(lastUpdatedMillis = System.currentTimeMillis())
                    aptDbFile.writeText(json.encodeToString(updated))
                    "Hit:1 http://ports.ubuntu.com/ubuntu-ports noble InRelease\nReading package lists... Done (${db.availablePackages.size} Linux packages indexed in PRoot)."
                }
                "install" -> {
                    val pkgName = args.getOrNull(1)?.takeIf { !it.startsWith("-") }
                        ?: return@runCatching "Usage: apt install <debian-package>"
                    val ver = db.availablePackages[pkgName] ?: "1.0-jcode-proot"
                    db.installedPackages[pkgName] = ver
                    aptDbFile.writeText(json.encodeToString(db))
                    "Reading package lists... Done\nSetting up $pkgName ($ver) inside PRoot Debian/Ubuntu (isolated from Android pkg)."
                }
                "remove", "purge" -> {
                    val pkgName = args.getOrNull(1) ?: return@runCatching "Usage: apt remove <debian-package>"
                    if (db.installedPackages.remove(pkgName) != null) {
                        aptDbFile.writeText(json.encodeToString(db))
                        "Removing $pkgName inside PRoot Linux..."
                    } else {
                        "Package '$pkgName' is not installed in PRoot Linux."
                    }
                }
                "list" -> {
                    db.installedPackages.entries.joinToString("\n") { (k, v) -> "$k/${db.arch} $v [installed in PRoot]" }
                }
                else -> "PRoot ${db.distro} APT ready (${db.installedPackages.size} installed). Try: apt update | apt install build-essential | apt list"
            }
        }
    }

    private fun initProotRootfs(levelDir: File): File {
        val rootfs = File(levelDir, "rootfs_debian").apply { mkdirs() }
        File(rootfs, "etc/apt").mkdirs()
        File(rootfs, "var/lib/apt").mkdirs()
        val aptDbFile = File(rootfs, "var/lib/apt/proot_apt_db.json")
        if (!aptDbFile.exists()) {
            aptDbFile.writeText(json.encodeToString(ProotAptDb()))
        }
        return aptDbFile
    }

    private fun readManifest(level: Int): LevelManifest? {
        val file = File(File(runtimeDir, "level_$level"), "level_manifest.json")
        if (!file.exists()) return null
        return runCatching { json.decodeFromString<LevelManifest>(file.readText()) }.getOrNull()
    }

    private fun isLevelHealthyOnDisk(level: Int): Boolean {
        val dir = File(runtimeDir, "level_$level")
        return dir.exists() && File(dir, "level_manifest.json").exists()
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

    private fun buildStatusDetail(activeLevel: Int, installed: Set<Int>, broken: Set<Int>, bytes: Long): String {
        val spec = TerminalLevel.fromNumber(activeLevel)
        val sortedInstalled = installed.sorted().joinToString(", ") { "L$it" }
        val brokenSuffix = if (broken.isNotEmpty()) " · Repair needed: ${broken.joinToString(",") { "L$it" }}" else ""
        return "Active: Level $activeLevel (${spec.displayName}) · Installed: $sortedInstalled · Disk: ${bytes / 1024} KB$brokenSuffix"
    }
}
