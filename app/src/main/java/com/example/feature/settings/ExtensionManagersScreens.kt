package com.example.feature.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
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
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.common.LocalAppStrings
import com.example.core.model.AppLanguage
import com.example.core.model.LspCompatibilityStatus
import com.example.core.model.LspInstallStatus
import com.example.core.model.LspLogEntry
import com.example.core.model.LspRuntimeState
import com.example.core.model.LspServerConfig
import com.example.core.model.LspSessionStatus
import com.example.ui.theme.JetBrainsMono
import com.example.ui.theme.LocalJCodeColors
import kotlinx.coroutines.launch

private enum class LspFilterTab {
    ALL,
    INSTALLED,
    ACTIVE
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LspManagerScreen(
    configs: List<LspServerConfig>,
    installingProgress: Map<String, Float>,
    sessionStatuses: Map<String, LspSessionStatus>,
    lspLogs: List<LspLogEntry>,
    activeWorkspaceId: String,
    appLanguage: AppLanguage,
    storageUsedBytes: Long,
    getServerDirPath: (String) -> String,
    onRescan: () -> Int,
    onInstallServer: (String, String) -> Unit,
    onUpdateServer: (String) -> Unit,
    onUninstallServer: (String) -> Unit,
    onToggleServer: (String, Boolean) -> Unit,
    onRestartServer: (String) -> Unit,
    onRepairServer: (String) -> Unit,
    onUpdateCommand: (String, String) -> Unit,
    onUpdateCustomUrl: (String, String) -> Unit,
    onBack: () -> Unit
) {
    val strings = LocalAppStrings.current
    val isIndonesian = appLanguage == AppLanguage.INDONESIAN
    var editingServer by remember { mutableStateOf<LspServerConfig?>(null) }
    var showProcessesDialog by remember { mutableStateOf(false) }
    var showLogsDialog by remember { mutableStateOf(false) }
    var searchQuery by remember { mutableStateOf("") }
    var selectedFilter by remember { mutableStateOf(LspFilterTab.ALL) }
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    val installedCount = configs.count {
        it.installStatus == LspInstallStatus.INSTALLED || it.installStatus == LspInstallStatus.UPDATE_AVAILABLE
    }
    val enabledCount = configs.count {
        it.isEnabled && (it.installStatus == LspInstallStatus.INSTALLED || it.installStatus == LspInstallStatus.UPDATE_AVAILABLE)
    }
    val runningProcesses = sessionStatuses.values.filter {
        it.runtimeState == LspRuntimeState.STARTING ||
            it.runtimeState == LspRuntimeState.RUNNING ||
            it.runtimeState == LspRuntimeState.READY
    }

    val filteredConfigs = remember(configs, searchQuery, selectedFilter) {
        val needle = searchQuery.trim().lowercase()
        configs.filter { cfg ->
            val matchesFilter = when (selectedFilter) {
                LspFilterTab.ALL -> true
                LspFilterTab.INSTALLED ->
                    cfg.installStatus == LspInstallStatus.INSTALLED ||
                        cfg.installStatus == LspInstallStatus.UPDATE_AVAILABLE
                LspFilterTab.ACTIVE ->
                    cfg.isEnabled && (
                        cfg.installStatus == LspInstallStatus.INSTALLED ||
                            cfg.installStatus == LspInstallStatus.UPDATE_AVAILABLE
                        )
            }
            val matchesQuery = needle.isBlank() ||
                cfg.languageName.lowercase().contains(needle) ||
                cfg.displayName.lowercase().contains(needle) ||
                cfg.languageId.lowercase().contains(needle)
            matchesFilter && matchesQuery
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = strings.back)
                    }
                },
                title = { Text(strings.lspTitle) },
                actions = {
                    IconButton(
                        onClick = { showProcessesDialog = true },
                        modifier = Modifier.testTag("lsp_processes_btn")
                    ) {
                        Icon(Icons.Default.Memory, contentDescription = strings.lspProcessesBtn)
                    }
                    IconButton(
                        onClick = { showLogsDialog = true },
                        modifier = Modifier.testTag("lsp_logs_btn")
                    ) {
                        Icon(Icons.Default.Description, contentDescription = strings.lspLogsBtn)
                    }
                    IconButton(
                        onClick = {
                            onRescan()
                            scope.launch { snackbarHostState.showSnackbar(strings.lspRescanDone) }
                        },
                        modifier = Modifier.testTag("lsp_rescan_btn")
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = strings.lspRescanBtn)
                    }
                }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(strings.lspMarketplaceSubtitle, style = MaterialTheme.typography.bodySmall)
                        Row(
                            modifier = Modifier.horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            MarketplaceSummaryChip("$installedCount ${strings.lspInstalledCountBadge}")
                            MarketplaceSummaryChip("$enabledCount ${strings.lspEnabledCountBadge}")
                            MarketplaceSummaryChip("${runningProcesses.size} ${strings.lspProcessesBtn}")
                            MarketplaceSummaryChip("${storageUsedBytes / 1024} KB")
                        }
                    }
                }
            }

            item {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    placeholder = { Text(strings.lspSearchPlaceholder) },
                    leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                    trailingIcon = {
                        if (searchQuery.isNotEmpty()) {
                            IconButton(onClick = { searchQuery = "" }) {
                                Icon(Icons.Default.Close, contentDescription = strings.close)
                            }
                        }
                    },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("lsp_search_input")
                )
            }

            item {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = selectedFilter == LspFilterTab.ALL,
                        onClick = { selectedFilter = LspFilterTab.ALL },
                        label = { Text("${strings.lspFilterAll} (${configs.size})") }
                    )
                    FilterChip(
                        selected = selectedFilter == LspFilterTab.INSTALLED,
                        onClick = { selectedFilter = LspFilterTab.INSTALLED },
                        label = { Text("${strings.lspFilterInstalled} ($installedCount)") }
                    )
                    FilterChip(
                        selected = selectedFilter == LspFilterTab.ACTIVE,
                        onClick = { selectedFilter = LspFilterTab.ACTIVE },
                        label = { Text("${strings.lspFilterActive} ($enabledCount)") }
                    )
                }
            }

            if (filteredConfigs.isEmpty()) {
                item {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            strings.lspNoPackagesMatch,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }
            } else {
                items(filteredConfigs, key = { it.languageId }) { cfg ->
                    val session = sessionStatuses["$activeWorkspaceId::${cfg.languageId}"]
                        ?: sessionStatuses.values.firstOrNull { it.languageId == cfg.languageId }
                    LspMarketplacePackageCard(
                        cfg = cfg,
                        session = session,
                        installProgress = installingProgress[cfg.languageId],
                        isIndonesian = isIndonesian,
                        onInstall = {
                            onInstallServer(cfg.languageId, cfg.customPackageUrl)
                            scope.launch {
                                snackbarHostState.showSnackbar("${strings.lspInstallBtn}: ${cfg.displayName}")
                            }
                        },
                        onUpdate = {
                            onUpdateServer(cfg.languageId)
                            scope.launch {
                                snackbarHostState.showSnackbar("${strings.lspUpdateBtn}: ${cfg.displayName}")
                            }
                        },
                        onUninstall = {
                            onUninstallServer(cfg.languageId)
                            scope.launch {
                                snackbarHostState.showSnackbar("${strings.lspUninstallBtn}: ${cfg.displayName}")
                            }
                        },
                        onEnable = { onToggleServer(cfg.languageId, true) },
                        onDisable = { onToggleServer(cfg.languageId, false) },
                        onRestart = {
                            onRestartServer(cfg.languageId)
                            scope.launch {
                                snackbarHostState.showSnackbar("${strings.lspRestartBtn}: ${cfg.displayName}")
                            }
                        },
                        onRepair = {
                            onRepairServer(cfg.languageId)
                            scope.launch {
                                snackbarHostState.showSnackbar("${strings.lspRepairBtn}: ${cfg.displayName}")
                            }
                        },
                        onConfigure = { editingServer = cfg }
                    )
                }
            }
        }
    }

    if (showProcessesDialog) {
        AlertDialog(
            onDismissRequest = { showProcessesDialog = false },
            title = { Text("${strings.lspProcessesBtn} (${runningProcesses.size})") },
            text = {
                Column(
                    modifier = Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (runningProcesses.isEmpty()) {
                        Text(
                            if (isIndonesian) "Belum ada proses LSP aktif di memori." else "No active LSP processes running.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    } else {
                        runningProcesses.forEach { proc ->
                            Surface(
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                    Text(
                                        "${proc.serverName} (${proc.languageId}) · ${proc.runtimeState.label}",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        "PID=${proc.processId ?: "-"} · Handshake=${proc.handshakeVerified} · ${proc.serverCapabilitiesSummary}",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = JetBrainsMono
                                    )
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showProcessesDialog = false }) { Text(strings.close) } }
        )
    }

    if (showLogsDialog) {
        AlertDialog(
            onDismissRequest = { showLogsDialog = false },
            title = { Text(strings.lspLogsTitle) },
            text = {
                Column(
                    modifier = Modifier.heightIn(max = 340.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (lspLogs.isEmpty()) {
                        Text(strings.lspNoLogsMsg, style = MaterialTheme.typography.bodySmall)
                    } else {
                        lspLogs.takeLast(30).asReversed().forEach { log ->
                            Text(
                                "[${log.level}] (${log.languageId}) ${log.message}",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = JetBrainsMono,
                                color = if (log.level == "ERROR") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showLogsDialog = false }) { Text(strings.close) } }
        )
    }

    editingServer?.let { server ->
        var cmd by remember(server) { mutableStateOf(server.serverCommand) }
        var customUrl by remember(server) { mutableStateOf(server.customPackageUrl) }
        AlertDialog(
            onDismissRequest = { editingServer = null },
            title = { Text("${strings.lspConfigureBtn}: ${server.languageName.ifBlank { server.languageId }}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = cmd,
                        onValueChange = { cmd = it },
                        label = { Text(strings.lspLaunchCommandLabel) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = customUrl,
                        onValueChange = { customUrl = it },
                        label = { Text(strings.lspCustomPackageUrlLabel) },
                        placeholder = { Text("https://.../lsp-package.tar.gz") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        "${strings.lspStoragePathLabel}: ${getServerDirPath(server.languageId)}",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = JetBrainsMono,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    onUpdateCommand(server.languageId, cmd)
                    onUpdateCustomUrl(server.languageId, customUrl)
                    editingServer = null
                }) { Text(strings.save) }
            },
            dismissButton = { TextButton(onClick = { editingServer = null }) { Text(strings.cancel) } }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LspMarketplacePackageCard(
    cfg: LspServerConfig,
    session: LspSessionStatus?,
    installProgress: Float?,
    isIndonesian: Boolean,
    onInstall: () -> Unit,
    onUpdate: () -> Unit,
    onUninstall: () -> Unit,
    onEnable: () -> Unit,
    onDisable: () -> Unit,
    onRestart: () -> Unit,
    onRepair: () -> Unit,
    onConfigure: () -> Unit
) {
    val strings = LocalAppStrings.current
    val semanticColors = LocalJCodeColors.current
    val isInstalled = cfg.installStatus == LspInstallStatus.INSTALLED ||
        cfg.installStatus == LspInstallStatus.UPDATE_AVAILABLE
    val isInstalling = cfg.installStatus == LspInstallStatus.INSTALLING || installProgress != null

    val effectiveState = when {
        !isInstalled -> LspRuntimeState.NOT_INSTALLED
        session != null -> session.runtimeState
        cfg.isEnabled -> LspRuntimeState.ENABLED
        else -> LspRuntimeState.STOPPED
    }
    val stateColor = when (effectiveState) {
        LspRuntimeState.READY -> semanticColors.added
        LspRuntimeState.RUNNING, LspRuntimeState.STARTING, LspRuntimeState.ENABLED -> MaterialTheme.colorScheme.primary
        LspRuntimeState.ERROR -> semanticColors.deleted
        LspRuntimeState.INSTALLED -> MaterialTheme.colorScheme.secondary
        LspRuntimeState.STOPPED, LspRuntimeState.NOT_INSTALLED -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    val compatLabel = when (cfg.compatibilityStatus) {
        LspCompatibilityStatus.FULLY_COMPATIBLE -> strings.lspCompatFull
        LspCompatibilityStatus.RUNTIME_BRIDGED -> strings.lspCompatBridged
        LspCompatibilityStatus.EXPERIMENTAL_TOOLCHAIN -> strings.lspCompatExperimental
    }
    val compatColor = when (cfg.compatibilityStatus) {
        LspCompatibilityStatus.FULLY_COMPATIBLE -> semanticColors.added
        LspCompatibilityStatus.RUNTIME_BRIDGED -> MaterialTheme.colorScheme.primary
        LspCompatibilityStatus.EXPERIMENTAL_TOOLCHAIN -> semanticColors.modified
    }
    val compatNote = if (isIndonesian) cfg.compatibilityNoteId else cfg.compatibilityNoteEn

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = if (effectiveState == LspRuntimeState.READY || (isInstalled && cfg.isEnabled)) {
            BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.55f))
        } else {
            null
        },
        modifier = Modifier
            .fillMaxWidth()
            .testTag("lsp_card_${cfg.languageId}")
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Icon(Icons.Default.Code, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(modifier = Modifier.width(8.dp))
                    Column {
                        Text(
                            text = cfg.languageName.ifBlank { cfg.languageId.uppercase() },
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "${strings.lspServerNameLabel}: ${cfg.displayName}",
                            style = MaterialTheme.typography.labelMedium,
                            fontFamily = JetBrainsMono,
                            color = MaterialTheme.colorScheme.primary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        color = stateColor.copy(alpha = 0.16f),
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text(
                            text = effectiveState.label,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            color = stateColor,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                        )
                    }
                    IconButton(onClick = onConfigure) {
                        Icon(Icons.Default.Settings, contentDescription = strings.lspConfigureBtn)
                    }
                }
            }

            Surface(
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    MetadataRow(strings.lspLanguageNameLabel, cfg.languageName.ifBlank { cfg.languageId })
                    MetadataRow(strings.lspServerNameLabel, "${cfg.displayName} (v${cfg.latestVersion})")
                    MetadataRow(
                        strings.lspRuntimeStatusLabel,
                        buildString {
                            append(effectiveState.label)
                            session?.processId?.let { append(" · pid=$it") }
                            if (session?.handshakeVerified == true) append(" · JSON-RPC OK")
                        }
                    )
                    MetadataRow(strings.lspDownloadSizeLabel, "${cfg.downloadSizeMb} MB")
                    MetadataRow(strings.lspInstalledSizeLabel, "${cfg.installedSizeMb} MB")
                    MetadataRow(strings.lspRequiredRuntimeLabel, cfg.requiredRuntime)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            strings.lspAndroidCompatLabel,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Surface(
                            color = compatColor.copy(alpha = 0.16f),
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text(
                                text = compatLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = compatColor,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
                            )
                        }
                    }
                }
            }

            if (compatNote.isNotBlank()) {
                Text(
                    text = compatNote,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (isInstalling) {
                LinearProgressIndicator(
                    progress = { (installProgress ?: 0.3f).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth()
                )
                Text(strings.lspInstallingBtn, style = MaterialTheme.typography.labelSmall)
            } else {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (!isInstalled) {
                        Button(
                            onClick = onInstall,
                            modifier = Modifier.testTag("lsp_install_btn_${cfg.languageId}")
                        ) {
                            Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(strings.lspInstallBtn)
                        }
                    } else {
                        if (cfg.isEnabled) {
                            OutlinedButton(
                                onClick = onDisable,
                                modifier = Modifier.testTag("lsp_disable_btn_${cfg.languageId}")
                            ) {
                                Icon(Icons.Default.PowerSettingsNew, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(strings.lspDisableBtn)
                            }
                            OutlinedButton(
                                onClick = onRestart,
                                modifier = Modifier.testTag("lsp_restart_btn_${cfg.languageId}")
                            ) {
                                Icon(Icons.Default.RestartAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(strings.lspRestartBtn)
                            }
                        } else {
                            Button(
                                onClick = onEnable,
                                modifier = Modifier.testTag("lsp_enable_btn_${cfg.languageId}")
                            ) {
                                Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(strings.lspEnableBtn)
                            }
                        }

                        OutlinedButton(
                            onClick = onUpdate,
                            modifier = Modifier.testTag("lsp_update_btn_${cfg.languageId}")
                        ) {
                            Icon(Icons.Default.SystemUpdate, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(strings.lspUpdateBtn)
                        }

                        OutlinedButton(
                            onClick = onRepair,
                            modifier = Modifier.testTag("lsp_repair_btn_${cfg.languageId}")
                        ) {
                            Icon(Icons.Default.Build, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(strings.lspRepairBtn)
                        }

                        OutlinedButton(
                            onClick = onUninstall,
                            modifier = Modifier.testTag("lsp_uninstall_btn_${cfg.languageId}")
                        ) {
                            Icon(
                                Icons.Default.Delete,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.error,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(strings.lspUninstallBtn, color = MaterialTheme.colorScheme.error)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MetadataRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(end = 10.dp)
        )
        Text(
            text = value,
            style = MaterialTheme.typography.labelSmall,
            fontFamily = JetBrainsMono,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun MarketplaceSummaryChip(text: String) {
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
        shape = RoundedCornerShape(999.dp)
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onPrimaryContainer,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}
