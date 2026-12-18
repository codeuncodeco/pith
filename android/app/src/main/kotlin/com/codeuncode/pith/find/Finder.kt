package com.codeuncode.pith.find

import android.content.ClipboardManager
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.codeuncode.pith.core.SearchQuery
import com.codeuncode.pith.core.TextRange
import com.codeuncode.pith.core.TextSearch
import com.codeuncode.pith.core.commands.TextChange
import com.codeuncode.pith.editor.EditorBuffer
import com.codeuncode.pith.editor.EditorView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.regex.Pattern
import java.util.regex.PatternSyntaxException

/**
 * Find and replace for one document: what's being looked for, the matches
 * (counted off the main thread, so huge files stay responsive), and moving
 * between them. Port of the Mac version's `Finder`.
 */
class Finder(
    private val scope: CoroutineScope,
    private val buffer: EditorBuffer,
    private val editor: () -> EditorView?,
    private val clipboard: () -> ClipboardManager?,
) {
    var text by mutableStateOf("")
        private set
    var replacement by mutableStateOf("")
    var caseSensitive by mutableStateOf(false)
        private set
    var wholeWord by mutableStateOf(false)
        private set
    var regex by mutableStateOf(false)
        private set

    /** What the bar shows beside the field: the count, or a short note. */
    var status by mutableStateOf("")
        private set
    /** The status is a problem (no matches, a bad pattern), shown in the danger colour. */
    var problem by mutableStateOf(false)
        private set
    /** Counting is under way; the old count may be out of date. */
    var busy by mutableStateOf(false)
        private set

    /** Which find bar's field has focus, if any. A bar being replaced (on rotation) can lose focus after the new one gains it. */
    private var focusOwner by mutableStateOf<Any?>(null)
    /** One of the bar's fields has focus, so the editor's key row should stay out of the way. */
    val fieldFocused: Boolean get() = focusOwner != null

    fun fieldFocusChanged(owner: Any, focused: Boolean) {
        if (focused) focusOwner = owner else if (focusOwner === owner) focusOwner = null
    }

    private var visible = false
    /** Where typing a search starts looking from: the selection when the search began. */
    private var origin: TextRange? = null
    /** Bumped on every text change, so results for old text are thrown away. */
    private var textGeneration = 0
    /** Matches as start/end pairs, for [matchesGeneration]'s text. */
    private var matches = IntArray(0)
    private var matchesGeneration = -1
    private var limited = false
    private var counting: Job? = null
    /**
     * The text as a String, for the regex engine: Android's Matcher turns
     * whatever it's given into a String on every reset, so it's made once per change.
     */
    private var snapshotText: String? = null
    private var snapshotGeneration = -1

    private fun snapshot(): String {
        val cached = snapshotText
        if (cached != null && snapshotGeneration == textGeneration) return cached
        return buffer.text.toString().also { snapshotText = it; snapshotGeneration = textGeneration }
    }
    private var noteJob: Job? = null
    private var note: String? = null

    init {
        buffer.addListener(object : EditorBuffer.Listener {
            override fun textChanged(start: Int, oldEnd: Int, newEnd: Int, firstLine: Int, fromInput: Boolean) {
                textGeneration++
                if (!visible) return
                editor()?.highlights = EMPTY
                recount(delayMillis = 250, moveToFirst = false)
            }
            override fun selectionChanged() { if (visible) showPosition() }
        })
    }

    val query: SearchQuery
        get() = SearchQuery(text, replacement, regex = regex, caseSensitive = caseSensitive, wholeWord = wholeWord)

    private var compiled: Pair<SearchQuery, Pattern?>? = null

    /** The compiled search, or null when there is none or the pattern isn't valid. */
    private fun expression(): Pattern? {
        if (text.isEmpty()) return null
        val q = query.copy(replacement = "")
        compiled?.let { if (it.first == q) return it.second }
        val p = try { q.expression() } catch (e: PatternSyntaxException) { null } catch (e: IllegalArgumentException) { null }
        compiled = q to p
        return p
    }

    // MARK: Showing and hiding

    /** The bar came up. A short one-line selection becomes the search. */
    fun shown() {
        visible = true
        val start = buffer.selectionStart; val end = buffer.selectionEnd
        if (end > start && end - start <= 200) {
            val selected = buffer.text.substring(start, end)
            if (selected.none { it == '\n' || it == '\r' }) text = if (regex) escapeRegex(selected) else selected
        }
        origin = TextRange(start, end - start)
        recount(delayMillis = 0, moveToFirst = false)
    }

    fun hidden() {
        visible = false
        counting?.cancel(); noteJob?.cancel()
        busy = false
        matchesGeneration = -1
        snapshotText = null
        editor()?.highlights = EMPTY
        origin = null
    }

    // MARK: Changing the search

    fun changeText(new: String) {
        if (new == text) return
        text = new
        searchChanged()
    }

    fun toggleCase() { caseSensitive = !caseSensitive; searchChanged() }
    fun toggleWholeWord() { wholeWord = !wholeWord; searchChanged() }
    fun toggleRegex() { regex = !regex; searchChanged() }

    /** Typing finds the first match from where the search began, once the typing pauses. */
    private fun searchChanged() {
        if (origin == null) origin = TextRange(buffer.selectionStart, buffer.selectionEnd - buffer.selectionStart)
        recount(delayMillis = 150, moveToFirst = true)
    }

    /**
     * Counts the matches in the background. A newer request cancels an older
     * one. With [moveToFirst], selects the first match after [origin] when done.
     */
    private fun recount(delayMillis: Long, moveToFirst: Boolean) {
        counting?.cancel()
        if (!visible) return
        if (text.isEmpty()) {
            matches = EMPTY; matchesGeneration = textGeneration; limited = false
            editor()?.highlights = EMPTY
            busy = false
            show("", problem = false)
            origin?.let { if (moveToFirst) select(it.location, it.end, reveal = false) }
            return
        }
        val pattern = expression()
        if (pattern == null) {
            matches = EMPTY; matchesGeneration = textGeneration; limited = false
            editor()?.highlights = EMPTY
            busy = false
            show("Invalid pattern", problem = true)
            return
        }
        busy = true
        matchesGeneration = -1
        counting = scope.launch {
            if (delayMillis > 0) delay(delayMillis)
            val generation = textGeneration
            // A copy of the text, so the search can run while editing carries on.
            val snapshot = snapshot()
            val found = withContext(Dispatchers.Default) {
                val started = System.nanoTime()
                TextSearch.all(pattern, snapshot, limit = COUNT_LIMIT) { !isActive }.also {
                    ensureActive()
                    Log.d("PithSpeed", "find: ${it.size} matches in ${(System.nanoTime() - started) / 1_000_000} ms")
                }
            }
            if (generation != textGeneration) return@launch
            matches = FindLogic.highlights(found)
            matchesGeneration = generation
            limited = found.size >= COUNT_LIMIT
            busy = false
            editor()?.highlights = matches
            if (moveToFirst) {
                val from = origin ?: TextRange(buffer.selectionStart, 0)
                val n = matches.size / 2
                if (n == 0) select(from.location, from.end, reveal = true)
                else {
                    val i = FindLogic.firstStartingAtOrAfter(matches, from.location).let { if (it >= n) 0 else it }
                    select(matches[2 * i], matches[2 * i + 1], reveal = true)
                }
            }
            showPosition()
        }
    }

    // MARK: Moving between matches

    /** Selects the next match, or the previous one going [backwards]. */
    fun find(backwards: Boolean) {
        if (text.isEmpty()) return
        origin = null
        val pattern = expression() ?: return show("Invalid pattern", problem = true)
        val s = buffer.selectionStart; val e = buffer.selectionEnd
        val fresh = matchesGeneration == textGeneration && !busy
        if (fresh && !limited) {
            val (i, wrapped) = FindLogic.step(matches, s, e, backwards) ?: return show("No matches", problem = true)
            select(matches[2 * i], matches[2 * i + 1], reveal = true)
            if (wrapped) note(if (backwards) "Wrapped to end" else "Wrapped to top") else showPosition()
            return
        }
        // The count is out of date or stopped short: search the text itself, as the Mac does.
        val found = TextSearch.next(pattern, snapshot(), TextRange(s, e - s), backwards, wrap = true)
            ?: return show("No matches", problem = true)
        select(found.range.location, found.range.end, reveal = true)
        if (found.wrapped) note(if (backwards) "Wrapped to end" else "Wrapped to top") else showPosition()
    }

    // MARK: Replacing

    private fun template(): String {
        val clip = runCatching { clipboard()?.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString() }.getOrNull()
        return query.template(clip)
    }

    /** Replaces the selection if it is a match, then finds the next one. */
    fun replace() {
        val pattern = expression() ?: return show(if (text.isEmpty()) "" else "Invalid pattern", problem = text.isNotEmpty())
        val view = editor() ?: return
        val s = buffer.selectionStart; val e = buffer.selectionEnd
        val match = TextRange(s, e - s)
        val replaced = TextSearch.replacement(pattern, snapshot(), match, template())
        if (replaced != null) {
            view.applyChange(TextChange(match, replaced, TextRange(s + replaced.length, 0)))
        }
        find(backwards = false)
    }

    /** Replaces every match as one undo step. The work runs in the background; the change is applied here. */
    fun replaceAll() {
        val pattern = expression() ?: return show(if (text.isEmpty()) "" else "Invalid pattern", problem = text.isNotEmpty())
        val template = template()
        counting?.cancel()
        busy = true
        scope.launch {
            val generation = textGeneration
            val snapshot = snapshot()
            val result = withContext(Dispatchers.Default) {
                TextSearch.replaceAll(pattern, snapshot, TextRange(0, snapshot.length), template, keepSelection = false)
            }
            busy = false
            if (generation != textGeneration) return@launch show("Text changed, try again", problem = true)
            if (result == null) return@launch show("No matches", problem = true)
            val view = editor() ?: return@launch
            val caret = minOf(buffer.selectionStart, result.change.range.location + result.change.replacement.length)
            view.applyChange(result.change.copy(selections = listOf(TextRange(caret, 0))))
            note(if (result.count == 1) "Replaced 1" else "Replaced %,d".format(result.count))
        }
    }

    // MARK: Status

    private fun select(start: Int, end: Int, reveal: Boolean) {
        buffer.finishComposing()
        buffer.select(start, end)
        if (reveal) editor()?.let { v -> v.revealCaret(); v.invalidate() }
    }

    private fun show(text: String, problem: Boolean) {
        noteJob?.cancel(); note = null
        status = text; this.problem = problem
    }

    /** A short message in place of the count, for a moment. */
    private fun note(message: String) {
        noteJob?.cancel()
        note = message
        status = message; problem = false
        noteJob = scope.launch {
            delay(1500)
            note = null
            showPosition()
        }
    }

    private fun showPosition() {
        if (note != null) return
        if (text.isEmpty()) { status = ""; problem = false; return }
        if (expression() == null) { status = "Invalid pattern"; problem = true; return }
        if (matchesGeneration != textGeneration) return
        val n = matches.size / 2
        val index = FindLogic.indexOf(matches, buffer.selectionStart, buffer.selectionEnd)
        status = FindLogic.countLabel(index, n, limited)
        problem = n == 0
    }

    companion object {
        /** Counting stops here, as on the Mac; the bar then shows "100,000+". */
        const val COUNT_LIMIT = 100_000
        private val EMPTY = IntArray(0)

        /** A selection as a pattern that matches itself. */
        fun escapeRegex(s: String): String = com.codeuncode.pith.core.IcuRegex.escapedPattern(s)
    }
}
