package com.codeuncode.pith.find

import android.view.KeyEvent
import com.codeuncode.pith.PithViewModel
import com.codeuncode.pith.core.Syntax
import com.codeuncode.pith.core.commands.BlockCommands
import com.codeuncode.pith.core.commands.ConvertCommands
import com.codeuncode.pith.core.commands.EditContext
import com.codeuncode.pith.core.commands.LineCommands
import com.codeuncode.pith.core.commands.TextChange

/** The Lines commands, shared by the Lines sheet and the keyboard shortcuts. */
enum class LineCommand(val title: String, val shortcut: String?) {
    MOVE_UP("Move up", "Alt+↑"),
    MOVE_DOWN("Move down", "Alt+↓"),
    INDENT("Indent", "Ctrl+]"),
    OUTDENT("Outdent", "Ctrl+["),
    DUPLICATE("Duplicate", "Ctrl+D"),
    DELETE("Delete line", "Ctrl+Shift+K"),
    JOIN("Join lines", "Ctrl+J"),
    COMMENT("Toggle comment", "Ctrl+/"),
    TRIM("Remove trailing spaces", null),
    UPPER("UPPERCASE", "Ctrl+U"),
    LOWER("lowercase", "Ctrl+Shift+U"),
    TITLE("Title Case", null),
    SENTENCE("Sentence case", null),
    INVERT("iNVERT cASE", null),
}

/** Runs core commands on the editor, each as one undo step. */
object LineActions {

    fun context(vm: PithViewModel): EditContext {
        val b = vm.document.buffer
        return FindLogic.editContext(b.text, b.anchor, b.caret, vm.settings.tabWidth, vm.settings.insertSpaces, vm.document.lineEnding)
    }

    /** Why Toggle Comment can't work in this language, or null if it can. */
    fun commentUnavailable(syntax: Syntax): String? =
        if (syntax.lineComment == null && syntax.blockComment == null) {
            if (syntax == Syntax.PLAIN) "Plain text has no comments" else "${syntax.label} has no comments"
        } else null

    /** How Toggle Comment comments in this language, such as "//" or "<!-- -->". */
    fun commentToken(syntax: Syntax): String? =
        syntax.lineComment?.token ?: syntax.blockComment?.let { "${it.open} ${it.close}" }

    /** Runs [command]; returns false if there was nothing to change. */
    fun run(vm: PithViewModel, command: LineCommand): Boolean {
        val editor = vm.editor ?: return false
        val ctx = context(vm)
        val syntax = vm.document.syntax
        val change: TextChange? = when (command) {
            LineCommand.MOVE_UP -> LineCommands.move(ctx, up = true)
            LineCommand.MOVE_DOWN -> LineCommands.move(ctx, up = false)
            LineCommand.INDENT -> LineCommands.shiftIndent(ctx, 1)
            LineCommand.OUTDENT -> LineCommands.shiftIndent(ctx, -1)
            LineCommand.DUPLICATE -> LineCommands.duplicate(ctx)
            LineCommand.DELETE -> LineCommands.delete(ctx)
            LineCommand.JOIN -> LineCommands.join(ctx)
            LineCommand.COMMENT -> {
                val line = syntax.lineComment
                val block = syntax.blockComment
                when {
                    line != null -> LineCommands.toggleLineComment(ctx, line.token, line.atStart)
                    block != null -> FindLogic.toggleBlockComment(ctx, block)
                    else -> { vm.say(commentUnavailable(syntax)!!); return false }
                }
            }
            LineCommand.TRIM -> BlockCommands.stripTrailingBlanks(ctx)
            LineCommand.UPPER -> ConvertCommands.changeCase(ctx, ConvertCommands.Case.UPPER)
            LineCommand.LOWER -> ConvertCommands.changeCase(ctx, ConvertCommands.Case.LOWER)
            LineCommand.TITLE -> ConvertCommands.changeCase(ctx, ConvertCommands.Case.TITLE)
            LineCommand.SENTENCE -> ConvertCommands.changeCase(ctx, ConvertCommands.Case.SENTENCE)
            LineCommand.INVERT -> ConvertCommands.changeCase(ctx, ConvertCommands.Case.INVERT)
        }
        if (change == null) return false
        editor.applyChange(change)
        return true
    }

    /** Sorts the selected lines, or every line, with Notepad2's [options] flags. */
    fun sort(vm: PithViewModel, options: Int): Boolean {
        val editor = vm.editor ?: return false
        val change = BlockCommands.sort(context(vm), options) ?: return false
        editor.applyChange(change)
        return true
    }
}

/**
 * Hardware-keyboard shortcuts for the Lines commands, and F3 for find.
 * Called for Ctrl combinations, Alt+arrows and F3.
 */
fun lineShortcut(vm: PithViewModel, keyCode: Int, shift: Boolean, alt: Boolean): Boolean {
    val command = when (keyCode) {
        KeyEvent.KEYCODE_DPAD_UP -> if (alt) LineCommand.MOVE_UP else null
        KeyEvent.KEYCODE_DPAD_DOWN -> if (alt) LineCommand.MOVE_DOWN else null
        KeyEvent.KEYCODE_D -> if (!shift && !alt) LineCommand.DUPLICATE else null
        KeyEvent.KEYCODE_K -> if (shift && !alt) LineCommand.DELETE else null
        KeyEvent.KEYCODE_J -> if (!shift && !alt) LineCommand.JOIN else null
        KeyEvent.KEYCODE_SLASH -> if (!alt) LineCommand.COMMENT else null
        KeyEvent.KEYCODE_RIGHT_BRACKET -> if (!alt) LineCommand.INDENT else null
        KeyEvent.KEYCODE_LEFT_BRACKET -> if (!alt) LineCommand.OUTDENT else null
        KeyEvent.KEYCODE_U -> if (alt) null else if (shift) LineCommand.LOWER else LineCommand.UPPER
        KeyEvent.KEYCODE_F3 -> {
            if (vm.finder.text.isEmpty()) { vm.findVisible = true; return true }
            vm.finder.find(backwards = shift)
            return true
        }
        else -> null
    } ?: return false
    LineActions.run(vm, command)
    return true
}
