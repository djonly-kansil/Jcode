package com.example

import com.example.core.common.CodeLanguage
import com.example.core.common.TokenRedactor
import com.example.core.common.stringsFor
import com.example.core.model.AppLanguage
import com.example.core.model.EditorTab
import com.example.core.model.GitAccount
import com.example.core.model.GitFileChangeKind
import com.example.core.model.GitProvider
import com.example.core.model.WorkspaceStorageMode
import com.example.git.JGitEngine
import com.example.network.GitProviderClient
import com.example.security.CredentialCipher
import com.example.security.EncryptedCredentialStore
import com.example.storage.InternalWorkspaceManager
import com.example.storage.ZipBackupManager
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.eclipse.jgit.api.Git
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class JCodeCoreAndGitTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class FakeAesCipher : CredentialCipher {
        override fun encrypt(plaintext: String): String = "ENC:${plaintext.reversed()}"
        override fun decrypt(ciphertextPayload: String): String = ciphertextPayload.removePrefix("ENC:").reversed()
    }

    @Test
    fun `file operations CRUD copy move and confinement`() = runTest {
        val root = tempFolder.newFolder("appFiles")
        val manager = InternalWorkspaceManager(root)
        val starter = manager.ensureStarterProject()
        assertTrue(File(starter.rootPathOrUri, "index.html").exists())

        val projDir = starter.rootPathOrUri
        val created = manager.createFile(projDir, projDir, "notes.md").getOrThrow()
        assertEquals("notes.md", created.name)

        manager.writeFileText(projDir, created.pathOrUri, "# Hello JCode").getOrThrow()
        assertEquals("# Hello JCode", manager.readFileText(projDir, created.pathOrUri).getOrThrow())

        val folder = manager.createFolder(projDir, projDir, "docs").getOrThrow()
        val copied = manager.copyTo(projDir, created.pathOrUri, folder.pathOrUri).getOrThrow()
        assertTrue(File(copied.pathOrUri).exists())

        val renamed = manager.rename(projDir, copied.pathOrUri, "guide.md").getOrThrow()
        assertEquals("guide.md", renamed.name)

        val moved = manager.moveTo(projDir, renamed.pathOrUri, projDir).getOrThrow()
        assertTrue(File(projDir, "guide.md").exists())

        // Path traversal must fail
        assertTrue(manager.readFileText(projDir, "$projDir/../../etc/passwd").isFailure)

        manager.delete(projDir, moved.pathOrUri).getOrThrow()
        assertFalse(File(projDir, "guide.md").exists())
    }

    @Test
    fun `editor tab dirty state and 16 language detections`() {
        val cases = mapOf(
            "index.html" to CodeLanguage.HTML,
            "styles.css" to CodeLanguage.CSS,
            "app.js" to CodeLanguage.JAVASCRIPT,
            "main.ts" to CodeLanguage.TYPESCRIPT,
            "package.json" to CodeLanguage.JSON,
            "AndroidManifest.xml" to CodeLanguage.XML,
            "README.md" to CodeLanguage.MARKDOWN,
            "script.py" to CodeLanguage.PYTHON,
            "index.php" to CodeLanguage.PHP,
            "App.java" to CodeLanguage.JAVA,
            "Main.kt" to CodeLanguage.KOTLIN,
            "util.c" to CodeLanguage.C,
            "engine.cpp" to CodeLanguage.CPP,
            "schema.sql" to CodeLanguage.SQL,
            "android-build.yml" to CodeLanguage.YAML,
            "deploy.sh" to CodeLanguage.BASH
        )
        cases.forEach { (file, expected) ->
            assertEquals("Expected $expected for $file", expected, CodeLanguage.fromFileName(file))
        }

        val cleanTab = EditorTab("1", "app.js", "/tmp/app.js", "app.js", "javascript", "let x = 1;", "let x = 1;")
        assertFalse(cleanTab.isDirty)
        val dirtyTab = cleanTab.copy(content = "let x = 2;")
        assertTrue(dirtyTab.isDirty)
    }

    @Test
    fun `git status commit branch diff and local clone push pull errors`() = runTest {
        val engine = JGitEngine()
        val bareDir = tempFolder.newFolder("remote.git")
        Git.init().setBare(true).setDirectory(bareDir).setInitialBranch("main").call().close()

        val repo1 = tempFolder.newFolder("repo1")
        engine.init(repo1, "main").getOrThrow()
        File(repo1, "hello.txt").writeText("line 1\n")

        val untrackedStatus = engine.getStatus(repo1)
        assertTrue(untrackedStatus.isGitRepo)
        assertEquals(GitFileChangeKind.UNTRACKED, untrackedStatus.untrackedFiles.single().kind)

        engine.stageAll(repo1).getOrThrow()
        val firstCommit = engine.commit(repo1, "Initial commit", "Dev", "dev@jcode.local").getOrThrow()
        assertEquals("Initial commit", firstCommit.message)

        // Modify file and inspect diff
        File(repo1, "hello.txt").writeText("line 1\nline 2\n")
        val diffs = engine.getWorkingTreeDiff(repo1)
        assertEquals(1, diffs.size)
        assertEquals("MODIFY", diffs.first().changeType)
        assertTrue(diffs.first().lines.any { it.text.contains("line 2") })

        // Dirty tree blocks unsafe checkout
        assertTrue(engine.checkoutBranch(repo1, "feature").isFailure)

        engine.stageAll(repo1).getOrThrow()
        engine.commit(repo1, "Second commit", "Dev", "dev@jcode.local").getOrThrow()

        // Branch create & checkout
        engine.createBranch(repo1, "feature", checkout = true).getOrThrow()
        assertEquals("feature", engine.getStatus(repo1).currentBranch)
        engine.checkoutBranch(repo1, "main").getOrThrow()

        // Validate remote URL checks and bind local bare remote via JGit URIish for offline push/pull tests
        assertTrue(engine.addOrUpdateRemote(repo1, "upstream", "https://github.com/example/jcode.git").isSuccess)
        assertTrue(engine.addOrUpdateRemote(repo1, "bad", "not-a-valid-url").isFailure)
        Git.open(repo1).use { git ->
            git.remoteAdd().setName("origin").setUri(org.eclipse.jgit.transport.URIish(bareDir.toURI().toString())).call()
        }
        val pushOk = engine.push(repo1, "origin", null)
        assertTrue(pushOk.isSuccess)

        // Clone bare remote into repo2 (using JGit directly since cloneRepository enforces HTTP/HTTPS)
        val repo2 = File(tempFolder.root, "repo2")
        Git.cloneRepository().setURI(bareDir.toURI().toString()).setDirectory(repo2).call().close()
        assertTrue(File(repo2, "hello.txt").exists())

        // Verify dirty pull guard never overwrites uncommitted changes
        File(repo2, "hello.txt").writeText("local uncommitted edit\n")
        val dirtyPull = engine.pull(repo2, "origin", null)
        assertTrue(dirtyPull.isFailure)

        // Commit on repo2 after resetting local edit, push to bare remote, then verify repo1 divergent push is rejected
        Git.open(repo2).use { git ->
            git.checkout().setForced(true).addPath("hello.txt").call()
        }
        File(repo2, "remote_only.txt").writeText("from repo2\n")
        engine.stageAll(repo2).getOrThrow()
        engine.commit(repo2, "Remote commit", "Dev2", "dev2@jcode.local").getOrThrow()
        assertTrue(engine.push(repo2, "origin", null).isSuccess)

        File(repo1, "local_only.txt").writeText("from repo1\n")
        engine.stageAll(repo1).getOrThrow()
        engine.commit(repo1, "Divergent local commit", "Dev", "dev@jcode.local").getOrThrow()
        val rejectedPush = engine.push(repo1, "origin", null)
        assertTrue(rejectedPush.isFailure)
        assertTrue(
            rejectedPush.exceptionOrNull()?.message.orEmpty().contains("Non-fast-forward", ignoreCase = true)
        )

        // Verify non-HTTPS clone rejected cleanly
        val badClone = engine.cloneRepository("file:///tmp/x", File(tempFolder.root, "bad"), null, {}, { false })
        assertTrue(badClone.isFailure)
        assertTrue(engine.getLog(repo1).size >= 3)
    }

    @Test
    fun `credential encryption token redaction and auth error handling`() = runTest {
        val credDir = tempFolder.newFolder("creds")
        val store = EncryptedCredentialStore(credDir, FakeAesCipher())
        val secret = "ghp_superSecretTokenValue12345"
        val account = GitAccount(
            id = "acc1",
            provider = GitProvider.GITHUB,
            label = "My GitHub",
            username = "jcode-user",
            apiBaseUrl = GitProvider.GITHUB.defaultApiBaseUrl,
            isDefault = true
        )
        store.saveAccount(account, secret)
        store.bindRemoteToAccount("https://github.com/owner/repo.git", "acc1")

        // Ensure ciphertext on disk does not contain raw secret
        val diskJson = File(credDir, "credentials.enc.json").readText()
        assertFalse(diskJson.contains(secret))
        assertEquals(secret, store.getDecryptedToken("acc1"))
        assertNotNull(store.resolveAccountForRemote("https://github.com/owner/repo.git"))

        // Redactor scrubs token & embedded URL credentials
        val redacted = TokenRedactor.redact("Failed pushing with $secret to https://user:$secret@github.com/a/b.git", listOf(secret))
        assertFalse(redacted.contains(secret))
        assertEquals("https://github.com/a/b.git", TokenRedactor.stripCredentialsFromUrl("https://user:pass@github.com/a/b.git"))

        // Auth failure handling with mocked 401 OkHttp response
        val client401 = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(401)
                    .message("Unauthorized")
                    .body("""{"message":"Bad credentials $secret"}""".toResponseBody())
                    .build()
            }
            .build()
        val providerClient = GitProviderClient(client401)
        val res = providerClient.verifyAccount(GitProvider.GITHUB, "user", secret, GitProvider.GITHUB.defaultApiBaseUrl)
        assertTrue(res.isFailure)
        assertFalse(res.exceptionOrNull()?.message.orEmpty().contains(secret))
    }

    @Test
    fun `backup export excludes credentials and restore blocks zip slip`() = runTest {
        val backupMgr = ZipBackupManager()
        val srcProject = tempFolder.newFolder("projSrc")
        File(srcProject, "index.html").writeText("<h1>Hi</h1>")
        File(srcProject, "credentials.enc.json").writeText("SECRET_DATA")
        File(srcProject, "release.jks").writeText("KEYSTORE_DATA")

        val zipOut = ByteArrayOutputStream()
        val summary = backupMgr.exportProjectToZip(srcProject, zipOut).getOrThrow()
        assertEquals(1, summary.filesProcessed)
        assertEquals(2, summary.excludedEntries)

        val restoreDest = tempFolder.newFolder("projRestored")
        val restored = backupMgr.restoreProjectFromZip(ByteArrayInputStream(zipOut.toByteArray()), restoreDest).getOrThrow()
        assertEquals(1, restored.filesProcessed)
        assertTrue(File(restoreDest, "index.html").exists())
        assertFalse(File(restoreDest, "credentials.enc.json").exists())

        // Zip-Slip path traversal must throw SecurityException
        val maliciousZip = ByteArrayOutputStream()
        ZipOutputStream(maliciousZip).use { zos ->
            zos.putNextEntry(ZipEntry("../../evil.txt"))
            zos.write("pwned".toByteArray())
            zos.closeEntry()
        }
        val evilResult = backupMgr.restoreProjectFromZip(
            ByteArrayInputStream(maliciousZip.toByteArray()),
            tempFolder.newFolder("safeDest")
        )
        assertTrue(evilResult.isFailure)
    }

    @Test
    fun `internal and external android data workspaces and bilingual strings work`() = runTest {
        val internalDir = tempFolder.newFolder("internalFiles")
        val externalAppDataDir = tempFolder.newFolder("externalAndroidDataFiles")
        val manager = InternalWorkspaceManager(internalDir, externalAppDataDir)

        assertTrue(manager.isExternalAppDataAvailable())

        val internalStarter = manager.ensureStarterProject(mode = WorkspaceStorageMode.INTERNAL)
        val externalStarter = manager.ensureStarterProject(mode = WorkspaceStorageMode.EXTERNAL_APP_DATA)

        assertEquals(WorkspaceStorageMode.INTERNAL, internalStarter.storageMode)
        assertEquals(WorkspaceStorageMode.EXTERNAL_APP_DATA, externalStarter.storageMode)
        assertTrue(File(externalStarter.rootPathOrUri, "index.html").exists())
        assertTrue(externalStarter.rootPathOrUri.startsWith(externalAppDataDir.absolutePath))

        val customExternal = manager.createProject(
            name = "app-ext",
            template = InternalWorkspaceManager.ProjectTemplate.WEB_STARTER,
            mode = WorkspaceStorageMode.EXTERNAL_APP_DATA
        ).getOrThrow()
        assertEquals(WorkspaceStorageMode.EXTERNAL_APP_DATA, customExternal.storageMode)

        val allProjects = manager.listProjects()
        assertEquals(3, allProjects.size)
        assertEquals(1, manager.listProjects(mode = WorkspaceStorageMode.INTERNAL).size)
        assertEquals(2, manager.listProjects(mode = WorkspaceStorageMode.EXTERNAL_APP_DATA).size)

        // Confinement rejects traversal in external Android/data workspace too
        assertTrue(manager.readFileText(customExternal.rootPathOrUri, "${customExternal.rootPathOrUri}/../../secret").isFailure)

        // Bilingual string bundles are distinct and complete
        val idStrings = stringsFor(AppLanguage.INDONESIAN)
        val enStrings = stringsFor(AppLanguage.ENGLISH)
        assertEquals("Bahasa Indonesia", idStrings.languageName)
        assertEquals("English", enStrings.languageName)
        assertEquals("Pilih Workspace", idStrings.switchWorkspace)
        assertEquals("Choose Workspace", enStrings.switchWorkspace)
    }
}
