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
    AVAILABLE_FOR_CONFIG,
    INSTALLED
}

@Serializable
data class LspServerConfig(
    val languageId: String,
    val displayName: String,
    val serverCommand: String,
    val isEnabled: Boolean = false,
    val installStatus: LspInstallStatus = LspInstallStatus.NOT_INSTALLED,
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
    val message: String
)

@Serializable
data class LinuxModuleState(
    val isInstalled: Boolean = false,
    val activeRuntimeName: String = "JCode Native Shell",
    val storageUsedBytes: Long = 0L,
    val rootRequired: Boolean = false,
    val permissionGranted: Boolean = false,
    val statusDetail: String = "Optional Linux runtime not installed. Using lightweight native command engine."
)
