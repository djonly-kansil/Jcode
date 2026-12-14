package com.example.feature.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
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
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.HelpOutline
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.core.common.LocalAppStrings
import com.example.core.model.AppLanguage
import com.example.core.model.LinuxModuleState
import com.example.core.model.LspInstallStatus
import com.example.core.model.LspServerConfig
import com.example.ui.theme.JetBrainsMono
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LspManagerScreen(
    configs: List<LspServerConfig>,
    appLanguage: AppLanguage,
    storageUsedBytes: Long,
    getServerDirPath: (String) -> String,
    onRescan: () -> Int,
    onToggleServer: (String, Boolean) -> Unit,
    onUpdateCommand: (String, String) -> Unit,
    onBack: () -> Unit
) {
    val strings = LocalAppStrings.current
    val isIndonesian = appLanguage == AppLanguage.INDONESIAN
    var editingServer by remember { mutableStateOf<LspServerConfig?>(null) }
    var explainingServer by remember { mutableStateOf<LspServerConfig?>(null) }
    val snackbarHostState = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = strings.back)
                    }
                },
                title = { Text(strings.lspTitle) }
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
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.Top) {
                            Icon(Icons.Default.Info, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(
                                    "${strings.lspOverviewBanner} (${storageUsedBytes / 1024} KB)",
                                    style = MaterialTheme.typography.bodySmall
                                )
                                Text(
                                    strings.lspLocalFeaturesNote,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                        OutlinedButton(
                            onClick = {
                                onRescan()
                                scope.launch {
                                    snackbarHostState.showSnackbar(strings.lspRescanDone)
                                }
                            },
                            modifier = Modifier.testTag("lsp_rescan_btn")
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(strings.lspRescanBtn)
                        }
                    }
                }
            }

            items(configs, key = { it.languageId }) { cfg ->
                val isInstalled = cfg.installStatus == LspInstallStatus.INSTALLED
                val blockerText = if (isIndonesian) {
                    cfg.blockerReasonId.ifBlank { cfg.notes }
                } else {
                    cfg.blockerReasonEn.ifBlank { cfg.notes }
                }

                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                    modifier = Modifier.testTag("lsp_card_${cfg.languageId}")
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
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
                                    Text(cfg.displayName, style = MaterialTheme.typography.titleSmall)
                                    Text(
                                        if (isInstalled) strings.lspStatusReady else strings.lspStatusBlocked,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (isInstalled) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.error
                                    )
                                }
                            }
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(16.dp))
                                    .clickable(enabled = !isInstalled) {
                                        explainingServer = cfg
                                        scope.launch {
                                            snackbarHostState.showSnackbar(strings.lspBlockedBannerMessage)
                                        }
                                    }
                            ) {
                                Switch(
                                    checked = cfg.isEnabled && isInstalled,
                                    enabled = isInstalled,
                                    onCheckedChange = { onToggleServer(cfg.languageId, it) },
                                    modifier = Modifier.testTag("lsp_switch_${cfg.languageId}")
                                )
                            }
                        }

                        if (!isInstalled && blockerText.isNotBlank()) {
                            Surface(
                                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.45f),
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { explainingServer = cfg }
                            ) {
                                Row(
                                    modifier = Modifier.padding(10.dp),
                                    verticalAlignment = Alignment.Top
                                ) {
                                    Icon(
                                        Icons.Default.ErrorOutline,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.error,
                                        modifier = Modifier.size(18.dp)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            strings.lspWhyBlockedTitle,
                                            style = MaterialTheme.typography.labelMedium,
                                            fontWeight = FontWeight.SemiBold,
                                            color = MaterialTheme.colorScheme.onErrorContainer
                                        )
                                        Text(
                                            blockerText,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onErrorContainer
                                        )
                                    }
                                }
                            }
                        }

                        Text(
                            "${strings.lspLaunchCommandLabel}: ${cfg.serverCommand}",
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = JetBrainsMono,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!isInstalled) {
                                OutlinedButton(
                                    onClick = { explainingServer = cfg },
                                    modifier = Modifier.testTag("lsp_explain_btn_${cfg.languageId}")
                                ) {
                                    Icon(Icons.Default.HelpOutline, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(strings.lspWhyCannotEnableBtn)
                                }
                            }
                            OutlinedButton(onClick = { editingServer = cfg }) {
                                Text(strings.lspConfigureBtn)
                            }
                        }
                    }
                }
            }
        }
    }

    explainingServer?.let { server ->
        val why = if (isIndonesian) server.blockerReasonId.ifBlank { server.notes } else server.blockerReasonEn.ifBlank { server.notes }
        val how = if (isIndonesian) server.setupStepsId else server.setupStepsEn
        val dirPath = getServerDirPath(server.languageId)
        AlertDialog(
            onDismissRequest = { explainingServer = null },
            title = { Text("${strings.lspDialogTitlePrefix}: ${server.displayName}") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(strings.lspDialogWhyLabel, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.error)
                    Text(why, style = MaterialTheme.typography.bodySmall)

                    Text(strings.lspStoragePathLabel, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceVariant,
                        shape = RoundedCornerShape(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            dirPath,
                            style = MaterialTheme.typography.labelSmall,
                            fontFamily = JetBrainsMono,
                            modifier = Modifier.padding(8.dp)
                        )
                    }

                    if (how.isNotBlank()) {
                        Text(strings.lspDialogHowLabel, style = MaterialTheme.typography.labelLarge)
                        Text(how, style = MaterialTheme.typography.bodySmall)
                    }

                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(strings.lspDialogOfflineWorkingLabel, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                            Text(strings.lspDialogOfflineWorkingBody, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    onRescan()
                    explainingServer = null
                }) { Text(strings.lspRescanBtn) }
            },
            dismissButton = {
                TextButton(onClick = { explainingServer = null }) { Text(strings.close) }
            }
        )
    }

    editingServer?.let { server ->
        var cmd by remember(server) { mutableStateOf(server.serverCommand) }
        AlertDialog(
            onDismissRequest = { editingServer = null },
            title = { Text("${strings.lspConfigureBtn}: ${server.displayName}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = cmd,
                        onValueChange = { cmd = it },
                        label = { Text(strings.lspLaunchCommandLabel) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        "${strings.lspStoragePathLabel}: ${getServerDirPath(server.languageId)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    onUpdateCommand(server.languageId, cmd)
                    editingServer = null
                }) { Text(strings.save) }
            },
            dismissButton = { TextButton(onClick = { editingServer = null }) { Text(strings.cancel) } }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LinuxModuleScreen(
    state: LinuxModuleState,
    onSetConsent: (Boolean) -> Unit,
    onClearStorage: () -> Unit,
    onBack: () -> Unit
) {
    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                title = { Text("Optional Linux Runtime") }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Terminal, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(state.activeRuntimeName, style = MaterialTheme.typography.titleMedium)
                    }
                    Text(state.statusDetail, style = MaterialTheme.typography.bodySmall)
                    Text(
                        "Root Access Required: No · Separate Storage: ${state.storageUsedBytes / 1024} KB",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }

            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                Column(modifier = Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("On-Demand Extension Policy", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "JCode keeps its base APK lightweight without bundling a Linux distribution. Built-in file and JGit commands work immediately without root.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = state.permissionGranted, onCheckedChange = onSetConsent)
                        Text("Allow optional user-space runtime storage", style = MaterialTheme.typography.bodySmall)
                    }
                    OutlinedButton(
                        onClick = onClearStorage,
                        enabled = state.storageUsedBytes > 0L
                    ) {
                        Icon(Icons.Default.Delete, contentDescription = null)
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Clear Optional Runtime Storage")
                    }
                }
            }
        }
    }
}
