package com.codeuncode.pith.doc

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Process
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.core.view.doOnLayout
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.codeuncode.pith.MainActivity
import com.codeuncode.pith.PithViewModel
import com.codeuncode.pith.core.LineEnding
import com.codeuncode.pith.core.Syntax
import com.codeuncode.pith.core.TextEncoding
import com.codeuncode.pith.editor.EditorBuffer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.io.InputStream

/**
 * Opens, saves, autosaves and recovers the document, through the Storage
 * Access Framework only (no storage permissions).
 *
 * Everything here runs on the main thread except reading and writing bytes,
 * which happen on [Dispatchers.IO]. Text is copied out of the buffer on the
 * main thread before any wait, so a save always writes what was on screen
 * when it was asked for, even if the document is replaced meanwhile.
 */
class DocumentStore(private val app: Application, private val vm: PithViewModel, private val scope: CoroutineScope) :
    DefaultLifecycleObserver {

    private val doc get() = vm.document
    private val resolver get() = app.contentResolver
    private val prefs = app.getSharedPreferences("files", Context.MODE_PRIVATE)
    private val sessionFile = File(app.filesDir, "session/current")
    /** Bytes being saved, kept until the file reads back the same. */
    private val savingDir = File(app.filesDir, "saving")

    // MARK: State the screens show

    /** A question waiting for an answer, shown by [FileDialogs]. */
    var prompt by mutableStateOf<Prompt?>(null)

    /** Newest first. */
    var recent by mutableStateOf(RecentList.decode(prefs.getString("recent", null)))
        private set

    /** Set by the screen: asks the system where to save, suggesting a name. */
    var chooseLocation: ((String) -> Unit)? = null

    sealed class Prompt {
        /** The encoding can't store everything; saving as UTF-8 keeps it all. */
        class Unencodable(val message: String, val saveAsUtf8: () -> Unit) : Prompt()
        /** Replacing the document would lose edits. */
        class Unsaved(val name: String, val save: () -> Unit, val discard: () -> Unit) : Prompt()
        /** Another app changed the file while it had edits here. */
        class ChangedElsewhere(val name: String, val reload: () -> Unit, val keep: () -> Unit) : Prompt()
    }

    // MARK: Bookkeeping

    /** Text changes since launch, to tell whether the text matches the file. */
    private var edits = 0L
    private var savedEdits = 0L
    private var savedEncoding = TextEncoding.utf8
    /**
     * Changes the file doesn't have that [edits] doesn't count: edits that came
     * back from recovery, or a change another screen marked with `isDirty`.
     */
    private var restoredEdits = false
    /** Bumped whenever the document is replaced, so late results for the old one are ignored. */
    private var generation = 0
    /** The file as last read or written. */
    private var stamp: FileStamp? = null
    /** [contentHash] of the file as last read or written. */
    private var hash: Long? = null
    /** Setting the text ourselves, not an edit. */
    private var loading = false
    private var warnedUnencodable = false

    private val saveLock = Mutex()
    private val sessionLock = Mutex()
    private var sessionSequence = 0L
    private var sessionWritten = 0L
    private var autosaveJob: Job? = null
    private var sessionJob: Job? = null

    /** Done once a recovered document is back, so files sent to the app don't race it. */
    private val ready = CompletableDeferred<Unit>()

    init {
        doc.buffer.addListener(object : EditorBuffer.Listener {
            override fun textChanged(start: Int, oldEnd: Int, newEnd: Int, firstLine: Int, fromInput: Boolean) {
                if (loading) return
                edits++
                changed()
            }
        })
        scope.launch {
            snapshotFlow { doc.encoding to doc.lineEnding }.drop(1).collect { if (!loading) changed() }
        }
        // The document sheet marks a change itself (a new line ending, say): save that too.
        scope.launch {
            snapshotFlow { doc.isDirty }.collect { dirty ->
                if (dirty && !loading && !computedDirty()) { restoredEdits = true; changed() }
            }
        }
        scope.launch { restore() }
        scope.launch(Dispatchers.IO) { cleanOldCopies() }
    }

    private fun changed() {
        refreshDirty()
        scheduleAutosave()
        scheduleSession()
    }

    private fun computedDirty() = restoredEdits || edits != savedEdits || doc.encoding != savedEncoding

    private fun refreshDirty() {
        doc.isDirty = computedDirty()
    }

    private fun markSaved(editsAt: Long, encoding: TextEncoding) {
        savedEdits = editsAt
        savedEncoding = encoding
        restoredEdits = false
        warnedUnencodable = false
        refreshDirty()
    }

    // MARK: Lifecycle

    override fun onStop(owner: LifecycleOwner) {
        autosaveJob?.cancel()
        if (canAutosave() && doc.isDirty) save(auto = true)
        sessionJob?.cancel()
        scope.launch { writeSession() }
    }

    override fun onResume(owner: LifecycleOwner) {
        checkChangedElsewhere()
    }

    // MARK: New

    fun new() = replacing { startNew("") }

    /** A new document holding text another app sent. */
    fun newWithText(text: String) = replacing { startNew(text) }

    private fun startNew(text: String) {
        generation++
        loading = true
        doc.buffer.setText(text)
        loading = false
        doc.uri = null
        doc.name = "Untitled"
        doc.encoding = TextEncoding.utf8
        doc.lineEnding = FileFormat.lineEnding(doc.buffer.lines.index.endings, LineEnding.LF)
        doc.changeSyntax(if (text.isEmpty()) Syntax.PLAIN else Syntax.detect(null, text.take(400)))
        doc.isReadOnly = false
        stamp = null
        hash = null
        savedEdits = edits
        savedEncoding = doc.encoding
        restoredEdits = text.isNotEmpty()
        warnedUnencodable = false
        refreshDirty()
        vm.editor?.documentReplaced()
        sessionJob?.cancel()
        scope.launch { writeSession() }
    }

    /**
     * Runs [action], which replaces the document, once edits that would be lost
     * are saved or the user agrees to lose them. Edits autosave would keep are
     * saved on the way.
     */
    fun replacing(action: () -> Unit) {
        val untitledText = doc.uri == null && doc.buffer.text.length > 0
        val wouldLose = doc.isDirty && (untitledText || (doc.uri != null && !canAutosave()))
        if (!wouldLose) {
            if (doc.isDirty && canAutosave()) save(auto = true)
            action()
            return
        }
        prompt = Prompt.Unsaved(
            doc.name,
            save = { save(then = action) },
            discard = action,
        )
    }

    // MARK: Opening

    /** A file chosen in the system's picker: keep access to it, then open it. */
    fun openPicked(uri: Uri) = replacing { open(uri) }

    fun openRecent(file: RecentFile) = replacing { open(file.uri.toUri(), fromRecent = file) }

    /** Opens what another app sent: ACTION_VIEW, ACTION_EDIT or ACTION_SEND. */
    fun handleIntent(intent: Intent) {
        scope.launch {
            ready.await()
            when (intent.action) {
                Intent.ACTION_VIEW, Intent.ACTION_EDIT -> intent.data?.let { openSent(it) }
                Intent.ACTION_SEND -> {
                    val stream = if (android.os.Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                        else @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_STREAM)
                    val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
                    when {
                        stream != null -> openSent(stream)
                        text != null -> newWithText(text)
                    }
                }
            }
        }
    }

    private fun openSent(uri: Uri) {
        if (uri.scheme != "content") { vm.say("Pith can open files shared from other apps, but not this kind of link"); return }
        if (uri == doc.uri) { checkChangedElsewhere(); return }
        replacing { open(uri) }
    }

    private sealed class ReadResult {
        class Opened(
            val uri: Uri, val name: String, val loaded: FileFormat.Loaded, val stamp: FileStamp?, val hash: Long, val writable: Boolean,
        ) : ReadResult()
        /** [gone] when the file or Pith's access to it is gone, rather than something about the file. */
        class Failed(val message: String, val gone: Boolean) : ReadResult()
    }

    /**
     * Reads [uri] off the main thread and puts it on screen. [restoreSelection]
     * puts the caret back, for recovery and reloads.
     */
    private fun open(
        uri: Uri,
        fromRecent: RecentFile? = null,
        restoreSelection: Pair<Int, Int>? = null,
        syntax: Syntax? = null,
        quiet: Boolean = false,
    ) {
        val gen = ++generation
        autosaveJob?.cancel()
        // What the current text takes up is freed when the new one replaces it.
        val available = availableMemory() + doc.buffer.text.length * 4L
        scope.launch {
            val result = withContext(Dispatchers.IO) { read(uri, available, fromRecent?.name) }
            if (gen != generation) return@launch
            when (result) {
                is ReadResult.Failed -> {
                    if (fromRecent != null && result.gone) {
                        removeRecent(fromRecent, release = true)
                        vm.say("${result.message} It was removed from recent files.")
                    } else if (!quiet) {
                        vm.say(result.message)
                    }
                }
                is ReadResult.Opened -> {
                    show(result, restoreSelection, syntax)
                    if (hasPersistedAccess(uri)) addRecent(uri, result.name)
                    if (!result.writable && !quiet) vm.say("“${result.name}” is read-only here. Save makes a copy.")
                }
            }
        }
    }

    private fun show(opened: ReadResult.Opened, selection: Pair<Int, Int>?, syntax: Syntax?) {
        loading = true
        doc.buffer.setText(opened.loaded.text)
        loading = false
        doc.uri = opened.uri
        doc.name = opened.name
        doc.encoding = opened.loaded.encoding
        doc.lineEnding = FileFormat.lineEnding(doc.buffer.lines.index.endings, LineEnding.LF)
        doc.changeSyntax(syntax ?: opened.loaded.syntax)
        doc.isReadOnly = !opened.writable
        stamp = opened.stamp
        hash = opened.hash
        markSaved(edits, opened.loaded.encoding)
        if (selection != null) doc.buffer.select(selection.first, selection.second)
        editorReplaced(reveal = selection != null)
        sessionJob?.cancel()
        scope.launch { writeSession() }
    }

    private fun editorReplaced(reveal: Boolean) {
        val editor = vm.editor ?: return
        editor.documentReplaced()
        if (reveal) editor.doOnLayout { editor.revealCaret() }
    }

    /** Runs on [Dispatchers.IO]. Never throws: every failure becomes a message. */
    private fun read(uri: Uri, available: Long, knownName: String?): ReadResult {
        val fallbackName = knownName ?: uri.lastPathSegment?.substringAfterLast('/') ?: "file"
        return try {
            keepAccess(uri)
            val info = query(uri)
            val name = info?.name ?: fallbackName
            val limit = FileFormat.largestFitting(available)
            if (info?.size != null && info.size > limit) return tooBig(name, info.size, limit)
            val bytes = resolver.openInputStream(uri)?.use { readAll(it, info?.size, limit) }
                ?: return ReadResult.Failed("Couldn’t open “$name”.", gone = true)
            if (bytes.size > limit) return tooBig(name, bytes.size.toLong(), limit)
            val loaded = FileFormat.read(bytes, name)
            val writable = isWritable(uri)
            ReadResult.Opened(uri, name, loaded, query(uri)?.stamp, contentHash(bytes), writable)
        } catch (e: OutOfMemoryError) {
            ReadResult.Failed("“$fallbackName” is too big to open on this device.", gone = false)
        } catch (e: SecurityException) {
            ReadResult.Failed("Pith no longer has access to “$fallbackName”.", gone = true)
        } catch (e: FileNotFoundException) {
            ReadResult.Failed("“$fallbackName” couldn’t be found.", gone = true)
        } catch (e: Exception) {
            Log.w(TAG, "open $uri", e)
            ReadResult.Failed("Couldn’t open “$fallbackName”: ${e.message ?: e.javaClass.simpleName}", gone = false)
        }
    }

    private fun tooBig(name: String, size: Long, limit: Long) = ReadResult.Failed(
        "“$name” is too big to open (${FileFormat.size(size)}). Pith can open files up to about ${FileFormat.size(limit)} on this device.",
        gone = false,
    )

    /** Reads at most [limit] + 1 bytes, so a too-big file is noticed without reading all of it. */
    private fun readAll(input: InputStream, size: Long?, limit: Long): ByteArray {
        if (size == null || size !in 0..limit) return readRest(input, java.io.ByteArrayOutputStream(), limit)
        // The size is known: read straight into an array of that size, with no copies.
        val out = ByteArray(size.toInt())
        var at = 0
        while (at < out.size) {
            val n = input.read(out, at, out.size - at)
            if (n < 0) return out.copyOf(at)
            at += n
        }
        val next = input.read()
        if (next < 0) return out
        // The file grew since it was measured.
        val buffer = java.io.ByteArrayOutputStream(out.size + (1 shl 16))
        buffer.write(out)
        buffer.write(next)
        return readRest(input, buffer, limit)
    }

    private fun readRest(input: InputStream, buffer: java.io.ByteArrayOutputStream, limit: Long): ByteArray {
        val chunk = ByteArray(1 shl 16)
        while (buffer.size() <= limit) {
            val n = input.read(chunk)
            if (n < 0) break
            buffer.write(chunk, 0, n)
        }
        return buffer.toByteArray()
    }

    private fun availableMemory(): Long {
        val r = Runtime.getRuntime()
        return r.maxMemory() - (r.totalMemory() - r.freeMemory())
    }

    // MARK: Access

    /** Keeps read and write access across restarts where the provider allows it. */
    private fun keepAccess(uri: Uri) {
        val rw = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        try { resolver.takePersistableUriPermission(uri, rw); return } catch (_: SecurityException) {}
        try { resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (_: SecurityException) {}
    }

    private fun hasPersistedAccess(uri: Uri) = resolver.persistedUriPermissions.any { it.uri == uri && it.isReadPermission }

    private fun isWritable(uri: Uri): Boolean {
        if (DocumentsContract.isDocumentUri(app, uri)) {
            val flags = queryInt(uri, DocumentsContract.Document.COLUMN_FLAGS)
            if (flags != null && flags and DocumentsContract.Document.FLAG_SUPPORTS_WRITE == 0) return false
        }
        val granted = app.checkUriPermission(uri, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_WRITE_URI_PERMISSION) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) return true
        // Some providers don't use grants at all. Opening for writing without truncating changes nothing.
        return try { resolver.openFileDescriptor(uri, "rw")?.close(); true } catch (_: Exception) { false }
    }

    private class Info(val name: String?, val size: Long?, val modified: Long?) {
        val stamp: FileStamp? get() = if (size == null && modified == null) null else FileStamp(size ?: -1, modified ?: 0)
    }

    private fun query(uri: Uri): Info? = try {
        resolver.query(uri, null, null, null, null)?.use { c ->
            if (!c.moveToFirst()) return@use null
            val modified = c.long(DocumentsContract.Document.COLUMN_LAST_MODIFIED)
                ?: c.long("date_modified")?.let { it * 1000 } // MediaStore keeps seconds
            Info(c.string(OpenableColumns.DISPLAY_NAME), c.long(OpenableColumns.SIZE), modified)
        }
    } catch (e: Exception) {
        null
    }

    private fun queryInt(uri: Uri, column: String): Int? = try {
        resolver.query(uri, arrayOf(column), null, null, null)?.use { c -> if (c.moveToFirst()) c.long(column)?.toInt() else null }
    } catch (e: Exception) {
        null
    }

    private fun Cursor.string(column: String): String? {
        val i = getColumnIndex(column)
        return if (i < 0 || isNull(i)) null else getString(i)
    }

    private fun Cursor.long(column: String): Long? {
        val i = getColumnIndex(column)
        return if (i < 0 || isNull(i)) null else getLong(i)
    }

    // MARK: Saving

    /** Save: in place when Pith can write the file, else asks where. */
    fun save(then: (() -> Unit)? = null) {
        val uri = doc.uri
        if (uri == null || doc.isReadOnly) saveAs(then) else save(auto = false, then = then)
    }

    /** Save a copy: asks where; the document then lives there. */
    fun saveAs(then: (() -> Unit)? = null) {
        val ask = chooseLocation ?: return
        afterSaveAs = then
        ask(suggestedName())
    }

    private var afterSaveAs: (() -> Unit)? = null

    private fun suggestedName(): String {
        if (doc.uri != null) return doc.name
        val ext = doc.syntax.extensions.firstOrNull().takeIf { doc.syntax != Syntax.PLAIN } ?: "txt"
        return "Untitled.$ext"
    }

    /** The system's save dialog returned [uri] (null if cancelled). */
    fun locationChosen(uri: Uri?) {
        val then = afterSaveAs
        afterSaveAs = null
        if (uri == null) return
        scope.launch {
            val name = withContext(Dispatchers.IO) { keepAccess(uri); query(uri)?.name } ?: uri.lastPathSegment ?: doc.name
            write(uri, auto = false, encoding = doc.encoding, movingTo = name, then = then)
        }
    }

    private fun save(auto: Boolean, then: (() -> Unit)? = null) {
        val uri = doc.uri ?: return
        write(uri, auto, doc.encoding, movingTo = null, then = then)
    }

    private fun canAutosave() = vm.settings.autosave && doc.uri != null && !doc.isReadOnly

    private fun scheduleAutosave() {
        autosaveJob?.cancel()
        if (!canAutosave()) return
        autosaveJob = scope.launch {
            delay(AUTOSAVE_DELAY)
            if (doc.isDirty && canAutosave() && prompt == null) save(auto = true)
        }
    }

    private sealed class WriteResult {
        class Saved(val stamp: FileStamp?, val hash: Long) : WriteResult()
        object ChangedElsewhere : WriteResult()
        class Failed(val message: String) : WriteResult()
    }

    /**
     * Writes the text as it is now to [uri]. [movingTo] is the new name when
     * the document moves to [uri] (Save a copy). Autosave never writes over a
     * file another app changed, and never drops characters the encoding can't store.
     */
    private fun write(uri: Uri, auto: Boolean, encoding: TextEncoding, movingTo: String?, then: (() -> Unit)?) {
        // Copy everything now, before waiting for an earlier save.
        val text = doc.buffer.text.toString()
        val editsAt = edits
        val gen = generation
        val name = movingTo ?: doc.name
        val known = if (movingTo == null) stamp else null
        val knownHash = if (movingTo == null) hash else null
        scope.launch {
            saveLock.withLock {
                val bytes = when (val b = withContext(Dispatchers.Default) { FileFormat.bytes(text, encoding) }) {
                    is FileFormat.Bytes.Ready -> b.bytes
                    is FileFormat.Bytes.Unencodable -> {
                        val message = FileFormat.unencodableMessage(encoding, b.character)
                        if (!auto) {
                            prompt = Prompt.Unencodable(message) {
                                if (gen == generation) doc.encoding = TextEncoding.utf8
                                write(uri, false, TextEncoding.utf8, movingTo, then)
                            }
                        } else if (!warnedUnencodable) {
                            warnedUnencodable = true
                            vm.say("$message Not saved yet: press Save to choose.")
                        }
                        return@withLock
                    }
                }
                val result = withContext(Dispatchers.IO) { writeSafely(uri, name, bytes, if (auto) known else null, knownHash) }
                if (gen != generation) { if (result is WriteResult.Saved) then?.invoke(); return@withLock }
                when (result) {
                    is WriteResult.Saved -> {
                        stamp = result.stamp
                        hash = result.hash
                        if (movingTo != null) moved(uri, movingTo)
                        markSaved(editsAt, encoding)
                        if (!auto) vm.say("Saved")
                        scheduleSession()
                        then?.invoke()
                    }
                    is WriteResult.ChangedElsewhere -> askAboutChange()
                    is WriteResult.Failed -> {
                        vm.say(result.message)
                        scheduleSession()
                    }
                }
            }
        }
    }

    /** The document now lives at [uri], after Save a copy. */
    private fun moved(uri: Uri, name: String) {
        doc.uri = uri
        doc.name = name
        doc.isReadOnly = false
        val detected = Syntax.detect(name, doc.buffer.text.let { it.substring(0, minOf(it.length, 400)) })
        if (detected != Syntax.PLAIN) doc.changeSyntax(detected)
        addRecent(uri, name)
    }

    /**
     * Android writes files in place, so a failure halfway would lose the file:
     * the bytes go to a private copy first, then to the file, which is read back
     * and compared. The copy goes only once the file matches.
     */
    private fun writeSafely(uri: Uri, name: String, bytes: ByteArray, known: FileStamp?, knownHash: Long?): WriteResult {
        if (known != null) {
            val now = query(uri)?.stamp
            if (now != null && now != known && !sameContent(uri, knownHash)) return WriteResult.ChangedElsewhere
        }
        val copy = File(savingDir, "${System.currentTimeMillis()}-${name.replace(Regex("[^A-Za-z0-9._-]"), "_")}")
        try {
            copy.writeAtomically { it.write(bytes) }
        } catch (e: IOException) {
            copy.delete()
            return WriteResult.Failed("Couldn’t save “$name”: there’s no room for a safety copy. Free some space and try again.")
        }
        return try {
            val out = try { resolver.openOutputStream(uri, "rwt") } catch (e: Exception) { null }
                ?: resolver.openOutputStream(uri, "wt")
                ?: throw IOException("the file couldn’t be opened for writing")
            out.use { it.write(bytes); it.flush() }
            val back = resolver.openInputStream(uri)?.use { it.readBytes() }
            if (back == null || !back.contentEquals(bytes)) {
                Log.w(TAG, "save $uri: read back ${back?.size} bytes, wrote ${bytes.size}")
                return WriteResult.Failed("“$name” didn’t save correctly. A copy of your text is kept in Pith; try Save a copy.")
            }
            copy.delete()
            WriteResult.Saved(query(uri)?.stamp, contentHash(bytes))
        } catch (e: SecurityException) {
            WriteResult.Failed("Pith isn’t allowed to change “$name”. Your text is kept; use Save a copy.")
        } catch (e: Exception) {
            Log.w(TAG, "save $uri", e)
            WriteResult.Failed("Couldn’t save “$name”: ${e.message ?: e.javaClass.simpleName}. Your text is kept in Pith.")
        }
    }

    /** Whether the file still holds what Pith last read or wrote, when its stamp says otherwise. */
    private fun sameContent(uri: Uri, knownHash: Long?): Boolean {
        if (knownHash == null) return false
        return try {
            resolver.openInputStream(uri)?.use { contentHash(it.readBytes()) } == knownHash
        } catch (e: Exception) {
            false
        }
    }

    /** Safety copies from saves that failed are kept for a month, then go. */
    private fun cleanOldCopies() {
        val old = System.currentTimeMillis() - 30L * 86_400_000
        savingDir.listFiles()?.filter { it.lastModified() < old }?.forEach { it.delete() }
    }

    // MARK: Changed elsewhere

    /** On return to the app: follow changes made elsewhere, or ask if there are edits here. */
    fun checkChangedElsewhere() {
        val uri = doc.uri ?: return
        val known = stamp ?: return
        val gen = generation
        // A save in progress changes the file; its own stamp comes when it ends.
        if (saveLock.isLocked) return
        val knownHash = hash
        scope.launch {
            val now = withContext(Dispatchers.IO) { query(uri)?.stamp } ?: return@launch
            if (gen != generation || now == stamp || prompt != null || saveLock.isLocked) return@launch
            val same = withContext(Dispatchers.IO) { sameContent(uri, knownHash) }
            if (gen != generation || prompt != null || saveLock.isLocked) return@launch
            if (same) { stamp = now; return@launch }
            Log.i(TAG, "changed elsewhere: $known -> $now")
            if (doc.isDirty) askAboutChange() else reload()
        }
    }

    private fun askAboutChange() {
        if (prompt != null) return
        prompt = Prompt.ChangedElsewhere(
            doc.name,
            reload = { reload() },
            keep = {
                // Theirs is overwritten at the next save, which then stamps the file afresh.
                stamp = null
                hash = null
                if (doc.isDirty) scheduleAutosave()
            },
        )
    }

    private fun reload() {
        val uri = doc.uri ?: return
        open(uri, restoreSelection = doc.buffer.anchor to doc.buffer.caret, syntax = doc.syntax)
    }

    // MARK: Recovery

    private fun scheduleSession() {
        if (!ready.isCompleted) return
        sessionJob?.cancel()
        sessionJob = scope.launch {
            delay(SESSION_DELAY)
            writeSession()
        }
    }

    /** The document as it is now; null when there is nothing worth keeping. */
    private fun snapshot(): Session? {
        val uri = doc.uri
        val keepText = doc.isDirty || uri == null
        if (uri == null && doc.buffer.text.length == 0) return null
        return Session(
            uri = uri?.toString(), name = doc.name, encoding = doc.encoding.rawValue, lineEnding = doc.lineEnding.raw,
            syntax = doc.syntax.raw, anchor = doc.buffer.anchor, caret = doc.buffer.caret, readOnly = doc.isReadOnly,
            stamp = stamp, hash = hash, text = if (keepText) doc.buffer.text.toString() else null,
        )
    }

    /** Takes the snapshot now, on the main thread, and writes it off it. Later snapshots win. */
    private suspend fun writeSession() {
        // Until the last session is back, writing would replace it with an empty one.
        if (!ready.isCompleted) return
        val session = snapshot()
        val sequence = ++sessionSequence
        withContext(Dispatchers.IO) {
            sessionLock.withLock {
                if (sequence < sessionWritten) return@withLock
                sessionWritten = sequence
                try {
                    if (session == null) sessionFile.delete() else sessionFile.writeAtomically { session.write(it) }
                } catch (e: IOException) {
                    Log.w(TAG, "recovery", e)
                }
            }
        }
    }

    /** Brings back the document Android stopped the app with. */
    private suspend fun restore() {
        try {
            val session = withContext(Dispatchers.IO) { Session.read(sessionFile) } ?: return
            // A file opened from elsewhere (or a debug launch) got there first.
            if (doc.uri != null || doc.buffer.text.length > 0 || doc.name != "Untitled") return
            val uri = session.uri?.toUri()
            val syntax = Syntax.fromRaw(session.syntax)
            if (session.text == null) {
                if (uri != null) open(uri, restoreSelection = session.anchor to session.caret, syntax = syntax, quiet = true)
                return
            }
            generation++
            loading = true
            doc.buffer.setText(session.text)
            loading = false
            doc.uri = uri
            doc.name = session.name
            doc.encoding = TextEncoding.fromRaw(session.encoding) ?: TextEncoding.utf8
            doc.lineEnding = LineEnding.fromRaw(session.lineEnding) ?: LineEnding.LF
            doc.changeSyntax(syntax ?: Syntax.PLAIN)
            doc.isReadOnly = session.readOnly
            stamp = session.stamp
            hash = session.hash
            savedEdits = edits
            savedEncoding = doc.encoding
            restoredEdits = true
            refreshDirty()
            doc.buffer.select(session.anchor, session.caret)
            editorReplaced(reveal = true)
            scheduleAutosave()
        } finally {
            ready.complete(Unit)
        }
    }

    // MARK: Recent files

    private fun addRecent(uri: Uri, name: String) {
        val (list, dropped) = RecentList.add(recent, RecentFile(uri.toString(), name, detail(uri), System.currentTimeMillis()))
        dropped.forEach { release(it.uri) }
        storeRecent(list)
    }

    /** Takes [file] off the list, and gives up access to it unless it's open. */
    fun removeRecent(file: RecentFile, release: Boolean = true) {
        if (release) release(file.uri)
        storeRecent(RecentList.remove(recent, file.uri))
    }

    private fun storeRecent(list: List<RecentFile>) {
        recent = list
        prefs.edit { putString("recent", RecentList.encode(list)) }
    }

    private fun release(uri: String) {
        if (uri == doc.uri?.toString()) return
        val parsed = uri.toUri()
        val held = resolver.persistedUriPermissions.firstOrNull { it.uri == parsed } ?: return
        var flags = 0
        if (held.isReadPermission) flags = flags or Intent.FLAG_GRANT_READ_URI_PERMISSION
        if (held.isWritePermission) flags = flags or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        try { resolver.releasePersistableUriPermission(parsed, flags) } catch (_: SecurityException) {}
    }

    /** The folder for files on this device, else the app that provides the file, such as Drive. */
    private fun detail(uri: Uri): String? {
        if (DocumentsContract.isDocumentUri(app, uri) && uri.authority == "com.android.externalstorage.documents") {
            val id = DocumentsContract.getDocumentId(uri)
            val path = id.substringAfter(':', "")
            val folder = path.substringBeforeLast('/', "")
            return when {
                folder.isEmpty() -> if (id.startsWith("primary:")) "Internal storage" else null
                else -> folder.substringAfterLast('/')
            }
        }
        if (uri.authority == "com.android.providers.downloads.documents" || uri.authority?.startsWith("media") == true &&
            uri.pathSegments.contains("downloads")) return "Downloads"
        val authority = uri.authority ?: return null
        return try {
            app.packageManager.resolveContentProvider(authority, 0)?.loadLabel(app.packageManager)?.toString()
        } catch (e: Exception) {
            null
        }
    }

    // MARK: Sharing

    /** Shares the file once it's saved, else the text. */
    fun share(context: Context) {
        val uri = doc.uri
        when {
            uri != null && !doc.isDirty -> shareFile(context, uri)
            uri != null && canAutosave() -> save(auto = false) { shareFile(context, uri) }
            else -> shareText(context)
        }
    }

    private fun shareFile(context: Context, uri: Uri) {
        val send = Intent(Intent.ACTION_SEND)
            .setType(resolver.getType(uri) ?: "text/plain")
            .putExtra(Intent.EXTRA_STREAM, uri)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = android.content.ClipData.newRawUri(doc.name, uri)
        start(context, send)
    }

    private fun shareText(context: Context) {
        val text = doc.buffer.text
        if (text.length > MAX_SHARED_TEXT) {
            vm.say("Too long to share as text. Save it first, then share the file.")
            return
        }
        val send = Intent(Intent.ACTION_SEND)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, text.toString())
            .putExtra(Intent.EXTRA_TITLE, doc.name)
        start(context, send)
    }

    private fun start(context: Context, send: Intent) {
        try {
            val chooser = Intent.createChooser(send, "Share “${doc.name}”")
                // Not back to Pith itself, which would replace the document with its own text.
                .putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(android.content.ComponentName(context, MainActivity::class.java)))
            context.startActivity(chooser)
        } catch (e: Exception) {
            vm.say("Nothing on this device can receive it.")
        }
    }

    companion object {
        private const val TAG = "PithFiles"
        const val AUTOSAVE_DELAY = 1500L
        const val SESSION_DELAY = 1000L
        /** Intents over about 1 MB fail; text is two bytes a character, plus room. */
        const val MAX_SHARED_TEXT = 200_000
    }
}
