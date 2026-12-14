package com.example.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Info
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
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.core.model.LinuxModuleState
import com.example.core.model.LspInstallStatus
import com.example.core.model.LspServerConfig

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LspManagerScreen(
    configs: List<LspServerConfig>,
    storageUsedBytes: Long,
    onToggleServer: (String, Boolean) -> Unit,
    onUpdateCommand: (String, String) -> Unit,
    onBack: () -> Unit
) {
    var editingServer by remember { mutableStateOf<LspServerConfig?>(null) }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
                title = { Text("Language Services (LSP)") }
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
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Info, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            "Language servers are optional external modules (Storage used: ${storageUsedBytes / 1024} KB). JCode keeps the base APK lightweight and never simulates IntelliSense when a server binary is not installed.",
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }

            items(configs, key = { it.languageId }) { cfg ->
                val isInstalled = cfg.installStatus == LspInstallStatus.INSTALLED
                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                    Column(modifier = Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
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
                                        if (isInstalled) "Installed & ready" else "Not installed",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = if (isInstalled) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                            Switch(
                                checked = cfg.isEnabled && isInstalled,
                                enabled = isInstalled,
                                onCheckedChange = { onToggleServer(cfg.languageId, it) }
                            )
                        }
                        Text(
                            "Command: ${cfg.serverCommand}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (cfg.notes.isNotBlank()) {
                            Text(cfg.notes, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        OutlinedButton(onClick = { editingServer = cfg }) {
                            Text("Configure Server")
                        }
                    }
                }
            }
        }
    }

    editingServer?.let { server ->
        var cmd by remember(server) { mutableStateOf(server.serverCommand) }
        AlertDialog(
            onDismissRequest = { editingServer = null },
            title = { Text("Configure ${server.displayName}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = cmd,
                        onValueChange = { cmd = it },
                        label = { Text("LSP launch command") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        "Place compatible ARM64 language server binaries inside app optional storage (jcode_lsp_servers/${server.languageId}) to activate real JSON-RPC diagnostics and completion.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    onUpdateCommand(server.languageId, cmd)
                    editingServer = null
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { editingServer = null }) { Text("Cancel") } }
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
