package com.example.core.common

object TokenRedactor {
    private val tokenPatterns = listOf(
        Regex("""gh[pousr]_[A-Za-z0-9_]{10,}"""),
        Regex("""github_pat_[A-Za-z0-9_]{10,}"""),
        Regex("""glpat-[A-Za-z0-9\-_]{10,}"""),
        Regex("""ATBB[A-Za-z0-9\-_]{10,}"""),
        Regex("""(?i)(bearer|token|password|authorization)[:=]\s*[A-Za-z0-9\-_.~+/=]{6,}"""),
        Regex("""https?://[^:@/\s]+:([^@/\s]+)@""")
    )

    fun redact(input: String, knownSecrets: Collection<String> = emptyList()): String {
        var sanitized = input
        for (secret in knownSecrets) {
            if (secret.length >= 4) {
                sanitized = sanitized.replace(secret, "[REDACTED]")
            }
        }
        tokenPatterns.forEachIndexed { index, regex ->
            sanitized = if (index == tokenPatterns.lastIndex) {
                regex.replace(sanitized) { match ->
                    match.value.replace(match.groupValues[1], "[REDACTED]")
                }
            } else {
                regex.replace(sanitized, "[REDACTED]")
            }
        }
        return sanitized
    }

    fun stripCredentialsFromUrl(url: String): String {
        val trimmed = url.trim()
        val schemeIdx = trimmed.indexOf("://")
        if (schemeIdx < 0) return trimmed
        val afterScheme = trimmed.substring(schemeIdx + 3)
        val atIdx = afterScheme.indexOf('@')
        val slashIdx = afterScheme.indexOf('/')
        return if (atIdx >= 0 && (slashIdx < 0 || atIdx < slashIdx)) {
            trimmed.substring(0, schemeIdx + 3) + afterScheme.substring(atIdx + 1)
        } else {
            trimmed
        }
    }
}
