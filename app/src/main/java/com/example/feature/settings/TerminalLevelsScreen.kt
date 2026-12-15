package com.example.feature.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.core.common.LocalAppStrings
import com.example.core.model.AppLanguage
import com.example.core.model.LinuxModuleState
import com.example.core.model.PkgDatabaseSnapshot
import com.example.core.model.TerminalLevelSpec
import com.example.ui.theme.JetBrainsMono
import com.example.ui.theme.LocalJCodeColors
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LinuxModuleScreen(
    state: LinuxModuleState,
    levelSpecs: List<TerminalLevelSpec>,
    pkgSnapshot: PkgDatabaseSnapshot,
    appLanguage: AppLanguage,
    onInstallLevel: (Int, String) -> Unit,
    onUpdateLevel: (Int) -> Unit,
    onRepairLevel: (Int) -> Unit,
    onActivateLevel: (Int) -> Unit,
    onUninstallLevel: (Int) -> Unit,
    onSaveArchiveUrl: (Int, String) -> Unit,
    onSetConsent: (Boolean) -> Unit,
    onClearStorage: () -> Unit,
    onPkgUpdate: (String?) -> Unit,
    onPkgUpgrade: () -> Unit,
    onPkgInstall: (String) -> Unit,
    onPkgUninstall: (String) -> Unit,
    onPkgRepair: (String?) -> Unit,
    onBack: () -> Unit
) {
    val strings = LocalAppStrings.current
    val isIndonesian = appLanguage == AppLanguage.INDONESIAN
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var selectedTabIndex by remember { mutableIntStateOf(0) }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = strings.back)
                    }
                },
                title = { Text(strings.terminalLevelsTitle) }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            TabRow(selectedTabIndex = selectedTabIndex) {
                Tab(
                    selected = selectedTabIndex == 0,
                    onClick = { selectedTabIndex = 0 },
                    text = { Text(strings.terminalLevelsTabLabel, maxLines = 1) },
                    modifier = Modifier.testTag("terminal_tab_levels")
                )
                Tab(
                    selected = selectedTabIndex == 1,
                    onClick = { selectedTabIndex = 1 },
                    text = { Text("${strings.terminalPkgTabLabel} (${pkgSnapshot.installedCount})", maxLines = 1) },
                    modifier = Modifier.testTag("terminal_tab_pkg")
                )
            }

            if (selectedTabIndex == 0) {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item {
                        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                            Column(
                                modifier = Modifier.fillMaxWidth().padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Default.Terminal, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(state.activeRuntimeName, style = MaterialTheme.typography.titleMedium)
                                }
                                Text(strings.terminalLevelsSubtitle, style = MaterialTheme.typography.bodySmall)
                                Text(
                                    "${strings.terminalRuntimeStorageLabel}: ${state.storageUsedBytes / 1024} KB · Root: No",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontFamily = JetBrainsMono,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Checkbox(checked = state.permissionGranted, onCheckedChange = onSetConsent)
                                    Text(
                                        if (isIndonesian) "Izinkan penyimpanan runtime user-space opsional"
                                        else "Allow optional user-space runtime storage",
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                                if (state.storageUsedBytes > 0L) {
                                    OutlinedButton(onClick = onClearStorage) {
                                        Icon(Icons.Default.Delete, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            if (isIndonesian) "Bersihkan Semua Penyimpanan Runtime"
                                            else "Clear All Optional Runtime Storage"
                                        )
                                    }
                                }
                            }
                        }
                    }

                    items(levelSpecs, key = { it.level.levelNumber }) { spec ->
                        val lvlNum = spec.level.levelNumber
                        val isInstalled = lvlNum in state.installedLevels || lvlNum == 1
                        val isBroken = lvlNum in state.brokenLevels
                        val isActive = state.activeTerminalLevel == lvlNum
                        val isInstallingThis = state.isInstallingLevel == lvlNum
                        val savedUrl = state.levelArchiveUrls[lvlNum].orEmpty()
                        val installedVer = state.levelVersions[lvlNum].orEmpty()

                        TerminalLevelCard(
                            spec = spec,
                            isIndonesian = isIndonesian,
                            isInstalled = isInstalled,
                            isBroken = isBroken,
                            isActive = isActive,
                            isInstalling = isInstallingThis,
                            installProgress = if (isInstallingThis) state.installProgress else 0f,
                            installStatusMsg = if (isInstallingThis) state.installStatusMessage else "",
                            installedVersion = installedVer,
                            savedArchiveUrl = savedUrl,
                            diskBytes = state.levelStorageBytes[lvlNum] ?: 0L,
                            onInstall = { url ->
                                onInstallLevel(lvlNum, url)
                                scope.launch {
                                    snackbarHostState.showSnackbar("Level $lvlNum · ${spec.level.displayName}")
                                }
                            },
                            onUpdate = {
                                onUpdateLevel(lvlNum)
                                scope.launch {
                                    snackbarHostState.showSnackbar("${strings.terminalUpdateLevelBtn} Level $lvlNum")
                                }
                            },
                            onRepair = {
                                onRepairLevel(lvlNum)
                                scope.launch {
                                    snackbarHostState.showSnackbar("${strings.terminalRepairLevelBtn} Level $lvlNum")
                                }
                            },
                            onActivate = {
                                onActivateLevel(lvlNum)
                                scope.launch {
                                    snackbarHostState.showSnackbar("${strings.terminalActiveLevelBadge}: Level $lvlNum · ${spec.level.displayName}")
                                }
                            },
                            onUninstall = { onUninstallLevel(lvlNum) },
                            onSaveArchiveUrl = { url -> onSaveArchiveUrl(lvlNum, url) }
                        )
                    }
                }
            } else {
                PkgManagerTabContent(
                    snapshot = pkgSnapshot,
                    isIndonesian = isIndonesian,
                    onPkgUpdate = { repoUrl ->
                        onPkgUpdate(repoUrl)
                        scope.launch { snackbarHostState.showSnackbar("pkg update...") }
                    },
                    onPkgUpgrade = {
                        onPkgUpgrade()
                        scope.launch { snackbarHostState.showSnackbar("pkg upgrade...") }
                    },
                    onPkgInstall = { pkgName ->
                        onPkgInstall(pkgName)
                        scope.launch { snackbarHostState.showSnackbar("pkg install $pkgName") }
                    },
                    onPkgUninstall = { pkgName ->
                        onPkgUninstall(pkgName)
                        scope.launch { snackbarHostState.showSnackbar("pkg uninstall $pkgName") }
                    },
                    onPkgRepair = { pkgName ->
                        onPkgRepair(pkgName)
                        scope.launch { snackbarHostState.showSnackbar("pkg repair ${pkgName ?: "all"}") }
                    }
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TerminalLevelCard(
    spec: TerminalLevelSpec,
    isIndonesian: Boolean,
    isInstalled: Boolean,
    isBroken: Boolean,
    isActive: Boolean,
    isInstalling: Boolean,
    installProgress: Float,
    installStatusMsg: String,
    installedVersion: String,
    savedArchiveUrl: String,
    diskBytes: Long,
    onInstall: (String) -> Unit,
    onUpdate: () -> Unit,
    onRepair: () -> Unit,
    onActivate: () -> Unit,
    onUninstall: () -> Unit,
    onSaveArchiveUrl: (String) -> Unit
) {
    val strings = LocalAppStrings.current
    val semanticColors = LocalJCodeColors.current
    val lvl = spec.level
    var showArchiveConfig by remember { mutableStateOf(false) }
    var archiveUrl by remember(savedArchiveUrl) { mutableStateOf(savedArchiveUrl) }

    val tierLabel = if (isIndonesian) lvl.tierId else lvl.tierEn
    val sizeLabel = if (isIndonesian) lvl.sizeEstimateId else lvl.sizeEstimateEn
    val summary = if (isIndonesian) spec.summaryId else spec.summaryEn
    val androidNote = if (isIndonesian) spec.androidNoteId else spec.androidNoteEn

    val statusText = when {
        isBroken -> strings.pkgBrokenBadge
        isActive -> strings.terminalActiveLevelBadge
        isInstalled -> strings.terminalInstalledLevelBadge
        else -> strings.terminalNotInstalledBadge
    }
    val statusColor = when {
        isBroken -> semanticColors.deleted
        isActive -> semanticColors.added
        isInstalled -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (isActive) {
                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.25f)
            } else {
                MaterialTheme.colorScheme.surfaceContainer
            }
        ),
        border = when {
            isBroken -> BorderStroke(1.5.dp, semanticColors.deleted)
            isActive -> BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
            else -> null
        },
        modifier = Modifier
            .fillMaxWidth()
            .testTag("terminal_level_card_${lvl.levelNumber}")
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = "Level ${lvl.levelNumber} — ${lvl.displayName}",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                    val verSuffix = if (installedVersion.isNotBlank()) " · v$installedVersion" else ""
                    Text(
                        text = "$tierLabel · ${strings.terminalStorageFootprintLabel}: $sizeLabel" +
                            (if (diskBytes > 0L) " (${diskBytes / 1024} KB)" else "") +
                            verSuffix,
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = JetBrainsMono,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Surface(
                    color = statusColor.copy(alpha = 0.16f),
                    shape = RoundedCornerShape(6.dp)
                ) {
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = statusColor,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            Text(text = summary, style = MaterialTheme.typography.bodySmall)

            Text(
                text = strings.terminalIncludedToolsLabel,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                spec.tools.forEach { tool ->
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = tool,
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = JetBrainsMono,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                        )
                    }
                }
            }

            Text(
                text = androidNote,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (lvl.levelNumber > 1) {
                TextButton(onClick = { showArchiveConfig = !showArchiveConfig }) {
                    Icon(
                        imageVector = if (showArchiveConfig) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(strings.terminalArchiveUrlOptionalLabel)
                }

                AnimatedVisibility(visible = showArchiveConfig) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(
                            value = archiveUrl,
                            onValueChange = { archiveUrl = it },
                            label = { Text(strings.terminalArchiveUrlOptionalLabel) },
                            placeholder = { Text("https://.../jcode-level-${lvl.levelNumber}.tar.gz") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedButton(onClick = { onSaveArchiveUrl(archiveUrl) }) {
                            Text(strings.save)
                        }
                    }
                }
            }

            if (isInstalling) {
                LinearProgressIndicator(
                    progress = { installProgress.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth()
                )
                if (installStatusMsg.isNotBlank()) {
                    Text(installStatusMsg, style = MaterialTheme.typography.labelSmall)
                }
            } else {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (lvl.levelNumber == 1) {
                        if (!isActive) {
                            Button(
                                onClick = onActivate,
                                modifier = Modifier.testTag("terminal_activate_btn_1")
                            ) {
                                Text(strings.terminalActivateLevelBtn)
                            }
                        } else {
                            OutlinedButton(onClick = {}, enabled = false) {
                                Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(strings.terminalBuiltInBadge)
                            }
                        }
                    } else if (!isInstalled) {
                        Button(
                            onClick = { onInstall(archiveUrl) },
                            modifier = Modifier.testTag("terminal_install_btn_${lvl.levelNumber}")
                        ) {
                            Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("${strings.terminalInstallLevelBtn} ${lvl.levelNumber}")
                        }
                    } else {
                        if (!isActive) {
                            Button(
                                onClick = onActivate,
                                modifier = Modifier.testTag("terminal_activate_btn_${lvl.levelNumber}")
                            ) {
                                Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(strings.terminalActivateLevelBtn)
                            }
                        }
                        OutlinedButton(
                            onClick = onUpdate,
                            modifier = Modifier.testTag("terminal_update_btn_${lvl.levelNumber}")
                        ) {
                            Icon(Icons.Default.SystemUpdate, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(strings.terminalUpdateLevelBtn)
                        }
                        OutlinedButton(
                            onClick = onRepair,
                            modifier = Modifier.testTag("terminal_repair_btn_${lvl.levelNumber}")
                        ) {
                            Icon(Icons.Default.Build, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(strings.terminalRepairLevelBtn)
                        }
                        OutlinedButton(
                            onClick = onUninstall,
                            modifier = Modifier.testTag("terminal_uninstall_btn_${lvl.levelNumber}")
                        ) {
                            Icon(
                                Icons.Default.Delete,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(strings.terminalUninstallLevelBtn, color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
    }
}
