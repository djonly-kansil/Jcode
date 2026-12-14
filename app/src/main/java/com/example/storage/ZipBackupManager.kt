package com.example.storage

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

data class BackupSummary(
    val filesProcessed: Int,
    val excludedEntries: Int
)

class ZipBackupManager {

    private val excludedFileNames = setOf(
        "credentials.enc.json",
        "jcode_encrypted_credentials.xml",
        ".jcode_tokens",
        ".netrc",
        ".npmrc"
    )

    private val excludedDirectories = setOf(
        "jcode_credentials",
        ".jcode_secrets"
    )

    suspend fun exportProjectToZip(
        projectDir: File,
        outputStream: OutputStream
    ): Result<BackupSummary> = withContext(Dispatchers.IO) {
        runCatching {
            val rootCanonical = projectDir.canonicalFile
            require(rootCanonical.exists() && rootCanonical.isDirectory) {
                "Project directory does not exist."
            }
            var exportedCount = 0
            var excludedCount = 0

            ZipOutputStream(BufferedOutputStream(outputStream)).use { zos ->
                fun walk(current: File) {
                    val children = current.listFiles() ?: return
                    for (child in children) {
                        val name = child.name
                        if (child.isDirectory && name in excludedDirectories) {
                            excludedCount++
                            continue
                        }
                        if (child.isFile && shouldExcludeFile(name)) {
                            excludedCount++
                            continue
                        }
                        val rel = child.canonicalFile.relativeTo(rootCanonical).invariantSeparatorsPath
                        if (child.isDirectory) {
                            zos.putNextEntry(ZipEntry("$rel/"))
                            zos.closeEntry()
                            walk(child)
                        } else {
                            zos.putNextEntry(ZipEntry(rel))
                            BufferedInputStream(child.inputStream()).use { input ->
                                input.copyTo(zos)
                            }
                            zos.closeEntry()
                            exportedCount++
                        }
                    }
                }
                walk(rootCanonical)
            }
            BackupSummary(filesProcessed = exportedCount, excludedEntries = excludedCount)
        }
    }

    suspend fun restoreProjectFromZip(
        inputStream: InputStream,
        targetProjectDir: File
    ): Result<BackupSummary> = withContext(Dispatchers.IO) {
        runCatching {
            if (!targetProjectDir.exists()) targetProjectDir.mkdirs()
            val targetCanonical = targetProjectDir.canonicalFile
            val targetPrefix = targetCanonical.canonicalPath + File.separator

            var restoredCount = 0
            var excludedCount = 0

            ZipInputStream(BufferedInputStream(inputStream)).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    val entryName = entry.name.replace('\\', '/')
                    val leafName = entryName.trimEnd('/').substringAfterLast('/')
                    if (shouldExcludeFile(leafName) || leafName in excludedDirectories) {
                        excludedCount++
                        zis.closeEntry()
                        entry = zis.nextEntry
                        continue
                    }

                    val outFile = File(targetCanonical, entryName).canonicalFile
                    if (outFile.canonicalPath != targetCanonical.canonicalPath &&
                        !outFile.canonicalPath.startsWith(targetPrefix)
                    ) {
                        throw SecurityException("Blocked unsafe ZIP entry path: $entryName")
                    }

                    if (entry.isDirectory) {
                        outFile.mkdirs()
                    } else {
                        outFile.parentFile?.mkdirs()
                        outFile.outputStream().use { output ->
                            zis.copyTo(output)
                        }
                        restoredCount++
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }
            BackupSummary(filesProcessed = restoredCount, excludedEntries = excludedCount)
        }
    }

    private fun shouldExcludeFile(fileName: String): Boolean {
        val lower = fileName.lowercase()
        return lower in excludedFileNames || lower.endsWith(".jks") || lower.endsWith(".keystore")
    }
}
