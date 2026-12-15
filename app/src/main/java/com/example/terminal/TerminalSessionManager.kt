package com.example.terminal

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.ConcurrentHashMap

enum class TerminalSessionKind {
    TOP_SYSTEM,
    BOTTOM_PROJECT
}

data class ManagedTerminalSessionSnapshot(
    val kind: TerminalSessionKind,
    val sessionId: String,
    val isActive: Boolean = false,
    val isVisible: Boolean = false,
    val isMinimized: Boolean = false,
    val isRunning: Boolean = false,
    val cwdPath: String = "",
    val ptyPid: Int? = null,
    val commandCount: Int = 0
)

/**
 * Centralized coordinator for Top System Terminal and Bottom Project Terminal sessions.
 * Enforces UI mutual exclusion (never both visible at the same time) while preserving
 * independent live session state, working directory, history, and background survival
 * when minimized.
 */
class TerminalSessionManager {

    private val snapshots = ConcurrentHashMap<TerminalSessionKind, ManagedTerminalSessionSnapshot>()
    private val _stateFlow = MutableStateFlow<Map<TerminalSessionKind, ManagedTerminalSessionSnapshot>>(emptyMap())
    val stateFlow: StateFlow<Map<TerminalSessionKind, ManagedTerminalSessionSnapshot>> = _stateFlow.asStateFlow()

    fun getSnapshot(kind: TerminalSessionKind): ManagedTerminalSessionSnapshot =
        snapshots[kind] ?: ManagedTerminalSessionSnapshot(
            kind = kind,
            sessionId = kind.name.lowercase()
        )

    @Synchronized
    fun onOpenVisible(kind: TerminalSessionKind, initialCwdPath: String) {
        val other = if (kind == TerminalSessionKind.TOP_SYSTEM) {
            TerminalSessionKind.BOTTOM_PROJECT
        } else {
            TerminalSessionKind.TOP_SYSTEM
        }

        val current = getSnapshot(kind)
        val effectiveCwd = if (current.isActive && current.cwdPath.isNotBlank()) {
            current.cwdPath
        } else {
            initialCwdPath
        }
        snapshots[kind] = current.copy(
            isActive = true,
            isVisible = true,
            isMinimized = false,
            cwdPath = effectiveCwd
        )

        val otherSnap = getSnapshot(other)
        if (otherSnap.isVisible) {
            snapshots[other] = otherSnap.copy(
                isVisible = false,
                isMinimized = otherSnap.isActive
            )
        }
        publish()
    }

    @Synchronized
    fun onMinimize(kind: TerminalSessionKind) {
        val current = getSnapshot(kind)
        if (!current.isActive && !current.isVisible) return
        snapshots[kind] = current.copy(
            isActive = true,
            isVisible = false,
            isMinimized = true
        )
        publish()
    }

    @Synchronized
    fun onClose(kind: TerminalSessionKind, resetCwdPath: String = "") {
        val current = getSnapshot(kind)
        snapshots[kind] = current.copy(
            isActive = false,
            isVisible = false,
            isMinimized = false,
            isRunning = false,
            ptyPid = null,
            cwdPath = resetCwdPath
        )
        publish()
    }

    @Synchronized
    fun updateExecutionState(
        kind: TerminalSessionKind,
        isRunning: Boolean,
        cwdPath: String? = null,
        ptyPid: Int? = null,
        incrementCommands: Boolean = false
    ) {
        val current = getSnapshot(kind)
        snapshots[kind] = current.copy(
            isActive = true,
            isRunning = isRunning,
            cwdPath = cwdPath ?: current.cwdPath,
            ptyPid = ptyPid,
            commandCount = if (incrementCommands) current.commandCount + 1 else current.commandCount
        )
        publish()
    }

    private fun publish() {
        _stateFlow.update { LinkedHashMap(snapshots) }
    }
}
