package com.example

import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.util.zip.GZIPOutputStream

/**
 * Builds genuine Debian `.deb` (`ar` + `control.tar.gz` + `data.tar.gz`) archives in memory
 * for Robolectric package manager and APT verification tests.
 */
object TestDebBuilder {

    data class DebArtifact(
        val packageName: String,
        val version: String,
        val architecture: String,
        val bytes: ByteArray,
        val sha256: String
    )

    fun buildDeb(
        packageName: String,
        version: String,
        architecture: String = "all",
        depends: List<String> = emptyList(),
        conflicts: List<String> = emptyList(),
        provides: List<String> = emptyList(),
        section: String = "utils",
        description: String = "Test Bionic package $packageName",
        files: Map<String, ByteArray> = emptyMap(),
        executablePaths: Set<String> = emptySet(),
        prefixInArchive: String = "data/data/com.jcode.editor/files/usr"
    ): DebArtifact {
        val totalKb = (files.values.sumOf { it.size } / 1024).coerceAtLeast(1)
        val controlText = buildString {
            appendLine("Package: $packageName")
            appendLine("Version: $version")
            appendLine("Architecture: $architecture")
            appendLine("Section: $section")
            appendLine("Installed-Size: $totalKb")
            if (depends.isNotEmpty()) appendLine("Depends: ${depends.joinToString(", ")}")
            if (conflicts.isNotEmpty()) appendLine("Conflicts: ${conflicts.joinToString(", ")}")
            if (provides.isNotEmpty()) appendLine("Provides: ${provides.joinToString(", ")}")
            appendLine("Description: $description")
        }

        val controlTarGz = gzipTar(
            listOf(
                TarInput("./control", controlText.toByteArray(Charsets.UTF_8), 0b110100100) // 0644
            )
        )

        val cleanPrefix = prefixInArchive.trim('/')
        val dataInputs = files.map { (rel, content) ->
            val normRel = rel.trimStart('/')
            val pathInTar = if (cleanPrefix.isEmpty()) "./$normRel" else "./$cleanPrefix/$normRel"
            val isExec = normRel in executablePaths || normRel.startsWith("bin/")
            val mode = if (isExec) 0b111101101 else 0b110100100 // 0755 vs 0644
            TarInput(pathInTar, content, mode)
        }
        val dataTarGz = gzipTar(dataInputs)

        val debOut = ByteArrayOutputStream()
        debOut.write("!<arch>\n".toByteArray(Charsets.US_ASCII))
        writeArMember(debOut, "debian-binary", "2.0\n".toByteArray(Charsets.US_ASCII))
        writeArMember(debOut, "control.tar.gz", controlTarGz)
        writeArMember(debOut, "data.tar.gz", dataTarGz)
        val bytes = debOut.toByteArray()
        return DebArtifact(
            packageName = packageName,
            version = version,
            architecture = architecture,
            bytes = bytes,
            sha256 = sha256Hex(bytes)
        )
    }

    fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private data class TarInput(
        val path: String,
        val bytes: ByteArray,
        val mode: Int
    )

    private fun writeArMember(out: ByteArrayOutputStream, name: String, data: ByteArray) {
        val header = ByteArray(60) { ' '.code.toByte() }
        val nameBytes = name.take(16).toByteArray(Charsets.US_ASCII)
        nameBytes.copyInto(header, 0)
        "0".toByteArray(Charsets.US_ASCII).copyInto(header, 16)
        "0".toByteArray(Charsets.US_ASCII).copyInto(header, 28)
        "0".toByteArray(Charsets.US_ASCII).copyInto(header, 34)
        "100644".toByteArray(Charsets.US_ASCII).copyInto(header, 40)
        data.size.toString().toByteArray(Charsets.US_ASCII).copyInto(header, 48)
        header[58] = '`'.code.toByte()
        header[59] = '\n'.code.toByte()

        out.write(header)
        out.write(data)
        if (data.size % 2 == 1) {
            out.write('\n'.code)
        }
    }

    private fun gzipTar(entries: List<TarInput>): ByteArray {
        val baos = ByteArrayOutputStream()
        GZIPOutputStream(baos).use { gz ->
            for (e in entries) {
                val pathBytes = e.path.toByteArray(Charsets.UTF_8)
                val header = ByteArray(512)
                if (pathBytes.size <= 100) {
                    pathBytes.copyInto(header, 0)
                } else {
                    val split = e.path.lastIndexOf('/')
                    val prefix = e.path.substring(0, split).take(155).toByteArray(Charsets.UTF_8)
                    val base = e.path.substring(split + 1).take(100).toByteArray(Charsets.UTF_8)
                    base.copyInto(header, 0)
                    prefix.copyInto(header, 345)
                }
                writeOctal(header, 100, 8, e.mode.toString(8))
                writeOctal(header, 108, 8, "0")
                writeOctal(header, 116, 8, "0")
                writeOctal(header, 124, 12, e.bytes.size.toLong().toString(8))
                writeOctal(header, 136, 12, (System.currentTimeMillis() / 1000L).toString(8))
                for (i in 148 until 156) header[i] = ' '.code.toByte()
                header[156] = '0'.code.toByte()
                "ustar\u000000".toByteArray(Charsets.US_ASCII).copyInto(header, 257)
                val chk = header.sumOf { it.toInt() and 0xFF }
                chk.toString(8).padStart(6, '0').toByteArray(Charsets.US_ASCII).copyInto(header, 148)
                header[154] = 0
                header[155] = ' '.code.toByte()

                gz.write(header)
                if (e.bytes.isNotEmpty()) {
                    gz.write(e.bytes)
                    val pad = (512 - (e.bytes.size % 512)) % 512
                    if (pad > 0) gz.write(ByteArray(pad))
                }
            }
            gz.write(ByteArray(1024))
        }
        return baos.toByteArray()
    }

    private fun writeOctal(buf: ByteArray, offset: Int, len: Int, octal: String) {
        val bytes = octal.takeLast(len - 1).padStart(len - 1, '0').toByteArray(Charsets.US_ASCII)
        bytes.copyInto(buf, offset)
        buf[offset + len - 1] = 0
    }
}
