package com.codeuncode.pith.doc

import com.codeuncode.pith.core.FileVariables
import com.codeuncode.pith.core.LineEnding
import com.codeuncode.pith.core.LineEndingCounts
import com.codeuncode.pith.core.LineIndex
import com.codeuncode.pith.core.Syntax
import com.codeuncode.pith.core.TextEncoding

/**
 * Turning a file's bytes into text and back, as the Mac version does. Plain
 * Kotlin, so it is tested on the JVM.
 */
object FileFormat {
    /** A file's bytes as Pith reads them. The text is kept as it was, mixed line endings and all. */
    class Loaded(val text: String, val encoding: TextEncoding, val syntax: Syntax)

    /**
     * Detects the encoding (honouring a declaration such as `coding: latin-1`)
     * and the syntax (a `mode:` variable, then the name, then the first line).
     */
    fun read(bytes: ByteArray, fileName: String?, useVariables: Boolean = true): Loaded {
        val variables = if (useVariables) FileVariables.read(bytes) else FileVariables()
        val detected = TextEncoding.detect(bytes, declarations = useVariables)
        val text = detected.text
        val syntax = variables.mode?.let { Syntax.named(it) }
            ?: Syntax.detect(fileName, text.subSequence(0, minOf(text.length, 400)))
        return Loaded(text, detected.encoding, syntax)
    }

    /** The ending new lines get: the file's most common one, or [fallback] for a single line. */
    fun lineEnding(counts: LineEndingCounts, fallback: LineEnding = LineEnding.LF): LineEnding = counts.dominant ?: fallback

    fun lineEnding(text: CharSequence, fallback: LineEnding = LineEnding.LF): LineEnding = lineEnding(LineIndex(text).endings, fallback)

    /** What saving would write. */
    sealed class Bytes {
        class Ready(val bytes: ByteArray) : Bytes()
        /** The encoding can't store [character] (null if Pith can't tell which). */
        class Unencodable(val character: String?) : Bytes()
    }

    fun bytes(text: CharSequence, encoding: TextEncoding): Bytes {
        encoding.encode(text)?.let { return Bytes.Ready(it) }
        return Bytes.Unencodable(encoding.firstUnsupportedCharacter(text))
    }

    /** "Windows-1252 can't store “€”." */
    fun unencodableMessage(encoding: TextEncoding, character: String?): String {
        val what = character?.let { "“${describe(it)}”" } ?: "some characters"
        return "${encoding.label} can’t store $what."
    }

    /** Invisible characters by name, so the message says something. */
    private fun describe(c: String): String = when {
        c.length == 1 && Character.isSurrogate(c[0]) -> "U+%04X".format(java.util.Locale.ROOT, c[0].code)
        c.isBlank() || c.all { Character.getType(it) == Character.FORMAT.toInt() || Character.isISOControl(it) } ->
            c.codePoints().toArray().joinToString(" ") { "U+%04X".format(java.util.Locale.ROOT, it) }
        else -> c
    }

    /** "12.4 MB" */
    fun size(bytes: Long): String = when {
        bytes >= 1 shl 30 -> "%.1f GB".format(java.util.Locale.ROOT, bytes / (1 shl 30).toDouble())
        bytes >= 1 shl 20 -> "%.1f MB".format(java.util.Locale.ROOT, bytes / (1 shl 20).toDouble())
        bytes >= 1 shl 10 -> "${(bytes + 512) shr 10} KB"
        else -> "$bytes bytes"
    }

    /**
     * Whether a file of [size] bytes fits: the bytes, the text as UTF-16 (up
     * to twice as big), the editor's own copy with room to grow, and the line
     * index and layouts. [available] is what the heap can still give.
     */
    fun fits(size: Long, available: Long): Boolean = size * MEMORY_PER_BYTE <= available

    /** The biggest file that would fit in [available] bytes of heap. */
    fun largestFitting(available: Long): Long = available / MEMORY_PER_BYTE

    const val MEMORY_PER_BYTE = 7L
}
