package com.example.modules.pkg

import android.os.Build
import com.example.core.model.InstalledPkgRecord
import com.example.core.model.PkgDatabaseSnapshot
import com.example.core.model.PkgInstallStatus
import com.example.core.model.PkgPackageMetadata
import com.example.core.model.PkgRepositoryConfig
import com.example.terminal.TermuxEnvironmentInitializer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.security.MessageDigest
import java.util.zip.GZIPInputStream

@Serializable
private data class PkgDbDisk(
    val repositories: List<PkgRepositoryConfig> = emptyList(),
    val repoIndex: List<PkgPackageMetadata> = emptyList(),
    val installed: Map<String, InstalledPkgRecord> = emptyMap(),
    val lastSyncMillis: Long = 0L,
    val lastSyncMessage: String = ""
)

data class PkgCommandResult(
    val success: Boolean,
    val output: String = "",
    val error: String = ""
)

data class PkgDependencyPlan(
    val orderedPackages: List<PkgPackageMetadata>,
    val conflicts: List<String>,
    val missingDependencies: List<String>,
    val incompatiblePackages: List<String>
)

class TermuxPackageManager(
    private val appFilesDir: File,
    private val httpClient: OkHttpClient = OkHttpClient(),
    private val nativeLibraryDir: File? = null
) {
    private val pkgRootDir = File(appFilesDir, "jcode_pkg").apply { mkdirs() }
    private val prefixDir = File(appFilesDir, "usr").apply { mkdirs() }
    private val prefixBinDir = File(prefixDir, "bin").apply { mkdirs() }
    private val prefixLibDir = File(prefixDir, "lib").apply { mkdirs() }
    private val prefixEtcDir = File(prefixDir, "etc").apply { mkdirs() }
    private val dbFile = File(pkgRootDir, "pkg_database.json")
    private val dpkgDir = File(prefixDir, "var/lib/dpkg").apply { mkdirs() }
    private val dpkgInfoDir = File(dpkgDir, "info").apply { mkdirs() }
    private val dpkgStatusFile = File(dpkgDir, "status")
    private val cacheDir = File(prefixDir, "var/cache/apt/archives").apply { mkdirs() }
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true }

    private val _snapshotFlow = MutableStateFlow(buildSnapshot(loadOrInitDb()))
    val snapshotFlow: StateFlow<PkgDatabaseSnapshot> = _snapshotFlow.asStateFlow()

    val deviceArch: String
        get() = resolveDeviceAbi()

    fun getDatabasePath(): String = pkgRootDir.absolutePath

    fun getPrefixPath(): String = prefixDir.absolutePath

    fun getPrefixDir(): File = prefixDir.apply { mkdirs() }

    fun getPrefixBinDir(): File = prefixBinDir.apply { mkdirs() }

    fun resolvePrefixBinary(commandName: String): File? {
        val clean = commandName.trim()
        if (clean.isBlank() || clean.contains('/')) return null
        val binFile = File(prefixBinDir, clean)
        if (binFile.isFile && binFile.canExecute() && !isWrapperStub(binFile)) {
            return binFile
        }
        val nativeBin = nativeLibraryDir
            ?.takeIf { it.isDirectory }
            ?.let { File(it, "libjcode_bin_${clean.replace('-', '_')}.so") }
        if (nativeBin != null && nativeBin.isFile && nativeBin.canExecute()) {
            return nativeBin
        }
        return null
    }

    fun isCommandAvailableInPrefix(commandName: String): Boolean =
        resolvePrefixBinary(commandName) != null

    fun listInstalledPrefixBinaries(): List<String> =
        prefixBinDir.listFiles()
            ?.filter { it.isFile && !isWrapperStub(it) }
            ?.map { it.name }
            ?.sorted()
            .orEmpty()

    fun listInstalledPackageRecords(): List<InstalledPkgRecord> =
        loadOrInitDb().installed.values.sortedBy { it.name.lowercase() }

    fun getInstalledPackageFiles(packageName: String): List<String> {
        val clean = packageName.trim()
        val rec = loadOrInitDb().installed.values.firstOrNull { it.name.equals(clean, true) } ?: return emptyList()
        val listFile = File(dpkgInfoDir, "${rec.name}.list")
        if (!listFile.isFile) return emptyList()
        val base = TermuxEnvironmentInitializer.canonicalTermuxAppPath(prefixDir.absolutePath)
        return listFile.readLines(Charsets.UTF_8)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { rel -> "$base/$rel" }
    }

    fun verifySha256(bytes: ByteArray, expectedHex: String): Boolean {
        val cleanExpected = expectedHex.trim().lowercase()
        if (cleanExpected.isEmpty()) return true
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val actualHex = digest.joinToString("") { "%02x".format(it) }
        return actualHex == cleanExpected
    }

    private fun isWrapperStub(file: File): Boolean = runCatching {
        if (file.length() > 512L) return@runCatching false
        val head = file.readText(Charsets.UTF_8)
        head.contains("# JCode Bionic tool wrapper:") || head.contains("# JCode shared \$PREFIX binary:")
    }.getOrDefault(false)

    suspend fun updateIndex(customRepoUrl: String? = null): PkgCommandResult = withContext(Dispatchers.IO) {
        val db = loadOrInitDb()
        val repos = if (!customRepoUrl.isNullOrBlank()) {
            val cleanUrl = customRepoUrl.trim().trimEnd('/')
            requireValidRepoUrl(cleanUrl)?.let { err ->
                return@withContext PkgCommandResult(false, error = err)
            }
            listOf(
                PkgRepositoryConfig(
                    name = "jcode-bionic-custom",
                    url = cleanUrl,
                    distribution = "stable",
                    component = "main",
                    enabled = true
                )
            ) + db.repositories.filterNot { it.name == "jcode-bionic-custom" }
        } else {
            syncRepositoriesFromSourcesList(db.repositories)
        }

        val logs = mutableListOf<String>()
        val mergedByName = mutableMapOf<String, PkgPackageMetadata>()
        val updatedRepos = mutableListOf<PkgRepositoryConfig>()
        var remoteFetchedCount = 0
        var successfulRepos = 0

        for (repo in repos.filter { it.enabled }) {
            val arch = deviceArch
            val base = repo.url.trimEnd('/')
            val candidates = listOf(
                "$base/dists/${repo.distribution}/${repo.component}/binary-$arch/Packages.gz" to true,
                "$base/dists/${repo.distribution}/${repo.component}/binary-$arch/Packages" to false,
                "$base/Packages.gz" to true,
                "$base/Packages" to false
            )

            var fetchedText: String? = null
            var lastErr: String? = null
            for ((url, gz) in candidates) {
                val attempt = runCatching { fetchPackagesText(url, gzipped = gz) }
                attempt.onSuccess { txt ->
                    if (!txt.isNullOrBlank()) fetchedText = txt
                }.onFailure { err ->
                    lastErr = err.message ?: "HTTP error"
                }
                if (fetchedText != null) break
            }

            if (!fetchedText.isNullOrBlank()) {
                val parsed = parseAptPackagesIndex(fetchedText!!, repo.url)
                parsed.forEach { mergedByName[it.name] = it }
                remoteFetchedCount += parsed.size
                successfulRepos++
                logs += "Hit: ${repo.name} ($arch) -> ${parsed.size} package(s) indexed"
                updatedRepos += repo.copy(lastUpdatedMillis = System.currentTimeMillis(), lastError = "")
            } else {
                val reason = lastErr ?: "Repository unreachable or returned no Packages index"
                logs += "Err: ${repo.name} ($reason)"
                updatedRepos += repo.copy(lastUpdatedMillis = System.currentTimeMillis(), lastError = reason)
            }
        }

        val effectiveIndex = if (mergedByName.isNotEmpty()) {
            mergedByName.values.sortedBy { it.name }
        } else {
            db.repoIndex
        }
        val now = System.currentTimeMillis()
        val summary = if (successfulRepos > 0) {
            "Synced $remoteFetchedCount Bionic package(s) for $deviceArch from $successfulRepos repository(ies)."
        } else {
            "Failed to reach configured APT repository (${updatedRepos.firstOrNull()?.url ?: TermuxEnvironmentInitializer.DEFAULT_JCODE_APT_REPO}). Use 'dpkg -i <file.deb>' for local packages or set a reachable repo URL."
        }
        val nextDb = db.copy(
            repositories = updatedRepos.ifEmpty { db.repositories },
            repoIndex = effectiveIndex,
            lastSyncMillis = now,
            lastSyncMessage = summary
        )
        saveDb(nextDb)
        PkgCommandResult(
            success = successfulRepos > 0,
            output = (logs + summary).joinToString("\n"),
            error = if (successfulRepos > 0) "" else summary
        )
    }

    suspend fun search(query: String): List<PkgPackageMetadata> = withContext(Dispatchers.IO) {
        val snapshot = refreshAndGetSnapshot()
        val needle = query.trim().lowercase()
        if (needle.isBlank()) return@withContext snapshot.packages
        snapshot.packages.filter { pkg ->
            pkg.name.lowercase().contains(needle) ||
                pkg.description.lowercase().contains(needle) ||
                pkg.section.lowercase().contains(needle)
        }
    }

    suspend fun listInstalled(): List<PkgPackageMetadata> = withContext(Dispatchers.IO) {
        refreshAndGetSnapshot().packages.filter {
            it.status == PkgInstallStatus.INSTALLED ||
                it.status == PkgInstallStatus.UPDATE_AVAILABLE ||
                it.status == PkgInstallStatus.BROKEN
        }
    }

    suspend fun show(name: String): PkgPackageMetadata? = withContext(Dispatchers.IO) {
        refreshAndGetSnapshot().packages.firstOrNull { it.name.equals(name.trim(), ignoreCase = true) }
    }

    suspend fun resolvePlan(targetNames: List<String>): PkgDependencyPlan = withContext(Dispatchers.IO) {
        val db = loadOrInitDb()
        resolvePlanInternal(targetNames, db)
    }

    suspend fun installLocalDeb(
        debFile: File,
        expectedSha256: String? = null,
        isExplicit: Boolean = true
    ): PkgCommandResult = withContext(Dispatchers.IO) {
        if (!debFile.isFile) {
            return@withContext PkgCommandResult(false, error = "dpkg: error processing archive '${debFile.path}': No such file")
        }
        val bytes = runCatching { debFile.readBytes() }.getOrElse { err ->
            return@withContext PkgCommandResult(false, error = "dpkg: failed reading '${debFile.name}': ${err.message}")
        }
        if (!expectedSha256.isNullOrBlank() && !verifySha256(bytes, expectedSha256)) {
            return@withContext PkgCommandResult(false, error = "dpkg: SHA-256 verification failed for '${debFile.name}'.")
        }

        val control = runCatching { DebArchiveExtractor.inspectControlOnly(bytes) }.getOrElse { err ->
            return@withContext PkgCommandResult(false, error = "dpkg: '${debFile.name}' is not a valid .deb: ${err.message}")
        }
        val meta = PkgPackageMetadata(
            name = control.packageName,
            version = control.version,
            architecture = control.architecture,
            minAndroidApi = 24,
            downloadSizeBytes = bytes.size.toLong(),
            installedSizeBytes = control.installedSizeBytes,
            dependencies = control.depends,
            conflicts = control.conflicts,
            provides = control.provides,
            section = control.section,
            description = control.description,
            filename = debFile.absolutePath,
            sha256 = sha256Hex(bytes),
            repoUrl = "local"
        )
        if (!isCompatibleWithAndroid(meta)) {
            return@withContext PkgCommandResult(
                false,
                error = "dpkg: package architecture (${control.architecture}) does not match system ($deviceArch)."
            )
        }

        val outcome = runCatching { DebArchiveExtractor.extractToPrefix(bytes, prefixDir) }.getOrElse { err ->
            return@withContext PkgCommandResult(false, error = "dpkg: extraction failed for '${control.packageName}': ${err.message}")
        }

        val db = loadOrInitDb()
        writeDpkgPackageMetadata(outcome, db.installed)
        val installedRecord = InstalledPkgRecord(
            name = control.packageName,
            version = control.version,
            architecture = control.architecture,
            dependencies = control.depends,
            installedSizeBytes = outcome.control.installedSizeBytes.coerceAtLeast(outcome.totalBytesWritten),
            isExplicit = isExplicit,
            status = PkgInstallStatus.INSTALLED
        )
        val nextInstalled = db.installed + (control.packageName to installedRecord)
        val nextIndex = (db.repoIndex.filterNot { it.name == control.packageName } + meta).sortedBy { it.name }
        writeDpkgStatusFile(nextInstalled, nextIndex)
        saveDb(db.copy(installed = nextInstalled, repoIndex = nextIndex))

        PkgCommandResult(
            success = true,
            output = "Unpacking ${control.packageName} (${control.version}) [${control.architecture}]...\n" +
                "Setting up ${control.packageName} (${outcome.extractedRelativeFiles.size} files extracted to \$PREFIX)."
        )
    }

    suspend fun install(targetNames: List<String>): PkgCommandResult = withContext(Dispatchers.IO) {
        if (targetNames.isEmpty()) {
            return@withContext PkgCommandResult(false, error = "Usage: pkg install <package> [package2...]")
        }
        val db = loadOrInitDb()
        val plan = resolvePlanInternal(targetNames, db)

        if (plan.missingDependencies.isNotEmpty()) {
            return@withContext PkgCommandResult(
                false,
                error = "Unable to locate package(s): ${plan.missingDependencies.joinToString(", ")}. Run 'pkg update' or install a local .deb via 'dpkg -i <file.deb>'."
            )
        }
        if (plan.incompatiblePackages.isNotEmpty()) {
            return@withContext PkgCommandResult(
                false,
                error = "Compatibility check failed: ${plan.incompatiblePackages.joinToString("; ")}"
            )
        }
        if (plan.conflicts.isNotEmpty()) {
            return@withContext PkgCommandResult(
                false,
                error = "Dependency conflict(s): ${plan.conflicts.joinToString("; ")}"
            )
        }

        val installedMap = db.installed.toMutableMap()
        val logs = mutableListOf<String>()
        val requestedSet = targetNames.map { it.lowercase() }.toSet()

        logs += "Architecture: $deviceArch · Android API ${Build.VERSION.SDK_INT} (Android/Bionic \$PREFIX)"
        logs += "Dependency resolution order: ${plan.orderedPackages.joinToString(" -> ") { "${it.name} (${it.version})" }}"

        for (pkg in plan.orderedPackages) {
            val existing = installedMap[pkg.name]
            val brokenOnDisk = existing != null && !isPackageHealthyOnDisk(pkg.name)
            if (existing != null && existing.version == pkg.version && !brokenOnDisk) {
                logs += "${pkg.name} is already the newest version (${pkg.version})."
                continue
            }
            val downloadAndExtract = downloadVerifyAndExtractPackage(pkg)
            if (downloadAndExtract.isFailure) {
                val errMsg = downloadAndExtract.exceptionOrNull()?.message ?: "unknown error"
                return@withContext PkgCommandResult(
                    false,
                    output = logs.joinToString("\n"),
                    error = "Failed installing '${pkg.name}': $errMsg"
                )
            }
            val outcome = downloadAndExtract.getOrThrow()
            writeDpkgPackageMetadata(outcome, installedMap)
            installedMap[pkg.name] = InstalledPkgRecord(
                name = pkg.name,
                version = pkg.version,
                architecture = pkg.architecture,
                dependencies = pkg.dependencies,
                installedSizeBytes = outcome.control.installedSizeBytes.coerceAtLeast(outcome.totalBytesWritten),
                isExplicit = existing?.isExplicit ?: (pkg.name.lowercase() in requestedSet),
                status = PkgInstallStatus.INSTALLED
            )
            logs += "Unpacking ${pkg.name} (${pkg.version}) [${pkg.architecture}]... Setting up ${pkg.name} (${outcome.extractedRelativeFiles.size} files)."
        }

        writeDpkgStatusFile(installedMap, db.repoIndex)
        saveDb(db.copy(installed = installedMap))
        PkgCommandResult(true, logs.joinToString("\n"))
    }

    suspend fun upgradeAll(): PkgCommandResult = withContext(Dispatchers.IO) {
        val db = loadOrInitDb()
        val upgradeTargets = db.installed.values.mapNotNull { rec ->
            val repoPkg = db.repoIndex.firstOrNull { it.name == rec.name }
            if (repoPkg != null && compareVersions(repoPkg.version, rec.version) > 0) repoPkg.name else null
        }
        if (upgradeTargets.isEmpty()) {
            return@withContext PkgCommandResult(true, "0 upgraded, 0 newly installed, 0 to remove (${db.installed.size} installed up to date).")
        }
        install(upgradeTargets)
    }

    suspend fun uninstall(targetNames: List<String>, force: Boolean = false): PkgCommandResult = withContext(Dispatchers.IO) {
        if (targetNames.isEmpty()) {
            return@withContext PkgCommandResult(false, error = "Usage: pkg uninstall <package>")
        }
        val db = loadOrInitDb()
        val installedMap = db.installed.toMutableMap()
        val logs = mutableListOf<String>()
        val removeSet = targetNames.map { it.lowercase() }.toSet()
        val prefixCan = prefixDir.canonicalFile

        for (rawName in targetNames) {
            val key = installedMap.keys.firstOrNull { it.equals(rawName, ignoreCase = true) }
                ?: return@withContext PkgCommandResult(false, error = "Package '$rawName' is not installed.")
            if (!force) {
                val reverseDeps = installedMap.values
                    .filter { it.name.lowercase() !in removeSet && it.dependencies.any { d -> cleanDepName(d).equals(key, ignoreCase = true) } }
                    .map { it.name }
                if (reverseDeps.isNotEmpty()) {
                    return@withContext PkgCommandResult(
                        false,
                        error = "Cannot remove '$key': required by ${reverseDeps.joinToString(", ")}. Uninstall dependents first or pass '--force'."
                    )
                }
            }

            val listFile = File(dpkgInfoDir, "$key.list")
            var removedFiles = 0
            if (listFile.isFile) {
                val relPaths = listFile.readLines(Charsets.UTF_8).map { it.trim() }.filter { it.isNotEmpty() }
                for (rel in relPaths) {
                    val target = File(prefixCan, rel)
                    if (target.toPath().normalize().startsWith(prefixCan.toPath().normalize()) && target.exists()) {
                        if (target.delete()) removedFiles++
                    }
                    // Clean empty leaf directories strictly inside $PREFIX
                    var parent = target.parentFile
                    while (parent != null && parent != prefixCan && parent.list().isNullOrEmpty()) {
                        val next = parent.parentFile
                        parent.delete()
                        parent = next
                    }
                }
            }
            listFile.delete()
            File(dpkgInfoDir, "$key.control").delete()
            File(dpkgDir, key).deleteRecursively()
            installedMap.remove(key)
            logs += "Removing $key ($removedFiles file(s) deleted from \$PREFIX)..."
        }

        writeDpkgStatusFile(installedMap, db.repoIndex)
        saveDb(db.copy(installed = installedMap))
        PkgCommandResult(true, logs.joinToString("\n"))
    }

    suspend fun repair(targetName: String? = null): PkgCommandResult = withContext(Dispatchers.IO) {
        val db = loadOrInitDb()
        val installedMap = db.installed.toMutableMap()
        val candidates = if (targetName.isNullOrBlank()) {
            installedMap.values.filter {
                it.status == PkgInstallStatus.BROKEN || !isPackageHealthyOnDisk(it.name)
            }
        } else {
            val existing = installedMap.values.firstOrNull { it.name.equals(targetName, ignoreCase = true) }
                ?: return@withContext install(listOf(targetName))
            listOf(existing)
        }

        if (candidates.isEmpty()) {
            return@withContext PkgCommandResult(true, "All ${installedMap.size} installed Android/Bionic package(s) passed integrity checks.")
        }

        val logs = mutableListOf<String>()
        for (rec in candidates) {
            val cachedDeb = File(cacheDir, "${rec.name}_${rec.version}.deb")
            if (cachedDeb.isFile) {
                val res = installLocalDeb(cachedDeb, isExplicit = rec.isExplicit)
                if (!res.success) return@withContext res
                logs += "Repaired '${rec.name}' (${rec.version}) from cached .deb archive."
            } else {
                val meta = db.repoIndex.firstOrNull { it.name == rec.name }
                if (meta != null && meta.filename.isNotBlank()) {
                    val res = install(listOf(meta.name))
                    if (!res.success) return@withContext res
                    logs += "Repaired '${meta.name}' (${meta.version}) from repository .deb archive."
                } else {
                    return@withContext PkgCommandResult(
                        false,
                        error = "Cannot repair '${rec.name}': no cached .deb or downloadable repository URL found."
                    )
                }
            }
        }
        PkgCommandResult(true, logs.joinToString("\n"))
    }

    suspend fun markBrokenForDiagnostics(packageName: String) = withContext(Dispatchers.IO) {
        val db = loadOrInitDb()
        val rec = db.installed[packageName] ?: return@withContext
        File(dpkgInfoDir, "$packageName.list").delete()
        val next = db.installed + (packageName to rec.copy(status = PkgInstallStatus.BROKEN))
        writeDpkgStatusFile(next, db.repoIndex)
        saveDb(db.copy(installed = next))
    }

    suspend fun refreshAndGetSnapshot(): PkgDatabaseSnapshot = withContext(Dispatchers.IO) {
        val snap = buildSnapshot(loadOrInitDb())
        _snapshotFlow.value = snap
        snap
    }

    fun parseAptPackagesIndex(rawText: String, repoUrl: String): List<PkgPackageMetadata> {
        val stanzas = rawText.replace("\r\n", "\n").split("\n\n")
        val parsed = mutableListOf<PkgPackageMetadata>()
        for (stanza in stanzas) {
            if (stanza.isBlank()) continue
            val fields = mutableMapOf<String, String>()
            var lastKey: String? = null
            for (line in stanza.lines()) {
                if (line.startsWith(" ") || line.startsWith("\t")) {
                    if (lastKey != null) {
                        fields[lastKey] = fields[lastKey].orEmpty() + "\n" + line.trim()
                    }
                } else {
                    val colon = line.indexOf(':')
                    if (colon > 0) {
                        val k = line.substring(0, colon).trim()
                        val v = line.substring(colon + 1).trim()
                        fields[k] = v
                        lastKey = k
                    }
                }
            }
            val pkgName = fields["Package"].orEmpty().trim()
            val version = fields["Version"].orEmpty().trim()
            if (pkgName.isBlank() || version.isBlank()) continue

            val deps = fields["Depends"]
                ?.split(',')
                ?.mapNotNull { part -> cleanDepName(part.substringBefore('|')).takeIf { it.isNotBlank() } }
                .orEmpty()
            val conflicts = fields["Conflicts"]
                ?.split(',')
                ?.mapNotNull { cleanDepName(it).takeIf { s -> s.isNotBlank() } }
                .orEmpty()
            val provides = fields["Provides"]
                ?.split(',')
                ?.mapNotNull { cleanDepName(it).takeIf { s -> s.isNotBlank() } }
                .orEmpty()
            val dlSize = fields["Size"]?.toLongOrNull() ?: 0L
            val instSizeKb = fields["Installed-Size"]?.toLongOrNull() ?: 0L

            parsed += PkgPackageMetadata(
                name = pkgName,
                version = version,
                architecture = fields["Architecture"] ?: "aarch64",
                minAndroidApi = 24,
                downloadSizeBytes = dlSize,
                installedSizeBytes = instSizeKb * 1024L,
                dependencies = deps,
                conflicts = conflicts,
                provides = provides,
                section = fields["Section"] ?: "misc",
                description = fields["Description"]?.lines()?.firstOrNull().orEmpty(),
                filename = fields["Filename"].orEmpty(),
                sha256 = fields["SHA256"].orEmpty(),
                repoUrl = repoUrl
            )
        }
        return parsed
    }

    private fun resolvePlanInternal(targetNames: List<String>, db: PkgDbDisk): PkgDependencyPlan {
        val byName = db.repoIndex.associateBy { it.name.lowercase() }
        val ordered = mutableListOf<PkgPackageMetadata>()
        val visiting = mutableSetOf<String>()
        val visited = mutableSetOf<String>()
        val missing = mutableListOf<String>()
        val incompatible = mutableListOf<String>()
        val conflicts = mutableListOf<String>()

        fun visit(name: String) {
            val clean = cleanDepName(name).lowercase()
            if (clean.isBlank() || clean in visited || clean in visiting) return
            val pkg = byName[clean] ?: byName.values.firstOrNull { p -> p.provides.any { it.equals(clean, true) } }
            if (pkg == null) {
                if (clean !in db.installed.keys.map { it.lowercase() }) {
                    missing += name
                }
                return
            }
            if (!isCompatibleWithAndroid(pkg)) {
                incompatible += "${pkg.name} requires arch ${pkg.architecture} / API ${pkg.minAndroidApi}+ (device: $deviceArch / API ${Build.VERSION.SDK_INT})"
                return
            }
            visiting += clean
            for (dep in pkg.dependencies) {
                visit(dep)
            }
            visiting -= clean
            visited += clean
            ordered += pkg
        }

        targetNames.forEach { visit(it) }

        val plannedNames = ordered.map { it.name.lowercase() }.toSet()
        for (pkg in ordered) {
            for (c in pkg.conflicts) {
                val cClean = cleanDepName(c).lowercase()
                if (cClean != pkg.name.lowercase() && (cClean in db.installed.keys.map { it.lowercase() } || cClean in plannedNames)) {
                    conflicts += "${pkg.name} conflicts with $cClean"
                }
            }
        }
        return PkgDependencyPlan(ordered, conflicts.distinct(), missing.distinct(), incompatible.distinct())
    }

    private fun isCompatibleWithAndroid(pkg: PkgPackageMetadata): Boolean {
        val archOk = pkg.architecture.equals("all", ignoreCase = true) ||
            pkg.architecture.equals(deviceArch, ignoreCase = true) ||
            (deviceArch == "aarch64" && (pkg.architecture.equals("arm64", ignoreCase = true) || pkg.architecture.equals("arm64-v8a", ignoreCase = true))) ||
            (deviceArch.contains("x86") && pkg.architecture.contains("x86", ignoreCase = true))
        val apiOk = Build.VERSION.SDK_INT >= pkg.minAndroidApi
        return archOk && apiOk
    }

    private fun downloadVerifyAndExtractPackage(pkg: PkgPackageMetadata): Result<DebInstallOutcome> = runCatching {
        prefixDir.mkdirs()
        prefixBinDir.mkdirs()
        prefixLibDir.mkdirs()
        prefixEtcDir.mkdirs()
        cacheDir.mkdirs()

        val cachedDeb = File(cacheDir, "${pkg.name}_${pkg.version}.deb")
        val downloadUrl = when {
            pkg.filename.startsWith("http://") || pkg.filename.startsWith("https://") -> pkg.filename
            pkg.filename.isNotBlank() && pkg.repoUrl.startsWith("http") ->
                "${pkg.repoUrl.trimEnd('/')}/${pkg.filename.trimStart('/')}"
            else -> ""
        }

        val debBytes: ByteArray = if (cachedDeb.isFile && (pkg.sha256.isBlank() || verifySha256(cachedDeb.readBytes(), pkg.sha256))) {
            cachedDeb.readBytes()
        } else if (downloadUrl.isNotBlank()) {
            val req = Request.Builder().url(downloadUrl).header("User-Agent", "JCode-APT/1.0").build()
            httpClient.newCall(req).execute().use { resp ->
                require(resp.isSuccessful) { "HTTP ${resp.code} fetching $downloadUrl" }
                val bytes = resp.body?.bytes() ?: ByteArray(0)
                require(bytes.isNotEmpty()) { "Empty archive returned for ${pkg.name}" }
                require(verifySha256(bytes, pkg.sha256)) {
                    "SHA-256 mismatch for ${pkg.name} (${pkg.version})"
                }
                cachedDeb.writeBytes(bytes)
                bytes
            }
        } else {
            error("No downloadable .deb archive configured for '${pkg.name}' (run 'pkg update <repo_url>' or install via 'dpkg -i <file.deb>').")
        }

        DebArchiveExtractor.extractToPrefix(debBytes, prefixDir)
    }

    private fun writeDpkgPackageMetadata(outcome: DebInstallOutcome, @Suppress("UNUSED_PARAMETER") currentInstalled: Map<String, InstalledPkgRecord>) {
        dpkgInfoDir.mkdirs()
        val pkgName = outcome.control.packageName
        File(dpkgInfoDir, "$pkgName.list").writeText(
            outcome.extractedRelativeFiles.joinToString("\n") + "\n",
            Charsets.UTF_8
        )
        val controlText = outcome.control.rawControlText.ifBlank {
            buildString {
                appendLine("Package: ${outcome.control.packageName}")
                appendLine("Version: ${outcome.control.version}")
                appendLine("Architecture: ${outcome.control.architecture}")
                appendLine("Section: ${outcome.control.section}")
                if (outcome.control.depends.isNotEmpty()) appendLine("Depends: ${outcome.control.depends.joinToString(", ")}")
                appendLine("Description: ${outcome.control.description}")
            }
        }
        File(dpkgInfoDir, "$pkgName.control").writeText(controlText, Charsets.UTF_8)
    }

    private fun writeDpkgStatusFile(
        installed: Map<String, InstalledPkgRecord>,
        repoIndex: List<PkgPackageMetadata>
    ) {
        dpkgDir.mkdirs()
        val stanzas = installed.values.sortedBy { it.name }.joinToString("\n\n") { rec ->
            val meta = repoIndex.firstOrNull { it.name == rec.name }
            val state = if (rec.status == PkgInstallStatus.BROKEN) "install reinstreq half-installed" else "install ok installed"
            buildString {
                appendLine("Package: ${rec.name}")
                appendLine("Status: $state")
                appendLine("Architecture: ${rec.architecture}")
                appendLine("Version: ${rec.version}")
                if (rec.dependencies.isNotEmpty()) appendLine("Depends: ${rec.dependencies.joinToString(", ")}")
                appendLine("Installed-Size: ${(rec.installedSizeBytes / 1024L).coerceAtLeast(1L)}")
                if (!meta?.description.isNullOrBlank()) append("Description: ${meta?.description}")
            }.trimEnd()
        }
        dpkgStatusFile.writeText(if (stanzas.isBlank()) "" else "$stanzas\n", Charsets.UTF_8)
    }

    private fun isPackageHealthyOnDisk(packageName: String): Boolean {
        val listFile = File(dpkgInfoDir, "$packageName.list")
        if (!listFile.isFile) return false
        val listedFiles = listFile.readLines(Charsets.UTF_8).map { it.trim() }.filter { it.isNotEmpty() }
        if (listedFiles.isEmpty()) return true
        return listedFiles.all { rel -> File(prefixDir, rel).exists() }
    }

    private fun fetchPackagesText(url: String, gzipped: Boolean): String? {
        val req = Request.Builder().url(url).header("User-Agent", "JCode-APT/1.0").build()
        httpClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val body = resp.body ?: return null
            return if (gzipped) {
                GZIPInputStream(body.byteStream()).bufferedReader(Charsets.UTF_8).readText()
            } else {
                body.string()
            }
        }
    }

    private fun loadOrInitDb(): PkgDbDisk {
        val defaultRepos = defaultRepositories()
        if (dbFile.exists()) {
            val loaded = runCatching { json.decodeFromString<PkgDbDisk>(dbFile.readText()) }.getOrNull()
            if (loaded != null) {
                // Prune any legacy pre-seeded fake records whose dpkg metadata (.list/.control) do not exist on disk
                val verifiedInstalled = loaded.installed.filter { (pkgName, rec) ->
                    rec.status == PkgInstallStatus.BROKEN ||
                        File(dpkgInfoDir, "$pkgName.list").isFile ||
                        File(dpkgInfoDir, "$pkgName.control").isFile
                }
                val repos = syncRepositoriesFromSourcesList(loaded.repositories.ifEmpty { defaultRepos })
                val sanitized = loaded.copy(
                    repositories = repos,
                    installed = verifiedInstalled
                )
                if (sanitized != loaded) {
                    dbFile.writeText(json.encodeToString(sanitized))
                }
                return sanitized
            }
        }
        val initial = PkgDbDisk(
            repositories = syncRepositoriesFromSourcesList(defaultRepos),
            repoIndex = emptyList(),
            installed = emptyMap(),
            lastSyncMillis = 0L,
            lastSyncMessage = "No repository index synced yet. Run 'pkg update' or install a local archive via 'dpkg -i <file.deb>'."
        )
        dbFile.writeText(json.encodeToString(initial))
        return initial
    }

    private fun defaultRepositories(): List<PkgRepositoryConfig> = listOf(
        PkgRepositoryConfig(
            name = "jcode-bionic",
            url = TermuxEnvironmentInitializer.DEFAULT_JCODE_APT_REPO,
            distribution = "stable",
            component = "main",
            enabled = true
        )
    )

    private fun syncRepositoriesFromSourcesList(existing: List<PkgRepositoryConfig>): List<PkgRepositoryConfig> {
        val sourcesFile = File(prefixEtcDir, "apt/sources.list")
        val parsedSources = if (sourcesFile.isFile) {
            sourcesFile.readLines(Charsets.UTF_8)
                .map { it.trim() }
                .filter { it.startsWith("deb ") }
                .mapIndexedNotNull { idx, line ->
                    val parts = line.split(Regex("\\s+"))
                    if (parts.size >= 4) {
                        val url = parts[1].trimEnd('/')
                        PkgRepositoryConfig(
                            name = if (idx == 0) "jcode-bionic" else "jcode-repo-$idx",
                            url = url,
                            distribution = parts[2],
                            component = parts[3],
                            enabled = true
                        )
                    } else null
                }
        } else emptyList()

        if (parsedSources.isEmpty()) return existing.ifEmpty { defaultRepositories() }
        val customEntries = existing.filter { it.name == "jcode-bionic-custom" && it.enabled }
        return (customEntries + parsedSources).distinctBy { "${it.url}|${it.distribution}|${it.component}" }
    }

    private fun requireValidRepoUrl(url: String): String? {
        if (!url.startsWith("https://") && !url.startsWith("http://")) {
            return "Repository URL must start with http:// or https://"
        }
        return null
    }

    private fun saveDb(db: PkgDbDisk) {
        dbFile.writeText(json.encodeToString(db))
        _snapshotFlow.value = buildSnapshot(db)
    }

    private fun buildSnapshot(db: PkgDbDisk): PkgDatabaseSnapshot {
        val allMetaByName = LinkedHashMap<String, PkgPackageMetadata>()
        db.repoIndex.forEach { allMetaByName[it.name] = it }
        db.installed.values.forEach { rec ->
            if (rec.name !in allMetaByName) {
                allMetaByName[rec.name] = PkgPackageMetadata(
                    name = rec.name,
                    version = rec.version,
                    architecture = rec.architecture,
                    installedSizeBytes = rec.installedSizeBytes,
                    dependencies = rec.dependencies,
                    section = "installed",
                    description = "Installed Bionic package (${rec.architecture})"
                )
            }
        }
        val packages = allMetaByName.values.sortedBy { it.name }.map { meta ->
            val rec = db.installed[meta.name]
            val healthy = rec != null && rec.status != PkgInstallStatus.BROKEN && isPackageHealthyOnDisk(meta.name)
            val status = when {
                rec == null -> PkgInstallStatus.NOT_INSTALLED
                !healthy -> PkgInstallStatus.BROKEN
                compareVersions(meta.version, rec.version) > 0 -> PkgInstallStatus.UPDATE_AVAILABLE
                else -> PkgInstallStatus.INSTALLED
            }
            meta.copy(
                installedVersion = rec?.version.orEmpty(),
                status = status
            )
        }
        return PkgDatabaseSnapshot(
            repositories = db.repositories,
            packages = packages,
            installedCount = packages.count { it.status != PkgInstallStatus.NOT_INSTALLED },
            brokenCount = packages.count { it.status == PkgInstallStatus.BROKEN },
            upgradeableCount = packages.count { it.status == PkgInstallStatus.UPDATE_AVAILABLE },
            totalInstalledBytes = db.installed.values.sumOf { it.installedSizeBytes },
            lastSyncMillis = db.lastSyncMillis,
            lastSyncMessage = db.lastSyncMessage,
            deviceArch = deviceArch,
            androidApi = Build.VERSION.SDK_INT
        )
    }

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun cleanDepName(raw: String): String =
        raw.trim().substringBefore('(').substringBefore(':').trim()

    private fun compareVersions(a: String, b: String): Int {
        val pa = a.split('.', '-', '+', '~').map { it.toIntOrNull() }
        val pb = b.split('.', '-', '+', '~').map { it.toIntOrNull() }
        val len = maxOf(pa.size, pb.size)
        for (i in 0 until len) {
            val va = pa.getOrNull(i)
            val vb = pb.getOrNull(i)
            if (va != null && vb != null) {
                if (va != vb) return va.compareTo(vb)
            } else {
                val sa = a.split('.', '-', '+').getOrNull(i).orEmpty()
                val sb = b.split('.', '-', '+').getOrNull(i).orEmpty()
                val cmp = sa.compareTo(sb)
                if (cmp != 0) return cmp
            }
        }
        return 0
    }

    private fun resolveDeviceAbi(): String {
        val abis = Build.SUPPORTED_ABIS?.toList().orEmpty()
        return when {
            abis.any { it.contains("arm64", ignoreCase = true) } -> "aarch64"
            abis.any { it.contains("armeabi", ignoreCase = true) } -> "arm"
            abis.any { it.contains("x86_64", ignoreCase = true) } -> "x86_64"
            else -> "aarch64"
        }
    }
}
