package com.codeuncode.pith.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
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
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codeuncode.pith.R

private const val SITE = "https://pith.codeuncode.com"
private const val SOURCE = "https://github.com/codeuncodeco/pith"
private const val FLO = "https://www.flos-freeware.ch"

/** Version, credit to Notepad2, links, and the licences that ship with the app. */
@Composable
fun AboutSheet(onDismiss: () -> Unit) {
    var licence by rememberSaveable { mutableStateOf<String?>(null) }
    PithSheet(if (licence == null) "About" else licenceTitle(licence!!), onDismiss) {
        val l = licence
        if (l == null) Column(Modifier.verticalScroll(rememberScrollState())) { Main(onLicence = { licence = it }) }
        else Licence(l) { licence = null }
    }
}

private val LICENCES = listOf(
    "licenses/Pith-LICENSE.txt" to "Pith (BSD 3-Clause)",
    "licenses/NOTICE.txt" to "Notepad2 notice",
    "licenses/JetBrainsMono-OFL.txt" to "JetBrains Mono (SIL Open Font License)",
)

private fun licenceTitle(path: String) = LICENCES.firstOrNull { it.first == path }?.second ?: "Licence"

@Composable
private fun Main(onLicence: (String) -> Unit) {
    val c = LocalPith.current
    val context = LocalContext.current
    val uri = LocalUriHandler.current
    val version = remember {
        runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: ""
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Spacer(Modifier.height(8.dp))
        Box(Modifier.size(88.dp).clip(RoundedCornerShape(22.dp))) {
            // Launchers show the middle 72 of the icon's 108 dp, so crop the same way.
            Image(painterResource(R.drawable.ic_launcher_background), contentDescription = null, modifier = Modifier.requiredSize(132.dp))
            Image(painterResource(R.drawable.ic_launcher_foreground), contentDescription = null, modifier = Modifier.requiredSize(132.dp))
        }
        Spacer(Modifier.height(14.dp))
        Text("Pith", style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.6).sp), color = c.ink)
        Text("Version $version", style = MaterialTheme.typography.bodyMedium, color = c.muted)
        Spacer(Modifier.height(12.dp))
        Text("A small, fast text editor for code and notes. Free and open source.",
            style = MaterialTheme.typography.bodyLarge, color = c.ink, textAlign = TextAlign.Center)
        Spacer(Modifier.height(10.dp))
        val links = TextLinkStyles(SpanStyle(color = c.accent, textDecoration = TextDecoration.Underline))
        Text(
            buildAnnotatedString {
                append("Inspired by ")
                withLink(LinkAnnotation.Url(FLO, links)) { append("Notepad2 by Florian Balmer") }
                append(". Not affiliated with or endorsed by its author.")
            },
            style = MaterialTheme.typography.bodyMedium, color = c.muted, textAlign = TextAlign.Center,
        )
    }
    Spacer(Modifier.height(20.dp))
    Hairline()
    SettingRow("Website", detail = "pith.codeuncode.com", onClick = { uri.openUri(SITE) }, modifier = Modifier.semantics { role = Role.Button }) { Chevron() }
    Hairline()
    SettingRow("Source code", detail = "github.com/codeuncodeco/pith", onClick = { uri.openUri(SOURCE) }, modifier = Modifier.semantics { role = Role.Button }) { Chevron() }
    SectionLabel("Licences")
    for ((i, entry) in LICENCES.withIndex()) {
        if (i > 0) Hairline()
        SettingRow(entry.second, onClick = { onLicence(entry.first) }, modifier = Modifier.semantics { role = Role.Button }) { Chevron() }
    }
}

@Composable
private fun Chevron() = Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = LocalPith.current.muted)

@Composable
private fun Licence(path: String, onBack: () -> Unit) {
    val c = LocalPith.current
    val context = LocalContext.current
    val text = remember(path) {
        runCatching { context.assets.open(path).bufferedReader().use { it.readText() } }.getOrElse { "This licence is missing from the app." }
    }
    Row(Modifier.padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back to About", tint = c.ink) }
    }
    Box(
        Modifier.padding(horizontal = 16.dp).fillMaxWidth().heightIn(max = 520.dp)
            .clip(RoundedCornerShape(12.dp)).background(c.raised)
            .verticalScroll(rememberScrollState()).padding(16.dp),
    ) {
        Text(text, fontFamily = Mono, fontSize = 12.sp, lineHeight = 18.sp, color = c.ink)
    }
}
