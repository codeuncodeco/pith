package com.codeuncode.pith.find

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codeuncode.pith.PithViewModel
import com.codeuncode.pith.R
import com.codeuncode.pith.core.commands.BlockCommands
import com.codeuncode.pith.ui.Hairline
import com.codeuncode.pith.ui.LocalHardwareKeyboard
import com.codeuncode.pith.ui.LocalPith
import com.codeuncode.pith.ui.Mono
import com.codeuncode.pith.ui.PithSheet
import com.codeuncode.pith.ui.SectionLabel
import com.codeuncode.pith.ui.Segmented
import com.codeuncode.pith.ui.SettingRow
import com.codeuncode.pith.ui.SwitchRow

/**
 * The Lines commands in a sheet: moving and indenting (which leave the sheet
 * open, to tap again), editing whole lines, sorting and changing case.
 */
@Composable
fun LinesSheet(vm: PithViewModel, onDismiss: () -> Unit) {
    var page by rememberSaveable { mutableStateOf(Page.MAIN) }

    /** Runs a command, then closes the sheet unless it's one people tap again and again. */
    fun run(command: LineCommand, stayOpen: Boolean) {
        val changed = LineActions.run(vm, command)
        if (!stayOpen) {
            onDismiss()
            if (!changed && command == LineCommand.TRIM) vm.say("No trailing spaces")
        }
    }

    PithSheet(if (page == Page.MAIN) "Lines" else "Sort lines", onDismiss) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            when (page) {
                Page.MAIN -> Main(vm, ::run, onSort = { page = Page.SORT })
                Page.SORT -> SortPage(vm, onBack = { page = Page.MAIN }) { changed ->
                    onDismiss()
                    if (!changed) vm.say("Lines are already in that order")
                }
            }
        }
    }
}

private enum class Page { MAIN, SORT }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Main(vm: PithViewModel, run: (LineCommand, Boolean) -> Unit, onSort: () -> Unit) {
    val c = LocalPith.current
    val doc = vm.document
    @Suppress("UNUSED_VARIABLE") val rev = doc.revision // follow the selection as commands move it
    val b = doc.buffer
    val first = b.lines.lineAt(b.selectionStart)
    // A selection ending at the start of a line doesn't take that line, as in the commands.
    val end = if (b.hasSelection && b.selectionEnd == b.lines.start(b.lines.lineAt(b.selectionEnd))) b.selectionEnd - 1 else b.selectionEnd
    val last = maxOf(first, b.lines.lineAt(end))
    Text(
        if (first == last) "Line %,d of %,d".format(first + 1, b.lines.count) else "Lines %,d to %,d".format(first + 1, last + 1),
        style = MaterialTheme.typography.bodyMedium, color = c.muted,
        modifier = Modifier.padding(horizontal = 24.dp),
    )
    Spacer(Modifier.height(14.dp))

    // Moving and indenting stay open, so these can be tapped again and again.
    // Four across, or two by two when large text needs the room.
    val tiles = listOf(
        R.drawable.ic_move_up to LineCommand.MOVE_UP, R.drawable.ic_move_down to LineCommand.MOVE_DOWN,
        R.drawable.ic_indent to LineCommand.INDENT, R.drawable.ic_outdent to LineCommand.OUTDENT,
    )
    val perRow = if (LocalDensity.current.fontScale > 1.3f) 2 else 4
    Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        for (row in tiles.chunked(perRow)) {
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((icon, command) in row) Tile(icon, command, Modifier.weight(1f).fillMaxHeight()) { run(command, true) }
            }
        }
    }

    SectionLabel("Edit")
    Item(LineCommand.DUPLICATE) { run(LineCommand.DUPLICATE, false) }
    Hairline()
    Item(LineCommand.DELETE) { run(LineCommand.DELETE, false) }
    Hairline()
    Item(LineCommand.JOIN, detail = if (first == last) "With the next line" else null) { run(LineCommand.JOIN, false) }
    Hairline()
    val noComment = LineActions.commentUnavailable(doc.syntax)
    Item(
        LineCommand.COMMENT,
        detail = noComment ?: LineActions.commentToken(doc.syntax)?.let { "Adds or removes $it" },
        enabled = noComment == null,
    ) { run(LineCommand.COMMENT, false) }
    Hairline()
    Item(LineCommand.TRIM, detail = if (b.hasSelection) "In the selected lines" else "In the whole document") { run(LineCommand.TRIM, false) }
    Hairline()
    SettingRow(
        "Sort lines…", detail = if (b.hasSelection) "The selected lines" else "Every line", onClick = onSort,
        modifier = Modifier.semantics { role = Role.Button },
    ) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = c.muted) }

    SectionLabel(if (b.hasSelection) "Change case" else "Change case of the word")
    FlowRow(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (command in listOf(LineCommand.UPPER, LineCommand.LOWER, LineCommand.TITLE, LineCommand.SENTENCE, LineCommand.INVERT)) {
            CaseChip(command) { run(command, false) }
        }
    }
}

/** A big button for the repeatable commands: an icon, its name and, with a keyboard, its shortcut. */
@Composable
private fun Tile(icon: Int, command: LineCommand, modifier: Modifier, onClick: () -> Unit) {
    val c = LocalPith.current
    Column(
        modifier.heightIn(min = 76.dp).clip(RoundedCornerShape(12.dp)).background(c.raised)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(painterResource(icon), contentDescription = null, tint = c.accent, modifier = Modifier.size(24.dp))
        Spacer(Modifier.height(6.dp))
        Text(command.title, style = MaterialTheme.typography.labelLarge, color = c.ink, textAlign = TextAlign.Center, maxLines = 2)
        if (LocalHardwareKeyboard.current && command.shortcut != null) {
            Text(command.shortcut, style = MaterialTheme.typography.labelSmall, color = c.muted, textAlign = TextAlign.Center)
        }
    }
}

/** A command row: its name, an optional note, and the shortcut when a keyboard is attached. */
@Composable
private fun Item(command: LineCommand, detail: String? = null, enabled: Boolean = true, onClick: () -> Unit) {
    val c = LocalPith.current
    SettingRow(
        command.title, detail = detail, onClick = if (enabled) onClick else null,
        modifier = if (enabled) Modifier.semantics { role = Role.Button } else Modifier,
    ) {
        if (enabled && LocalHardwareKeyboard.current && command.shortcut != null) {
            Spacer(Modifier.width(12.dp))
            Text(command.shortcut, style = MaterialTheme.typography.labelMedium, color = c.muted)
        }
    }
}

@Composable
private fun CaseChip(command: LineCommand, onClick: () -> Unit) {
    val c = LocalPith.current
    val (label, spoken) = when (command) {
        LineCommand.UPPER -> "UPPER" to "Uppercase"
        LineCommand.LOWER -> "lower" to "Lowercase"
        LineCommand.TITLE -> "Title" to "Title case"
        LineCommand.SENTENCE -> "Sentence" to "Sentence case"
        else -> "iNVERT" to "Invert case"
    }
    Row(
        Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(10.dp)).background(c.raised)
            .border(1.dp, c.hairline, RoundedCornerShape(10.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = spoken }
            .padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, fontFamily = Mono, fontSize = 15.sp, color = c.ink, modifier = Modifier.clearAndSetSemantics {})
        if (LocalHardwareKeyboard.current && command.shortcut != null) {
            Spacer(Modifier.width(8.dp))
            Text(command.shortcut, style = MaterialTheme.typography.labelSmall, color = c.muted)
        }
    }
}

// MARK: Sorting

@Composable
private fun SortPage(vm: PithViewModel, onBack: () -> Unit, onSorted: (Boolean) -> Unit) {
    val c = LocalPith.current
    val b = vm.document.buffer
    var descending by rememberSaveable { mutableStateOf(false) }
    var ignoreCase by rememberSaveable { mutableStateOf(false) }
    var numbers by rememberSaveable { mutableStateOf(true) }
    var unique by rememberSaveable { mutableStateOf(false) }

    Row(Modifier.padding(start = 12.dp, end = 24.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to Lines", tint = c.ink) }
        Text(
            if (b.hasSelection) "Sorts the selected lines." else "Sorts every line in the document.",
            style = MaterialTheme.typography.bodyMedium, color = c.muted,
        )
    }
    SectionLabel("Order")
    Segmented(listOf(false, true), descending, label = { if (it) "Z to A" else "A to Z" }, Modifier.fillMaxWidth()) { descending = it }
    SectionLabel("Options")
    SwitchRow("Ignore case", ignoreCase, detail = "a and A sort together") { ignoreCase = it }
    Hairline()
    SwitchRow("Numbers by value", numbers, detail = "file2 before file10") { numbers = it }
    Hairline()
    SwitchRow("Remove duplicates", unique, detail = "Keep one of each line") { unique = it }
    Spacer(Modifier.height(16.dp))
    PillButton("Sort", spoken = "Sort lines", primary = true, modifier = Modifier.fillMaxWidth().padding(horizontal = 24.dp)) {
        var options = 0
        if (descending) options = options or BlockCommands.Sort.DESCENDING
        if (ignoreCase) options = options or BlockCommands.Sort.IGNORE_CASE
        if (numbers) options = options or BlockCommands.Sort.NUMBERS
        if (unique) options = options or BlockCommands.Sort.MERGE_DUPLICATES
        onSorted(LineActions.sort(vm, options))
    }
}
