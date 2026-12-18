package com.codeuncode.pith.doc

import java.net.URLDecoder
import java.net.URLEncoder

/** A file opened lately. [detail] is its folder, or the app it came from, when known. */
data class RecentFile(val uri: String, val name: String, val detail: String?, val time: Long)

/** The recent files list: newest first, each file once, at most [MAX]. Plain Kotlin, tested on the JVM. */
object RecentList {
    const val MAX = 20

    /** The list with [file] at the top, and the entries pushed off the end (whose permissions can go). */
    fun add(list: List<RecentFile>, file: RecentFile, max: Int = MAX): Pair<List<RecentFile>, List<RecentFile>> {
        val all = listOf(file) + list.filter { it.uri != file.uri }
        return all.take(max) to all.drop(max)
    }

    fun remove(list: List<RecentFile>, uri: String): List<RecentFile> = list.filter { it.uri != uri }

    /** One line per file, fields separated by tabs and URL-encoded. */
    fun encode(list: List<RecentFile>): String = list.joinToString("\n") { f ->
        listOf(f.uri, f.name, f.detail ?: "", f.time.toString()).joinToString("\t") { URLEncoder.encode(it, "UTF-8") }
    }

    fun decode(s: String?): List<RecentFile> {
        if (s.isNullOrEmpty()) return emptyList()
        return s.split('\n').mapNotNull { line ->
            val fields = line.split('\t').map { URLDecoder.decode(it, "UTF-8") }
            if (fields.size != 4 || fields[0].isEmpty()) return@mapNotNull null
            RecentFile(fields[0], fields[1], fields[2].ifEmpty { null }, fields[3].toLongOrNull() ?: 0)
        }
    }

    /** "Just now", "5 min ago", "3 h ago", "Yesterday", "4 days ago", or null to show a date. */
    fun relativeTime(time: Long, now: Long): String? {
        val seconds = (now - time) / 1000
        return when {
            seconds < 60 -> "Just now"
            seconds < 3600 -> "${seconds / 60} min ago"
            seconds < 86_400 -> "${seconds / 3600} h ago"
            seconds < 2 * 86_400 -> "Yesterday"
            seconds < 7 * 86_400 -> "${seconds / 86_400} days ago"
            else -> null
        }
    }
}
