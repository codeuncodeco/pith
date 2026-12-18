package com.codeuncode.pith.core

/**
 * The lexer state at the start of every line.
 *
 * States are worked out in order and on demand. After an edit, lexing resumes
 * at the edited line and stops as soon as it agrees with what was there before,
 * so most keystrokes cost one line.
 */
class LineStates(val syntax: Syntax, lineCount: Int) {
    private var states = IntArray(maxOf(lineCount, 16))
    private var size = lineCount

    /** `states[0 until valid]` are right. */
    var valid = 1
        private set

    /**
     * Lines in `settleFrom until settleTo` were right before the last edits. Once
     * lexing reproduces one of them, all the rest are right too.
     */
    private var settleFrom = 0
    private var settleTo = 0

    // One scratch buffer and view for the lines being lexed.
    private var buffer = CharArray(0)
    private val units = Units()

    init {
        if (syntax == Syntax.PLAIN) valid = lineCount
    }

    val count: Int get() = size

    val isComplete: Boolean get() = valid >= size

    /** The state at the start of [line], or null if it hasn't been worked out yet. */
    fun state(line: Int): LineState? = if (line < valid) states[line] else null

    /** The state at the start of [line], which must be below [valid]. Doesn't box. */
    fun stateAt(line: Int): LineState {
        require(line < valid) { "line $line isn't lexed yet ($valid are)" }
        return states[line]
    }

    fun edit(change: LineIndex.Change) {
        val first = change.first
        val removed = change.removed
        val inserted = change.inserted
        replaceWithZeros(first, first + removed, inserted)
        if (syntax == Syntax.PLAIN) { valid = size; return }
        if (first > maxOf(valid, settleTo)) return      // not reached yet

        fun shift(line: Int): Int =
            if (line >= first + removed) line + inserted - removed else minOf(line, first + inserted)

        if (settleTo > settleFrom) {
            // Lines already re-lexed since the last edit no longer match the old tail.
            settleFrom = maxOf(shift(maxOf(settleFrom, valid)), first + inserted)
            settleTo = shift(settleTo)
        } else {
            settleFrom = first + inserted
            settleTo = shift(valid)
        }
        valid = minOf(valid, first)
    }

    private fun replaceWithZeros(from: Int, to: Int, n: Int) {
        val newSize = size - (to - from) + n
        if (newSize > states.size) states = states.copyOf(maxOf(newSize, states.size * 2))
        System.arraycopy(states, to, states, from + n, size - to)
        java.util.Arrays.fill(states, from, from + n, 0)
        size = newSize
    }

    /**
     * Lexes ahead until [target] lines are valid or the time is up.
     * [deadlineNanos] is a [System.nanoTime] value. Returns the lines whose state was recalculated.
     */
    fun advance(target: Int, text: CharSequence, index: LineIndex, deadlineNanos: Long? = null): IntRange {
        val began = valid
        var changedTo = began
        val goal = minOf(target, size)

        while (valid < goal) {
            // Take a batch of whole lines, about 32k units, or a single longer one.
            val firstLine = valid - 1
            val base = index.start(firstLine)
            var lastLine = firstLine + 1
            while (lastLine < goal && lastLine - firstLine < 4096 && index.start(lastLine) - base < 32_768) lastLine++
            val end = if (lastLine < index.count) index.start(lastLine) else text.length
            if (buffer.size < end - base) buffer = CharArray(end - base)
            copyChars(text, base, end, buffer, 0)

            var settled = false
            var lineStart = 0
            for (line in firstLine + 1..lastLine) {
                if (line >= size) break
                val lineEnd = index.start(line) - base
                val state = syntax.lex(units.reset(buffer, lineStart, lineEnd - lineStart), states[line - 1], NullSink)
                lineStart = lineEnd
                if (line >= settleFrom && line < settleTo && states[line] == state) {
                    valid = maxOf(settleTo, line + 1)
                    settled = true
                    break
                }
                states[line] = state
                valid = line + 1
                changedTo = valid
            }
            if (settled || valid >= settleTo) { settleFrom = 0; settleTo = 0 }
            if (deadlineNanos != null && System.nanoTime() - deadlineNanos >= 0) break
        }
        return began until changedTo
    }
}
