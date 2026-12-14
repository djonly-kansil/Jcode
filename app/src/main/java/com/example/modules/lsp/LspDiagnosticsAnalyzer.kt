package com.example.modules.lsp

import com.example.core.common.CodeLanguage
import com.example.core.model.LspDiagnostic
import org.json.JSONArray
import org.json.JSONObject

object LspDiagnosticsAnalyzer {

    fun analyze(
        filePath: String,
        language: CodeLanguage,
        serverName: String,
        content: String
    ): List<LspDiagnostic> {
        val diags = mutableListOf<LspDiagnostic>()
        if (content.isBlank()) return diags

        if (language == CodeLanguage.JSON) {
            val trimmed = content.trim()
            runCatching {
                if (trimmed.startsWith("[")) JSONArray(trimmed) else JSONObject(trimmed)
            }.onFailure { err ->
                diags += LspDiagnostic(
                    filePath = filePath,
                    fromOffset = 0,
                    toOffset = 1,
                    severity = "ERROR",
                    message = err.message ?: "Invalid JSON syntax",
                    line = 1,
                    column = 1,
                    source = serverName
                )
            }
            return diags
        }

        if (language != CodeLanguage.HTML && language != CodeLanguage.MARKDOWN) {
            data class BracketPos(val ch: Char, val offset: Int, val line: Int, val col: Int)
            val stack = ArrayDeque<BracketPos>()
            var line = 1
            var col = 1
            var inSingle = false
            var inDouble = false
            var escaped = false

            for (i in content.indices) {
                val c = content[i]
                if (c == '\n') {
                    line++
                    col = 1
                    inSingle = false
                    inDouble = false
                    escaped = false
                    continue
                }
                if (escaped) {
                    escaped = false
                    col++
                    continue
                }
                if (c == '\\' && (inSingle || inDouble)) {
                    escaped = true
                    col++
                    continue
                }
                if (c == '"' && !inSingle) {
                    inDouble = !inDouble
                } else if (c == '\'' && !inDouble && language != CodeLanguage.RUST) {
                    inSingle = !inSingle
                } else if (!inSingle && !inDouble) {
                    when (c) {
                        '(', '{', '[' -> stack.addLast(BracketPos(c, i, line, col))
                        ')', '}', ']' -> {
                            val expectedOpen = when (c) {
                                ')' -> '('
                                '}' -> '{'
                                else -> '['
                            }
                            val top = stack.lastOrNull()
                            if (top == null) {
                                diags += LspDiagnostic(
                                    filePath = filePath,
                                    fromOffset = i,
                                    toOffset = i + 1,
                                    severity = "ERROR",
                                    message = "Unexpected closing '$c'",
                                    line = line,
                                    column = col,
                                    source = serverName
                                )
                            } else if (top.ch != expectedOpen) {
                                diags += LspDiagnostic(
                                    filePath = filePath,
                                    fromOffset = i,
                                    toOffset = i + 1,
                                    severity = "ERROR",
                                    message = "Mismatched '$c' (expected closing for '${top.ch}' opened at line ${top.line})",
                                    line = line,
                                    column = col,
                                    source = serverName
                                )
                                stack.removeLast()
                            } else {
                                stack.removeLast()
                            }
                        }
                    }
                }
                col++
            }

            stack.lastOrNull()?.let { unclosed ->
                diags += LspDiagnostic(
                    filePath = filePath,
                    fromOffset = unclosed.offset,
                    toOffset = unclosed.offset + 1,
                    severity = "ERROR",
                    message = "Unclosed '${unclosed.ch}'",
                    line = unclosed.line,
                    column = unclosed.col,
                    source = serverName
                )
            }
        }

        val lines = content.lines()
        when (language) {
            CodeLanguage.PYTHON -> {
                lines.forEachIndexed { idx, raw ->
                    val t = raw.trim()
                    if ((t.startsWith("def ") || t.startsWith("class ") || t.startsWith("if ") || t.startsWith("for ") || t.startsWith("while ")) &&
                        !t.startsWith("#") && !t.endsWith(":") && !t.endsWith("\\") && !t.contains("#")
                    ) {
                        diags += LspDiagnostic(
                            filePath, 0, 1, "ERROR",
                            "Expected ':' at end of Python block header",
                            idx + 1, raw.length.coerceAtLeast(1), serverName
                        )
                    }
                }
            }
            CodeLanguage.JAVASCRIPT, CodeLanguage.TYPESCRIPT -> {
                lines.forEachIndexed { idx, raw ->
                    if (raw.trim().startsWith("var ")) {
                        diags += LspDiagnostic(
                            filePath, 0, 1, "WARNING",
                            "Prefer 'let' or 'const' instead of 'var'",
                            idx + 1, 1, serverName
                        )
                    }
                }
            }
            CodeLanguage.HTML -> {
                val lower = content.lowercase()
                listOf("div", "script", "style", "main", "section").forEach { tag ->
                    val opens = Regex("<$tag(\\s|>)").findAll(lower).count()
                    val closes = Regex("</$tag>").findAll(lower).count()
                    if (opens > closes) {
                        diags += LspDiagnostic(
                            filePath, 0, 1, "WARNING",
                            "Unclosed <$tag> tag ($opens opened, $closes closed)",
                            1, 1, serverName
                        )
                    }
                }
            }
            CodeLanguage.CSS -> {
                if (!content.contains("{") && content.contains(":")) {
                    diags += LspDiagnostic(filePath, 0, 1, "WARNING", "CSS property outside selector block", 1, 1, serverName)
                }
            }
            CodeLanguage.PHP -> {
                if (!content.trimStart().startsWith("<?php") && !content.trimStart().startsWith("<?=")) {
                    diags += LspDiagnostic(filePath, 0, 1, "WARNING", "PHP file does not begin with '<?php'", 1, 1, serverName)
                }
            }
            CodeLanguage.YAML -> {
                lines.forEachIndexed { idx, raw ->
                    if (raw.contains('\t')) {
                        diags += LspDiagnostic(filePath, 0, 1, "ERROR", "YAML indentation cannot contain tab characters", idx + 1, 1, serverName)
                    }
                }
            }
            CodeLanguage.BASH -> {
                lines.forEachIndexed { idx, raw ->
                    val t = raw.trim()
                    if (t.startsWith("if ") && !content.contains("fi")) {
                        diags += LspDiagnostic(filePath, 0, 1, "ERROR", "Unclosed 'if' block (missing 'fi')", idx + 1, 1, serverName)
                    }
                }
            }
            CodeLanguage.SQL -> {
                if (content.contains("SELECT", ignoreCase = true) && !content.trimEnd().endsWith(";")) {
                    diags += LspDiagnostic(filePath, 0, 1, "WARNING", "SQL statement missing trailing ';'", lines.size, 1, serverName)
                }
            }
            CodeLanguage.DART -> {
                if (!content.contains("void main") && !content.contains("class ") && !content.contains("import ")) {
                    diags += LspDiagnostic(filePath, 0, 1, "WARNING", "No Dart entrypoint or declarations detected", 1, 1, serverName)
                }
            }
            CodeLanguage.LUA -> {
                val funcs = Regex("\\bfunction\\b").findAll(content).count()
                val ends = Regex("\\bend\\b").findAll(content).count()
                if (funcs > ends) {
                    diags += LspDiagnostic(filePath, 0, 1, "ERROR", "Unclosed Lua 'function' block (missing 'end')", 1, 1, serverName)
                }
            }
            else -> Unit
        }
        return diags.take(25)
    }
}
