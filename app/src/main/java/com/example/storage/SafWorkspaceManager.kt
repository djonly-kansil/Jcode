package com.example.storage

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.example.core.model.FileNode
import com.example.core.model.ProjectWorkspace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

class SafWorkspaceManager(private val context: Context) {

    fun takePersistablePermission(treeUri: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching {
            context.contentResolver.takePersistableUriPermission(treeUri, flags)
        }
    }

    fun hasPersistedPermission(treeUri: Uri): Boolean {
        return context.contentResolver.persistedUriPermissions.any {
            it.uri == treeUri && it.isReadPermission
        }
    }

    fun getWorkspaceForTreeUri(treeUri: Uri): ProjectWorkspace? {
        val doc = DocumentFile.fromTreeUri(context, treeUri) ?: return null
        if (!doc.exists() || !doc.isDirectory) return null
        return ProjectWorkspace(
            id = treeUri.toString(),
            name = doc.name ?: "External Folder",
            rootPathOrUri = treeUri.toString(),
            isExternalSaf = true,
            isGitRepo = doc.findFile(".git") != null,
            lastOpenedMillis = doc.lastModified()
        )
    }

    suspend fun listChildren(dirUriString: String, depth: Int = 0): List<FileNode> =
        withContext(Dispatchers.IO) {
            val uri = Uri.parse(dirUriString)
            val doc = DocumentFile.fromTreeUri(context, uri)
                ?: DocumentFile.fromSingleUri(context, uri)
                ?: return@withContext emptyList()
            doc.listFiles()
                .filter { (it.name ?: "") != ".git" }
                .sortedWith(compareBy<DocumentFile> { !it.isDirectory }.thenBy { (it.name ?: "").lowercase() })
                .map { child ->
                    FileNode(
                        name = child.name ?: "unnamed",
                        pathOrUri = child.uri.toString(),
                        isDirectory = child.isDirectory,
                        sizeBytes = if (child.isFile) child.length() else 0L,
                        lastModifiedMillis = child.lastModified(),
                        isExternalSaf = true,
                        depth = depth
                    )
                }
        }

    suspend fun createFile(parentUriString: String, fileName: String): Result<FileNode> =
        withContext(Dispatchers.IO) {
            runCatching {
                val parent = DocumentFile.fromTreeUri(context, Uri.parse(parentUriString))
                    ?: error("Cannot access SAF directory.")
                val created = parent.createFile("application/octet-stream", fileName.trim())
                    ?: error("Failed to create '$fileName' via Storage Access Framework.")
                FileNode(
                    name = created.name ?: fileName,
                    pathOrUri = created.uri.toString(),
                    isDirectory = false,
                    sizeBytes = 0L,
                    lastModifiedMillis = created.lastModified(),
                    isExternalSaf = true
                )
            }
        }

    suspend fun createFolder(parentUriString: String, folderName: String): Result<FileNode> =
        withContext(Dispatchers.IO) {
            runCatching {
                val parent = DocumentFile.fromTreeUri(context, Uri.parse(parentUriString))
                    ?: error("Cannot access SAF directory.")
                val created = parent.createDirectory(folderName.trim())
                    ?: error("Failed to create folder '$folderName'.")
                FileNode(
                    name = created.name ?: folderName,
                    pathOrUri = created.uri.toString(),
                    isDirectory = true,
                    lastModifiedMillis = created.lastModified(),
                    isExternalSaf = true
                )
            }
        }

    suspend fun rename(targetUriString: String, newName: String): Result<FileNode> =
        withContext(Dispatchers.IO) {
            runCatching {
                val doc = DocumentFile.fromSingleUri(context, Uri.parse(targetUriString))
                    ?: error("SAF item unavailable.")
                require(doc.renameTo(newName.trim())) { "Rename failed." }
                FileNode(
                    name = doc.name ?: newName,
                    pathOrUri = doc.uri.toString(),
                    isDirectory = doc.isDirectory,
                    sizeBytes = if (doc.isFile) doc.length() else 0L,
                    lastModifiedMillis = doc.lastModified(),
                    isExternalSaf = true
                )
            }
        }

    suspend fun delete(targetUriString: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val doc = DocumentFile.fromSingleUri(context, Uri.parse(targetUriString))
                    ?: error("SAF item unavailable.")
                require(doc.delete()) { "Unable to delete SAF item." }
            }
        }

    suspend fun readFileText(fileUriString: String): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val uri = Uri.parse(fileUriString)
                context.contentResolver.openInputStream(uri)?.use { input ->
                    input.bufferedReader(Charsets.UTF_8).readText()
                } ?: error("Cannot open SAF file stream.")
            }
        }

    suspend fun writeFileText(fileUriString: String, content: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val uri = Uri.parse(fileUriString)
                context.contentResolver.openOutputStream(uri, "wt")?.use { output ->
                    output.write(content.toByteArray(Charsets.UTF_8))
                } ?: error("Cannot write to SAF file.")
            }
        }

    suspend fun findDocumentByRelativePath(treeUriString: String, relativePath: String): DocumentFile? =
        withContext(Dispatchers.IO) {
            var current = DocumentFile.fromTreeUri(context, Uri.parse(treeUriString)) ?: return@withContext null
            val segments = relativePath.trim('/').split('/').filter { it.isNotBlank() }
            for (segment in segments) {
                current = current.findFile(segment) ?: return@withContext null
            }
            current
        }

    suspend fun importSafTreeToInternal(
        treeUri: Uri,
        internalTargetDir: File
    ): Result<Int> = withContext(Dispatchers.IO) {
        runCatching {
            val rootDoc = DocumentFile.fromTreeUri(context, treeUri)
                ?: error("External folder unavailable.")
            if (!internalTargetDir.exists()) internalTargetDir.mkdirs()
            var copied = 0
            fun copyNode(doc: DocumentFile, destDir: File) {
                val name = doc.name ?: return
                if (doc.isDirectory) {
                    val sub = File(destDir, name).apply { mkdirs() }
                    doc.listFiles().forEach { copyNode(it, sub) }
                } else {
                    val destFile = File(destDir, name)
                    context.contentResolver.openInputStream(doc.uri)?.use { input ->
                        destFile.outputStream().use { output -> input.copyTo(output) }
                    }
                    copied++
                }
            }
            rootDoc.listFiles().forEach { copyNode(it, internalTargetDir) }
            copied
        }
    }

    fun getFolderDisplayName(treeUri: Uri): String? {
        return DocumentFile.fromTreeUri(context, treeUri)?.name
    }

    suspend fun isSafDestinationNonEmpty(
        targetTreeUri: Uri,
        subfolderName: String? = null
    ): Boolean = withContext(Dispatchers.IO) {
        val rootDoc = DocumentFile.fromTreeUri(context, targetTreeUri) ?: return@withContext false
        val target = if (!subfolderName.isNullOrBlank()) {
            rootDoc.findFile(subfolderName) ?: return@withContext false
        } else {
            rootDoc
        }
        target.isDirectory && target.listFiles().isNotEmpty()
    }

    suspend fun exportInternalDirToSafTree(
        sourceDir: File,
        targetTreeUri: Uri,
        subfolderName: String? = null,
        overwriteNonEmpty: Boolean = false,
        onProgress: (String) -> Unit = {}
    ): Result<Uri> = withContext(Dispatchers.IO) {
        runCatching {
            val rootDoc = DocumentFile.fromTreeUri(context, targetTreeUri)
                ?: error("Selected external SAF folder is unavailable.")
            val destRoot = if (!subfolderName.isNullOrBlank()) {
                val existingSub = rootDoc.findFile(subfolderName)
                if (existingSub != null) {
                    if (overwriteNonEmpty) {
                        if (existingSub.isDirectory) {
                            existingSub.listFiles().forEach { it.delete() }
                            existingSub
                        } else {
                            existingSub.delete()
                            rootDoc.createDirectory(subfolderName)
                                ?: error("Unable to create '$subfolderName' inside external folder.")
                        }
                    } else {
                        require(existingSub.isDirectory && existingSub.listFiles().isEmpty()) {
                            "Destination folder '$subfolderName' in external storage already exists and is not empty."
                        }
                        existingSub
                    }
                } else {
                    rootDoc.createDirectory(subfolderName)
                        ?: error("Unable to create '$subfolderName' inside external folder.")
                }
            } else {
                if (overwriteNonEmpty) {
                    rootDoc.listFiles().forEach { it.delete() }
                } else {
                    require(rootDoc.listFiles().isEmpty()) {
                        "Selected external folder '${rootDoc.name}' is not empty. Enable subfolder creation or choose an empty folder."
                    }
                }
                rootDoc
            }
            var copiedFiles = 0
            fun copyRecursive(localDir: File, targetDoc: DocumentFile) {
                val children = localDir.listFiles() ?: return
                for (child in children) {
                    if (child.isDirectory) {
                        val existingSub = targetDoc.findFile(child.name)?.takeIf { it.isDirectory }
                        val nextDoc = existingSub ?: targetDoc.createDirectory(child.name)
                            ?: error("Failed to create folder '${child.name}' in SAF storage.")
                        copyRecursive(child, nextDoc)
                    } else {
                        targetDoc.findFile(child.name)?.takeIf { it.isFile }?.delete()
                        val createdFile = targetDoc.createFile("application/octet-stream", child.name)
                            ?: error("Failed to create file '${child.name}' in SAF storage.")
                        context.contentResolver.openOutputStream(createdFile.uri, "wt")?.use { out ->
                            child.inputStream().use { input -> input.copyTo(out) }
                        } ?: error("Unable to write '${child.name}' to SAF storage.")
                        copiedFiles++
                        if (copiedFiles % 10 == 0) {
                            onProgress("Synced $copiedFiles files to external folder...")
                        }
                    }
                }
            }
            copyRecursive(sourceDir, destRoot)
            onProgress("Synced $copiedFiles files to external folder.")
            destRoot.uri
        }
    }
}
