package com.example.storage

import com.example.core.model.FileNode
import com.example.core.model.ProjectWorkspace
import com.example.core.model.WorkspaceStorageMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

class InternalWorkspaceManager(
    private val appFilesDir: File,
    private val externalAppFilesDir: File? = null
) {
    fun isExternalAppDataAvailable(): Boolean = externalAppFilesDir != null

    fun isPermittedWorkspaceDirectory(dir: File): Boolean {
        val target = runCatching { dir.canonicalFile }.getOrNull() ?: return false
        val appBases = listOfNotNull(appFilesDir, externalAppFilesDir).mapNotNull {
            runCatching { it.canonicalFile }.getOrNull()
        }
        val insideAppBase = appBases.any { base ->
            val rel = target.relativeToOrNull(base)?.invariantSeparatorsPath ?: return@any false
            val parts = rel.split('/').filter { it.isNotBlank() }
            if (parts.size < 2) return@any false
            val top = parts.first()
            top != "home" && top != "usr" && !top.startsWith("jcode_") && !top.startsWith(".")
        }
        if (insideAppBase) return true

        val extBases = listOf(File("/storage/emulated/0"), File("/sdcard")).mapNotNull {
            runCatching { it.canonicalFile }.getOrNull()
        }.distinctBy { it.path }
        return extBases.any { extBase ->
            val rel = target.relativeToOrNull(extBase)?.invariantSeparatorsPath ?: return@any false
            val parts = rel.split('/').filter { it.isNotBlank() }
            parts.isNotEmpty() &&
                !parts.first().equals("Android", ignoreCase = true) &&
                !parts.first().startsWith(".")
        }
    }

    private fun sanitizeSubdir(subdir: String): String {
        val cleaned = subdir.trim()
            .replace("..", "")
            .trim('/')
        return if (
            cleaned.isBlank() ||
            cleaned == "." ||
            cleaned == "home" ||
            cleaned == "usr" ||
            cleaned.startsWith("jcode_")
        ) {
            "workspaces"
        } else {
            cleaned
        }
    }

    fun getWorkspacesRoot(
        subdir: String = "workspaces",
        mode: WorkspaceStorageMode = WorkspaceStorageMode.INTERNAL
    ): File {
        val cleanSubdir = sanitizeSubdir(subdir)
        val baseDir = if (mode == WorkspaceStorageMode.EXTERNAL_APP_DATA && externalAppFilesDir != null) {
            externalAppFilesDir
        } else {
            appFilesDir
        }
        return File(baseDir, cleanSubdir).apply {
            if (!exists()) mkdirs()
        }
    }

    fun getDisplayPath(
        subdir: String = "workspaces",
        mode: WorkspaceStorageMode = WorkspaceStorageMode.INTERNAL
    ): String {
        val cleanSubdir = sanitizeSubdir(subdir)
        return if (mode == WorkspaceStorageMode.EXTERNAL_APP_DATA) {
            externalAppFilesDir?.let { File(it, cleanSubdir).absolutePath }
                ?: "Android/data/<package>/files/$cleanSubdir (unavailable)"
        } else {
            File(appFilesDir, cleanSubdir).absolutePath
        }
    }

    suspend fun ensureStarterProject(
        subdir: String = "workspaces",
        mode: WorkspaceStorageMode = WorkspaceStorageMode.INTERNAL
    ): ProjectWorkspace =
        withContext(Dispatchers.IO) {
            if (mode == WorkspaceStorageMode.EXTERNAL_APP_DATA && externalAppFilesDir == null) {
                error("External Android/data directory is unavailable.")
            }
            val root = getWorkspacesRoot(subdir, mode)
            val existing = root.listFiles()?.filter { it.isDirectory }?.sortedBy { it.name.lowercase() }.orEmpty()
            if (existing.isNotEmpty()) {
                val first = existing.first()
                return@withContext ProjectWorkspace(
                    id = first.absolutePath,
                    name = first.name,
                    rootPathOrUri = first.absolutePath,
                    isExternalSaf = false,
                    isGitRepo = File(first, ".git").exists(),
                    storageMode = mode
                )
            }
            createStarterWebProject(root, "starter-web-app", mode)
        }

    suspend fun createProject(
        name: String,
        template: ProjectTemplate = ProjectTemplate.WEB_STARTER,
        subdir: String = "workspaces",
        mode: WorkspaceStorageMode = WorkspaceStorageMode.INTERNAL
    ): Result<ProjectWorkspace> = withContext(Dispatchers.IO) {
        runCatching {
            if (mode == WorkspaceStorageMode.EXTERNAL_APP_DATA) {
                require(externalAppFilesDir != null) { "External Android/data directory is unavailable." }
            }
            val safeName = sanitizeName(name)
            val root = getWorkspacesRoot(subdir, mode)
            val target = resolveConfined(root, safeName)
            require(!target.exists()) { "Project '$safeName' already exists." }
            target.mkdirs()
            when (template) {
                ProjectTemplate.WEB_STARTER -> seedWebStarterFiles(target, safeName)
                ProjectTemplate.KOTLIN_STARTER -> seedKotlinStarterFiles(target, safeName)
                ProjectTemplate.PYTHON_STARTER -> seedPythonStarterFiles(target, safeName)
                ProjectTemplate.EMPTY -> File(target, "README.md").writeText("# $safeName\n\nCreated with JCode.\n")
            }
            ProjectWorkspace(
                id = target.absolutePath,
                name = target.name,
                rootPathOrUri = target.absolutePath,
                isExternalSaf = false,
                isGitRepo = false,
                storageMode = mode
            )
        }
    }

    suspend fun listProjects(
        subdir: String = "workspaces",
        mode: WorkspaceStorageMode? = null
    ): List<ProjectWorkspace> =
        withContext(Dispatchers.IO) {
            val modesToScan = when {
                mode != null -> listOf(mode)
                externalAppFilesDir != null -> listOf(WorkspaceStorageMode.INTERNAL, WorkspaceStorageMode.EXTERNAL_APP_DATA)
                else -> listOf(WorkspaceStorageMode.INTERNAL)
            }
            modesToScan.flatMap { scanMode ->
                if (scanMode == WorkspaceStorageMode.EXTERNAL_APP_DATA && externalAppFilesDir == null) {
                    emptyList()
                } else {
                    val root = getWorkspacesRoot(subdir, scanMode)
                    root.listFiles()
                        ?.filter { it.isDirectory && !it.name.startsWith(".") && !it.name.startsWith("jcode_") }
                        ?.sortedByDescending { it.lastModified() }
                        ?.map { dir ->
                            ProjectWorkspace(
                                id = dir.absolutePath,
                                name = dir.name,
                                rootPathOrUri = dir.absolutePath,
                                isExternalSaf = false,
                                isGitRepo = File(dir, ".git").exists(),
                                lastOpenedMillis = dir.lastModified(),
                                storageMode = scanMode
                            )
                        }.orEmpty()
                }
            }
        }

    suspend fun listChildren(
        projectRootPath: String,
        directoryPath: String,
        depth: Int = 0
    ): List<FileNode> = withContext(Dispatchers.IO) {
        val root = File(projectRootPath).canonicalFile
        val dir = File(directoryPath).canonicalFile
        if (!isInsideOrEqual(root, dir) || !dir.isDirectory) return@withContext emptyList()
        dir.listFiles()
            ?.filter { it.name != ".git" }
            ?.sortedWith(compareBy<File> { !it.isDirectory }.thenBy { it.name.lowercase() })
            ?.map { file ->
                FileNode(
                    name = file.name,
                    pathOrUri = file.absolutePath,
                    isDirectory = file.isDirectory,
                    sizeBytes = if (file.isFile) file.length() else 0L,
                    lastModifiedMillis = file.lastModified(),
                    isExternalSaf = false,
                    depth = depth
                )
            }.orEmpty()
    }

    suspend fun searchFiles(
        projectRootPath: String,
        query: String,
        limit: Int = 100
    ): List<FileNode> = withContext(Dispatchers.IO) {
        val needle = query.trim().lowercase()
        if (needle.isBlank()) return@withContext emptyList()
        val root = File(projectRootPath).canonicalFile
        if (!root.exists()) return@withContext emptyList()
        val matches = mutableListOf<FileNode>()
        fun walk(dir: File, depth: Int) {
            if (matches.size >= limit) return
            val children = dir.listFiles() ?: return
            for (child in children) {
                if (child.name == ".git") continue
                if (child.name.lowercase().contains(needle)) {
                    matches += FileNode(
                        name = child.name,
                        pathOrUri = child.absolutePath,
                        isDirectory = child.isDirectory,
                        sizeBytes = if (child.isFile) child.length() else 0L,
                        lastModifiedMillis = child.lastModified(),
                        isExternalSaf = false,
                        depth = depth
                    )
                    if (matches.size >= limit) return
                }
                if (child.isDirectory) {
                    walk(child, depth + 1)
                }
            }
        }
        walk(root, 0)
        matches
    }

    suspend fun createFile(projectRootPath: String, parentDirPath: String, fileName: String): Result<FileNode> =
        withContext(Dispatchers.IO) {
            runCatching {
                val root = File(projectRootPath).canonicalFile
                val parent = File(parentDirPath).canonicalFile
                require(isInsideOrEqual(root, parent) && parent.isDirectory) { "Invalid parent directory." }
                val clean = sanitizeName(fileName)
                val target = resolveConfined(parent, clean)
                require(!target.exists()) { "'$clean' already exists." }
                target.createNewFile()
                FileNode(
                    name = target.name,
                    pathOrUri = target.absolutePath,
                    isDirectory = false,
                    sizeBytes = 0L,
                    lastModifiedMillis = target.lastModified()
                )
            }
        }

    suspend fun createFolder(projectRootPath: String, parentDirPath: String, folderName: String): Result<FileNode> =
        withContext(Dispatchers.IO) {
            runCatching {
                val root = File(projectRootPath).canonicalFile
                val parent = File(parentDirPath).canonicalFile
                require(isInsideOrEqual(root, parent) && parent.isDirectory) { "Invalid parent directory." }
                val clean = sanitizeName(folderName)
                val target = resolveConfined(parent, clean)
                require(!target.exists()) { "'$clean' already exists." }
                require(target.mkdirs()) { "Unable to create folder '$clean'." }
                FileNode(
                    name = target.name,
                    pathOrUri = target.absolutePath,
                    isDirectory = true,
                    lastModifiedMillis = target.lastModified()
                )
            }
        }

    suspend fun rename(projectRootPath: String, targetPath: String, newName: String): Result<FileNode> =
        withContext(Dispatchers.IO) {
            runCatching {
                val root = File(projectRootPath).canonicalFile
                val source = File(targetPath).canonicalFile
                require(isInsideStrict(root, source)) { "Access denied outside workspace." }
                val clean = sanitizeName(newName)
                val dest = resolveConfined(source.parentFile!!, clean)
                require(!dest.exists()) { "'$clean' already exists." }
                require(source.renameTo(dest)) { "Rename failed." }
                FileNode(
                    name = dest.name,
                    pathOrUri = dest.absolutePath,
                    isDirectory = dest.isDirectory,
                    sizeBytes = if (dest.isFile) dest.length() else 0L,
                    lastModifiedMillis = dest.lastModified()
                )
            }
        }

    suspend fun delete(projectRootPath: String, targetPath: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val root = File(projectRootPath).canonicalFile
                val target = File(targetPath).canonicalFile
                require(isInsideStrict(root, target)) { "Cannot delete workspace root or external file." }
                require(target.deleteRecursively()) { "Failed to delete '${target.name}'." }
            }
        }

    suspend fun copyTo(
        projectRootPath: String,
        sourcePath: String,
        destDirPath: String
    ): Result<FileNode> = withContext(Dispatchers.IO) {
        runCatching {
            val root = File(projectRootPath).canonicalFile
            val src = File(sourcePath).canonicalFile
            val destDir = File(destDirPath).canonicalFile
            require(isInsideStrict(root, src) && isInsideOrEqual(root, destDir) && destDir.isDirectory) {
                "Invalid copy target."
            }
            var candidate = resolveConfined(destDir, src.name)
            if (candidate.exists()) {
                val base = src.nameWithoutExtension
                val ext = src.extension
                val suffix = "_copy_${UUID.randomUUID().toString().take(4)}"
                val newName = if (src.isDirectory || ext.isBlank()) "$base$suffix" else "$base$suffix.$ext"
                candidate = resolveConfined(destDir, newName)
            }
            if (src.isDirectory) {
                src.copyRecursively(candidate, overwrite = false)
            } else {
                src.copyTo(candidate, overwrite = false)
            }
            FileNode(
                name = candidate.name,
                pathOrUri = candidate.absolutePath,
                isDirectory = candidate.isDirectory,
                sizeBytes = if (candidate.isFile) candidate.length() else 0L,
                lastModifiedMillis = candidate.lastModified()
            )
        }
    }

    suspend fun moveTo(
        projectRootPath: String,
        sourcePath: String,
        destDirPath: String
    ): Result<FileNode> = withContext(Dispatchers.IO) {
        runCatching {
            val root = File(projectRootPath).canonicalFile
            val src = File(sourcePath).canonicalFile
            val destDir = File(destDirPath).canonicalFile
            require(isInsideStrict(root, src) && isInsideOrEqual(root, destDir) && destDir.isDirectory) {
                "Invalid move target."
            }
            require(!isInsideOrEqual(src, destDir)) { "Cannot move a folder into itself." }
            val dest = resolveConfined(destDir, src.name)
            require(!dest.exists()) { "'${src.name}' already exists in destination." }
            if (!src.renameTo(dest)) {
                if (src.isDirectory) src.copyRecursively(dest, overwrite = false) else src.copyTo(dest)
                src.deleteRecursively()
            }
            FileNode(
                name = dest.name,
                pathOrUri = dest.absolutePath,
                isDirectory = dest.isDirectory,
                sizeBytes = if (dest.isFile) dest.length() else 0L,
                lastModifiedMillis = dest.lastModified()
            )
        }
    }

    suspend fun readFileText(projectRootPath: String, filePath: String): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val root = File(projectRootPath).canonicalFile
                val file = File(filePath).canonicalFile
                require(isInsideStrict(root, file) && file.isFile) { "File not found inside workspace." }
                if (file.length() > MAX_EDITABLE_BYTES) {
                    throw IllegalStateException(
                        "File is ${(file.length() / 1024)} KB (exceeds ${MAX_EDITABLE_BYTES / 1024} KB safe editor limit)."
                    )
                }
                file.readText(Charsets.UTF_8)
            }
        }

    suspend fun writeFileText(projectRootPath: String, filePath: String, content: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            runCatching {
                val root = File(projectRootPath).canonicalFile
                val file = File(filePath).canonicalFile
                require(isInsideStrict(root, file)) { "Cannot write outside workspace." }
                file.parentFile?.mkdirs()
                file.writeText(content, Charsets.UTF_8)
            }
        }

    fun relativePath(projectRootPath: String, filePath: String): String {
        val root = File(projectRootPath).canonicalFile
        val target = File(filePath).canonicalFile
        return target.relativeToOrNull(root)?.invariantSeparatorsPath ?: target.name
    }

    private fun createStarterWebProject(
        root: File,
        name: String,
        mode: WorkspaceStorageMode
    ): ProjectWorkspace {
        val dir = resolveConfined(root, name)
        dir.mkdirs()
        seedWebStarterFiles(dir, name)
        return ProjectWorkspace(
            id = dir.absolutePath,
            name = dir.name,
            rootPathOrUri = dir.absolutePath,
            isExternalSaf = false,
            isGitRepo = false,
            storageMode = mode
        )
    }

    private fun seedWebStarterFiles(dir: File, projectName: String) {
        File(dir, "index.html").writeText(
            """
            <!DOCTYPE html>
            <html lang="en">
            <head>
              <meta charset="UTF-8" />
              <meta name="viewport" content="width=device-width, initial-scale=1.0" />
              <title>$projectName — JCode Starter</title>
              <link rel="stylesheet" href="styles.css" />
            </head>
            <body>
              <main class="card">
                <span class="badge">JCode Mobile IDE</span>
                <h1>Hello from $projectName</h1>
                <p>Edit HTML, CSS, or JavaScript and tap Preview to inspect live changes.</p>
                <button id="counterBtn" type="button">Tap count: 0</button>
              </main>
              <script src="app.js"></script>
            </body>
            </html>
            """.trimIndent()
        )
        File(dir, "styles.css").writeText(
            """
            :root {
              color-scheme: dark;
              font-family: system-ui, -apple-system, sans-serif;
            }
            body {
              margin: 0;
              min-height: 100vh;
              display: grid;
              place-items: center;
              background: #0f141b;
              color: #e6edf3;
              padding: 20px;
            }
            .card {
              max-width: 420px;
              background: #161d27;
              border: 1px solid #303b4d;
              border-radius: 16px;
              padding: 24px;
            }
            .badge {
              display: inline-block;
              font-size: 12px;
              font-weight: 600;
              color: #58a6ff;
              background: #183658;
              padding: 4px 10px;
              border-radius: 999px;
            }
            button {
              margin-top: 12px;
              background: #58a6ff;
              color: #061b33;
              border: 0;
              border-radius: 10px;
              padding: 10px 16px;
              font-weight: 600;
              font-size: 15px;
            }
            """.trimIndent()
        )
        File(dir, "app.js").writeText(
            """
            let count = 0;
            const btn = document.getElementById('counterBtn');
            if (btn) {
              btn.addEventListener('click', () => {
                count += 1;
                btn.textContent = `Tap count: ${'$'}{count}`;
                console.log('Counter updated:', count);
              });
            }
            """.trimIndent()
        )
        File(dir, "README.md").writeText(
            """
            # $projectName

            Created in **JCode** for Android.

            - Open `index.html`, `styles.css`, or `app.js` in tabs.
            - Tap **Preview** to run in the isolated Web Preview.
            - Open **Source Control** to initialize Git, commit, and push.
            """.trimIndent()
        )
    }

    private fun seedKotlinStarterFiles(dir: File, projectName: String) {
        val src = File(dir, "src").apply { mkdirs() }
        File(src, "Main.kt").writeText(
            """
            fun main() {
                val project = "$projectName"
                println("Running ${'$'}project in JCode")
            }
            """.trimIndent()
        )
        File(dir, "README.md").writeText("# $projectName\n\nKotlin workspace created in JCode.\n")
    }

    private fun seedPythonStarterFiles(dir: File, projectName: String) {
        File(dir, "main.py").writeText(
            """
            def greet(name: str) -> str:
                return f"Hello from {name}!"

            if __name__ == "__main__":
                print(greet("$projectName"))
            """.trimIndent()
        )
        File(dir, "README.md").writeText("# $projectName\n\nPython workspace created in JCode.\n")
    }

    private fun sanitizeName(name: String): String {
        val trimmed = name.trim()
        require(trimmed.isNotBlank()) { "Name cannot be empty." }
        require(!trimmed.contains('/') && !trimmed.contains('\\') && trimmed != "." && trimmed != "..") {
            "Invalid name '$trimmed'."
        }
        return trimmed
    }

    private fun resolveConfined(parent: File, childName: String): File {
        val parentCanonical = parent.canonicalFile
        val candidate = File(parentCanonical, childName).canonicalFile
        require(isInsideStrict(parentCanonical, candidate)) { "Path escapes workspace directory." }
        return candidate
    }

    private fun isInsideStrict(base: File, target: File): Boolean {
        val basePath = base.canonicalPath
        val targetPath = target.canonicalPath
        return targetPath.startsWith(basePath + File.separator)
    }

    private fun isInsideOrEqual(base: File, target: File): Boolean {
        val basePath = base.canonicalPath
        val targetPath = target.canonicalPath
        return targetPath == basePath || targetPath.startsWith(basePath + File.separator)
    }

    enum class ProjectTemplate(val label: String) {
        WEB_STARTER("HTML / CSS / JS Starter"),
        KOTLIN_STARTER("Kotlin Starter"),
        PYTHON_STARTER("Python Starter"),
        EMPTY("Empty Project")
    }

    companion object {
        const val MAX_EDITABLE_BYTES = 2 * 1024 * 1024L
    }
}
