package com.example.core.model

import kotlinx.serialization.Serializable

enum class TerminalLineKind {
    COMMAND,
    STDOUT,
    STDERR,
    INFO
}

data class TerminalEntry(
    val id: String,
    val text: String,
    val kind: TerminalLineKind,
    val timestampMillis: Long = System.currentTimeMillis()
)

data class PreviewConsoleEntry(
    val id: String,
    val level: String,
    val message: String,
    val source: String
)

@Serializable
enum class LspInstallStatus {
    NOT_INSTALLED,
    INSTALLING,
    AVAILABLE_FOR_CONFIG,
    INSTALLED,
    UPDATE_AVAILABLE
}

@Serializable
enum class LspRuntimeState(val label: String) {
    NOT_INSTALLED("Not Installed"),
    INSTALLED("Installed"),
    ENABLED("Enabled"),
    STARTING("Starting"),
    RUNNING("Running"),
    READY("Ready"),
    ERROR("Error"),
    STOPPED("Stopped")
}

@Serializable
enum class LspCompatibilityStatus {
    FULLY_COMPATIBLE,
    RUNTIME_BRIDGED,
    EXPERIMENTAL_TOOLCHAIN
}

@Serializable
data class LspServerConfig(
    val languageId: String,
    val languageName: String = "",
    val displayName: String,
    val serverCommand: String,
    val isEnabled: Boolean = false,
    val installStatus: LspInstallStatus = LspInstallStatus.NOT_INSTALLED,
    val downloadSizeMb: Double = 4.5,
    val installedSizeMb: Double = 14.0,
    val requiredRuntime: String = "Built-in JCode Engine",
    val requiredTerminalLevel: Int = 1,
    val compatibilityStatus: LspCompatibilityStatus = LspCompatibilityStatus.FULLY_COMPATIBLE,
    val compatibilityNoteEn: String = "",
    val compatibilityNoteId: String = "",
    val installedVersion: String = "",
    val latestVersion: String = "1.2.0",
    val customPackageUrl: String = "",
    val notes: String = "",
    val blockerReasonEn: String = "",
    val blockerReasonId: String = "",
    val setupStepsEn: String = "",
    val setupStepsId: String = ""
)

data class LspSessionStatus(
    val languageId: String,
    val serverName: String,
    val workspaceId: String = "",
    val runtimeState: LspRuntimeState = LspRuntimeState.NOT_INSTALLED,
    val processId: Int? = null,
    val handshakeVerified: Boolean = false,
    val serverCapabilitiesSummary: String = "",
    val lastError: String = "",
    val startedAtMillis: Long = 0L,
    val lastHandshakeMillis: Long = 0L
)

data class LspLogEntry(
    val timestampMillis: Long = System.currentTimeMillis(),
    val languageId: String,
    val level: String,
    val message: String
)

data class LspDiagnostic(
    val filePath: String,
    val fromOffset: Int,
    val toOffset: Int,
    val severity: String,
    val message: String,
    val line: Int = 1,
    val column: Int = 1,
    val source: String = "LSP"
)

@Serializable
enum class PkgInstallStatus {
    NOT_INSTALLED,
    INSTALLED,
    UPDATE_AVAILABLE,
    BROKEN
}

@Serializable
data class PkgPackageMetadata(
    val name: String,
    val version: String,
    val architecture: String = "aarch64",
    val minAndroidApi: Int = 24,
    val downloadSizeBytes: Long = 0L,
    val installedSizeBytes: Long = 0L,
    val dependencies: List<String> = emptyList(),
    val conflicts: List<String> = emptyList(),
    val provides: List<String> = emptyList(),
    val section: String = "devel",
    val description: String = "",
    val filename: String = "",
    val sha256: String = "",
    val repoUrl: String = "",
    val installedVersion: String = "",
    val status: PkgInstallStatus = PkgInstallStatus.NOT_INSTALLED
)

@Serializable
data class PkgRepositoryConfig(
    val name: String,
    val url: String,
    val distribution: String = "stable",
    val component: String = "main",
    val enabled: Boolean = true,
    val lastUpdatedMillis: Long = 0L,
    val lastError: String = ""
)

@Serializable
data class InstalledPkgRecord(
    val name: String,
    val version: String,
    val architecture: String,
    val dependencies: List<String> = emptyList(),
    val installedSizeBytes: Long = 0L,
    val installedAtMillis: Long = System.currentTimeMillis(),
    val isExplicit: Boolean = true,
    val status: PkgInstallStatus = PkgInstallStatus.INSTALLED
)

data class PkgDatabaseSnapshot(
    val repositories: List<PkgRepositoryConfig> = emptyList(),
    val packages: List<PkgPackageMetadata> = emptyList(),
    val installedCount: Int = 0,
    val brokenCount: Int = 0,
    val upgradeableCount: Int = 0,
    val totalInstalledBytes: Long = 0L,
    val lastSyncMillis: Long = 0L,
    val lastSyncMessage: String = "",
    val deviceArch: String = "aarch64",
    val androidApi: Int = 31
)

@Serializable
enum class TerminalLevel(
    val levelNumber: Int,
    val displayName: String,
    val tierEn: String,
    val tierId: String,
    val sizeEstimateEn: String,
    val sizeEstimateId: String,
    val estimatedStorageBytes: Long,
    val latestVersion: String = "2.1.0"
) {
    LEVEL_1_BASIC(
        levelNumber = 1,
        displayName = "Basic Terminal",
        tierEn = "Basic",
        tierId = "Dasar",
        sizeEstimateEn = "Built-in (0 MB)",
        sizeEstimateId = "Bawaan (0 MB)",
        estimatedStorageBytes = 0L,
        latestVersion = "2.1.0"
    ),
    LEVEL_2_DEVELOPER(
        levelNumber = 2,
        displayName = "Developer Terminal",
        tierEn = "Intermediate",
        tierId = "Menengah",
        sizeEstimateEn = "25–60 MB",
        sizeEstimateId = "25–60 MB",
        estimatedStorageBytes = 42L * 1024L * 1024L,
        latestVersion = "2.1.0"
    ),
    LEVEL_3_PROGRAMMING(
        levelNumber = 3,
        displayName = "Programming Environment",
        tierEn = "Advanced",
        tierId = "Lanjutan",
        sizeEstimateEn = "150–350 MB",
        sizeEstimateId = "150–350 MB",
        estimatedStorageBytes = 240L * 1024L * 1024L,
        latestVersion = "2.1.0"
    ),
    LEVEL_4_PROFESSIONAL(
        levelNumber = 4,
        displayName = "Professional Development",
        tierEn = "Professional",
        tierId = "Profesional",
        sizeEstimateEn = "300–800 MB",
        sizeEstimateId = "300–800 MB",
        estimatedStorageBytes = 520L * 1024L * 1024L,
        latestVersion = "2.1.0"
    ),
    LEVEL_5_FULL_LINUX(
        levelNumber = 5,
        displayName = "Full Linux Environment",
        tierEn = "Most Complete",
        tierId = "Paling lengkap",
        sizeEstimateEn = "900 MB–2.5 GB",
        sizeEstimateId = "900 MB–2.5 GB",
        estimatedStorageBytes = 1400L * 1024L * 1024L,
        latestVersion = "2.1.0"
    );

    companion object {
        fun fromNumber(level: Int): TerminalLevel =
            entries.firstOrNull { it.levelNumber == level } ?: LEVEL_1_BASIC
    }
}

data class TerminalLevelSpec(
    val level: TerminalLevel,
    val summaryEn: String,
    val summaryId: String,
    val tools: List<String>,
    val androidNoteEn: String,
    val androidNoteId: String
)

@Serializable
data class LinuxModuleState(
    val isInstalled: Boolean = false,
    val activeRuntimeName: String = "Level 1 · Basic Terminal",
    val storageUsedBytes: Long = 0L,
    val rootRequired: Boolean = false,
    val permissionGranted: Boolean = false,
    val statusDetail: String = "Level 1 Basic Terminal active. Upgrade to Levels 2–5 in Terminal Level Manager.",
    val activeTerminalLevel: Int = 1,
    val installedLevels: Set<Int> = setOf(1),
    val brokenLevels: Set<Int> = emptySet(),
    val levelVersions: Map<Int, String> = mapOf(1 to "2.1.0"),
    val levelArchiveUrls: Map<Int, String> = emptyMap(),
    val levelStorageBytes: Map<Int, Long> = emptyMap(),
    val isInstallingLevel: Int? = null,
    val installProgress: Float = 0f,
    val installStatusMessage: String = ""
)
