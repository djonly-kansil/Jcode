package com.example.core.common

enum class CodeLanguage(
    val id: String,
    val displayName: String,
    val shortBadge: String,
    val extensions: Set<String>
) {
    HTML("html", "HTML", "HTM", setOf("html", "htm")),
    CSS("css", "CSS", "CSS", setOf("css", "scss")),
    JAVASCRIPT("javascript", "JavaScript", "JS", setOf("js", "mjs", "cjs", "jsx")),
    TYPESCRIPT("typescript", "TypeScript", "TS", setOf("ts", "tsx")),
    JSON("json", "JSON", "JSN", setOf("json")),
    XML("xml", "XML", "XML", setOf("xml", "svg", "gradle")),
    MARKDOWN("markdown", "Markdown", "MD", setOf("md", "markdown")),
    PYTHON("python", "Python", "PY", setOf("py")),
    PHP("php", "PHP", "PHP", setOf("php")),
    JAVA("java", "Java", "JAV", setOf("java")),
    KOTLIN("kotlin", "Kotlin", "KT", setOf("kt", "kts")),
    C("c", "C", "C", setOf("c", "h")),
    CPP("cpp", "C++", "CPP", setOf("cpp", "hpp", "cc", "cxx")),
    SQL("sql", "SQL", "SQL", setOf("sql")),
    YAML("yaml", "YAML", "YML", setOf("yml", "yaml")),
    BASH("bash", "Bash", "SH", setOf("sh", "bash", "zsh")),
    RUST("rust", "Rust", "RS", setOf("rs")),
    GO("go", "Go", "GO", setOf("go")),
    RUBY("ruby", "Ruby", "RB", setOf("rb", "rake", "gemspec")),
    DART("dart", "Dart", "DRT", setOf("dart")),
    LUA("lua", "Lua", "LUA", setOf("lua")),
    PLAINTEXT("plaintext", "Plain Text", "TXT", setOf("txt", "log", "gitignore", "env", "properties"));

    companion object {
        fun fromFileName(fileName: String): CodeLanguage {
            val lower = fileName.lowercase()
            if (lower == ".gitignore" || lower == ".env" || lower == "dockerfile") {
                return if (lower == "dockerfile") BASH else PLAINTEXT
            }
            val ext = lower.substringAfterLast('.', "")
            return entries.firstOrNull { ext in it.extensions } ?: PLAINTEXT
        }
    }
}
