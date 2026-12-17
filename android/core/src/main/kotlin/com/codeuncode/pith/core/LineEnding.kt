package com.codeuncode.pith.core

enum class LineEnding(val string: String, val label: String) {
    LF("\n", "LF"),
    CRLF("\r\n", "CRLF"),
    CR("\r", "CR");

    /** The name the fixtures and settings use: "lf", "crlf" or "cr". */
    val raw: String get() = name.lowercase()

    /** Rewrites every line ending in [text] to this one. */
    fun normalize(text: CharSequence): String {
        if (text.none { it == '\n' || it == '\r' }) return text.toString()
        val out = StringBuilder(text.length)
        var afterCR = false
        for (c in text) {
            when (c) {
                '\r' -> out.append(string)
                '\n' -> if (!afterCR) out.append(string)
                else -> out.append(c)
            }
            afterCR = c == '\r'
        }
        return out.toString()
    }

    companion object {
        fun fromRaw(raw: String): LineEnding? = entries.firstOrNull { it.raw == raw }
    }
}

/** How often each line ending occurs in a file. */
data class LineEndingCounts(var lf: Int = 0, var crlf: Int = 0, var cr: Int = 0) {
    val isMixed: Boolean get() = listOf(lf, crlf, cr).count { it > 0 } > 1

    /** The most common ending, or null for a file with a single line. */
    val dominant: LineEnding?
        get() = when {
            lf + crlf + cr == 0 -> null
            lf >= crlf && lf >= cr -> LineEnding.LF
            crlf >= cr -> LineEnding.CRLF
            else -> LineEnding.CR
        }
}
