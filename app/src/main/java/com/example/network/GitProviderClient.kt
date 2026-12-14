package com.example.network

import android.util.Base64
import com.example.core.common.TokenRedactor
import com.example.core.model.DeviceFlowCodeState
import com.example.core.model.GitHubWorkflowInfo
import com.example.core.model.GitProvider
import com.example.core.model.RemoteRepoInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.eclipse.jgit.api.Git
import org.eclipse.jgit.transport.UsernamePasswordCredentialsProvider
import java.util.concurrent.TimeUnit

data class AccountVerificationResult(
    val username: String,
    val displayDetail: String
)

class GitProviderClient(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    suspend fun verifyAccount(
        provider: GitProvider,
        username: String,
        token: String,
        apiBaseUrl: String,
        genericRepoUrl: String? = null
    ): Result<AccountVerificationResult> = withContext(Dispatchers.IO) {
        runCatching {
            when (provider) {
                GitProvider.GITHUB -> {
                    val base = apiBaseUrl.ifBlank { provider.defaultApiBaseUrl }.trimEnd('/')
                    val req = Request.Builder()
                        .url("$base/user")
                        .header("Authorization", "Bearer $token")
                        .header("Accept", "application/vnd.github+json")
                        .build()
                    val body = executeForBody(req, token)
                    val user = json.decodeFromString<GitHubUserDto>(body)
                    AccountVerificationResult(
                        username = user.login,
                        displayDetail = "Verified GitHub user @${user.login}"
                    )
                }
                GitProvider.GITLAB -> {
                    val base = apiBaseUrl.ifBlank { provider.defaultApiBaseUrl }.trimEnd('/')
                    val req = Request.Builder()
                        .url("$base/user")
                        .header("PRIVATE-TOKEN", token)
                        .build()
                    val body = executeForBody(req, token)
                    val user = json.decodeFromString<GitLabUserDto>(body)
                    AccountVerificationResult(
                        username = user.username,
                        displayDetail = "Verified GitLab user @${user.username}"
                    )
                }
                GitProvider.BITBUCKET -> {
                    val base = apiBaseUrl.ifBlank { provider.defaultApiBaseUrl }.trimEnd('/')
                    val authHeader = buildBitbucketAuthHeader(username, token)
                    val req = Request.Builder()
                        .url("$base/user")
                        .header("Authorization", authHeader)
                        .build()
                    val body = executeForBody(req, token)
                    val user = json.decodeFromString<BitbucketUserDto>(body)
                    AccountVerificationResult(
                        username = user.username.ifBlank { username },
                        displayDetail = "Verified Bitbucket user ${user.displayName ?: user.username}"
                    )
                }
                GitProvider.GENERIC_HTTPS -> {
                    val testUrl = genericRepoUrl?.takeIf { it.isNotBlank() } ?: apiBaseUrl.trim()
                    require(testUrl.startsWith("https://") || testUrl.startsWith("http://")) {
                        "Provide an HTTPS Git repository URL to verify Generic HTTPS credentials."
                    }
                    Git.lsRemoteRepository()
                        .setRemote(TokenRedactor.stripCredentialsFromUrl(testUrl))
                        .setCredentialsProvider(
                            UsernamePasswordCredentialsProvider(username.ifBlank { "git" }, token)
                        )
                        .setHeads(true)
                        .call()
                    AccountVerificationResult(
                        username = username.ifBlank { "git" },
                        displayDetail = "Verified HTTPS Git remote access"
                    )
                }
            }
        }.mapError(token)
    }

    suspend fun startGitHubDeviceFlow(clientId: String): Result<DeviceFlowCodeState> =
        withContext(Dispatchers.IO) {
            runCatching {
                val cleanId = clientId.trim()
                require(cleanId.isNotEmpty()) {
                    "Enter your GitHub OAuth App Client ID in Settings or here before starting Device Flow."
                }
                val form = FormBody.Builder()
                    .add("client_id", cleanId)
                    .add("scope", "repo workflow read:user")
                    .build()
                val req = Request.Builder()
                    .url("https://github.com/login/device/code")
                    .header("Accept", "application/json")
                    .post(form)
                    .build()
                val body = executeForBody(req, "")
                val dto = json.decodeFromString<DeviceCodeResponseDto>(body)
                DeviceFlowCodeState(
                    deviceCode = dto.deviceCode,
                    userCode = dto.userCode,
                    verificationUri = dto.verificationUri,
                    expiresInSeconds = dto.expiresIn,
                    intervalSeconds = dto.interval.coerceAtLeast(5)
                )
            }.mapError("")
        }

    suspend fun pollGitHubDeviceFlowToken(
        clientId: String,
        deviceFlow: DeviceFlowCodeState
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val deadline = System.currentTimeMillis() + (deviceFlow.expiresInSeconds * 1000L)
            var intervalMs = deviceFlow.intervalSeconds * 1000L

            while (System.currentTimeMillis() < deadline) {
                delay(intervalMs)
                val form = FormBody.Builder()
                    .add("client_id", clientId.trim())
                    .add("device_code", deviceFlow.deviceCode)
                    .add("grant_type", "urn:ietf:params:oauth:grant-type:device_code")
                    .build()
                val req = Request.Builder()
                    .url("https://github.com/login/oauth/access_token")
                    .header("Accept", "application/json")
                    .post(form)
                    .build()
                val body = executeForBody(req, "")
                val dto = json.decodeFromString<DeviceTokenResponseDto>(body)
                if (!dto.accessToken.isNullOrBlank()) {
                    return@runCatching dto.accessToken
                }
                when (dto.error) {
                    "authorization_pending" -> continue
                    "slow_down" -> {
                        intervalMs += 5000L
                        continue
                    }
                    "expired_token" -> error("GitHub Device Flow code expired. Please try again.")
                    "access_denied" -> error("GitHub authorization was cancelled by user.")
                    else -> error(dto.errorDescription ?: dto.error ?: "Device flow failed.")
                }
            }
            error("GitHub Device Flow timed out.")
        }.mapError("")
    }

    suspend fun listRepositories(
        provider: GitProvider,
        username: String,
        token: String,
        apiBaseUrl: String
    ): Result<List<RemoteRepoInfo>> = withContext(Dispatchers.IO) {
        runCatching {
            when (provider) {
                GitProvider.GITHUB -> {
                    val base = apiBaseUrl.ifBlank { provider.defaultApiBaseUrl }.trimEnd('/')
                    val req = Request.Builder()
                        .url("$base/user/repos?sort=updated&per_page=50")
                        .header("Authorization", "Bearer $token")
                        .header("Accept", "application/vnd.github+json")
                        .build()
                    val body = executeForBody(req, token)
                    json.decodeFromString<List<GitHubRepoDto>>(body).map {
                        RemoteRepoInfo(
                            id = it.id.toString(),
                            name = it.name,
                            fullName = it.fullName,
                            cloneUrl = it.cloneUrl,
                            defaultBranch = it.defaultBranch ?: "main",
                            isPrivate = it.isPrivate,
                            description = it.description.orEmpty()
                        )
                    }
                }
                GitProvider.GITLAB -> {
                    val base = apiBaseUrl.ifBlank { provider.defaultApiBaseUrl }.trimEnd('/')
                    val req = Request.Builder()
                        .url("$base/projects?membership=true&order_by=updated_at&per_page=50")
                        .header("PRIVATE-TOKEN", token)
                        .build()
                    val body = executeForBody(req, token)
                    json.decodeFromString<List<GitLabProjectDto>>(body).map {
                        RemoteRepoInfo(
                            id = it.id.toString(),
                            name = it.name,
                            fullName = it.pathWithNamespace,
                            cloneUrl = it.httpUrlToRepo,
                            defaultBranch = it.defaultBranch ?: "main",
                            isPrivate = it.visibility == "private",
                            description = it.description.orEmpty()
                        )
                    }
                }
                GitProvider.BITBUCKET -> {
                    val base = apiBaseUrl.ifBlank { provider.defaultApiBaseUrl }.trimEnd('/')
                    val req = Request.Builder()
                        .url("$base/repositories?role=member&pagelen=50")
                        .header("Authorization", buildBitbucketAuthHeader(username, token))
                        .build()
                    val body = executeForBody(req, token)
                    val page = json.decodeFromString<BitbucketRepoPageDto>(body)
                    page.values.map { repo ->
                        val httpsClone = repo.links?.clone?.firstOrNull { it.name == "https" }?.href.orEmpty()
                        RemoteRepoInfo(
                            id = repo.uuid,
                            name = repo.name,
                            fullName = repo.fullName,
                            cloneUrl = TokenRedactor.stripCredentialsFromUrl(httpsClone),
                            defaultBranch = repo.mainbranch?.name ?: "main",
                            isPrivate = repo.isPrivate,
                            description = repo.description.orEmpty()
                        )
                    }
                }
                GitProvider.GENERIC_HTTPS -> emptyList()
            }
        }.mapError(token)
    }

    suspend fun createRepository(
        provider: GitProvider,
        username: String,
        token: String,
        apiBaseUrl: String,
        name: String,
        description: String,
        isPrivate: Boolean
    ): Result<RemoteRepoInfo> = withContext(Dispatchers.IO) {
        runCatching {
            when (provider) {
                GitProvider.GITHUB -> {
                    val base = apiBaseUrl.ifBlank { provider.defaultApiBaseUrl }.trimEnd('/')
                    val payload = """{"name":${escapeJson(name)},"description":${escapeJson(description)},"private":$isPrivate}"""
                    val req = Request.Builder()
                        .url("$base/user/repos")
                        .header("Authorization", "Bearer $token")
                        .header("Accept", "application/vnd.github+json")
                        .post(payload.toRequestBody(jsonMediaType))
                        .build()
                    val dto = json.decodeFromString<GitHubRepoDto>(executeForBody(req, token))
                    RemoteRepoInfo(
                        id = dto.id.toString(),
                        name = dto.name,
                        fullName = dto.fullName,
                        cloneUrl = dto.cloneUrl,
                        defaultBranch = dto.defaultBranch ?: "main",
                        isPrivate = dto.isPrivate,
                        description = dto.description.orEmpty()
                    )
                }
                GitProvider.GITLAB -> {
                    val base = apiBaseUrl.ifBlank { provider.defaultApiBaseUrl }.trimEnd('/')
                    val visibility = if (isPrivate) "private" else "public"
                    val payload = """{"name":${escapeJson(name)},"description":${escapeJson(description)},"visibility":"$visibility"}"""
                    val req = Request.Builder()
                        .url("$base/projects")
                        .header("PRIVATE-TOKEN", token)
                        .post(payload.toRequestBody(jsonMediaType))
                        .build()
                    val dto = json.decodeFromString<GitLabProjectDto>(executeForBody(req, token))
                    RemoteRepoInfo(
                        id = dto.id.toString(),
                        name = dto.name,
                        fullName = dto.pathWithNamespace,
                        cloneUrl = dto.httpUrlToRepo,
                        defaultBranch = dto.defaultBranch ?: "main",
                        isPrivate = dto.visibility == "private",
                        description = dto.description.orEmpty()
                    )
                }
                GitProvider.BITBUCKET -> {
                    val base = apiBaseUrl.ifBlank { provider.defaultApiBaseUrl }.trimEnd('/')
                    val slug = name.trim().lowercase().replace(Regex("[^a-z0-9-_]"), "-")
                    val owner = username.trim()
                    require(owner.isNotEmpty()) { "Bitbucket workspace/username is required to create a repository." }
                    val payload = """{"scm":"git","is_private":$isPrivate,"description":${escapeJson(description)}}"""
                    val req = Request.Builder()
                        .url("$base/repositories/$owner/$slug")
                        .header("Authorization", buildBitbucketAuthHeader(username, token))
                        .post(payload.toRequestBody(jsonMediaType))
                        .build()
                    val dto = json.decodeFromString<BitbucketRepoDto>(executeForBody(req, token))
                    val httpsClone = dto.links?.clone?.firstOrNull { it.name == "https" }?.href.orEmpty()
                    RemoteRepoInfo(
                        id = dto.uuid,
                        name = dto.name,
                        fullName = dto.fullName,
                        cloneUrl = TokenRedactor.stripCredentialsFromUrl(httpsClone),
                        defaultBranch = dto.mainbranch?.name ?: "main",
                        isPrivate = dto.isPrivate,
                        description = dto.description.orEmpty()
                    )
                }
                GitProvider.GENERIC_HTTPS -> error("Repository creation via API is not available for Generic HTTPS servers.")
            }
        }.mapError(token)
    }

    suspend fun listGitHubWorkflows(
        token: String,
        apiBaseUrl: String,
        ownerRepo: String
    ): Result<List<GitHubWorkflowInfo>> = withContext(Dispatchers.IO) {
        runCatching {
            val base = apiBaseUrl.ifBlank { GitProvider.GITHUB.defaultApiBaseUrl }.trimEnd('/')
            val wfReq = Request.Builder()
                .url("$base/repos/$ownerRepo/actions/workflows")
                .header("Authorization", "Bearer $token")
                .header("Accept", "application/vnd.github+json")
                .build()
            val wfList = json.decodeFromString<GitHubWorkflowsResponseDto>(executeForBody(wfReq, token)).workflows

            val runsReq = Request.Builder()
                .url("$base/repos/$ownerRepo/actions/runs?per_page=10")
                .header("Authorization", "Bearer $token")
                .header("Accept", "application/vnd.github+json")
                .build()
            val runs = runCatching {
                json.decodeFromString<GitHubRunsResponseDto>(executeForBody(runsReq, token)).workflowRuns
            }.getOrDefault(emptyList())

            wfList.map { wf ->
                val latest = runs.firstOrNull { it.workflowId == wf.id }
                GitHubWorkflowInfo(
                    id = wf.id,
                    name = wf.name,
                    path = wf.path,
                    state = wf.state,
                    latestRunStatus = latest?.status,
                    latestRunConclusion = latest?.conclusion
                )
            }
        }.mapError(token)
    }

    suspend fun dispatchGitHubWorkflow(
        token: String,
        apiBaseUrl: String,
        ownerRepo: String,
        workflowId: Long,
        ref: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val base = apiBaseUrl.ifBlank { GitProvider.GITHUB.defaultApiBaseUrl }.trimEnd('/')
            val payload = """{"ref":${escapeJson(ref)}}"""
            val req = Request.Builder()
                .url("$base/repos/$ownerRepo/actions/workflows/$workflowId/dispatches")
                .header("Authorization", "Bearer $token")
                .header("Accept", "application/vnd.github+json")
                .post(payload.toRequestBody(jsonMediaType))
                .build()
            executeForBody(req, token)
            Unit
        }.mapError(token)
    }

    private fun buildBitbucketAuthHeader(username: String, token: String): String {
        return if (username.isNotBlank()) {
            val encoded = Base64.encodeToString("$username:$token".toByteArray(Charsets.UTF_8), Base64.NO_WRAP)
            "Basic $encoded"
        } else {
            "Bearer $token"
        }
    }

    private fun executeForBody(request: Request, secretToRedact: String): String {
        httpClient.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val safeBody = TokenRedactor.redact(body.take(240), listOf(secretToRedact))
                throw IllegalStateException("HTTP ${response.code}: $safeBody")
            }
            return body
        }
    }

    private fun escapeJson(value: String): String {
        return buildString {
            append('"')
            value.forEach { ch ->
                when (ch) {
                    '"' -> append("\\\"")
                    '\\' -> append("\\\\")
                    '\n' -> append("\\n")
                    '\r' -> append("\\r")
                    '\t' -> append("\\t")
                    else -> append(ch)
                }
            }
            append('"')
        }
    }

    private fun <T> Result<T>.mapError(secret: String): Result<T> {
        return recoverCatching { err ->
            val safe = TokenRedactor.redact(err.message ?: "Network error", listOf(secret))
            throw IllegalStateException(safe, err)
        }
    }

    companion object {
        fun extractGitHubOwnerRepo(remoteUrl: String): String? {
            val clean = TokenRedactor.stripCredentialsFromUrl(remoteUrl).removeSuffix(".git")
            val match = Regex("""github\.com[:/]([^/]+/[^/]+)$""").find(clean)
            return match?.groupValues?.getOrNull(1)
        }
    }
}

@Serializable
private data class GitHubUserDto(val login: String)

@Serializable
private data class GitLabUserDto(val username: String)

@Serializable
private data class BitbucketUserDto(
    val username: String = "",
    @SerialName("display_name") val displayName: String? = null
)

@Serializable
private data class DeviceCodeResponseDto(
    @SerialName("device_code") val deviceCode: String,
    @SerialName("user_code") val userCode: String,
    @SerialName("verification_uri") val verificationUri: String,
    @SerialName("expires_in") val expiresIn: Int = 900,
    val interval: Int = 5
)

@Serializable
private data class DeviceTokenResponseDto(
    @SerialName("access_token") val accessToken: String? = null,
    val error: String? = null,
    @SerialName("error_description") val errorDescription: String? = null
)

@Serializable
private data class GitHubRepoDto(
    val id: Long,
    val name: String,
    @SerialName("full_name") val fullName: String,
    @SerialName("clone_url") val cloneUrl: String,
    @SerialName("default_branch") val defaultBranch: String? = null,
    @SerialName("private") val isPrivate: Boolean = false,
    val description: String? = null
)

@Serializable
private data class GitLabProjectDto(
    val id: Long,
    val name: String,
    @SerialName("path_with_namespace") val pathWithNamespace: String,
    @SerialName("http_url_to_repo") val httpUrlToRepo: String,
    @SerialName("default_branch") val defaultBranch: String? = null,
    val visibility: String = "private",
    val description: String? = null
)

@Serializable
private data class BitbucketRepoPageDto(val values: List<BitbucketRepoDto> = emptyList())

@Serializable
private data class BitbucketRepoDto(
    val uuid: String = "",
    val name: String = "",
    @SerialName("full_name") val fullName: String = "",
    @SerialName("is_private") val isPrivate: Boolean = false,
    val description: String? = null,
    val mainbranch: BitbucketBranchDto? = null,
    val links: BitbucketLinksDto? = null
)

@Serializable
private data class BitbucketBranchDto(val name: String? = null)

@Serializable
private data class BitbucketLinksDto(val clone: List<BitbucketCloneDto> = emptyList())

@Serializable
private data class BitbucketCloneDto(val name: String = "", val href: String = "")

@Serializable
private data class GitHubWorkflowsResponseDto(val workflows: List<GitHubWorkflowDto> = emptyList())

@Serializable
private data class GitHubWorkflowDto(
    val id: Long,
    val name: String,
    val path: String,
    val state: String
)

@Serializable
private data class GitHubRunsResponseDto(
    @SerialName("workflow_runs") val workflowRuns: List<GitHubRunDto> = emptyList()
)

@Serializable
private data class GitHubRunDto(
    @SerialName("workflow_id") val workflowId: Long,
    val status: String? = null,
    val conclusion: String? = null
)
