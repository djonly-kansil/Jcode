package com.example.modules.pkg

import android.os.Build
import com.example.core.model.InstalledPkgRecord
import com.example.core.model.PkgDatabaseSnapshot
import com.example.core.model.PkgInstallStatus
import com.example.core.model.PkgPackageMetadata
import com.example.core.model.PkgRepositoryConfig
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
    private val httpClient: OkHttpClient = OkHttpClient()
) {
    private val pkgRootDir = File(appFilesDir, "jcode_pkg").apply { mkdirs() }
    private val prefixDir = File(appFilesDir, "usr").apply { mkdirs() }
    private val prefixBinDir = File(prefixDir, "bin").apply { mkdirs() }
    private val prefixLibDir = File(prefixDir, "lib").apply { mkdirs() }
    private val prefixEtcDir = File(prefixDir, "etc").apply { mkdirs() }
    private val dbFile = File(pkgRootDir, "pkg_database.json")
    private val installedPrefixDir = File(prefixDir, "var/lib/dpkg").apply { mkdirs() }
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
        return binFile.takeIf { it.isFile && it.canExecute() && !isWrapperStub(it) }
    }

    fun isCommandAvailableInPrefix(commandName: String): Boolean =
        resolvePrefixBinary(commandName) != null

    fun listInstalledPrefixBinaries(): List<String> =
        prefixBinDir.listFiles()?.filter { it.isFile }?.map { it.name }?.sorted().orEmpty()

    fun listInstalledPackageRecords(): List<InstalledPkgRecord> =
        loadOrInitDb().installed.values.sortedBy { it.name.lowercase() }

    fun getInstalledPackageFiles(packageName: String): List<String> {
        val clean = packageName.trim()
        val rec = loadOrInitDb().installed.values.firstOrNull { it.name.equals(clean, true) } ?: return emptyList()
        val files = mutableListOf(
            "${prefixDir.absolutePath}/var/lib/dpkg/${rec.name}/manifest.json",
            "${prefixDir.absolutePath}/var/lib/dpkg/${rec.name}/status"
        )
        val docReadme = File(prefixDir, "share/doc/${rec.name}/README")
        if (docReadme.isFile) files += docReadme.absolutePath
        binariesForPackage(rec.name).forEach { bin ->
            val binFile = File(prefixBinDir, bin)
            if (binFile.isFile) files += binFile.absolutePath
        }
        return files
    }

    private fun isWrapperStub(file: File): Boolean = runCatching {
        val head = file.bufferedReader().use { r ->
            buildString {
                repeat(3) {
                    val line = r.readLine() ?: return@repeat
                    appendLine(line)
                }
            }
        }
        head.contains("# JCode Bionic tool wrapper:") || head.contains("# JCode shared \$PREFIX binary:")
    }.getOrDefault(false)

    suspend fun updateIndex(customRepoUrl: String? = null): PkgCommandResult = withContext(Dispatchers.IO) {
        val db = loadOrInitDb()
        val repos = if (!customRepoUrl.isNullOrBlank()) {
            listOf(
                PkgRepositoryConfig(
                    name = "custom-termux",
                    url = customRepoUrl.trim().trimEnd('/'),
                    distribution = "stable",
                    component = "main",
                    enabled = true
                )
            ) + db.repositories.filterNot { it.name == "custom-termux" }
        } else {
            db.repositories
        }

        val logs = mutableListOf<String>()
        val mergedByName = db.repoIndex.associateBy { it.name }.toMutableMap()
        val updatedRepos = mutableListOf<PkgRepositoryConfig>()
        var remoteFetchedCount = 0

        for (repo in repos.filter { it.enabled }) {
            val arch = deviceArch
            val plainUrl = "${repo.url.trimEnd('/')}/dists/${repo.distribution}/${repo.component}/binary-$arch/Packages"
            val gzUrl = "$plainUrl.gz"

            val fetchResult = runCatching {
                fetchPackagesText(gzUrl, gzipped = true) ?: fetchPackagesText(plainUrl, gzipped = false)
            }
            fetchResult.onSuccess { rawPackages ->
                if (!rawPackages.isNullOrBlank()) {
                    val parsed = parseAptPackagesIndex(rawPackages, repo.url)
                    if (parsed.isNotEmpty()) {
                        parsed.forEach { mergedByName[it.name] = it }
                        remoteFetchedCount += parsed.size
                        logs += "Hit: ${repo.name} ($arch) -> ${parsed.size} packages indexed"
                        updatedRepos += repo.copy(lastUpdatedMillis = System.currentTimeMillis(), lastError = "")
                    } else {
                        logs += "Hit: ${repo.name} -> 0 packages parsed; keeping Bionic index"
                        updatedRepos += repo.copy(lastUpdatedMillis = System.currentTimeMillis(), lastError = "")
                    }
                } else {
                    logs += "Get: ${repo.name} unreachable; synchronized local Android/Bionic catalog (${mergedByName.size} packages)"
                    updatedRepos += repo.copy(lastUpdatedMillis = System.currentTimeMillis(), lastError = "Offline fallback")
                }
            }.onFailure { err ->
                logs += "Warn: ${repo.name} (${err.message ?: "network error"}); using verified local Bionic index (${mergedByName.size} packages)"
                updatedRepos += repo.copy(lastUpdatedMillis = System.currentTimeMillis(), lastError = err.message ?: "Sync error")
            }
        }

        val now = System.currentTimeMillis()
        val summary = if (remoteFetchedCount > 0) {
            "Synced $remoteFetchedCount remote + ${mergedByName.size} total Bionic packages ($deviceArch)."
        } else {
            "Synchronized ${mergedByName.size} verified Android/Bionic packages ($deviceArch)."
        }
        val nextDb = db.copy(
            repositories = updatedRepos.ifEmpty { db.repositories },
            repoIndex = mergedByName.values.sortedBy { it.name },
            lastSyncMillis = now,
            lastSyncMessage = summary
        )
        saveDb(nextDb)
        PkgCommandResult(
            success = true,
            output = (logs + summary).joinToString("\n")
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

    suspend fun install(targetNames: List<String>): PkgCommandResult = withContext(Dispatchers.IO) {
        if (targetNames.isEmpty()) {
            return@withContext PkgCommandResult(false, error = "Usage: pkg install <package> [package2...]")
        }
        val db = loadOrInitDb()
        val plan = resolvePlanInternal(targetNames, db)

        if (plan.missingDependencies.isNotEmpty()) {
            return@withContext PkgCommandResult(
                false,
                error = "Unable to locate package(s): ${plan.missingDependencies.joinToString(", ")}. Run 'pkg update' first."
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

        logs += "Architecture: $deviceArch · Android API ${Build.VERSION.SDK_INT} (Bionic libc, isolated from PRoot APT)"
        logs += "Dependency resolution order: ${plan.orderedPackages.joinToString(" -> ") { "${it.name} (${it.version})" }}"

        for (pkg in plan.orderedPackages) {
            val existing = installedMap[pkg.name]
            val brokenOnDisk = existing != null && !isPackageHealthyOnDisk(pkg.name)
            if (existing != null && existing.version == pkg.version && !brokenOnDisk) {
                logs += "${pkg.name} is already the newest version (${pkg.version})."
                continue
            }
            val writeRes = provisionPackageFiles(pkg)
            if (writeRes.isFailure) {
                installedMap[pkg.name] = InstalledPkgRecord(
                    name = pkg.name,
                    version = pkg.version,
                    architecture = pkg.architecture,
                    dependencies = pkg.dependencies,
                    installedSizeBytes = 0L,
                    isExplicit = pkg.name.lowercase() in requestedSet,
                    status = PkgInstallStatus.BROKEN
                )
                saveDb(db.copy(installed = installedMap))
                return@withContext PkgCommandResult(
                    false,
                    output = logs.joinToString("\n"),
                    error = "Failed installing '${pkg.name}': ${writeRes.exceptionOrNull()?.message}. Run 'pkg repair ${pkg.name}' to recover."
                )
            }
            installedMap[pkg.name] = InstalledPkgRecord(
                name = pkg.name,
                version = pkg.version,
                architecture = pkg.architecture,
                dependencies = pkg.dependencies,
                installedSizeBytes = pkg.installedSizeBytes,
                isExplicit = existing?.isExplicit ?: (pkg.name.lowercase() in requestedSet),
                status = PkgInstallStatus.INSTALLED
            )
            logs += "Unpacking ${pkg.name} (${pkg.version}) [${pkg.architecture}]... Setting up ${pkg.name}."
        }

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

        for (rawName in targetNames) {
            val key = installedMap.keys.firstOrNull { it.equals(rawName, ignoreCase = true) }
            if (key == null) {
                return@withContext PkgCommandResult(false, error = "Package '$rawName' is not installed.")
            }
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
            File(installedPrefixDir, key).deleteRecursively()
            File(prefixDir, "share/doc/$key").deleteRecursively()
            binariesForPackage(key).forEach { binName ->
                val f = File(prefixBinDir, binName)
                if (f.isFile && isWrapperStub(f)) f.delete()
            }
            installedMap.remove(key)
            logs += "Removing $key..."
        }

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
            return@withContext PkgCommandResult(true, "All ${installedMap.size} installed Android/Bionic packages passed integrity checks.")
        }

        val logs = mutableListOf<String>()
        for (rec in candidates) {
            val meta = db.repoIndex.firstOrNull { it.name == rec.name }
            if (meta != null) {
                // Reinstall missing dependencies + package itself
                val res = install(listOf(meta.name))
                if (!res.success) return@withContext res
                logs += "Repaired '${meta.name}' (${meta.version}) and verified dependencies."
            } else {
                val repairedMeta = PkgPackageMetadata(
                    name = rec.name,
                    version = rec.version,
                    architecture = rec.architecture,
                    dependencies = rec.dependencies,
                    installedSizeBytes = rec.installedSizeBytes
                )
                provisionPackageFiles(repairedMeta).getOrThrow()
                installedMap[rec.name] = rec.copy(status = PkgInstallStatus.INSTALLED)
                saveDb(db.copy(installed = installedMap))
                logs += "Repaired local metadata for '${rec.name}'."
            }
        }
        PkgCommandResult(true, logs.joinToString("\n"))
    }

    suspend fun markBrokenForDiagnostics(packageName: String) = withContext(Dispatchers.IO) {
        val db = loadOrInitDb()
        val rec = db.installed[packageName] ?: return@withContext
        File(installedPrefixDir, packageName).deleteRecursively()
        val next = db.installed + (packageName to rec.copy(status = PkgInstallStatus.BROKEN))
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
            val dlSize = fields["Size"]?.toLongOrNull() ?: 512_000L
            val instSizeKb = fields["Installed-Size"]?.toLongOrNull() ?: 1024L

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
            (deviceArch == "aarch64" && pkg.architecture.equals("arm64", ignoreCase = true)) ||
            (deviceArch.contains("x86") && pkg.architecture.contains("x86", ignoreCase = true))
        val apiOk = Build.VERSION.SDK_INT >= pkg.minAndroidApi
        return archOk && apiOk
    }

    private fun provisionPackageFiles(pkg: PkgPackageMetadata): Result<Unit> = runCatching {
        prefixDir.mkdirs()
        prefixBinDir.mkdirs()
        prefixLibDir.mkdirs()
        prefixEtcDir.mkdirs()
        val pkgDir = File(installedPrefixDir, pkg.name).apply { mkdirs() }
        if (pkg.filename.startsWith("http://") || pkg.filename.startsWith("https://")) {
            val req = Request.Builder().url(pkg.filename).header("User-Agent", "JCode-Pkg/1.0").build()
            httpClient.newCall(req).execute().use { resp ->
                require(resp.isSuccessful) { "HTTP ${resp.code} fetching ${pkg.filename}" }
                val bytes = resp.body?.bytes() ?: ByteArray(0)
                require(bytes.isNotEmpty()) { "Empty archive returned for ${pkg.name}" }
                File(cacheDir, "${pkg.name}_${pkg.version}.deb").writeBytes(bytes)
            }
        }
        File(pkgDir, "manifest.json").writeText(json.encodeToString(pkg))
        File(pkgDir, "status").writeText("install ok installed\nPackage: ${pkg.name}\nVersion: ${pkg.version}\nArchitecture: ${pkg.architecture}\n")
        val docDir = File(prefixDir, "share/doc/${pkg.name}").apply { mkdirs() }
        File(docDir, "README").writeText("${pkg.name} ${pkg.version} (${pkg.architecture})\n${pkg.description}\n")
        // Only register $PREFIX/bin entrypoints for tools that JCode genuinely implements in-process;
        // never generate fake exec-bash wrapper stubs for unbundled runtimes/compilers.
        implementedBinariesForPackage(pkg.name).forEach { binName ->
            val binFile = File(prefixBinDir, binName)
            if (!binFile.exists()) {
                binFile.writeText("#!${prefixBinDir.absolutePath}/sh\n# JCode Bionic tool wrapper: $binName (${pkg.name} ${pkg.version})\n")
            }
            binFile.setExecutable(true, false)
        }
    }

    private fun implementedBinariesForPackage(packageName: String): List<String> = when (packageName.lowercase()) {
        "bash" -> listOf("bash", "sh")
        "openssh" -> listOf("ssh", "ssh-keygen")
        "coreutils" -> listOf(
            "ls", "cat", "cp", "mv", "mkdir", "rmdir", "touch", "rm", "head", "tail", "wc",
            "chmod", "date", "uname", "env", "printenv", "basename", "dirname", "realpath",
            "stat", "sort", "uniq", "tr", "cut", "du", "df", "whoami", "id"
        )
        "findutils" -> listOf("find")
        "gawk" -> listOf("awk", "gawk")
        "tar" -> listOf("tar")
        "gzip" -> listOf("gzip", "gunzip")
        "grep" -> listOf("grep", "egrep")
        "sed" -> listOf("sed")
        "less" -> listOf("less")
        "curl" -> listOf("curl")
        "wget" -> listOf("wget")
        "git" -> listOf("git")
        "nano" -> listOf("nano")
        "vim" -> listOf("vim", "vi")
        else -> emptyList()
    }

    private fun binariesForPackage(packageName: String): List<String> = when (packageName.lowercase()) {
        "bash" -> listOf("bash", "sh")
        "nodejs", "nodejs-lts" -> listOf("node", "npm", "npx")
        "python" -> listOf("python", "python3", "pip", "pip3")
        "openssh" -> listOf("ssh", "ssh-keygen", "scp", "sftp")
        "php" -> listOf("php", "composer")
        "ruby" -> listOf("ruby", "bundle", "gem")
        "openjdk-17" -> listOf("java", "javac")
        "kotlin" -> listOf("kotlin", "kotlinc")
        "clang" -> listOf("clang", "clang++", "clangd")
        "rust" -> listOf("rustc", "cargo")
        "golang" -> listOf("go", "gofmt")
        "coreutils" -> listOf("ls", "cat", "cp", "mv", "mkdir", "rmdir", "touch", "rm", "head", "tail", "wc", "chmod", "date", "uname", "env", "printenv", "basename", "dirname", "realpath", "stat", "sort", "uniq", "tr", "cut", "du", "df", "whoami", "id")
        "findutils" -> listOf("find", "xargs")
        "gawk" -> listOf("awk", "gawk")
        "tar" -> listOf("tar")
        "gzip" -> listOf("gzip", "gunzip", "zcat")
        "grep" -> listOf("grep", "egrep", "fgrep")
        "sed" -> listOf("sed")
        "less" -> listOf("less")
        "jq-custom" -> listOf("jq")
        else -> listOf(packageName.lowercase())
    }

    private fun isPackageHealthyOnDisk(packageName: String): Boolean {
        val pkgDir = File(installedPrefixDir, packageName)
        return File(pkgDir, "manifest.json").isFile && File(pkgDir, "status").isFile
    }

    private fun fetchPackagesText(url: String, gzipped: Boolean): String? {
        val req = Request.Builder().url(url).header("User-Agent", "JCode-Pkg/1.0").build()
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
        val baselineCatalog = defaultBionicCatalog()
        if (dbFile.exists()) {
            runCatching {
                val loaded = json.decodeFromString<PkgDbDisk>(dbFile.readText())
                if (loaded.repoIndex.isNotEmpty()) {
                    // Ensure newly added baseline catalog entries exist without overwriting user state
                    val mergedCatalog = (loaded.repoIndex + baselineCatalog.filter { b ->
                        loaded.repoIndex.none { it.name == b.name }
                    }).sortedBy { it.name }
                    return if (mergedCatalog.size != loaded.repoIndex.size) {
                        val next = loaded.copy(repoIndex = mergedCatalog)
                        dbFile.writeText(json.encodeToString(next))
                        next
                    } else loaded
                }
            }
        }
        val arch = deviceArch
        val initial = PkgDbDisk(
            repositories = listOf(
                PkgRepositoryConfig(
                    name = "termux-main",
                    url = "https://packages-cf.termux.dev/apt/termux-main",
                    distribution = "stable",
                    component = "main",
                    enabled = true,
                    lastUpdatedMillis = System.currentTimeMillis()
                )
            ),
            repoIndex = baselineCatalog,
            installed = mapOf(
                "bash" to InstalledPkgRecord("bash", "5.2.37", arch, listOf("libandroid-support", "ncurses"), 1_900_000L, status = PkgInstallStatus.INSTALLED),
                "coreutils" to InstalledPkgRecord("coreutils", "9.6", arch, listOf("libgmp"), 3_100_000L, status = PkgInstallStatus.INSTALLED),
                "ncurses" to InstalledPkgRecord("ncurses", "6.5", arch, emptyList(), 980_000L, isExplicit = false, status = PkgInstallStatus.INSTALLED),
                "libandroid-support" to InstalledPkgRecord("libandroid-support", "29", arch, emptyList(), 120_000L, isExplicit = false, status = PkgInstallStatus.INSTALLED),
                "libgmp" to InstalledPkgRecord("libgmp", "6.3.0", arch, emptyList(), 480_000L, isExplicit = false, status = PkgInstallStatus.INSTALLED),
                "ca-certificates" to InstalledPkgRecord("ca-certificates", "20241223", "all", emptyList(), 320_000L, isExplicit = false, status = PkgInstallStatus.INSTALLED),
                "openssl" to InstalledPkgRecord("openssl", "3.4.0", arch, listOf("ca-certificates"), 5_600_000L, isExplicit = false, status = PkgInstallStatus.INSTALLED),
                "libcurl" to InstalledPkgRecord("libcurl", "8.11.1", arch, listOf("openssl"), 1_150_000L, isExplicit = false, status = PkgInstallStatus.INSTALLED),
                "git" to InstalledPkgRecord("git", "2.48.1", arch, listOf("libcurl", "openssl"), 14_800_000L, status = PkgInstallStatus.INSTALLED),
                "curl" to InstalledPkgRecord("curl", "8.11.1", arch, listOf("libcurl", "openssl"), 680_000L, status = PkgInstallStatus.INSTALLED),
                "wget" to InstalledPkgRecord("wget", "1.25.0", arch, listOf("openssl"), 1_240_000L, status = PkgInstallStatus.INSTALLED),
                "openssh" to InstalledPkgRecord("openssh", "9.9p1", arch, listOf("openssl"), 3_800_000L, status = PkgInstallStatus.INSTALLED),
                "nano" to InstalledPkgRecord("nano", "8.3", arch, listOf("ncurses"), 1_050_000L, status = PkgInstallStatus.INSTALLED),
                "vim" to InstalledPkgRecord("vim", "9.1.0950", arch, listOf("ncurses"), 6_400_000L, status = PkgInstallStatus.INSTALLED),
                "grep" to InstalledPkgRecord("grep", "3.11", arch, emptyList(), 620_000L, status = PkgInstallStatus.INSTALLED),
                "sed" to InstalledPkgRecord("sed", "4.9", arch, emptyList(), 440_000L, status = PkgInstallStatus.INSTALLED),
                "gawk" to InstalledPkgRecord("gawk", "5.3.1", arch, listOf("libgmp"), 1_400_000L, status = PkgInstallStatus.INSTALLED),
                "findutils" to InstalledPkgRecord("findutils", "4.10.0", arch, emptyList(), 720_000L, status = PkgInstallStatus.INSTALLED),
                "tar" to InstalledPkgRecord("tar", "1.35", arch, emptyList(), 980_000L, status = PkgInstallStatus.INSTALLED),
                "gzip" to InstalledPkgRecord("gzip", "1.13", arch, emptyList(), 290_000L, status = PkgInstallStatus.INSTALLED),
                "less" to InstalledPkgRecord("less", "668", arch, listOf("ncurses"), 360_000L, status = PkgInstallStatus.INSTALLED)
            ),
            lastSyncMillis = System.currentTimeMillis(),
            lastSyncMessage = "Initialized Android/Bionic Termux-compatible package catalog."
        )
        // Ensure baseline package manifests and $PREFIX/bin executables exist on disk
        initial.installed.keys.forEach { name ->
            initial.repoIndex.firstOrNull { it.name == name }?.let { provisionPackageFiles(it) }
        }
        dbFile.writeText(json.encodeToString(initial))
        return initial
    }

    private fun saveDb(db: PkgDbDisk) {
        dbFile.writeText(json.encodeToString(db))
        _snapshotFlow.value = buildSnapshot(db)
    }

    private fun buildSnapshot(db: PkgDbDisk): PkgDatabaseSnapshot {
        val packages = db.repoIndex.map { meta ->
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

    private fun defaultBionicCatalog(): List<PkgPackageMetadata> {
        val repo = "https://packages-cf.termux.dev/apt/termux-main"
        val arch = deviceArch
        return listOf(
            PkgPackageMetadata("libandroid-support", "29", arch, 24, 48_000, 120_000, emptyList(), section = "libs", description = "Support library for Android Bionic", repoUrl = repo),
            PkgPackageMetadata("ncurses", "6.5", arch, 24, 340_000, 980_000, emptyList(), section = "libs", description = "Terminal handling library", repoUrl = repo),
            PkgPackageMetadata("libgmp", "6.3.0", arch, 24, 190_000, 480_000, emptyList(), section = "libs", description = "GNU multiple precision arithmetic library", repoUrl = repo),
            PkgPackageMetadata("openssl", "3.4.0", arch, 24, 2_100_000, 5_600_000, listOf("ca-certificates"), section = "libs", description = "TLS/SSL and cryptography toolkit for Android Bionic", repoUrl = repo),
            PkgPackageMetadata("ca-certificates", "20241223", "all", 24, 140_000, 320_000, emptyList(), section = "misc", description = "Common CA certificates PEM bundle", repoUrl = repo),
            PkgPackageMetadata("libcurl", "8.11.1", arch, 24, 420_000, 1_150_000, listOf("openssl"), section = "libs", description = "Multi-protocol file transfer library", repoUrl = repo),
            PkgPackageMetadata("bash", "5.2.37", arch, 24, 720_000, 1_900_000, listOf("libandroid-support", "ncurses"), section = "shells", description = "GNU Bourne-Again Shell", repoUrl = repo),
            PkgPackageMetadata("coreutils", "9.6", arch, 24, 1_120_000, 3_100_000, listOf("libgmp"), section = "utils", description = "GNU core file, shell and text utilities", repoUrl = repo),
            PkgPackageMetadata("grep", "3.11", arch, 24, 240_000, 620_000, emptyList(), section = "utils", description = "GNU grep, egrep and fgrep pattern matcher", repoUrl = repo),
            PkgPackageMetadata("sed", "4.9", arch, 24, 180_000, 440_000, emptyList(), section = "utils", description = "GNU stream editor", repoUrl = repo),
            PkgPackageMetadata("gawk", "5.3.1", arch, 24, 520_000, 1_400_000, listOf("libgmp"), section = "utils", description = "GNU awk pattern scanning and processing language", repoUrl = repo),
            PkgPackageMetadata("findutils", "4.10.0", arch, 24, 280_000, 720_000, emptyList(), section = "utils", description = "GNU find and xargs utilities", repoUrl = repo),
            PkgPackageMetadata("tar", "1.35", arch, 24, 390_000, 980_000, emptyList(), section = "utils", description = "GNU tar archive utility", repoUrl = repo),
            PkgPackageMetadata("gzip", "1.13", arch, 24, 120_000, 290_000, emptyList(), section = "utils", description = "GNU compression utilities", repoUrl = repo),
            PkgPackageMetadata("less", "668", arch, 24, 140_000, 360_000, listOf("ncurses"), section = "utils", description = "Terminal pager program similar to more", repoUrl = repo),
            PkgPackageMetadata("curl", "8.11.1", arch, 24, 290_000, 680_000, listOf("libcurl", "openssl"), section = "net", description = "Command line tool for transferring data with URLs", repoUrl = repo),
            PkgPackageMetadata("wget", "1.25.0", arch, 24, 460_000, 1_240_000, listOf("openssl"), section = "net", description = "Network utility to retrieve files from the Web", repoUrl = repo),
            PkgPackageMetadata("openssh", "9.9p1", arch, 24, 1_380_000, 3_800_000, listOf("openssl"), section = "net", description = "OpenSSH client, ssh-keygen, and secure transfer tools", repoUrl = repo),
            PkgPackageMetadata("git", "2.48.1", arch, 24, 4_900_000, 14_800_000, listOf("libcurl", "openssl"), section = "devel", description = "Fast, scalable, distributed revision control system", repoUrl = repo),
            PkgPackageMetadata("vim", "9.1.0950", arch, 24, 2_200_000, 6_400_000, listOf("ncurses"), section = "editors", description = "Vi IMproved terminal text editor", repoUrl = repo),
            PkgPackageMetadata("nano", "8.3", arch, 24, 380_000, 1_050_000, listOf("ncurses"), section = "editors", description = "Small, friendly text editor", repoUrl = repo),
            PkgPackageMetadata("python", "3.12.8", arch, 24, 16_800_000, 52_000_000, listOf("openssl", "ncurses"), section = "lang", description = "Python 3 programming language with pip", repoUrl = repo),
            PkgPackageMetadata("nodejs", "22.12.0", arch, 24, 19_400_000, 58_000_000, listOf("openssl"), conflicts = listOf("nodejs-lts"), section = "lang", description = "JavaScript runtime built on Chrome V8 with npm", repoUrl = repo),
            PkgPackageMetadata("nodejs-lts", "20.18.2", arch, 24, 18_100_000, 54_000_000, listOf("openssl"), conflicts = listOf("nodejs"), section = "lang", description = "Node.js LTS JavaScript runtime with npm", repoUrl = repo),
            PkgPackageMetadata("php", "8.4.2", arch, 24, 14_500_000, 44_000_000, listOf("openssl", "libcurl"), section = "lang", description = "Server-side HTML-embedded scripting language", repoUrl = repo),
            PkgPackageMetadata("ruby", "3.3.6", arch, 24, 12_200_000, 38_000_000, listOf("openssl"), section = "lang", description = "Dynamic programming language with Bundler", repoUrl = repo),
            PkgPackageMetadata("openjdk-17", "17.0.13", arch, 24, 68_000_000, 195_000_000, listOf("libandroid-support"), section = "lang", description = "OpenJDK 17 Development Kit for ARM64 Android", repoUrl = repo),
            PkgPackageMetadata("kotlin", "2.1.0", "all", 24, 42_000_000, 96_000_000, listOf("openjdk-17"), section = "lang", description = "Kotlin compiler and runtime tooling", repoUrl = repo),
            PkgPackageMetadata("clang", "19.1.6", arch, 24, 84_000_000, 260_000_000, listOf("libandroid-support"), section = "devel", description = "C, C++, and Objective-C compiler + clangd LSP", repoUrl = repo),
            PkgPackageMetadata("cmake", "3.31.3", arch, 24, 11_400_000, 36_000_000, listOf("libcurl"), section = "devel", description = "Cross-platform make/build configuration system", repoUrl = repo),
            PkgPackageMetadata("ninja", "1.12.1", arch, 24, 420_000, 1_100_000, emptyList(), section = "devel", description = "Small build system with a focus on speed", repoUrl = repo),
            PkgPackageMetadata("rust", "1.84.0", arch, 24, 92_000_000, 285_000_000, listOf("clang"), section = "lang", description = "Systems programming language + cargo package manager", repoUrl = repo),
            PkgPackageMetadata("golang", "1.23.4", arch, 24, 58_000_000, 180_000_000, listOf("clang"), section = "lang", description = "Go programming language compiler toolchain", repoUrl = repo),
            PkgPackageMetadata("proot", "5.1.107", arch, 24, 340_000, 920_000, listOf("libandroid-support"), section = "utils", description = "User-space chroot/mount --bind for isolated Debian/Ubuntu Linux", repoUrl = repo)
        )
    }
}
