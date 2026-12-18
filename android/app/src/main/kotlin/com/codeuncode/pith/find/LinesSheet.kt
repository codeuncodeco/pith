package com.codeuncode.pith.find

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codeuncode.pith.PithViewModel
import com.codeuncode.pith.core.commands.BlockCommands
import com.codeuncode.pith.ui.LocalHardwareKeyboard
import com.codeuncode.pith.ui.LocalPith
import com.codeuncode.pith.ui.Mono
import kotlinx.coroutines.launch

/**
 * The Lines commands in a sheet: moving and indenting (which stay open to
 * tap again), editing whole lines, sorting and changing case.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LinesSheet(vm: PithViewModel, onDismiss: () -> Unit) {
    val c = LocalPith.current
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    var page by rememberSaveable { mutableStateOf(Page.MAIN) }

    fun close() { scope.launch { state.hide() }.invokeOnCompletion { onDismiss() } }

    /** Runs a command, then closes the sheet unless it's one people tap again and again. */
    fun run(command: LineCommand, stayOpen: Boolean = false) {
        val changed = LineActions.run(vm, command)
        if (!stayOpen) {
            close()
            if (!changed && command == LineCommand.TRIM) vm.say("No trailing spaces")
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = state,
        containerColor = c.paper,
        contentColor = c.ink,
        scrimColor = c.ink.copy(alpha = if (c.dark) 0.45f else 0.22f),
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
        dragHandle = {
            Box(Modifier.padding(top = 10.dp, bottom = 4.dp).size(width = 36.dp, height = 4.dp).clip(CircleShape).background(c.hairline))
        },
    ) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(bottom = 12.dp)) {
            when (page) {
                Page.MAIN -> Main(vm, ::run, onSort = { page = Page.SORT })
                Page.SORT -> SortPage(vm, onBack = { page = Page.MAIN }, onSorted = { changed ->
                    close()
                    if (!changed) vm.say("Lines are already in that order")
                })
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
    doc.revision // follow the selection as commands move it
    val b = doc.buffer
    val first = b.lines.lineAt(b.selectionStart)
    // A selection ending at the start of a line doesn't take that line, as in the commands.
    val end = if (b.hasSelection && b.selectionEnd == b.lines.start(b.lines.lineAt(b.selectionEnd))) b.selectionEnd - 1 else b.selectionEnd
    val last = maxOf(first, b.lines.lineAt(end))
    val scope = if (first == last) "Line %,d of %,d".format(first + 1, b.lines.count)
        else "Lines %,d–%,d selected".format(first + 1, last + 1)

    Header("Lines", scope)

    // Moving and indenting: the sheet stays open, so these can be tapped again.
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Tile("↑", LineCommand.MOVE_UP, Modifier.weight(1f)) { run(LineCommand.MOVE_UP, true) }
        Tile("↓", LineCommand.MOVE_DOWN, Modifier.weight(1f)) { run(LineCommand.MOVE_DOWN, true) }
        Tile("⇥", LineCommand.INDENT, Modifier.weight(1f)) { run(LineCommand.INDENT, true) }
        Tile("⇤", LineCommand.OUTDENT, Modifier.weight(1f)) { run(LineCommand.OUTDENT, true) }
    }

    Section("Edit")
    Item(LineCommand.DUPLICATE) { run(LineCommand.DUPLICATE, false) }
    Item(LineCommand.DELETE) { run(LineCommand.DELETE, false) }
    Item(LineCommand.JOIN, detail = if (first == last) "With the next line" else null) { run(LineCommand.JOIN, false) }
    val noComment = LineActions.commentUnavailable(doc.syntax)
    Item(
        LineCommand.COMMENT,
        detail = noComment ?: LineActions.commentToken(doc.syntax)?.let { "Adds or removes $it" },
        enabled = noComment == null,
    ) { run(LineCommand.COMMENT, false) }
    Item(LineCommand.TRIM, detail = if (b.hasSelection) "In the selected lines" else "In the whole document") { run(LineCommand.TRIM, false) }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(role = Role.Button, onClickLabel = "Choose how to sort", onClick = onSort)
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text("Sort lines…", color = c.ink, fontSize = 16.sp)
            Text(if (b.hasSelection) "The selected lines" else "Every line", color = c.muted, fontSize = 13.sp)
        }
        Icon(rememberVectorPainter(Icons.AutoMirrored.Filled.KeyboardArrowRight), null, tint = c.muted, modifier = Modifier.size(22.dp))
    }

    Section("Change case", detail = if (b.hasSelection) null else "Of the word at the cursor")
    FlowRow(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        for (command in listOf(LineCommand.UPPER, LineCommand.LOWER, LineCommand.TITLE, LineCommand.SENTENCE, LineCommand.INVERT)) {
            CaseChip(command) { run(command, false) }
        }
    }
}

@Composable
private fun Header(title: String, detail: String, onBack: (() -> Unit)? = null) {
    val c = LocalPith.current
    Row(
        Modifier.fillMaxWidth().padding(start = if (onBack != null) 8.dp else 20.dp, end = 20.dp, top = 4.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (onBack != null) {
            RoundButton(rememberVectorPainter(Icons.AutoMirrored.Filled.ArrowBack), "Back to Lines", onClick = onBack)
            Spacer(Modifier.width(4.dp))
        }
        Column {
            Text(title, style = MaterialTheme.typography.titleMedium, color = c.ink, modifier = Modifier.semantics { heading() })
            Text(detail, style = MaterialTheme.typography.labelMedium, color = c.muted)
        }
    }
}

@Composable
private fun Section(title: String, detail: String? = null) {
    val c = LocalPith.current
    HorizontalDivider(color = c.hairline, thickness = 1.dp, modifier = Modifier.padding(top = 12.dp))
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 4.dp), verticalAlignment = Alignment.Bottom) {
        Text(title.uppercase(), color = c.muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp,
            modifier = Modifier.semantics { heading() })
        if (detail != null) {
            Spacer(Modifier.width(8.dp))
            Text(detail, color = c.muted, fontSize = 12.sp)
        }
    }
}

/** A big square-ish button for the repeatable commands: a glyph, its name and, with a keyboard, its shortcut. */
@Composable
private fun Tile(glyph: String, command: LineCommand, modifier: Modifier, onClick: () -> Unit) {
    val c = LocalPith.current
    val keyboard = LocalHardwareKeyboard.current
    Column(
        modifier.heightIn(min = 72.dp).clip(RoundedCornerShape(12.dp)).background(c.raised)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) {}
            .padding(horizontal = 4.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(glyph, fontFamily = Mono, fontSize = 20.sp, color = c.accent, modifier = Modifier.clearAndSetSemantics {})
        Spacer(Modifier.height(4.dp))
        Text(command.title, color = c.ink, fontSize = 13.sp, textAlign = TextAlign.Center, maxLines = 2)
        if (keyboard && command.shortcut != null) Text(command.shortcut, color = c.muted, fontSize = 11.sp, textAlign = TextAlign.Center)
    }
}

/** A row in the sheet: the command, an optional note below it, and the shortcut when a keyboard is attached. */
@Composable
private fun Item(command: LineCommand, detail: String? = null, enabled: Boolean = true, onClick: () -> Unit) {
    val c = LocalPith.current
    val keyboard = LocalHardwareKeyboard.current
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(command.title, color = if (enabled) c.ink else c.muted, fontSize = 16.sp)
            if (detail != null) Text(detail, color = c.muted, fontSize = 13.sp)
        }
        if (keyboard && command.shortcut != null && enabled) {
            Spacer(Modifier.width(12.dp))
            Text(command.shortcut, color = c.muted, fontSize = 12.sp)
        }
    }
}

@Composable
private fun CaseChip(command: LineCommand, onClick: () -> Unit) {
    val c = LocalPith.current
    val keyboard = LocalHardwareKeyboard.current
    val label = when (command) {
        LineCommand.UPPER -> "UPPER"
        LineCommand.LOWER -> "lower"
        LineCommand.TITLE -> "Title"
        LineCommand.SENTENCE -> "Sentence"
        else -> "iNVERT"
    }
    val spoken = when (command) {
        LineCommand.UPPER -> "Uppercase"
        LineCommand.LOWER -> "Lowercase"
        LineCommand.TITLE -> "Title case"
        LineCommand.SENTENCE -> "Sentence case"
        else -> "Invert case"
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
        if (keyboard && command.shortcut != null) {
            Spacer(Modifier.width(8.dp))
            Text(command.shortcut, fontSize = 11.sp, color = c.muted)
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

    Header("Sort lines", if (b.hasSelection) "The selected lines" else "Every line in the document", onBack)

    // Order: two segments, A to Z and Z to A.
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp).clip(RoundedCornerShape(12.dp)).background(c.raised).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Segment("A → Z", "Ascending", !descending, Modifier.weight(1f)) { descending = false }
        Segment("Z → A", "Descending", descending, Modifier.weight(1f)) { descending = true }
    }
    Spacer(Modifier.height(8.dp))
    Toggle("Ignore case", "a and A sort together", ignoreCase) { ignoreCase = it }
    Toggle("Numbers by value", "file2 before file10", numbers) { numbers = it }
    Toggle("Remove duplicates", "Keep one of each line", unique) { unique = it }
    Spacer(Modifier.height(12.dp))
    PillButton(
        "Sort", spoken = "Sort lines", primary = true,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
    ) {
        var options = 0
        if (descending) options = options or BlockCommands.Sort.DESCENDING
        if (ignoreCase) options = options or BlockCommands.Sort.IGNORE_CASE
        if (numbers) options = options or BlockCommands.Sort.NUMBERS
        if (unique) options = options or BlockCommands.Sort.MERGE_DUPLICATES
        onSorted(LineActions.sort(vm, options))
    }
}

@Composable
private fun Segment(label: String, spoken: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val c = LocalPith.current
    Box(
        modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(9.dp)).background(if (selected) c.paper else c.raised)
            .then(if (selected) Modifier.border(1.dp, c.hairline, RoundedCornerShape(9.dp)) else Modifier)
            .selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = spoken },
        contentAlignment = Alignment.Center,
    ) {
        Text(label, fontFamily = Mono, fontSize = 14.sp, color = if (selected) c.ink else c.muted,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal, modifier = Modifier.clearAndSetSemantics {})
    }
}

@Composable
private fun Toggle(title: String, detail: String, on: Boolean, onChange: (Boolean) -> Unit) {
    val c = LocalPith.current
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).toggleable(value = on, role = Role.Switch, onValueChange = onChange)
            .padding(horizontal = 20.dp, vertical = 6.dp)
            .semantics { stateDescription = if (on) "On" else "Off" },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = c.ink, fontSize = 16.sp)
            Text(detail, color = c.muted, fontSize = 13.sp)
        }
        Spacer(Modifier.width(12.dp))
        Switch(
            checked = on, onCheckedChange = null,
            colors = SwitchDefaults.colors(
                checkedThumbColor = c.onAccent, checkedTrackColor = c.accent, checkedBorderColor = c.accent,
                uncheckedThumbColor = c.muted, uncheckedTrackColor = c.raised, uncheckedBorderColor = c.hairline,
            ),
        )
    }
}
