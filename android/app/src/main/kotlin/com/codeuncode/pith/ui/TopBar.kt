package com.codeuncode.pith.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codeuncode.pith.PithViewModel
import com.codeuncode.pith.PithViewModel.Panel
import com.codeuncode.pith.R
import com.codeuncode.pith.doc.FileActions

/**
 * A slim bar on the same paper as the text: the file name, what Pith knows
 * about it (tap to change), and the few actions used all the time.
 */
@Composable
fun TopBar(vm: PithViewModel, files: FileActions, wide: Boolean) {
    val c = LocalPith.current
    val doc = vm.document
    doc.revision // recompose when undo and redo become available
    Column(Modifier.background(c.paper)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 60.dp).padding(start = 8.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                Modifier.weight(1f).clip(RoundedCornerShape(10.dp))
                    .clickable(role = Role.Button, onClickLabel = "Change language, encoding or line endings") { vm.panel = Panel.DOCUMENT }
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        doc.name, style = MaterialTheme.typography.titleMedium, color = c.ink,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false).semantics { heading() },
                    )
                    if (doc.isDirty && !vm.settings.autosave) {
                        Spacer(Modifier.width(8.dp))
                        Box(Modifier.size(7.dp).clip(CircleShape).background(c.accent).semantics { contentDescription = "Unsaved changes" })
                    }
                }
                val details = buildList {
                    add(doc.syntax.label)
                    add(doc.encoding.label)
                    add(doc.lineEnding.label)
                    if (doc.isReadOnly) add("Read-only")
                }.joinToString("  ·  ")
                Text(details, style = MaterialTheme.typography.labelMedium, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            BarButton(painterResource(R.drawable.ic_undo), "Undo", enabled = doc.buffer.canUndo) { vm.editor?.undo() }
            BarButton(painterResource(R.drawable.ic_redo), "Redo", enabled = doc.buffer.canRedo) { vm.editor?.redo() }
            BarButton(rememberVectorPainter(Icons.Filled.Search), "Find", selected = vm.findVisible) { vm.findVisible = !vm.findVisible }
            if (wide) {
                BarButton(painterResource(R.drawable.ic_lines), "Lines") { vm.panel = Panel.LINES }
                BarButton(painterResource(R.drawable.ic_folder_open), "Open") { vm.panel = Panel.OPEN }
                BarButton(painterResource(R.drawable.ic_save), "Save") { files.save() }
            }
            MoreMenu(vm, files, wide)
        }
        HorizontalDivider(color = c.hairline, thickness = 1.dp)
    }
}

@Composable
private fun BarButton(icon: Painter, label: String, enabled: Boolean = true, selected: Boolean = false, onClick: () -> Unit) {
    val c = LocalPith.current
    IconButton(onClick = onClick, enabled = enabled) {
        Box(
            Modifier.size(40.dp).clip(CircleShape).background(if (selected) c.accentSoft else c.paper),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = label, tint = when {
                !enabled -> c.muted.copy(alpha = 0.45f)
                selected -> c.accent
                else -> c.ink
            }, modifier = Modifier.size(22.dp))
        }
    }
}

@Composable
private fun MoreMenu(vm: PithViewModel, files: FileActions, wide: Boolean) {
    val c = LocalPith.current
    var open by remember { mutableStateOf(false) }
    Box {
        BarButton(rememberVectorPainter(Icons.Filled.MoreVert), "More") { open = true }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }, shape = RoundedCornerShape(14.dp), containerColor = c.raised) {
            fun go(action: () -> Unit) { open = false; action() }
            MenuItem(rememberVectorPainter(Icons.Filled.Add), "New", "Ctrl+N") { go(files.new) }
            if (!wide) MenuItem(painterResource(R.drawable.ic_folder_open), "Open…", "Ctrl+O") { go { vm.panel = Panel.OPEN } }
            if (!wide) MenuItem(painterResource(R.drawable.ic_save), "Save", "Ctrl+S") { go(files.save) }
            MenuItem(null, "Save a copy…", "Ctrl+Shift+S") { go(files.saveCopy) }
            MenuItem(rememberVectorPainter(Icons.Filled.Share), "Share") { go(files.share) }
            HorizontalDivider(color = c.hairline, modifier = Modifier.padding(vertical = 4.dp))
            if (!wide) MenuItem(painterResource(R.drawable.ic_lines), "Lines…") { go { vm.panel = Panel.LINES } }
            MenuItem(null, "Replace…", "Ctrl+H") { go { vm.findVisible = true; vm.replaceVisible = true } }
            MenuItem(null, "Go to line…", "Ctrl+G") { go { vm.panel = Panel.GO_TO_LINE } }
            MenuItem(painterResource(R.drawable.ic_wrap_text), "Word wrap", checked = vm.settings.wordWrap) {
                go { vm.settings.wordWrap = !vm.settings.wordWrap }
            }
            HorizontalDivider(color = c.hairline, modifier = Modifier.padding(vertical = 4.dp))
            MenuItem(rememberVectorPainter(Icons.Filled.Settings), "Settings") { go { vm.panel = Panel.SETTINGS } }
            MenuItem(rememberVectorPainter(Icons.Filled.Info), "About Pith") { go { vm.panel = Panel.ABOUT } }
        }
    }
}

@Composable
private fun MenuItem(icon: Painter?, label: String, shortcut: String? = null, checked: Boolean? = null, onClick: () -> Unit) {
    val c = LocalPith.current
    DropdownMenuItem(
        text = { Text(label, color = c.ink, fontSize = 15.sp) },
        onClick = onClick,
        leadingIcon = { if (icon != null) Icon(icon, null, tint = c.muted, modifier = Modifier.size(20.dp)) else Spacer(Modifier.size(20.dp)) },
        trailingIcon = when {
            checked == true -> ({ Icon(rememberVectorPainter(Icons.Filled.Check), "On", tint = c.accent, modifier = Modifier.size(20.dp)) })
            shortcut != null && LocalHardwareKeyboard.current -> ({ Text(shortcut, color = c.muted, fontSize = 12.sp) })
            else -> null
        },
    )
}
