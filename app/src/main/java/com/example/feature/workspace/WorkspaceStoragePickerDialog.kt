package com.example.feature.workspace

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.SdStorage
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.common.LocalAppStrings
import com.example.core.model.ProjectWorkspace
import com.example.core.model.WorkspaceStorageMode
import com.example.ui.theme.JetBrainsMono

private enum class PickerCategory {
    INTERNAL,
    EXTERNAL
}

private enum class ExternalSubMode {
    ANDROID_DATA,
    MANUAL_OUTSIDE
}

@Composable
fun WorkspaceStoragePickerDialog(
    visible: Boolean,
    activeProject: ProjectWorkspace?,
    projects: List<ProjectWorkspace>,
    internalDisplayPath: String,
    externalAppDataDisplayPath: String,
    externalAppDataAvailable: Boolean,
    onDismiss: () -> Unit,
    onUseInternalMode: () -> Unit,
    onUseExternalAppDataMode: () -> Unit,
    onSelectProject: (ProjectWorkspace) -> Unit,
    onOpenManualSafPicker: () -> Unit
) {
    if (!visible) return

    val strings = LocalAppStrings.current
    val initialCategory = if (activeProject?.storageMode == WorkspaceStorageMode.INTERNAL) {
        PickerCategory.INTERNAL
    } else if (activeProject != null) {
        PickerCategory.EXTERNAL
    } else {
        PickerCategory.INTERNAL
    }
    val initialExternalSub = if (activeProject?.storageMode == WorkspaceStorageMode.EXTERNAL_SAF) {
        ExternalSubMode.MANUAL_OUTSIDE
    } else {
        ExternalSubMode.ANDROID_DATA
    }

    var selectedCategory by remember(visible) { mutableStateOf(initialCategory) }
    var selectedExternalSub by remember(visible) { mutableStateOf(initialExternalSub) }

    val internalProjects = remember(projects) {
        projects.filter { it.storageMode == WorkspaceStorageMode.INTERNAL }
    }
    val androidDataProjects = remember(projects) {
        projects.filter { it.storageMode == WorkspaceStorageMode.EXTERNAL_APP_DATA }
    }
    val safProjects = remember(projects) {
        projects.filter { it.storageMode == WorkspaceStorageMode.EXTERNAL_SAF }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("workspace_picker_dialog"),
        title = {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(strings.workspacePickerTitle, style = MaterialTheme.typography.titleLarge)
                Text(
                    strings.workspacePickerSubtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                // Level 1: Internal vs External
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    FilterChip(
                        selected = selectedCategory == PickerCategory.INTERNAL,
                        onClick = { selectedCategory = PickerCategory.INTERNAL },
                        leadingIcon = {
                            Icon(Icons.Default.PhoneAndroid, contentDescription = null, modifier = Modifier.size(18.dp))
                        },
                        label = { Text(strings.workspaceTypeInternalTitle, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("workspace_option_internal")
                    )
                    FilterChip(
                        selected = selectedCategory == PickerCategory.EXTERNAL,
                        onClick = { selectedCategory = PickerCategory.EXTERNAL },
                        leadingIcon = {
                            Icon(Icons.Default.SdStorage, contentDescription = null, modifier = Modifier.size(18.dp))
                        },
                        label = { Text(strings.workspaceTypeExternalTitle, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("workspace_option_external")
                    )
                }

                if (selectedCategory == PickerCategory.INTERNAL) {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f)),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f))
                    ) {
                        Column(
                            modifier = Modifier.fillMaxWidth().padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(strings.workspaceTypeInternalTitle, style = MaterialTheme.typography.titleSmall)
                            Text(
                                strings.workspaceTypeInternalDesc,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                "${strings.activePathLabel}: $internalDisplayPath",
                                style = MaterialTheme.typography.labelSmall,
                                fontFamily = JetBrainsMono,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Button(
                                onClick = {
                                    onUseInternalMode()
                                    onDismiss()
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text(strings.useInternalStorageBtn)
                            }
                        }
                    }

                    ProjectQuickList(
                        title = strings.existingProjectsInLocation,
                        emptyText = strings.noProjectsInLocation,
                        projects = internalProjects,
                        activeProjectId = activeProject?.id,
                        onSelect = {
                            onSelectProject(it)
                            onDismiss()
                        }
                    )
                } else {
                    // Level 2: External -> Inside Android/data vs Manual Outside Android/data
                    Text(
                        strings.externalChooseModeTitle,
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )

                    // Option A: Inside Android/data (JCode's own external files dir)
                    SelectableOptionCard(
                        selected = selectedExternalSub == ExternalSubMode.ANDROID_DATA,
                        title = strings.externalAndroidDataTitle,
                        description = strings.externalAndroidDataDesc,
                        pathText = externalAppDataDisplayPath,
                        onClick = { selectedExternalSub = ExternalSubMode.ANDROID_DATA },
                        modifier = Modifier.testTag("external_option_android_data")
                    )

                    // Option B: Manual outside Android/data (SAF)
                    SelectableOptionCard(
                        selected = selectedExternalSub == ExternalSubMode.MANUAL_OUTSIDE,
                        title = strings.externalManualOutsideTitle,
                        description = strings.externalManualOutsideDesc,
                        pathText = null,
                        onClick = { selectedExternalSub = ExternalSubMode.MANUAL_OUTSIDE },
                        modifier = Modifier.testTag("external_option_manual_saf")
                    )

                    HorizontalDivider()

                    if (selectedExternalSub == ExternalSubMode.ANDROID_DATA) {
                        if (!externalAppDataAvailable) {
                            Text(
                                strings.externalUnavailableError,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error
                            )
                        } else {
                            Button(
                                onClick = {
                                    onUseExternalAppDataMode()
                                    onDismiss()
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Default.SdStorage, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(strings.openOrSeedAndroidDataBtn)
                            }
                            ProjectQuickList(
                                title = strings.existingProjectsInLocation,
                                emptyText = strings.noProjectsInLocation,
                                projects = androidDataProjects,
                                activeProjectId = activeProject?.id,
                                onSelect = {
                                    onSelectProject(it)
                                    onDismiss()
                                }
                            )
                        }
                    } else {
                        Button(
                            onClick = {
                                onDismiss()
                                onOpenManualSafPicker()
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(strings.chooseManualSafFolderBtn)
                        }
                        if (safProjects.isNotEmpty()) {
                            ProjectQuickList(
                                title = strings.existingProjectsInLocation,
                                emptyText = "",
                                projects = safProjects,
                                activeProjectId = activeProject?.id,
                                onSelect = {
                                    onSelectProject(it)
                                    onDismiss()
                                }
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(strings.close)
            }
        }
    )
}

@Composable
private fun SelectableOptionCard(
    selected: Boolean,
    title: String,
    description: String,
    pathText: String?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = if (selected) MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f) else MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
        ),
        shape = RoundedCornerShape(10.dp),
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = if (selected) Icons.Default.CheckCircle else Icons.Default.FolderOpen,
                    contentDescription = null,
                    tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            }
            Text(
                description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (!pathText.isNullOrBlank()) {
                Text(
                    pathText,
                    style = MaterialTheme.typography.labelSmall,
                    fontFamily = JetBrainsMono,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

@Composable
private fun ProjectQuickList(
    title: String,
    emptyText: String,
    projects: List<ProjectWorkspace>,
    activeProjectId: String?,
    onSelect: (ProjectWorkspace) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (projects.isEmpty() && emptyText.isNotBlank()) {
            Text(emptyText, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            projects.forEach { proj ->
                val isCurrent = proj.id == activeProjectId
                OutlinedButton(
                    onClick = { onSelect(proj) },
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(8.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Default.Folder, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(proj.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (isCurrent) {
                            Icon(
                                Icons.Default.CheckCircle,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}
