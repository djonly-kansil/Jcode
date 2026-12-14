package com.example.security

import com.example.core.model.GitAccount
import com.example.core.model.GitProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
private data class StoredCredentialsPayload(
    val accounts: List<GitAccount> = emptyList(),
    val encryptedTokens: Map<String, String> = emptyMap(),
    val remoteBindings: Map<String, String> = emptyMap()
)

class EncryptedCredentialStore(
    private val storeDir: File,
    private val cipher: CredentialCipher
) {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }
    private val storeFile = File(storeDir, "credentials.enc.json")

    private val _accounts = MutableStateFlow<List<GitAccount>>(emptyList())
    val accounts: StateFlow<List<GitAccount>> = _accounts.asStateFlow()

    private val _remoteBindings = MutableStateFlow<Map<String, String>>(emptyMap())
    val remoteBindings: StateFlow<Map<String, String>> = _remoteBindings.asStateFlow()

    suspend fun load() = withContext(Dispatchers.IO) {
        val payload = readPayload()
        _accounts.value = payload.accounts
        _remoteBindings.value = payload.remoteBindings
    }

    suspend fun saveAccount(account: GitAccount, rawToken: String?) = withContext(Dispatchers.IO) {
        val current = readPayload()
        val updatedAccounts = current.accounts.filterNot { it.id == account.id }.let { list ->
            if (account.isDefault) {
                list.map { it.copy(isDefault = false) } + account
            } else if (list.none { it.isDefault }) {
                list + account.copy(isDefault = true)
            } else {
                list + account
            }
        }
        val updatedTokens = current.encryptedTokens.toMutableMap()
        if (!rawToken.isNullOrBlank()) {
            updatedTokens[account.id] = cipher.encrypt(rawToken.trim())
        }
        val next = current.copy(accounts = updatedAccounts, encryptedTokens = updatedTokens)
        writePayload(next)
        _accounts.value = next.accounts
    }

    suspend fun setDefaultAccount(accountId: String) = withContext(Dispatchers.IO) {
        val current = readPayload()
        val updated = current.accounts.map { it.copy(isDefault = it.id == accountId) }
        val next = current.copy(accounts = updated)
        writePayload(next)
        _accounts.value = updated
    }

    suspend fun updateVerificationStatus(
        accountId: String,
        verifiedAtMillis: Long?,
        statusMessage: String
    ) = withContext(Dispatchers.IO) {
        val current = readPayload()
        val updated = current.accounts.map {
            if (it.id == accountId) {
                it.copy(verifiedAtMillis = verifiedAtMillis, statusMessage = statusMessage)
            } else {
                it
            }
        }
        val next = current.copy(accounts = updated)
        writePayload(next)
        _accounts.value = updated
    }

    suspend fun removeAccount(accountId: String) = withContext(Dispatchers.IO) {
        val current = readPayload()
        val remaining = current.accounts.filterNot { it.id == accountId }.let { list ->
            if (list.isNotEmpty() && list.none { it.isDefault }) {
                list.mapIndexed { idx, acc -> acc.copy(isDefault = idx == 0) }
            } else {
                list
            }
        }
        val updatedTokens = current.encryptedTokens.toMutableMap().apply { remove(accountId) }
        val updatedBindings = current.remoteBindings.filterValues { it != accountId }
        val next = StoredCredentialsPayload(
            accounts = remaining,
            encryptedTokens = updatedTokens,
            remoteBindings = updatedBindings
        )
        writePayload(next)
        _accounts.value = next.accounts
        _remoteBindings.value = next.remoteBindings
    }

    suspend fun bindRemoteToAccount(remoteUrl: String, accountId: String) = withContext(Dispatchers.IO) {
        val normalized = remoteUrl.trim().lowercase()
        val current = readPayload()
        val updatedBindings = current.remoteBindings + (normalized to accountId)
        val next = current.copy(remoteBindings = updatedBindings)
        writePayload(next)
        _remoteBindings.value = updatedBindings
    }

    suspend fun resolveAccountForRemote(remoteUrl: String): GitAccount? = withContext(Dispatchers.IO) {
        val payload = readPayload()
        val normalized = remoteUrl.trim().lowercase()
        val boundId = payload.remoteBindings[normalized]
        if (boundId != null) {
            payload.accounts.firstOrNull { it.id == boundId }?.let { return@withContext it }
        }
        val guessedProvider = when {
            "github.com" in normalized -> GitProvider.GITHUB
            "gitlab" in normalized -> GitProvider.GITLAB
            "bitbucket" in normalized -> GitProvider.BITBUCKET
            else -> null
        }
        if (guessedProvider != null) {
            payload.accounts.firstOrNull { it.provider == guessedProvider && it.isDefault }
                ?: payload.accounts.firstOrNull { it.provider == guessedProvider }
                ?: payload.accounts.firstOrNull { it.isDefault }
        } else {
            payload.accounts.firstOrNull { it.isDefault } ?: payload.accounts.firstOrNull()
        }
    }

    suspend fun getDecryptedToken(accountId: String): String? = withContext(Dispatchers.IO) {
        val current = readPayload()
        val encrypted = current.encryptedTokens[accountId] ?: return@withContext null
        runCatching { cipher.decrypt(encrypted) }.getOrNull()
    }

    suspend fun getAllActiveSecretsForRedaction(): List<String> = withContext(Dispatchers.IO) {
        val current = readPayload()
        current.encryptedTokens.values.mapNotNull { runCatching { cipher.decrypt(it) }.getOrNull() }
    }

    private fun readPayload(): StoredCredentialsPayload {
        if (!storeFile.exists()) return StoredCredentialsPayload()
        return runCatching {
            json.decodeFromString<StoredCredentialsPayload>(storeFile.readText())
        }.getOrDefault(StoredCredentialsPayload())
    }

    private fun writePayload(payload: StoredCredentialsPayload) {
        if (!storeDir.exists()) storeDir.mkdirs()
        storeFile.writeText(json.encodeToString(payload))
    }
}
