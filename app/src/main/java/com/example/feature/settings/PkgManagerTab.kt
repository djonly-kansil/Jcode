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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.core.common.LocalAppStrings
import com.example.core.model.PkgDatabaseSnapshot
import com.example.core.model.PkgInstallStatus
import com.example.core.model.PkgPackageMetadata
import com.example.ui.theme.JetBrainsMono
import com.example.ui.theme.LocalJCodeColors

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PkgManagerTabContent(
    snapshot: PkgDatabaseSnapshot,
    isIndonesian: Boolean,
    onPkgUpdate: (String?) -> Unit,
    onPkgUpgrade: () -> Unit,
    onPkgInstall: (String) -> Unit,
    onPkgUninstall: (String) -> Unit,
    onPkgRepair: (String?) -> Unit
) {
    val strings = LocalAppStrings.current
    val semanticColors = LocalJCodeColors.current
    var searchQuery by remember { mutableStateOf("") }
    var onlyInstalled by remember { mutableStateOf(false) }
    var customRepoUrl by remember(snapshot.repositories) {
        mutableStateOf(snapshot.repositories.firstOrNull()?.url ?: "https://jcode.editor/apt/jcode-bionic")
    }

    val filtered = remember(snapshot.packages, searchQuery, onlyInstalled) {
        val needle = searchQuery.trim().lowercase()
        snapshot.packages.filter { pkg ->
            val matchesFilter = if (onlyInstalled) {
                pkg.status != PkgInstallStatus.NOT_INSTALLED
            } else {
                true
            }
            val matchesQuery = needle.isBlank() ||
                pkg.name.lowercase().contains(needle) ||
                pkg.description.lowercase().contains(needle) ||
                pkg.section.lowercase().contains(needle)
            matchesFilter && matchesQuery
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = strings.pkgRepoSubtitle,
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        text = "Arch: ${snapshot.deviceArch} · Android API ${snapshot.androidApi} · Installed: ${snapshot.installedCount} · Upgradable: ${snapshot.upgradeableCount} · Broken: ${snapshot.brokenCount} · ${snapshot.totalInstalledBytes / 1024} KB",
                        style = MaterialTheme.typography.labelSmall,
                        fontFamily = JetBrainsMono,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Surface(
                        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = strings.pkgIsolatedNotice,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.padding(8.dp)
                        )
                    }
                    OutlinedTextField(
                        value = customRepoUrl,
                        onValueChange = { customRepoUrl = it },
                        label = {
                            Text(if (isIndonesian) "URL Repositori APT JCode Bionic" else "JCode Bionic APT Repository URL")
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().testTag("pkg_repo_url_input")
                    )
                    if (snapshot.lastSyncMessage.isNotBlank()) {
                        Text(
                            text = snapshot.lastSyncMessage,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { onPkgUpdate(customRepoUrl.trim().takeIf { it.isNotBlank() }) },
                            modifier = Modifier.testTag("pkg_update_btn")
                        ) {
                            Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(strings.pkgUpdateRepoBtn)
                        }
                        OutlinedButton(
                            onClick = onPkgUpgrade,
                            modifier = Modifier.testTag("pkg_upgrade_btn")
                        ) {
                            Icon(Icons.Default.SystemUpdate, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(strings.pkgUpgradeAllBtn)
                        }
                        OutlinedButton(
                            onClick = { onPkgRepair(null) },
                            modifier = Modifier.testTag("pkg_repair_all_btn")
                        ) {
                            Icon(Icons.Default.Build, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(strings.pkgRepairBtn)
                        }
                    }
                }
            }
        }

        item {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text(strings.pkgSearchPlaceholder) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (searchQuery.isNotEmpty()) {
                        IconButton(onClick = { searchQuery = "" }) {
                            Icon(Icons.Default.Close, contentDescription = strings.close)
                        }
                    }
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().testTag("pkg_search_input")
            )
        }

        item {
            Row(
                modifier = Modifier.horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = !onlyInstalled,
                    onClick = { onlyInstalled = false },
                    label = { Text("${strings.lspFilterAll} (${snapshot.packages.size})") },
                    modifier = Modifier.testTag("pkg_filter_all")
                )
                FilterChip(
                    selected = onlyInstalled,
                    onClick = { onlyInstalled = true },
                    label = { Text("${strings.lspFilterInstalled} (${snapshot.installedCount})") },
                    modifier = Modifier.testTag("pkg_filter_installed")
                )
            }
        }

        items(filtered, key = { it.name }) { pkg ->
            PkgPackageCard(
                pkg = pkg,
                deviceApi = snapshot.androidApi,
                isIndonesian = isIndonesian,
                brokenColor = semanticColors.deleted,
                installedColor = semanticColors.added,
                updateColor = semanticColors.modified,
                onInstall = { onPkgInstall(pkg.name) },
                onRepair = { onPkgRepair(pkg.name) },
                onUninstall = { onPkgUninstall(pkg.name) }
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PkgPackageCard(
    pkg: PkgPackageMetadata,
    deviceApi: Int,
    isIndonesian: Boolean,
    brokenColor: androidx.compose.ui.graphics.Color,
    installedColor: androidx.compose.ui.graphics.Color,
    updateColor: androidx.compose.ui.graphics.Color,
    onInstall: () -> Unit,
    onRepair: () -> Unit,
    onUninstall: () -> Unit
) {
    val strings = LocalAppStrings.current
    val isInstalled = pkg.status != PkgInstallStatus.NOT_INSTALLED
    val isBroken = pkg.status == PkgInstallStatus.BROKEN
    val isUpgradable = pkg.status == PkgInstallStatus.UPDATE_AVAILABLE
    val apiCompatible = deviceApi >= pkg.minAndroidApi

    val (badgeText, badgeColor) = when (pkg.status) {
        PkgInstallStatus.BROKEN -> strings.pkgBrokenBadge to brokenColor
        PkgInstallStatus.UPDATE_AVAILABLE -> "UPDATE" to updateColor
        PkgInstallStatus.INSTALLED -> strings.terminalInstalledLevelBadge to installedColor
        PkgInstallStatus.NOT_INSTALLED -> strings.terminalNotInstalledBadge to MaterialTheme.colorScheme.onSurfaceVariant
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        border = if (isBroken) BorderStroke(1.dp, brokenColor) else null,
        modifier = Modifier.fillMaxWidth().testTag("pkg_card_${pkg.name}")
    ) {
        Column(
            modifier = Modifier.fillMaxWidth().padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "${pkg.name} · v${pkg.version}",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        fontFamily = JetBrainsMono
                    )
                    Text(
                        text = "${pkg.section} · ${pkg.architecture} · API ${pkg.minAndroidApi}+ · ${pkg.installedSizeBytes / 1024} KB",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Surface(
                    color = badgeColor.copy(alpha = 0.16f),
                    shape = RoundedCornerShape(6.dp)
                ) {
                    Text(
                        text = badgeText,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Bold,
                        color = badgeColor,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }

            if (pkg.description.isNotBlank()) {
                Text(pkg.description, style = MaterialTheme.typography.bodySmall)
            }

            if (pkg.dependencies.isNotEmpty()) {
                Text(
                    text = (if (isIndonesian) "Dependensi: " else "Depends: ") + pkg.dependencies.joinToString(", "),
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = JetBrainsMono,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (!isInstalled) {
                    Button(
                        onClick = onInstall,
                        enabled = apiCompatible,
                        modifier = Modifier.testTag("pkg_install_${pkg.name}")
                    ) {
                        Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(strings.lspInstallBtn)
                    }
                } else {
                    if (isBroken || isUpgradable) {
                        Button(
                            onClick = if (isBroken) onRepair else onInstall,
                            modifier = Modifier.testTag("pkg_repair_${pkg.name}")
                        ) {
                            Icon(Icons.Default.Build, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(if (isBroken) strings.pkgRepairBtn else strings.lspUpdateBtn)
                        }
                    } else {
                        OutlinedButton(
                            onClick = onRepair,
                            modifier = Modifier.testTag("pkg_repair_${pkg.name}")
                        ) {
                            Icon(Icons.Default.Build, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(strings.pkgRepairBtn)
                        }
                    }

                    OutlinedButton(
                        onClick = onUninstall,
                        modifier = Modifier.testTag("pkg_uninstall_${pkg.name}")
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
