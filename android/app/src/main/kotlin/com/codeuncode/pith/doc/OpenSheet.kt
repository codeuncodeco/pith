package com.codeuncode.pith.doc

import android.text.format.DateUtils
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.codeuncode.pith.PithViewModel
import com.codeuncode.pith.R
import com.codeuncode.pith.ui.Hairline
import com.codeuncode.pith.ui.LocalPith
import com.codeuncode.pith.ui.PithSheet
import com.codeuncode.pith.ui.SectionLabel

/** Browse for a file, or pick one opened lately. */
@Composable
fun OpenSheet(vm: PithViewModel, files: FileActions, onDismiss: () -> Unit) {
    val c = LocalPith.current
    val store = vm.store
    val recent = store.recent
    val now = System.currentTimeMillis()
    PithSheet("Open", onDismiss) {
        Row(
            Modifier.padding(horizontal = 12.dp).fillMaxWidth().heightIn(min = 64.dp).clip(RoundedCornerShape(12.dp))
                .clickable(role = Role.Button) { onDismiss(); files.open() }
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Badge(painterResource(R.drawable.ic_folder_open), highlighted = true)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text("Browse files…", style = MaterialTheme.typography.bodyLarge, color = c.ink)
                Text("On this device or in the cloud", style = MaterialTheme.typography.bodyMedium, color = c.muted)
            }
        }
        SectionLabel("Recent")
        if (recent.isEmpty()) {
            Text(
                "Files you open will appear here.",
                style = MaterialTheme.typography.bodyMedium, color = c.muted,
                modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
            )
        } else {
            LazyColumn(Modifier.fillMaxWidth()) {
                itemsIndexed(recent, key = { _, f -> f.uri }) { i, file ->
                    if (i > 0) Hairline(Modifier.padding(start = 66.dp))
                    RecentRow(file, now, open = { onDismiss(); store.openRecent(file) }, remove = { store.removeRecent(file) })
                }
            }
        }
    }
}

@Composable
private fun RecentRow(file: RecentFile, now: Long, open: () -> Unit, remove: () -> Unit) {
    val c = LocalPith.current
    val context = LocalContext.current
    val time = RecentList.relativeTime(file.time, now)
        ?: DateUtils.formatDateTime(context, file.time, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH)
    val detail = listOfNotNull(file.detail, time).joinToString("  ·  ")
    Row(
        Modifier.padding(horizontal = 12.dp).fillMaxWidth().heightIn(min = 64.dp).clip(RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClickLabel = "Open") { open() }
            .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Badge(painterResource(R.drawable.ic_file), highlighted = false)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(file.name, style = MaterialTheme.typography.bodyLarge, color = c.ink, maxLines = 1, overflow = TextOverflow.MiddleEllipsis)
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconButton(onClick = remove) {
            Icon(Icons.Filled.Close, contentDescription = "Remove ${file.name} from recent files", tint = c.muted, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
private fun Badge(icon: Painter, highlighted: Boolean) {
    val c = LocalPith.current
    Box(
        Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(if (highlighted) c.accentSoft else c.raised),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription = null, tint = if (highlighted) c.accent else c.muted, modifier = Modifier.size(22.dp))
    }
}
