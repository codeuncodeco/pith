package com.codeuncode.pith.doc

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * What Pith knows about a file's state on disk, to notice when another app
 * changes it. Some providers (MediaStore) update size and date a moment after
 * a write, so a different stamp is confirmed by the content's [contentHash].
 */
data class FileStamp(val size: Long, val modified: Long)

/** A CRC-32 of a file's bytes. */
fun contentHash(bytes: ByteArray): Long = java.util.zip.CRC32().apply { update(bytes) }.value

/**
 * The open document as kept in the app's private files, so it comes back
 * exactly as it was if Android stops the app. [text] is null when the file
 * itself holds everything (no unsaved edits); then the file is read again.
 *
 * The format is binary and versioned: a magic number, the fields, then the
 * text as raw UTF-16, so lone surrogates and every line ending survive.
 */
data class Session(
    val uri: String?,
    val name: String,
    val encoding: String,
    val lineEnding: String,
    val syntax: String,
    val anchor: Int,
    val caret: Int,
    val readOnly: Boolean,
    val stamp: FileStamp?,
    /** [contentHash] of the file as last read or written, or null. */
    val hash: Long?,
    val text: String?,
) {
    fun write(out: OutputStream) {
        val data = DataOutputStream(out)
        data.writeInt(MAGIC)
        data.writeInt(VERSION)
        data.writeOptional(uri)
        data.writeUTF(name)
        data.writeUTF(encoding)
        data.writeUTF(lineEnding)
        data.writeUTF(syntax)
        data.writeInt(anchor)
        data.writeInt(caret)
        data.writeBoolean(readOnly)
        data.writeBoolean(stamp != null)
        if (stamp != null) { data.writeLong(stamp.size); data.writeLong(stamp.modified) }
        data.writeBoolean(hash != null)
        if (hash != null) data.writeLong(hash)
        data.writeInt(text?.length ?: -1)
        if (text != null) {
            val bytes = ByteBuffer.allocate(text.length * 2).order(ByteOrder.BIG_ENDIAN)
            bytes.asCharBuffer().put(text)
            data.write(bytes.array())
        }
        data.writeInt(END)
        data.flush()
    }

    companion object {
        private const val MAGIC = 0x50697468 // "Pith"
        private const val VERSION = 2
        private const val END = 0x456e6421  // "End!", so a cut-off file is noticed

        /** Null if the data isn't a whole session written by this version. */
        fun read(input: InputStream): Session? = try {
            val data = DataInputStream(input)
            if (data.readInt() != MAGIC || data.readInt() != VERSION) null
            else {
                val uri = data.readOptional()
                val name = data.readUTF()
                val encoding = data.readUTF()
                val lineEnding = data.readUTF()
                val syntax = data.readUTF()
                val anchor = data.readInt()
                val caret = data.readInt()
                val readOnly = data.readBoolean()
                val stamp = if (data.readBoolean()) FileStamp(data.readLong(), data.readLong()) else null
                val hash = if (data.readBoolean()) data.readLong() else null
                val length = data.readInt()
                val text = if (length < 0) null else {
                    val bytes = ByteArray(length * 2)
                    data.readFully(bytes)
                    ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN).asCharBuffer().toString()
                }
                if (data.readInt() != END) null
                else Session(uri, name, encoding, lineEnding, syntax, anchor, caret, readOnly, stamp, hash, text)
            }
        } catch (e: IOException) {
            null
        } catch (e: OutOfMemoryError) {
            null
        }

        fun read(file: File): Session? = if (!file.isFile) null else try {
            file.inputStream().buffered().use { read(it) }
        } catch (e: IOException) {
            null
        }

        private fun DataOutputStream.writeOptional(s: String?) {
            writeBoolean(s != null)
            if (s != null) writeUTF(s)
        }

        private fun DataInputStream.readOptional(): String? = if (readBoolean()) readUTF() else null
    }
}

/** Writes through a temporary file and renames it, so a reader never sees half a file. */
fun File.writeAtomically(write: (OutputStream) -> Unit) {
    parentFile?.mkdirs()
    val temp = File(parentFile, "$name.tmp")
    temp.outputStream().use { stream ->
        val buffered = stream.buffered(1 shl 16)
        write(buffered)
        buffered.flush()
        stream.fd.sync()
    }
    if (!temp.renameTo(this)) {
        temp.delete()
        throw IOException("Couldn't replace $name")
    }
}
