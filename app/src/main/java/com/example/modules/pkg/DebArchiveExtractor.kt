package com.example.modules.pkg

import android.system.Os
import org.tukaani.xz.XZInputStream
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.zip.GZIPInputStream

data class DebControlMetadata(
    val packageName: String,
    val version: String,
    val architecture: String = "aarch64",
    val depends: List<String> = emptyList(),
    val conflicts: List<String> = emptyList(),
    val provides: List<String> = emptyList(),
    val section: String = "misc",
    val description: String = "",
    val installedSizeBytes: Long = 0L,
    val rawControlText: String = ""
)

data class DebInstallOutcome(
    val control: DebControlMetadata,
    val extractedRelativeFiles: List<String>,
    val totalBytesWritten: Long
)

/**
 * Pure Kotlin/JVM parser & extractor for Debian `.deb` (`ar`) archives containing
 * `debian-binary`, `control.tar(.gz|.xz)`, and `data.tar(.gz|.xz)` targeting JCode's `$PREFIX`.
 */
object DebArchiveExtractor {

    private val AR_MAGIC = "!<arch>\n".toByteArray(Charsets.US_ASCII)

    fun extractToPrefix(debBytes: ByteArray, prefixDir: File): DebInstallOutcome {
        val members = parseArArchive(debBytes)
        val debianBinary = members["debian-binary"]?.toString(Charsets.UTF_8)?.trim()
            ?: error("Invalid .deb archive: missing 'debian-binary' member.")
        require(debianBinary.startsWith("2.")) {
            "Unsupported .deb format version '$debianBinary' (expected 2.x)."
        }

        val controlMember = members.entries.firstOrNull { it.key.startsWith("control.tar") }
            ?: error("Invalid .deb archive: missing 'control.tar*' member.")
        val dataMember = members.entries.firstOrNull { it.key.startsWith("data.tar") }
            ?: error("Invalid .deb archive: missing 'data.tar*' member.")

        val controlText = extractControlFileText(controlMember.key, controlMember.value)
            ?: error("Invalid .deb archive: missing 'control' file inside ${controlMember.key}.")
        val control = parseControlMetadata(controlText)

        prefixDir.mkdirs()
        val prefixCan = prefixDir.canonicalFile
        val extractedRelativePaths = mutableListOf<String>()
        var bytesWritten = 0L

        openTarStream(dataMember.key, dataMember.value).use { tarIn ->
            readTarEntries(tarIn) { entry ->
                val relPath = normalizePrefixRelativePath(entry.name)
                if (relPath.isEmpty()) return@readTarEntries

                val destFile = File(prefixCan, relPath)
                val destParentCan = destFile.parentFile?.canonicalFile
                val normalizedDestPath = destFile.toPath().normalize()
                val normalizedRootPath = prefixCan.toPath().normalize()
                require(normalizedDestPath.startsWith(normalizedRootPath)) {
                    "Blocked unsafe path traversal in .deb: '${entry.name}'"
                }

                when (entry.typeFlag) {
                    '5' -> destFile.mkdirs()
                    '2' -> {
                        destFile.parentFile?.mkdirs()
                        if (destFile.exists()) destFile.delete()
                        val symlinkCreated = runCatching {
                            Os.symlink(entry.linkName, destFile.absolutePath)
                            true
                        }.getOrDefault(false)
                        if (!symlinkCreated) {
                            val linkTargetFile = if (entry.linkName.startsWith("/")) {
                                File(prefixCan, normalizePrefixRelativePath(entry.linkName))
                            } else {
                                File(destParentCan ?: prefixCan, entry.linkName)
                            }
                            if (linkTargetFile.isFile) {
                                linkTargetFile.copyTo(destFile, overwrite = true)
                                if (linkTargetFile.canExecute()) destFile.setExecutable(true, false)
                            }
                        }
                        extractedRelativePaths += relPath
                    }
                    '1' -> {
                        destFile.parentFile?.mkdirs()
                        val targetRel = normalizePrefixRelativePath(entry.linkName)
                        val targetFile = File(prefixCan, targetRel)
                        if (targetFile.isFile) {
                            targetFile.copyTo(destFile, overwrite = true)
                            if (targetFile.canExecute()) destFile.setExecutable(true, false)
                            extractedRelativePaths += relPath
                        }
                    }
                    '0', '\u0000' -> {
                        destFile.parentFile?.mkdirs()
                        destFile.writeBytes(entry.content)
                        bytesWritten += entry.content.size.toLong()
                        val isExec = (entry.mode and 0b001001001) != 0 || relPath.startsWith("bin/") || relPath.startsWith("libexec/")
                        destFile.setExecutable(isExec, false)
                        extractedRelativePaths += relPath
                    }
                }
            }
        }

        val resolvedSize = if (control.installedSizeBytes > 0L) control.installedSizeBytes else bytesWritten
        return DebInstallOutcome(
            control = control.copy(installedSizeBytes = resolvedSize),
            extractedRelativeFiles = extractedRelativePaths.distinct().sorted(),
            totalBytesWritten = bytesWritten
        )
    }

    fun inspectControlOnly(debBytes: ByteArray): DebControlMetadata {
        val members = parseArArchive(debBytes)
        val controlMember = members.entries.firstOrNull { it.key.startsWith("control.tar") }
            ?: error("Invalid .deb archive: missing 'control.tar*' member.")
        val controlText = extractControlFileText(controlMember.key, controlMember.value)
            ?: error("Invalid .deb archive: missing 'control' metadata.")
        return parseControlMetadata(controlText)
    }

    private fun parseArArchive(debBytes: ByteArray): Map<String, ByteArray> {
        require(debBytes.size >= AR_MAGIC.size && debBytes.copyOfRange(0, AR_MAGIC.size).contentEquals(AR_MAGIC)) {
            "Not a Debian .deb archive (invalid ar magic header)."
        }
        val members = LinkedHashMap<String, ByteArray>()
        var offset = AR_MAGIC.size
        while (offset + 60 <= debBytes.size) {
            val header = debBytes.copyOfRange(offset, offset + 60)
            offset += 60
            if (header[58] != '`'.code.toByte() || header[59] != '\n'.code.toByte()) {
                error("Corrupt ar member header inside .deb archive at offset $offset.")
            }
            var rawName = String(header, 0, 16, Charsets.US_ASCII).trimEnd(' ')
            val sizeStr = String(header, 48, 10, Charsets.US_ASCII).trim()
            var size = sizeStr.toIntOrNull()
                ?: error("Invalid ar member size '$sizeStr' in .deb archive.")

            if (rawName.startsWith("#1/")) {
                val extLen = rawName.removePrefix("#1/").toIntOrNull() ?: 0
                if (extLen > 0 && offset + extLen <= debBytes.size && size >= extLen) {
                    rawName = String(debBytes, offset, extLen, Charsets.UTF_8).trimEnd('\u0000')
                    offset += extLen
                    size -= extLen
                }
            } else if (rawName.endsWith("/")) {
                rawName = rawName.dropLast(1)
            }

            require(offset + size <= debBytes.size) {
                "Truncated .deb member '$rawName' (expected $size bytes)."
            }
            members[rawName] = debBytes.copyOfRange(offset, offset + size)
            offset += size
            if (size % 2 == 1 && offset < debBytes.size) {
                offset += 1 // ar 2-byte alignment padding
            }
        }
        return members
    }

    private fun extractControlFileText(memberName: String, memberBytes: ByteArray): String? {
        var foundText: String? = null
        openTarStream(memberName, memberBytes).use { tarIn ->
            readTarEntries(tarIn) { entry ->
                val clean = entry.name.removePrefix("./").trim('/')
                if (clean == "control" && (entry.typeFlag == '0' || entry.typeFlag == '\u0000')) {
                    foundText = entry.content.toString(Charsets.UTF_8)
                }
            }
        }
        return foundText
    }

    private fun parseControlMetadata(rawText: String): DebControlMetadata {
        val fields = LinkedHashMap<String, String>()
        var lastKey: String? = null
        for (line in rawText.replace("\r\n", "\n").lines()) {
            if (line.startsWith(" ") || line.startsWith("\t")) {
                if (lastKey != null) {
                    fields[lastKey] = fields[lastKey].orEmpty() + "\n" + line.trim()
                }
            } else {
                val colon = line.indexOf(':')
                if (colon > 0) {
                    val key = line.substring(0, colon).trim()
                    val value = line.substring(colon + 1).trim()
                    fields[key] = value
                    lastKey = key
                }
            }
        }
        val pkgName = fields["Package"].orEmpty().trim()
        val version = fields["Version"].orEmpty().trim()
        require(pkgName.isNotBlank() && version.isNotBlank()) {
            "Malformed Debian control file: missing Package or Version."
        }
        val depends = fields["Depends"]
            ?.split(',')
            ?.mapNotNull { part -> part.substringBefore('|').substringBefore('(').substringBefore(':').trim().takeIf { it.isNotEmpty() } }
            .orEmpty()
        val conflicts = fields["Conflicts"]
            ?.split(',')
            ?.mapNotNull { it.substringBefore('(').substringBefore(':').trim().takeIf { s -> s.isNotEmpty() } }
            .orEmpty()
        val provides = fields["Provides"]
            ?.split(',')
            ?.mapNotNull { it.substringBefore('(').substringBefore(':').trim().takeIf { s -> s.isNotEmpty() } }
            .orEmpty()
        val installedSizeKb = fields["Installed-Size"]?.toLongOrNull() ?: 0L

        return DebControlMetadata(
            packageName = pkgName,
            version = version,
            architecture = fields["Architecture"]?.trim().orEmpty().ifBlank { "aarch64" },
            depends = depends,
            conflicts = conflicts,
            provides = provides,
            section = fields["Section"]?.trim().orEmpty().ifBlank { "misc" },
            description = fields["Description"]?.lines()?.firstOrNull().orEmpty(),
            installedSizeBytes = installedSizeKb * 1024L,
            rawControlText = rawText
        )
    }

    private fun openTarStream(memberName: String, bytes: ByteArray): InputStream {
        val raw = BufferedInputStream(ByteArrayInputStream(bytes))
        return when {
            memberName.endsWith(".xz", ignoreCase = true) || isXzMagic(bytes) -> XZInputStream(raw)
            memberName.endsWith(".gz", ignoreCase = true) || isGzipMagic(bytes) -> GZIPInputStream(raw)
            memberName.endsWith(".tar", ignoreCase = true) -> raw
            else -> error("Unsupported .deb compression container '$memberName' (supported: .tar, .tar.gz, .tar.xz).")
        }
    }

    private fun isGzipMagic(bytes: ByteArray): Boolean =
        bytes.size >= 2 && (bytes[0].toInt() and 0xFF) == 0x1F && (bytes[1].toInt() and 0xFF) == 0x8B

    private fun isXzMagic(bytes: ByteArray): Boolean =
        bytes.size >= 6 &&
            (bytes[0].toInt() and 0xFF) == 0xFD &&
            bytes[1] == '7'.code.toByte() &&
            bytes[2] == 'z'.code.toByte() &&
            bytes[3] == 'X'.code.toByte() &&
            bytes[4] == 'Z'.code.toByte() &&
            bytes[5] == 0x00.toByte()

    private data class TarEntry(
        val name: String,
        val linkName: String,
        val mode: Int,
        val typeFlag: Char,
        val content: ByteArray
    )

    private fun readTarEntries(stream: InputStream, onEntry: (TarEntry) -> Unit) {
        val header = ByteArray(512)
        var nextLongName: String? = null
        var nextLongLink: String? = null
        var paxPath: String? = null
        var paxLinkPath: String? = null

        while (true) {
            val read = readFully(stream, header)
            if (read < 512 || header.all { it == 0.toByte() }) break

            val baseName = parseNullTerminated(header, 0, 100)
            val prefix = parseNullTerminated(header, 345, 155)
            val ustarName = if (prefix.isNotEmpty()) "$prefix/$baseName" else baseName
            val mode = parseOctal(header, 100, 8).toInt()
            val size = parseOctal(header, 124, 12)
            val typeFlag = header[156].toInt().toChar()
            val ustarLink = parseNullTerminated(header, 157, 100)

            val content = readExactBytes(stream, size)
            val pad = ((512L - (size % 512L)) % 512L).toInt()
            if (pad > 0) readExactBytes(stream, pad.toLong())

            when (typeFlag) {
                'L' -> {
                    nextLongName = content.toString(Charsets.UTF_8).trimEnd('\u0000')
                    continue
                }
                'K' -> {
                    nextLongLink = content.toString(Charsets.UTF_8).trimEnd('\u0000')
                    continue
                }
                'x' -> {
                    val paxFields = parsePaxHeaders(content.toString(Charsets.UTF_8))
                    paxFields["path"]?.let { paxPath = it }
                    paxFields["linkpath"]?.let { paxLinkPath = it }
                    continue
                }
                'g' -> continue
            }

            val finalName = paxPath ?: nextLongName ?: ustarName
            val finalLink = paxLinkPath ?: nextLongLink ?: ustarLink
            nextLongName = null
            nextLongLink = null
            paxPath = null
            paxLinkPath = null

            if (finalName.isBlank()) continue
            onEntry(TarEntry(finalName, finalLink, mode, typeFlag, content))
        }
    }

    private fun parsePaxHeaders(raw: String): Map<String, String> {
        val map = mutableMapOf<String, String>()
        for (line in raw.lines()) {
            val sp = line.indexOf(' ')
            if (sp <= 0) continue
            val kv = line.substring(sp + 1)
            val eq = kv.indexOf('=')
            if (eq > 0) {
                map[kv.substring(0, eq)] = kv.substring(eq + 1)
            }
        }
        return map
    }

    private fun readExactBytes(stream: InputStream, size: Long): ByteArray {
        if (size <= 0L) return ByteArray(0)
        val out = ByteArrayOutputStream(size.toInt().coerceAtMost(65_536))
        val buf = ByteArray(8192)
        var remaining = size
        while (remaining > 0L) {
            val toRead = minOf(buf.size.toLong(), remaining).toInt()
            val n = stream.read(buf, 0, toRead)
            if (n <= 0) break
            out.write(buf, 0, n)
            remaining -= n
        }
        return out.toByteArray()
    }

    private fun readFully(stream: InputStream, buf: ByteArray): Int {
        var total = 0
        while (total < buf.size) {
            val n = stream.read(buf, total, buf.size - total)
            if (n <= 0) break
            total += n
        }
        return total
    }

    private fun parseNullTerminated(buf: ByteArray, offset: Int, len: Int): String {
        var end = offset
        val limit = (offset + len).coerceAtMost(buf.size)
        while (end < limit && buf[end] != 0.toByte()) end++
        return String(buf, offset, end - offset, Charsets.UTF_8)
    }

    private fun parseOctal(buf: ByteArray, offset: Int, len: Int): Long {
        val raw = parseNullTerminated(buf, offset, len).trim()
        if (raw.isEmpty()) return 0L
        return raw.toLongOrNull(8) ?: 0L
    }

    private fun normalizePrefixRelativePath(rawName: String): String {
        var p = rawName.trim().replace('\\', '/')
        while (p.startsWith("./")) p = p.removePrefix("./")
        p = p.trimStart('/')
        val appPrefixes = listOf(
            "data/data/com.jcode.editor/files/usr/",
            "data/user/0/com.jcode.editor/files/usr/",
            "data/data/com.termux/files/usr/",
            "usr/"
        )
        for (ap in appPrefixes) {
            if (p.startsWith(ap)) {
                p = p.removePrefix(ap)
                break
            } else if (p == ap.trimEnd('/')) {
                return ""
            }
        }
        return p.trim('/')
    }
}
