package com.example.terminal

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.Settings
import android.system.Os
import androidx.core.content.ContextCompat
import androidx.documentfile.provider.DocumentFile
import java.io.File

data class VirtualStorageEntry(
    val name: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val lastModifiedMillis: Long,
    val permissions: String
)

data class StoragePermissionStatus(
    val hasAllFilesAccess: Boolean,
    val hasLegacyReadWrite: Boolean,
    val directSdcardReadable: Boolean,
    val directSdcardWritable: Boolean,
    val linkedSafCount: Int,
    val linkedSafPaths: List<String>,
    val symlinksActiveCount: Int
) {
    val hasDirectPosixAccess: Boolean
        get() = directSdcardReadable && (hasAllFilesAccess || hasLegacyReadWrite || directSdcardWritable)

    val hasAnyAccess: Boolean
        get() = hasDirectPosixAccess || linkedSafCount > 0 || directSdcardReadable
}

/**
 * Resolves and bridges Android shared storage paths (`/sdcard`, `/storage/emulated/0`,
 * `~/storage/shared`, `~/storage/downloads`, `documents`, `pictures`, `movies`, `music`).
 *
 * Priority model:
 * 1. Direct POSIX filesystem access when `MANAGE_EXTERNAL_STORAGE` (or legacy permission) is granted.
 * 2. Persisted Android SAF DocumentFile trees as fallback.
 * Never fabricates directory existence or entries when permissions are absent.
 */
class AndroidSharedStorageResolver(
    private val context: Context,
    private val homeDir: File
) {
    private val storageFolderMapping = linkedMapOf(
        "shared" to "",
        "downloads" to "Download",
        "documents" to "Documents",
        "pictures" to "Pictures",
        "movies" to "Movies",
        "music" to "Music"
    )

    private val storageAliases: Map<String, String>
        get() {
            val homeCanon = runCatching { homeDir.canonicalPath }.getOrElse { homeDir.absolutePath }
            return storageFolderMapping.mapKeys { (name, _) -> "$homeCanon/storage/$name" }
        }

    @Volatile
    private var linkedSafUris: List<String> = emptyList()

    fun updateLinkedSafUris(uris: List<String>) {
        linkedSafUris = uris
    }

    fun getLinkedSafUris(): List<String> = linkedSafUris

    fun hasAllFilesAccessPermission(): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return runCatching { Environment.isExternalStorageManager() }.getOrDefault(false)
        }
        return hasLegacyStoragePermissions()
    }

    fun hasLegacyStoragePermissions(): Boolean {
        val readGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_EXTERNAL_STORAGE
        ) == PackageManager.PERMISSION_GRANTED
        val writeGranted = if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.Q) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.WRITE_EXTERNAL_STORAGE
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        return readGranted && writeGranted
    }

    fun buildAllFilesAccessIntent(): Intent {
        val pkgUri = Uri.parse("package:${context.packageName}")
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, pkgUri).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        } else {
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkgUri).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
        }
    }

    fun resolveExternalStorageRootDir(): File? {
        val envExt = runCatching { Environment.getExternalStorageDirectory() }.getOrNull()
        val sdcard = File(CANON_SDCARD)
        return listOfNotNull(envExt, sdcard).firstOrNull { dir ->
            runCatching { dir.isDirectory && dir.canRead() }.getOrDefault(false)
        }
    }

    fun getStoragePermissionStatus(): StoragePermissionStatus {
        val allFiles = hasAllFilesAccessPermission()
        val legacy = hasLegacyStoragePermissions()
        val extRoot = resolveExternalStorageRootDir()
        val readable = extRoot != null && runCatching { extRoot.listFiles() != null }.getOrDefault(false)
        val writable = extRoot != null && runCatching {
            extRoot.canWrite() && (allFiles || !isAndroidDeviceRuntime() || Build.VERSION.SDK_INT < Build.VERSION_CODES.R)
        }.getOrDefault(false)
        val safPaths = linkedSafUris.map { uriStr ->
            val rel = extractTreeRelativePath(Uri.parse(uriStr))
            if (rel.isBlank()) CANON_SDCARD else "$CANON_SDCARD/$rel"
        }
        val symlinks = countActiveStorageSymlinks()
        return StoragePermissionStatus(
            hasAllFilesAccess = allFiles,
            hasLegacyReadWrite = legacy,
            directSdcardReadable = readable,
            directSdcardWritable = writable,
            linkedSafCount = linkedSafUris.size,
            linkedSafPaths = safPaths,
            symlinksActiveCount = symlinks
        )
    }

    fun createHomeStorageSymlinks(): Int {
        val storageDir = File(homeDir, "storage").apply { mkdirs() }
        val baseTarget = resolveExternalStorageRootDir()?.absolutePath ?: CANON_SDCARD
        var createdOrLinked = 0
        for ((aliasName, sub) in storageFolderMapping) {
            val linkFile = File(storageDir, aliasName)
            val targetPath = if (sub.isEmpty()) baseTarget else "$baseTarget/$sub"

            val alreadySymlink = runCatching {
                val lstat = Os.lstat(linkFile.absolutePath)
                (lstat.st_mode and 0xF000) == 0xA000 // S_IFLNK
            }.getOrDefault(false)
            if (alreadySymlink) {
                createdOrLinked++
                continue
            }

            // Non-destructive guard: only replace if absent or completely empty directory placeholder
            if (linkFile.exists()) {
                val isEmptyDir = linkFile.isDirectory && (linkFile.list()?.isEmpty() == true)
                if (!isEmptyDir) continue
                linkFile.delete()
            }

            val linked = runCatching {
                Os.symlink(targetPath, linkFile.absolutePath)
                true
            }.getOrDefault(false)

            if (linked) {
                createdOrLinked++
            } else if (!linkFile.exists()) {
                linkFile.mkdirs()
            }
        }
        return createdOrLinked
    }

    private fun countActiveStorageSymlinks(): Int {
        val storageDir = File(homeDir, "storage")
        if (!storageDir.isDirectory) return 0
        return storageFolderMapping.keys.count { name ->
            val f = File(storageDir, name)
            runCatching {
                val lstat = Os.lstat(f.absolutePath)
                (lstat.st_mode and 0xF000) == 0xA000
            }.getOrDefault(false)
        }
    }

    fun canonicalVirtualPath(rawPath: String, cwdVirtualPath: String? = null): String {
        val homeCanon = runCatching { homeDir.canonicalPath }.getOrElse { homeDir.absolutePath }
        val trimmed = rawPath.trim()
        val raw = when {
            trimmed == "~" -> homeCanon
            trimmed.startsWith("~/") -> "$homeCanon/${trimmed.removePrefix("~/")}"
            trimmed.startsWith("/") -> trimmed
            !cwdVirtualPath.isNullOrBlank() -> "${cwdVirtualPath.trimEnd('/')}/$trimmed"
            else -> "$homeCanon/$trimmed"
        }

        val parts = mutableListOf<String>()
        raw.split('/').forEach { seg ->
            when (seg) {
                "", "." -> Unit
                ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.lastIndex)
                else -> parts += seg
            }
        }
        val normalized = "/" + parts.joinToString("/")

        if (normalized == "/sdcard") return CANON_SDCARD
        if (normalized.startsWith("/sdcard/")) {
            return "$CANON_SDCARD/${normalized.removePrefix("/sdcard/")}"
        }

        for ((aliasPrefix, sub) in storageAliases) {
            if (normalized == aliasPrefix) {
                return if (sub.isEmpty()) CANON_SDCARD else "$CANON_SDCARD/$sub"
            }
            if (normalized.startsWith("$aliasPrefix/")) {
                val tail = normalized.removePrefix("$aliasPrefix/")
                return if (sub.isEmpty()) "$CANON_SDCARD/$tail" else "$CANON_SDCARD/$sub/$tail"
            }
        }

        val envExt = runCatching { Environment.getExternalStorageDirectory()?.canonicalPath }.getOrNull()
        if (!envExt.isNullOrBlank() && envExt != CANON_SDCARD) {
            if (normalized == envExt) return CANON_SDCARD
            if (normalized.startsWith("$envExt/")) {
                return "$CANON_SDCARD/${normalized.removePrefix("$envExt/")}"
            }
        }
        return normalized
    }

    fun isSharedStoragePath(rawOrCanonicalPath: String): Boolean {
        val p = canonicalVirtualPath(rawOrCanonicalPath)
        return p == CANON_SDCARD || p.startsWith("$CANON_SDCARD/")
    }

    fun relativeFromSdcard(rawOrCanonicalPath: String): String {
        val p = canonicalVirtualPath(rawOrCanonicalPath)
        return when {
            p == CANON_SDCARD -> ""
            p.startsWith("$CANON_SDCARD/") -> p.removePrefix("$CANON_SDCARD/")
            else -> ""
        }
    }

    fun resolveDirectOsFile(rawOrCanonicalPath: String): File? {
        val status = getStoragePermissionStatus()
        val rel = relativeFromSdcard(rawOrCanonicalPath)
        val candidates = buildList {
            runCatching { Environment.getExternalStorageDirectory() }.getOrNull()?.let { ext ->
                add(if (rel.isBlank()) ext else File(ext, rel))
            }
            add(File(if (rel.isBlank()) CANON_SDCARD else "$CANON_SDCARD/$rel"))
        }.distinctBy { it.absolutePath }

        return candidates.firstOrNull { f ->
            val existsAndReadable = runCatching { f.exists() && f.canRead() }.getOrDefault(false)
            if (!existsAndReadable) return@firstOrNull false
            if (!isAndroidDeviceRuntime()) true
            else status.hasAllFilesAccess || status.hasLegacyReadWrite || f.list() != null || f.isFile
        }
    }

    fun resolveDirectOsFileForWrite(rawOrCanonicalPath: String): File? {
        val status = getStoragePermissionStatus()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && !status.hasAllFilesAccess) {
            return null
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R && !status.hasLegacyReadWrite) {
            return null
        }
        val rel = relativeFromSdcard(rawOrCanonicalPath)
        val envExt = runCatching { Environment.getExternalStorageDirectory() }.getOrNull()
        val root = envExt?.takeIf { it.isDirectory } ?: File(CANON_SDCARD).takeIf { it.isDirectory } ?: return null
        if (!root.canWrite() && !status.hasAllFilesAccess) return null
        return if (rel.isBlank()) root else File(root, rel)
    }

    fun findSafDocument(rawOrCanonicalPath: String): DocumentFile? {
        val rel = relativeFromSdcard(rawOrCanonicalPath)
        val safRoots = linkedSafUris.mapNotNull { uriStr ->
            val uri = Uri.parse(uriStr)
            val treeRel = extractTreeRelativePath(uri)
            val doc = DocumentFile.fromTreeUri(context, uri)
            if (doc != null && doc.exists()) Triple(uri, treeRel, doc) else null
        }
        val sortedRoots = safRoots.sortedByDescending { it.second.length }
        for ((_, rootRel, rootDoc) in sortedRoots) {
            if (rootRel.isEmpty()) {
                return navigateDoc(rootDoc, rel)
            } else if (rel == rootRel) {
                return rootDoc
            } else if (rel.startsWith("$rootRel/")) {
                return navigateDoc(rootDoc, rel.removePrefix("$rootRel/"))
            }
        }
        return null
    }

    fun findSafParentForCreate(rawOrCanonicalPath: String): Pair<DocumentFile, String>? {
        val canonical = canonicalVirtualPath(rawOrCanonicalPath)
        val parentPath = canonical.substringBeforeLast('/', CANON_SDCARD).ifBlank { "/" }
        val childName = canonical.substringAfterLast('/')
        if (childName.isBlank()) return null
        val parentDoc = findSafDocument(parentPath) ?: return null
        return if (parentDoc.isDirectory) parentDoc to childName else null
    }

    fun exists(rawOrCanonicalPath: String): Boolean {
        val canonical = canonicalVirtualPath(rawOrCanonicalPath)
        if (!isSharedStoragePath(canonical)) return false
        val rel = relativeFromSdcard(canonical)
        if (resolveDirectOsFile(canonical) != null) return true
        if (findSafDocument(canonical) != null) return true
        val safMountedPaths = linkedSafUris.map { extractTreeRelativePath(Uri.parse(it)) }
        if (rel.isEmpty() && linkedSafUris.isNotEmpty()) return true
        return safMountedPaths.any { it == rel || it.startsWith("$rel/") }
    }

    fun isDirectory(rawOrCanonicalPath: String): Boolean {
        val canonical = canonicalVirtualPath(rawOrCanonicalPath)
        if (!isSharedStoragePath(canonical)) return false
        val rel = relativeFromSdcard(canonical)
        resolveDirectOsFile(canonical)?.let { return it.isDirectory }
        findSafDocument(canonical)?.let { return it.isDirectory }
        val safMountedPaths = linkedSafUris.map { extractTreeRelativePath(Uri.parse(it)) }
        if (rel.isEmpty() && linkedSafUris.isNotEmpty()) return true
        return safMountedPaths.any { it == rel || it.startsWith("$rel/") }
    }

    fun listEntries(rawOrCanonicalPath: String): Result<List<VirtualStorageEntry>> {
        val canonical = canonicalVirtualPath(rawOrCanonicalPath)
        val rel = relativeFromSdcard(canonical)

        // 1. Direct POSIX filesystem access first when All Files Access / legacy / direct readable dir exists
        val directDir = resolveDirectOsFile(canonical)
        if (directDir != null && directDir.isDirectory) {
            val osFiles = directDir.listFiles()
            if (osFiles != null) {
                val entries = osFiles.map { f ->
                    VirtualStorageEntry(
                        name = f.name,
                        isDirectory = f.isDirectory,
                        sizeBytes = if (f.isFile) f.length() else 0L,
                        lastModifiedMillis = f.lastModified(),
                        permissions = formatPerms(f)
                    )
                }
                return Result.success(
                    entries.sortedWith(compareBy<VirtualStorageEntry> { !it.isDirectory }.thenBy { it.name.lowercase() })
                )
            }
        }

        // 2. Fallback to persisted SAF tree for this exact path or subtree
        val safDoc = findSafDocument(canonical)
        if (safDoc != null && safDoc.isDirectory) {
            val entries = safDoc.listFiles().map { child ->
                VirtualStorageEntry(
                    name = child.name ?: "unnamed",
                    isDirectory = child.isDirectory,
                    sizeBytes = if (child.isFile) child.length() else 0L,
                    lastModifiedMillis = child.lastModified(),
                    permissions = if (child.isDirectory) "drwxrwx---" else "-rw-rw----"
                )
            }
            return Result.success(
                entries.sortedWith(compareBy<VirtualStorageEntry> { !it.isDirectory }.thenBy { it.name.lowercase() })
            )
        }

        // 3. Ancestor exposure only for mounted SAF subtrees (never fake ungranted directories)
        if (rel.isEmpty() && linkedSafUris.isNotEmpty()) {
            val safTop = linkedSafUris.mapNotNull { uriStr ->
                val treeRel = extractTreeRelativePath(Uri.parse(uriStr))
                treeRel.substringBefore('/').takeIf { it.isNotBlank() }
            }.distinct()
            if (safTop.isNotEmpty()) {
                return Result.success(
                    safTop.sorted().map { VirtualStorageEntry(it, true, 4096L, System.currentTimeMillis(), "drwxrwx---") }
                )
            }
        }
        val safChildren = linkedSafUris.mapNotNull { uriStr ->
            val treeRel = extractTreeRelativePath(Uri.parse(uriStr))
            if (rel.isNotEmpty() && treeRel.startsWith("$rel/")) {
                treeRel.removePrefix("$rel/").substringBefore('/')
            } else null
        }.distinct()
        if (safChildren.isNotEmpty()) {
            return Result.success(
                safChildren.sorted().map { VirtualStorageEntry(it, true, 4096L, System.currentTimeMillis(), "drwxrwx---") }
            )
        }

        val status = getStoragePermissionStatus()
        if (!status.hasAnyAccess) {
            return Result.failure(
                IllegalStateException(
                    "Permission denied accessing '$canonical'. Grant All Files Access (MANAGE_EXTERNAL_STORAGE) or run 'jcode-setup-storage' to link SAF."
                )
            )
        }
        return Result.failure(IllegalStateException("ls: cannot access '$canonical': No such file or directory"))
    }

    fun readBytes(rawOrCanonicalPath: String): Result<ByteArray> {
        val canonical = canonicalVirtualPath(rawOrCanonicalPath)
        val direct = resolveDirectOsFile(canonical)
        if (direct != null && direct.isFile) {
            return runCatching { direct.readBytes() }
        }
        findSafDocument(canonical)?.let { doc ->
            if (!doc.isFile) return Result.failure(IllegalStateException("'$canonical': Is a directory"))
            return runCatching {
                context.contentResolver.openInputStream(doc.uri)?.use { it.readBytes() }
                    ?: error("Cannot read SAF file '$canonical'.")
            }
        }
        return Result.failure(
            IllegalStateException("'$canonical': Permission denied or no such file. Grant All Files Access or run 'jcode-setup-storage'.")
        )
    }

    fun writeBytes(rawOrCanonicalPath: String, bytes: ByteArray, append: Boolean = false): Result<Unit> {
        val canonical = canonicalVirtualPath(rawOrCanonicalPath)
        val osTarget = resolveDirectOsFileForWrite(canonical)
        if (osTarget != null) {
            return runCatching {
                osTarget.parentFile?.mkdirs()
                if (append) osTarget.appendBytes(bytes) else osTarget.writeBytes(bytes)
            }
        }
        val existingDoc = findSafDocument(canonical)
        if (existingDoc != null) {
            return runCatching {
                val mode = if (append) "wa" else "wt"
                context.contentResolver.openOutputStream(existingDoc.uri, mode)?.use { it.write(bytes) }
                    ?: error("Cannot write SAF file '$canonical'.")
            }
        }
        findSafParentForCreate(canonical)?.let { (parentDoc, name) ->
            return runCatching {
                val created = parentDoc.createFile("application/octet-stream", name)
                    ?: error("Failed creating '$name' in SAF storage.")
                context.contentResolver.openOutputStream(created.uri, "wt")?.use { it.write(bytes) }
                    ?: error("Failed writing '$name' to SAF storage.")
            }
        }
        return Result.failure(
            IllegalStateException("Permission denied for '$canonical'. Grant All Files Access or run 'jcode-setup-storage' for SAF.")
        )
    }

    fun makeDirectory(rawOrCanonicalPath: String): Result<Unit> {
        val canonical = canonicalVirtualPath(rawOrCanonicalPath)
        if (exists(canonical)) return Result.failure(IllegalStateException("mkdir: '$canonical': File exists"))
        val osTarget = resolveDirectOsFileForWrite(canonical)
        if (osTarget != null) {
            return if (osTarget.exists() || osTarget.mkdirs()) Result.success(Unit)
            else Result.failure(IllegalStateException("mkdir: failed to create '$canonical'"))
        }
        findSafParentForCreate(canonical)?.let { (parentDoc, name) ->
            return runCatching {
                parentDoc.createDirectory(name) ?: error("Failed creating folder '$name' in SAF storage.")
                Unit
            }
        }
        return Result.failure(
            IllegalStateException("mkdir: '$canonical' denied. Grant All Files Access or run 'jcode-setup-storage'.")
        )
    }

    fun deleteEntry(rawOrCanonicalPath: String): Result<Unit> {
        val canonical = canonicalVirtualPath(rawOrCanonicalPath)
        if (canonical == CANON_SDCARD) {
            return Result.failure(IllegalStateException("rm: refusing to remove /storage/emulated/0"))
        }
        val direct = resolveDirectOsFileForWrite(canonical)
        if (direct != null && direct.exists()) {
            return if (direct.deleteRecursively()) Result.success(Unit)
            else Result.failure(IllegalStateException("rm: failed deleting '$canonical'"))
        }
        findSafDocument(canonical)?.let { doc ->
            return if (doc.delete()) Result.success(Unit)
            else Result.failure(IllegalStateException("rm: failed deleting '$canonical'"))
        }
        return Result.failure(IllegalStateException("rm: cannot remove '$canonical': No such file or directory or permission denied"))
    }

    fun formatStorageSummary(): String = buildString {
        val status = getStoragePermissionStatus()
        appendLine("Android Shared Storage Status:")
        appendLine("  All Files Access (MANAGE_EXTERNAL_STORAGE): ${if (status.hasAllFilesAccess) "GRANTED" else "NOT GRANTED"}")
        appendLine("  Legacy Read/Write Permission: ${if (status.hasLegacyReadWrite) "GRANTED" else "NOT GRANTED"}")
        appendLine("  Direct /storage/emulated/0: read=${status.directSdcardReadable}, write=${status.directSdcardWritable}")
        appendLine("  ~/storage symlinks (${status.symlinksActiveCount}/6 active):")
        appendLine("    /sdcard             -> $CANON_SDCARD")
        storageFolderMapping.forEach { (alias, sub) ->
            val target = if (sub.isEmpty()) CANON_SDCARD else "$CANON_SDCARD/$sub"
            appendLine("    ~/storage/${alias.padEnd(9)} -> $target")
        }
        if (linkedSafUris.isEmpty()) {
            append("  SAF Fallback Trees: (none linked)")
        } else {
            appendLine("  SAF Fallback Trees (${linkedSafUris.size}):")
            linkedSafUris.forEach { uriStr ->
                val rel = extractTreeRelativePath(Uri.parse(uriStr))
                appendLine("    - $CANON_SDCARD${if (rel.isBlank()) "" else "/$rel"}")
            }
        }
    }.trim()

    fun extractTreeRelativePath(treeUri: Uri): String {
        val rawDocId = runCatching { DocumentsContract.getTreeDocumentId(treeUri) }.getOrNull()
            ?: Uri.decode(treeUri.toString()).substringAfter("/tree/", "")
        if (rawDocId.isBlank()) return ""
        val parts = rawDocId.split(":", limit = 2)
        return parts.getOrNull(1).orEmpty().trim('/')
    }

    private fun navigateDoc(root: DocumentFile, relPath: String): DocumentFile? {
        if (relPath.isBlank()) return root
        var cur: DocumentFile = root
        for (segment in relPath.split('/').filter { it.isNotBlank() }) {
            cur = cur.findFile(segment) ?: return null
        }
        return cur
    }

    private fun formatPerms(file: File): String {
        val d = if (file.isDirectory) 'd' else '-'
        val r = if (file.canRead()) 'r' else '-'
        val w = if (file.canWrite()) 'w' else '-'
        val x = if (file.canExecute() || file.isDirectory) 'x' else '-'
        return "$d$r$w$x$r-$x$r-$x"
    }

    companion object {
        const val CANON_SDCARD = "/storage/emulated/0"
    }
}
