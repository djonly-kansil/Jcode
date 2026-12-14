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
enum class TerminalLevel(
    val levelNumber: Int,
    val displayName: String,
    val tierEn: String,
    val tierId: String,
    val sizeEstimateEn: String,
    val sizeEstimateId: String,
    val estimatedStorageBytes: Long
) {
    LEVEL_1_BASIC(
        levelNumber = 1,
        displayName = "Basic Terminal",
        tierEn = "Basic",
        tierId = "Dasar",
        sizeEstimateEn = "Built-in (0 MB)",
        sizeEstimateId = "Bawaan (0 MB)",
        estimatedStorageBytes = 0L
    ),
    LEVEL_2_DEVELOPER(
        levelNumber = 2,
        displayName = "Developer Terminal",
        tierEn = "Intermediate",
        tierId = "Menengah",
        sizeEstimateEn = "25–60 MB",
        sizeEstimateId = "25–60 MB",
        estimatedStorageBytes = 42L * 1024L * 1024L
    ),
    LEVEL_3_PROGRAMMING(
        levelNumber = 3,
        displayName = "Programming Environment",
        tierEn = "Advanced",
        tierId = "Lanjutan",
        sizeEstimateEn = "150–350 MB",
        sizeEstimateId = "150–350 MB",
        estimatedStorageBytes = 240L * 1024L * 1024L
    ),
    LEVEL_4_PROFESSIONAL(
        levelNumber = 4,
        displayName = "Professional Development",
        tierEn = "Professional",
        tierId = "Profesional",
        sizeEstimateEn = "300–800 MB",
        sizeEstimateId = "300–800 MB",
        estimatedStorageBytes = 520L * 1024L * 1024L
    ),
    LEVEL_5_FULL_LINUX(
        levelNumber = 5,
        displayName = "Full Linux Environment",
        tierEn = "Most Complete",
        tierId = "Paling lengkap",
        sizeEstimateEn = "900 MB–2.5 GB",
        sizeEstimateId = "900 MB–2.5 GB",
        estimatedStorageBytes = 1400L * 1024L * 1024L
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
    val levelArchiveUrls: Map<Int, String> = emptyMap(),
    val levelStorageBytes: Map<Int, Long> = emptyMap(),
    val isInstallingLevel: Int? = null,
    val installProgress: Float = 0f,
    val installStatusMessage: String = ""
)
