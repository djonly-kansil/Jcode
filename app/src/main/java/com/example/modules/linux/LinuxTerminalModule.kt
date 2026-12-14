package com.example.modules.linux

import com.example.core.model.LinuxModuleState
import com.example.settings.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.io.File

class LinuxRuntimeManager(
    private val appFilesDir: File,
    private val settingsRepository: SettingsRepository
) {
    private val runtimeDir: File = File(appFilesDir, "jcode_linux_runtime")

    val stateFlow: Flow<LinuxModuleState> = settingsRepository.linuxModuleStateFlow.map { saved ->
        val bytes = calculateStorageBytes()
        val hasRootfs = File(runtimeDir, "bin/sh").exists()
        saved.copy(
            isInstalled = hasRootfs,
            storageUsedBytes = bytes,
            rootRequired = false,
            activeRuntimeName = if (hasRootfs) "Optional User-Space Shell" else "JCode Native Shell",
            statusDetail = if (hasRootfs) {
                "Optional user-space runtime present (${bytes / 1024} KB)."
            } else {
                "Not installed. Base APK stays lightweight; native JGit & file commands active."
            }
        )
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
                activeRuntimeName = "JCode Native Shell"
            )
        )
    }

    private fun calculateStorageBytes(): Long {
        if (!runtimeDir.exists()) return 0L
        return runtimeDir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }
}
