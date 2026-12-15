package com.example.terminal

/**
 * Incremental VT100 / ANSI escape sequence sanitizer & line-buffer normalizer.
 * Converts raw PTY / process output into clean lines while handling `\r`, `\b`,
 * CSI SGR/erase sequences (`\e[...m`, `\e[K`, `\e[2J`), and OSC sequences (`\e]...\007`).
 */
object AnsiTerminalParser {

    data class NormalizedOutput(
        val text: String,
        val clearRequested: Boolean = false
    )

    fun normalize(raw: String): NormalizedOutput {
        if (raw.isEmpty()) return NormalizedOutput("")
        var clearRequested = false
        val lines = mutableListOf(StringBuilder())
        var cursorCol = 0

        fun currentLine(): StringBuilder = lines.last()

        var i = 0
        while (i < raw.length) {
            val ch = raw[i]
            when (ch) {
                '\u001B' -> {
                    val next = raw.getOrNull(i + 1)
                    when (next) {
                        '[' -> {
                            // CSI sequence: ESC [ params finalByte
                            var j = i + 2
                            while (j < raw.length && raw[j].code !in 0x40..0x7E) {
                                j++
                            }
                            if (j < raw.length) {
                                val params = raw.substring(i + 2, j)
                                val finalByte = raw[j]
                                when (finalByte) {
                                    'J' -> if (params == "2" || params == "3") {
                                        lines.clear()
                                        lines.add(StringBuilder())
                                        cursorCol = 0
                                        clearRequested = true
                                    }
                                    'K' -> {
                                        val line = currentLine()
                                        if (cursorCol < line.length) {
                                            line.delete(cursorCol, line.length)
                                        }
                                    }
                                    'G' -> {
                                        val col = (params.toIntOrNull() ?: 1).coerceAtLeast(1) - 1
                                        cursorCol = col.coerceAtMost(currentLine().length)
                                    }
                                    else -> Unit // strip SGR / cursor styles cleanly
                                }
                                i = j + 1
                                continue
                            }
                            i++
                        }
                        ']' -> {
                            // OSC sequence: ESC ] ... BEL or ST
                            var j = i + 2
                            while (j < raw.length) {
                                if (raw[j] == '\u0007') {
                                    j++
                                    break
                                }
                                if (raw[j] == '\u001B' && raw.getOrNull(j + 1) == '\\') {
                                    j += 2
                                    break
                                }
                                j++
                            }
                            i = j
                            continue
                        }
                        else -> i += if (next != null) 2 else 1
                    }
                }
                '\r' -> {
                    if (raw.getOrNull(i + 1) == '\n') {
                        lines.add(StringBuilder())
                        cursorCol = 0
                        i += 2
                    } else {
                        cursorCol = 0
                        i++
                    }
                }
                '\n' -> {
                    lines.add(StringBuilder())
                    cursorCol = 0
                    i++
                }
                '\b' -> {
                    if (cursorCol > 0) cursorCol--
                    i++
                }
                else -> {
                    val line = currentLine()
                    if (cursorCol < line.length) {
                        line.setCharAt(cursorCol, ch)
                    } else {
                        while (line.length < cursorCol) line.append(' ')
                        line.append(ch)
                    }
                    cursorCol++
                    i++
                }
            }
        }

        val joined = lines.joinToString("\n") { it.toString() }.trimEnd('\n')
        return NormalizedOutput(text = joined, clearRequested = clearRequested)
    }

    fun stripAnsi(raw: String): String = normalize(raw).text
}
