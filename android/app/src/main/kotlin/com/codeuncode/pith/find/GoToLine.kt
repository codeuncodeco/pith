package com.codeuncode.pith.find

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.codeuncode.pith.PithViewModel
import com.codeuncode.pith.ui.LocalPith

/** Go to Line: a line number, or line:column, checked against the document. */
@Composable
fun GoToLineDialog(vm: PithViewModel, onDismiss: () -> Unit) {
    val c = LocalPith.current
    val buffer = vm.document.buffer
    val lineCount = buffer.lines.count
    val currentLine = buffer.lines.lineAt(buffer.caret) + 1
    var input by remember { mutableStateOf("") }
    var tried by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    val target = FindLogic.parseLineTarget(input, lineCount)
    val showError = tried && target == null

    fun go() {
        tried = true
        val t = target ?: return
        val start = buffer.lines.start(t.line - 1)
        val end = buffer.lines.contentEnd(t.line - 1, buffer.text)
        val offset = FindLogic.offsetOf(t, start, end)
        buffer.finishComposing()
        buffer.select(offset)
        onDismiss()
        vm.editor?.let { it.requestFocus(); it.revealCaret() }
    }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier.widthIn(max = 420.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.paper)
                .border(1.dp, c.hairline, RoundedCornerShape(16.dp))
                .padding(horizontal = 20.dp, vertical = 18.dp),
        ) {
            Text("Go to line", style = MaterialTheme.typography.titleMedium, color = c.ink, modifier = Modifier.semantics { heading() })
            Spacer(Modifier.height(4.dp))
            Text(
                "You're on line %,d of %,d. Add :column to go to a column.".format(currentLine, lineCount),
                color = c.muted, fontSize = 13.sp,
            )
            Spacer(Modifier.height(14.dp))
            PithField(
                value = input,
                onValueChange = { new -> input = new.filter { it.isDigit() || it == ':' || it == ',' || it == '.' }; tried = false },
                placeholder = "Line, or line:column",
                fieldModifier = Modifier.focusRequester(focus),
                modifier = Modifier.fillMaxWidth(),
                error = showError,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Go, autoCorrectEnabled = false),
                keyboardActions = KeyboardActions(onGo = { go() }),
            )
            if (showError) {
                Spacer(Modifier.height(6.dp))
                Text(
                    if (lineCount == 1) "This document has only line 1." else "Enter a line from 1 to %,d.".format(lineCount),
                    color = c.danger, fontSize = 13.sp,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, androidx.compose.ui.Alignment.End)) {
                PillButton("Cancel", onClick = onDismiss)
                PillButton("Go", spoken = "Go to line", primary = true, enabled = input.isNotEmpty()) { go() }
            }
        }
    }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
}
