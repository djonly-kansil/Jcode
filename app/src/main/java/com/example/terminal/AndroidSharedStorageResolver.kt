package com.example.terminal

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import java.io.File

data class VirtualStorageEntry(
    val name: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val lastModifiedMillis: Long,
    val permissions: String
)

/**
 * Resolves and bridges Android shared storage paths (`/sdcard`, `/storage/emulated/0`,
 * `~/storage/shared`, `~/storage/downloads`, `documents`, `pictures`, `movies`, `music`)
 * via direct filesystem access when permitted and persisted SAF DocumentFile trees otherwise.
 */
class AndroidSharedStorageResolver(
    private val context: Context,
    private val homeDir: File
) {
    private val knownTopFolders = listOf("Download", "Documents", "Pictures", "Movies", "Music")

    private val storageAliases: Map<String, String>
        get() {
            val homeCanon = runCatching { homeDir.canonicalPath }.getOrElse { homeDir.absolutePath }
            return linkedMapOf(
                "$homeCanon/storage/shared" to "",
                "$homeCanon/storage/downloads" to "Download",
                "$homeCanon/storage/documents" to "Documents",
                "$homeCanon/storage/pictures" to "Pictures",
                "$homeCanon/storage/movies" to "Movies",
                "$homeCanon/storage/music" to "Music"
            )
        }

    @Volatile
    private var linkedSafUris: List<String> = emptyList()

    fun updateLinkedSafUris(uris: List<String>) {
        linkedSafUris = uris
    }

    fun getLinkedSafUris(): List<String> = linkedSafUris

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

        // Normalize '.' and '..' segments
        val parts = mutableListOf<String>()
        raw.split('/').forEach { seg ->
            when (seg) {
                "", "." -> Unit
                ".." -> if (parts.isNotEmpty()) parts.removeAt(parts.lastIndex)
                else -> parts += seg
            }
        }
        val normalized = "/" + parts.joinToString("/")

        // Normalize /sdcard -> /storage/emulated/0
        if (normalized == "/sdcard") return CANON_SDCARD
        if (normalized.startsWith("/sdcard/")) {
            return "$CANON_SDCARD/${normalized.removePrefix("/sdcard/")}"
        }

        // Normalize ~/storage/* aliases
        for ((aliasPrefix, sub) in storageAliases) {
            if (normalized == aliasPrefix) {
                return if (sub.isEmpty()) CANON_SDCARD else "$CANON_SDCARD/$sub"
            }
            if (normalized.startsWith("$aliasPrefix/")) {
                val tail = normalized.removePrefix("$aliasPrefix/")
                return if (sub.isEmpty()) "$CANON_SDCARD/$tail" else "$CANON_SDCARD/$sub/$tail"
            }
        }

        // Also map Environment.getExternalStorageDirectory() if different (e.g. Robolectric shadow)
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
        val rel = relativeFromSdcard(rawOrCanonicalPath)
        val candidates = buildList {
            runCatching { Environment.getExternalStorageDirectory() }.getOrNull()?.let { ext ->
                add(if (rel.isBlank()) ext else File(ext, rel))
            }
            val direct = File(if (rel.isBlank()) CANON_SDCARD else "$CANON_SDCARD/$rel")
            add(direct)
        }.distinctBy { it.absolutePath }
        return candidates.firstOrNull { f ->
            runCatching { f.exists() && f.canRead() }.getOrDefault(false)
        }
    }

    fun findSafDocument(rawOrCanonicalPath: String): DocumentFile? {
        val rel = relativeFromSdcard(rawOrCanonicalPath)
        val safRoots = linkedSafUris.mapNotNull { uriStr ->
            val uri = Uri.parse(uriStr)
            val treeRel = extractTreeRelativePath(uri)
            val doc = DocumentFile.fromTreeUri(context, uri)
            if (doc != null && doc.exists()) Triple(uri, treeRel, doc) else null
        }
        // Match deepest mounted SAF root first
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
        if (rel.isEmpty()) return true
        if (knownTopFolders.any { it.equals(rel, ignoreCase = false) }) return true
        if (resolveDirectOsFile(canonical) != null) return true
        if (findSafDocument(canonical) != null) return true
        // Check if it's an ancestor directory of a mounted SAF URI
        val safMountedPaths = linkedSafUris.map { extractTreeRelativePath(Uri.parse(it)) }
        return safMountedPaths.any { it == rel || it.startsWith("$rel/") }
    }

    fun isDirectory(rawOrCanonicalPath: String): Boolean {
        val canonical = canonicalVirtualPath(rawOrCanonicalPath)
        if (!isSharedStoragePath(canonical)) return false
        val rel = relativeFromSdcard(canonical)
        if (rel.isEmpty()) return true
        if (knownTopFolders.any { it == rel }) return true
        resolveDirectOsFile(canonical)?.let { return it.isDirectory }
        findSafDocument(canonical)?.let { return it.isDirectory }
        val safMountedPaths = linkedSafUris.map { extractTreeRelativePath(Uri.parse(it)) }
        return safMountedPaths.any { it == rel || it.startsWith("$rel/") }
    }

    fun listEntries(rawOrCanonicalPath: String): Result<List<VirtualStorageEntry>> {
        val canonical = canonicalVirtualPath(rawOrCanonicalPath)
        val rel = relativeFromSdcard(canonical)

        // 1. Try SAF tree first if mounted for this exact path or subtree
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
            return Result.success(entries.sortedWith(compareBy<VirtualStorageEntry> { !it.isDirectory }.thenBy { it.name.lowercase() }))
        }

        // 2. Try direct OS directory if readable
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
                }.toMutableList()
                // At /storage/emulated/0 root, ensure standard Android media folders appear cleanly
                if (rel.isEmpty()) {
                    knownTopFolders.forEach { folder ->
                        if (entries.none { it.name == folder }) {
                            entries += VirtualStorageEntry(folder, true, 4096L, System.currentTimeMillis(), "drwxrwx---")
                        }
                    }
                }
                return Result.success(entries.sortedWith(compareBy<VirtualStorageEntry> { !it.isDirectory }.thenBy { it.name.lowercase() }))
            }
        }

        // 3. Fallback for /storage/emulated/0 root & known folders when Android Scoped Storage blocks direct readdir
        if (rel.isEmpty()) {
            val fallback = linkedMapOf<String, VirtualStorageEntry>()
            knownTopFolders.forEach { folder ->
                fallback[folder] = VirtualStorageEntry(folder, true, 4096L, System.currentTimeMillis(), "drwxrwx---")
            }
            linkedSafUris.forEach { uriStr ->
                val treeRel = extractTreeRelativePath(Uri.parse(uriStr))
                val top = treeRel.substringBefore('/').takeIf { it.isNotBlank() }
                if (top != null) {
                    fallback[top] = VirtualStorageEntry(top, true, 4096L, System.currentTimeMillis(), "drwxrwx---")
                }
            }
            return Result.success(fallback.values.sortedBy { it.name.lowercase() })
        }

        // If rel is a known ancestor of a linked SAF folder, expose the next path segment
        val safChildren = linkedSafUris.mapNotNull { uriStr ->
            val treeRel = extractTreeRelativePath(Uri.parse(uriStr))
            if (treeRel.startsWith("$rel/")) {
                treeRel.removePrefix("$rel/").substringBefore('/')
            } else null
        }.distinct()
        if (safChildren.isNotEmpty()) {
            return Result.success(
                safChildren.map { VirtualStorageEntry(it, true, 4096L, System.currentTimeMillis(), "drwxrwx---") }
            )
        }

        if (knownTopFolders.any { it == rel }) {
            return Result.failure(
                IllegalStateException("Folder '$canonical' requires Android SAF access. Run 'termux-setup-storage' to grant folder access.")
            )
        }
        return Result.failure(IllegalStateException("ls: cannot access '$canonical': No such file or directory"))
    }

    fun readBytes(rawOrCanonicalPath: String): Result<ByteArray> {
        val canonical = canonicalVirtualPath(rawOrCanonicalPath)
        findSafDocument(canonical)?.let { doc ->
            if (!doc.isFile) return Result.failure(IllegalStateException("'$canonical': Is a directory"))
            return runCatching {
                context.contentResolver.openInputStream(doc.uri)?.use { it.readBytes() }
                    ?: error("Cannot read SAF file '$canonical'.")
            }
        }
        val direct = resolveDirectOsFile(canonical)
        if (direct != null && direct.isFile) {
            return runCatching { direct.readBytes() }
        }
        return Result.failure(IllegalStateException("'$canonical': No such file or run 'termux-setup-storage' to grant SAF access."))
    }

    fun writeBytes(rawOrCanonicalPath: String, bytes: ByteArray, append: Boolean = false): Result<Unit> {
        val canonical = canonicalVirtualPath(rawOrCanonicalPath)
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
        val rel = relativeFromSdcard(canonical)
        val extRoot = runCatching { Environment.getExternalStorageDirectory() }.getOrNull()
        val osTarget = if (extRoot != null && extRoot.canWrite()) {
            if (rel.isBlank()) extRoot else File(extRoot, rel)
        } else {
            val f = File(canonical)
            if (f.parentFile?.canWrite() == true) f else null
        }
        if (osTarget != null) {
            return runCatching {
                osTarget.parentFile?.mkdirs()
                if (append) osTarget.appendBytes(bytes) else osTarget.writeBytes(bytes)
            }
        }
        return Result.failure(
            IllegalStateException("Permission denied for '$canonical'. Run 'termux-setup-storage' to grant SAF folder access.")
        )
    }

    fun makeDirectory(rawOrCanonicalPath: String): Result<Unit> {
        val canonical = canonicalVirtualPath(rawOrCanonicalPath)
        if (exists(canonical)) return Result.failure(IllegalStateException("mkdir: '$canonical': File exists"))
        findSafParentForCreate(canonical)?.let { (parentDoc, name) ->
            return runCatching {
                parentDoc.createDirectory(name) ?: error("Failed creating folder '$name' in SAF storage.")
                Unit
            }
        }
        val rel = relativeFromSdcard(canonical)
        val extRoot = runCatching { Environment.getExternalStorageDirectory() }.getOrNull()
        val osTarget = if (extRoot != null && extRoot.canWrite()) File(extRoot, rel) else File(canonical)
        if (osTarget.parentFile?.canWrite() == true || osTarget.mkdirs()) {
            return if (osTarget.exists() || osTarget.mkdirs()) Result.success(Unit)
            else Result.failure(IllegalStateException("mkdir: failed to create '$canonical'"))
        }
        return Result.failure(IllegalStateException("mkdir: '$canonical' requires SAF access. Run 'termux-setup-storage'."))
    }

    fun deleteEntry(rawOrCanonicalPath: String): Result<Unit> {
        val canonical = canonicalVirtualPath(rawOrCanonicalPath)
        if (canonical == CANON_SDCARD) {
            return Result.failure(IllegalStateException("rm: refusing to remove /storage/emulated/0"))
        }
        findSafDocument(canonical)?.let { doc ->
            return if (doc.delete()) Result.success(Unit)
            else Result.failure(IllegalStateException("rm: failed deleting '$canonical'"))
        }
        val direct = resolveDirectOsFile(canonical)
        if (direct != null && direct.exists()) {
            return if (direct.deleteRecursively()) Result.success(Unit)
            else Result.failure(IllegalStateException("rm: failed deleting '$canonical'"))
        }
        return Result.failure(IllegalStateException("rm: cannot remove '$canonical': No such file or directory"))
    }

    fun formatStorageSummary(): String = buildString {
        appendLine("Android Shared Storage Integration (SAF + Scoped Storage):")
        appendLine("  /sdcard            -> $CANON_SDCARD")
        appendLine("  ~/storage/shared   -> $CANON_SDCARD")
        appendLine("  ~/storage/downloads-> $CANON_SDCARD/Download")
        appendLine("  ~/storage/documents-> $CANON_SDCARD/Documents")
        appendLine("  ~/storage/pictures -> $CANON_SDCARD/Pictures")
        appendLine("  ~/storage/movies   -> $CANON_SDCARD/Movies")
        appendLine("  ~/storage/music    -> $CANON_SDCARD/Music")
        if (linkedSafUris.isEmpty()) {
            append("Linked SAF trees: (none yet — run 'termux-setup-storage' to grant folder access)")
        } else {
            appendLine("Linked SAF trees (${linkedSafUris.size}):")
            linkedSafUris.forEach { uriStr ->
                val rel = extractTreeRelativePath(Uri.parse(uriStr))
                appendLine("  ✓ $CANON_SDCARD/${rel.ifBlank { "" }}")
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
