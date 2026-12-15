package com.example.storage

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import com.example.core.model.ProjectWorkspace
import com.example.core.model.WorkspaceStorageMode
import com.example.settings.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest

@Serializable
data class BridgeFileStamp(
    val sizeBytes: Long,
    val safLastModified: Long,
    val mirrorLastModified: Long
)

@Serializable
private data class BridgeIndexFile(
    val treeUri: String,
    val displayPath: String,
    val files: Map<String, BridgeFileStamp> = emptyMap()
)

data class BridgeSyncStats(
    val copiedCount: Int = 0,
    val skippedUnchangedCount: Int = 0,
    val deletedCount: Int = 0
)

class WorkspaceBridge(
    private val context: Context,
    private val appFilesDir: File,
    private val internalWorkspaceManager: InternalWorkspaceManager,
    private val safWorkspaceManager: SafWorkspaceManager,
    private val settingsRepository: SettingsRepository
) {
    private val bridgeRootDir = File(appFilesDir, "jcode_saf_bridge").apply { mkdirs() }
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }

    fun getDisplayPath(project: ProjectWorkspace): String {
        if (project.displayPath.isNotBlank()) return project.displayPath
        return if (!project.isExternalSaf) {
            project.rootPathOrUri
        } else {
            formatSafDisplayPath(Uri.parse(project.rootPathOrUri), project.name)
        }
    }

    fun formatSafDisplayPath(treeUri: Uri, fallbackName: String = "External"): String {
        val rawDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
            ?: Uri.decode(treeUri.toString()).substringAfter("/tree/", "")
        if (rawDocId.isBlank()) return "/storage/emulated/0/$fallbackName"
        val parts = rawDocId.split(":", limit = 2)
        val volume = parts.getOrNull(0).orEmpty()
        val relPath = parts.getOrNull(1).orEmpty().trimStart('/')
        return when {
            volume.equals("primary", ignoreCase = true) ->
                if (relPath.isBlank()) "/storage/emulated/0" else "/storage/emulated/0/$relPath"
            volume.isNotBlank() && !volume.contains('/') ->
                if (relPath.isBlank()) "/storage/$volume" else "/storage/$volume/$relPath"
            else -> "/storage/emulated/0/${fallbackName.ifBlank { "Workspace" }}"
        }
    }

    fun getWorkingDirectory(project: ProjectWorkspace): File {
        return if (!project.isExternalSaf) {
            File(project.rootPathOrUri)
        } else {
            getBridgeWorkDir(project.rootPathOrUri)
        }
    }

    fun getBridgeWorkDir(treeUriString: String): File {
        val id = hashUri(treeUriString)
        return File(bridgeRootDir, "ws_$id").apply { mkdirs() }
    }

    private fun getBridgeMetaFile(treeUriString: String): File {
        val id = hashUri(treeUriString)
        return File(bridgeRootDir, "ws_${id}_index.json")
    }

    fun hasGitRepoInBridge(treeUriString: String): Boolean {
        val dir = File(bridgeRootDir, "ws_${hashUri(treeUriString)}")
        return File(dir, ".git").exists()
    }

    /**
     * Preserves `.git` and index stamps in the SAF bridge right after cloning to SAF so
     * Source Control & Terminal Git work immediately without re-downloading files.
     */
    suspend fun seedBridgeFromClonedDir(clonedDir: File, safTreeUriString: String) = withContext(Dispatchers.IO) {
        val bridgeDir = getBridgeWorkDir(safTreeUriString)
        clonedDir.listFiles()?.forEach { child ->
            val target = File(bridgeDir, child.name)
            if (child.isDirectory) {
                child.copyRecursively(target, overwrite = true)
            } else {
                child.copyTo(target, overwrite = true)
            }
        }
        val stamps = mutableMapOf<String, BridgeFileStamp>()
        bridgeDir.walkTopDown().filter { it.isFile && !isInsideGit(bridgeDir, it) }.forEach { f ->
            val rel = f.relativeTo(bridgeDir).invariantSeparatorsPath
            stamps[rel] = BridgeFileStamp(f.length(), f.lastModified(), f.lastModified())
        }
        saveIndex(safTreeUriString, BridgeIndexFile(safTreeUriString, formatSafDisplayPath(Uri.parse(safTreeUriString)), stamps))
    }

    /**
     * Incrementally pulls changed/new/deleted files from the external SAF folder into the
     * internal bridge working directory while keeping `.git` untouched.
     */
    suspend fun syncSafToBridge(
        project: ProjectWorkspace,
        forceCheck: Boolean = false
    ): Result<BridgeSyncStats> = withContext(Dispatchers.IO) {
        if (!project.isExternalSaf) return@withContext Result.success(BridgeSyncStats())
        runCatching {
            val treeUri = Uri.parse(project.rootPathOrUri)
            val rootDoc = DocumentFile.fromTreeUri(context, treeUri)
                ?: error("External SAF folder is unavailable or permission revoked.")
            val bridgeDir = getBridgeWorkDir(project.rootPathOrUri)
            val existingIndex = loadIndex(project.rootPathOrUri)
            val nextStamps = mutableMapOf<String, BridgeFileStamp>()
            val seenRelPaths = mutableSetOf<String>()

            var copied = 0
            var skipped = 0
            var deleted = 0

            fun pullDir(doc: DocumentFile, localDir: File, relPrefix: String) {
                localDir.mkdirs()
                for (child in doc.listFiles()) {
                    val name = child.name ?: continue
                    if (name == ".git") continue
                    val rel = if (relPrefix.isBlank()) name else "$relPrefix/$name"
                    val localTarget = File(localDir, name)
                    if (child.isDirectory) {
                        pullDir(child, localTarget, rel)
                    } else {
                        seenRelPaths += rel
                        val safSize = child.length()
                        val safMod = child.lastModified()
                        val prev = existingIndex.files[rel]
                        val unchanged = !forceCheck &&
                            prev != null &&
                            safMod > 0L &&
                            localTarget.isFile &&
                            prev.sizeBytes == safSize &&
                            prev.safLastModified == safMod &&
                            localTarget.length() == safSize
                        if (unchanged) {
                            skipped++
                            nextStamps[rel] = prev!!
                        } else {
                            context.contentResolver.openInputStream(child.uri)?.use { input ->
                                localTarget.outputStream().use { out -> input.copyTo(out) }
                            }
                            copied++
                            nextStamps[rel] = BridgeFileStamp(
                                sizeBytes = localTarget.length(),
                                safLastModified = safMod,
                                mirrorLastModified = localTarget.lastModified()
                            )
                        }
                    }
                }
            }

            pullDir(rootDoc, bridgeDir, "")

            // Delete local non-git files removed externally from SAF
            bridgeDir.walkBottomUp().forEach { f ->
                if (f != bridgeDir && !isInsideGit(bridgeDir, f)) {
                    if (f.isFile) {
                        val rel = f.relativeTo(bridgeDir).invariantSeparatorsPath
                        if (rel !in seenRelPaths) {
                            f.delete()
                            deleted++
                        }
                    } else if (f.isDirectory && f.listFiles()?.isEmpty() == true) {
                        f.delete()
                    }
                }
            }

            saveIndex(
                project.rootPathOrUri,
                BridgeIndexFile(project.rootPathOrUri, getDisplayPath(project), nextStamps)
            )
            BridgeSyncStats(copied, skipped, deleted)
        }
    }

    /**
     * Incrementally pushes modified/added/deleted workspace files (excluding `.git`)
     * from the internal bridge working directory back to the external SAF folder.
     */
    suspend fun syncBridgeToSaf(project: ProjectWorkspace): Result<BridgeSyncStats> = withContext(Dispatchers.IO) {
        if (!project.isExternalSaf) return@withContext Result.success(BridgeSyncStats())
        runCatching {
            val treeUri = Uri.parse(project.rootPathOrUri)
            val rootDoc = DocumentFile.fromTreeUri(context, treeUri)
                ?: error("External SAF folder is unavailable.")
            val bridgeDir = getBridgeWorkDir(project.rootPathOrUri)
            val existingIndex = loadIndex(project.rootPathOrUri)
            val nextStamps = mutableMapOf<String, BridgeFileStamp>()
            val localRelSet = mutableSetOf<String>()

            var copied = 0
            var skipped = 0
            var deleted = 0

            fun pushDir(localDir: File, docDir: DocumentFile, relPrefix: String) {
                val children = localDir.listFiles() ?: return
                val docByName = docDir.listFiles().associateBy { it.name.orEmpty() }
                for (child in children) {
                    if (child.name == ".git") continue
                    val rel = if (relPrefix.isBlank()) child.name else "$relPrefix/${child.name}"
                    if (child.isDirectory) {
                        val targetDoc = docByName[child.name]?.takeIf { it.isDirectory }
                            ?: docDir.createDirectory(child.name)
                            ?: error("Failed creating SAF directory '${child.name}'.")
                        pushDir(child, targetDoc, rel)
                    } else {
                        localRelSet += rel
                        val localSize = child.length()
                        val localMod = child.lastModified()
                        val prev = existingIndex.files[rel]
                        val existingDoc = docByName[child.name]?.takeIf { it.isFile }
                        val unchanged = prev != null &&
                            existingDoc != null &&
                            prev.sizeBytes == localSize &&
                            prev.mirrorLastModified == localMod
                        if (unchanged) {
                            skipped++
                            nextStamps[rel] = prev!!
                        } else {
                            val targetDoc = existingDoc ?: docDir.createFile("application/octet-stream", child.name)
                                ?: error("Failed creating SAF file '${child.name}'.")
                            context.contentResolver.openOutputStream(targetDoc.uri, "wt")?.use { out ->
                                child.inputStream().use { input -> input.copyTo(out) }
                            } ?: error("Failed writing SAF file '${child.name}'.")
                            copied++
                            nextStamps[rel] = BridgeFileStamp(
                                sizeBytes = localSize,
                                safLastModified = targetDoc.lastModified(),
                                mirrorLastModified = localMod
                            )
                        }
                    }
                }
            }

            pushDir(bridgeDir, rootDoc, "")

            // Remove SAF files deleted locally in bridge
            fun pruneSaf(docDir: DocumentFile, relPrefix: String) {
                for (child in docDir.listFiles()) {
                    val name = child.name ?: continue
                    if (name == ".git") continue
                    val rel = if (relPrefix.isBlank()) name else "$relPrefix/$name"
                    if (child.isDirectory) {
                        pruneSaf(child, rel)
                        if (child.listFiles().isEmpty() && !File(bridgeDir, rel).exists()) {
                            child.delete()
                        }
                    } else if (rel !in localRelSet) {
                        if (child.delete()) deleted++
                    }
                }
            }
            pruneSaf(rootDoc, "")

            saveIndex(
                project.rootPathOrUri,
                BridgeIndexFile(project.rootPathOrUri, getDisplayPath(project), nextStamps)
            )
            BridgeSyncStats(copied, skipped, deleted)
        }
    }

    suspend fun renameProject(
        project: ProjectWorkspace,
        newName: String,
        defaultSubdir: String
    ): Result<ProjectWorkspace> = withContext(Dispatchers.IO) {
        runCatching {
            val clean = sanitizeProjectName(newName)
            if (project.isExternalSaf) {
                val doc = DocumentFile.fromTreeUri(context, Uri.parse(project.rootPathOrUri))
                    ?: error("External SAF project unavailable.")
                require(doc.renameTo(clean)) { "Unable to rename external SAF folder '$clean' on this provider." }
                val updatedUri = doc.uri.toString()
                if (updatedUri != project.rootPathOrUri) {
                    settingsRepository.removeSafWorkspaceUri(project.rootPathOrUri)
                    settingsRepository.addSafWorkspaceUri(updatedUri)
                }
                project.copy(
                    id = updatedUri,
                    name = clean,
                    rootPathOrUri = updatedUri,
                    displayPath = formatSafDisplayPath(Uri.parse(updatedUri), clean)
                )
            } else {
                val parentRoot = internalWorkspaceManager.getWorkspacesRoot(defaultSubdir, project.storageMode).canonicalFile
                val sourceDir = File(project.rootPathOrUri).canonicalFile
                val sourceAllowed = isStrictChild(parentRoot, sourceDir) || internalWorkspaceManager.isPermittedWorkspaceDirectory(sourceDir)
                require(sourceAllowed) { "Refusing to rename directory outside workspace root." }
                val destDir = File(sourceDir.parentFile!!, clean).canonicalFile
                val destAllowed = isStrictChild(parentRoot, destDir) || internalWorkspaceManager.isPermittedWorkspaceDirectory(destDir)
                require(destAllowed) { "Target escapes workspace root." }
                require(!destDir.exists()) { "A project named '$clean' already exists." }
                require(sourceDir.renameTo(destDir)) { "Failed to rename project directory." }
                settingsRepository.removeCustomProjectPath(sourceDir.absolutePath)
                settingsRepository.addCustomProjectPath(destDir.absolutePath)
                settingsRepository.unhideProjectId(destDir.absolutePath)
                project.copy(
                    id = destDir.absolutePath,
                    name = destDir.name,
                    rootPathOrUri = destDir.absolutePath,
                    displayPath = destDir.absolutePath,
                    isGitRepo = File(destDir, ".git").exists()
                )
            }
        }
    }

    suspend fun relocateProject(
        project: ProjectWorkspace,
        targetMode: WorkspaceStorageMode,
        defaultSubdir: String,
        targetSafTreeUri: Uri? = null,
        createSafSubfolder: Boolean = true
    ): Result<ProjectWorkspace> = withContext(Dispatchers.IO) {
        runCatching {
            if (project.isExternalSaf) {
                syncSafToBridge(project).getOrThrow()
            }
            val sourceWorkDir = getWorkingDirectory(project)
            require(sourceWorkDir.exists() && sourceWorkDir.isDirectory) { "Source workspace unavailable." }

            if (targetMode == WorkspaceStorageMode.EXTERNAL_SAF) {
                val safUri = targetSafTreeUri ?: error("Select a destination external folder first.")
                safWorkspaceManager.takePersistablePermission(safUri)
                val destUri = safWorkspaceManager.exportInternalDirToSafTree(
                    sourceDir = sourceWorkDir,
                    targetTreeUri = safUri,
                    subfolderName = if (createSafSubfolder) project.name else null
                ).getOrThrow()
                val destUriStr = destUri.toString()
                seedBridgeFromClonedDir(sourceWorkDir, destUriStr)
                if (!project.isExternalSaf && sourceWorkDir.exists()) {
                    val srcRoot = internalWorkspaceManager.getWorkspacesRoot(defaultSubdir, project.storageMode).canonicalFile
                    if (isStrictChild(srcRoot, sourceWorkDir) || internalWorkspaceManager.isPermittedWorkspaceDirectory(sourceWorkDir)) {
                        sourceWorkDir.deleteRecursively()
                    }
                    settingsRepository.removeCustomProjectPath(sourceWorkDir.absolutePath)
                }
                settingsRepository.addSafWorkspaceUri(destUriStr)
                settingsRepository.unhideProjectId(destUriStr)
                val movedDoc = safWorkspaceManager.getWorkspaceForTreeUri(destUri)
                movedDoc?.copy(
                    isGitRepo = hasGitRepoInBridge(destUriStr),
                    displayPath = formatSafDisplayPath(destUri, movedDoc.name)
                ) ?: ProjectWorkspace(
                    id = destUriStr,
                    name = project.name,
                    rootPathOrUri = destUriStr,
                    isExternalSaf = true,
                    isGitRepo = hasGitRepoInBridge(destUriStr),
                    storageMode = WorkspaceStorageMode.EXTERNAL_SAF,
                    displayPath = formatSafDisplayPath(destUri, project.name)
                )
            } else {
                val destRoot = internalWorkspaceManager.getWorkspacesRoot(defaultSubdir, targetMode).canonicalFile
                var targetDir = File(destRoot, sanitizeProjectName(project.name)).canonicalFile
                if (targetDir.exists() && targetDir.canonicalPath != sourceWorkDir.canonicalPath) {
                    targetDir = File(destRoot, "${sanitizeProjectName(project.name)}_${System.currentTimeMillis() % 10000}").canonicalFile
                }
                require(isStrictChild(destRoot, targetDir)) { "Destination escapes workspace root." }
                if (targetDir.canonicalPath != sourceWorkDir.canonicalPath) {
                    sourceWorkDir.copyRecursively(targetDir, overwrite = true)
                    if (!project.isExternalSaf && sourceWorkDir.exists()) {
                        val srcRoot = internalWorkspaceManager.getWorkspacesRoot(defaultSubdir, project.storageMode).canonicalFile
                        if (isStrictChild(srcRoot, sourceWorkDir) || internalWorkspaceManager.isPermittedWorkspaceDirectory(sourceWorkDir)) {
                            sourceWorkDir.deleteRecursively()
                        }
                        settingsRepository.removeCustomProjectPath(sourceWorkDir.absolutePath)
                    } else if (project.isExternalSaf) {
                        settingsRepository.removeSafWorkspaceUri(project.rootPathOrUri)
                        getBridgeWorkDir(project.rootPathOrUri).deleteRecursively()
                        getBridgeMetaFile(project.rootPathOrUri).delete()
                    }
                }
                settingsRepository.addCustomProjectPath(targetDir.absolutePath)
                settingsRepository.unhideProjectId(targetDir.absolutePath)
                ProjectWorkspace(
                    id = targetDir.absolutePath,
                    name = targetDir.name,
                    rootPathOrUri = targetDir.absolutePath,
                    isExternalSaf = false,
                    isGitRepo = File(targetDir, ".git").exists(),
                    storageMode = targetMode,
                    displayPath = targetDir.absolutePath
                )
            }
        }
    }

    suspend fun removeFromListOnly(project: ProjectWorkspace): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            settingsRepository.hideProjectId(project.id)
            if (project.isExternalSaf) {
                settingsRepository.removeSafWorkspaceUri(project.rootPathOrUri)
            } else {
                settingsRepository.removeCustomProjectPath(project.rootPathOrUri)
            }
        }
    }

    suspend fun deleteProjectPermanently(
        project: ProjectWorkspace,
        defaultSubdir: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            if (project.isExternalSaf) {
                val uri = Uri.parse(project.rootPathOrUri)
                val doc = DocumentFile.fromTreeUri(context, uri)
                if (doc != null && doc.exists()) {
                    require(doc.delete()) { "Unable to delete external SAF folder '${project.name}'." }
                }
                settingsRepository.removeSafWorkspaceUri(project.rootPathOrUri)
                getBridgeWorkDir(project.rootPathOrUri).deleteRecursively()
                getBridgeMetaFile(project.rootPathOrUri).delete()
            } else {
                val allowedRoot = internalWorkspaceManager.getWorkspacesRoot(defaultSubdir, project.storageMode).canonicalFile
                val targetDir = File(project.rootPathOrUri).canonicalFile
                val allowed = isStrictChild(allowedRoot, targetDir) || internalWorkspaceManager.isPermittedWorkspaceDirectory(targetDir)
                require(allowed) {
                    "Security block: '${targetDir.absolutePath}' is outside workspace root '${allowedRoot.absolutePath}'."
                }
                require(targetDir.deleteRecursively()) { "Failed to delete project '${project.name}'." }
                settingsRepository.removeCustomProjectPath(targetDir.absolutePath)
            }
            settingsRepository.unhideProjectId(project.id)
        }
    }

    private fun loadIndex(treeUriString: String): BridgeIndexFile {
        val file = getBridgeMetaFile(treeUriString)
        if (!file.exists()) {
            return BridgeIndexFile(treeUriString, formatSafDisplayPath(Uri.parse(treeUriString)))
        }
        return runCatching { json.decodeFromString<BridgeIndexFile>(file.readText()) }
            .getOrElse { BridgeIndexFile(treeUriString, formatSafDisplayPath(Uri.parse(treeUriString))) }
    }

    private fun saveIndex(treeUriString: String, index: BridgeIndexFile) {
        getBridgeMetaFile(treeUriString).writeText(json.encodeToString(index))
    }

    private fun isInsideGit(rootDir: File, target: File): Boolean {
        val gitDir = File(rootDir, ".git").canonicalPath
        val path = target.canonicalPath
        return path == gitDir || path.startsWith(gitDir + File.separator)
    }

    private fun isStrictChild(parent: File, child: File): Boolean {
        val parentPath = parent.canonicalPath
        val childPath = child.canonicalPath
        return childPath.startsWith(parentPath + File.separator)
    }

    private fun sanitizeProjectName(name: String): String {
        val trimmed = name.trim()
        require(trimmed.isNotBlank()) { "Project name cannot be empty." }
        require(!trimmed.contains('/') && !trimmed.contains('\\') && trimmed != "." && trimmed != "..") {
            "Invalid project name '$trimmed'."
        }
        return trimmed
    }

    private fun hashUri(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return digest.take(8).joinToString("") { "%02x".format(it) }
    }
}
