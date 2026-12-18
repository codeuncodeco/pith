package com.codeuncode.pith.doc

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RecentListTest {
    private fun file(i: Int, time: Long = i.toLong()) = RecentFile("content://p/doc/$i", "f$i.txt", if (i % 2 == 0) "Download" else null, time)

    @Test fun newestFirstAndTrimmedToTwenty() {
        var list = emptyList<RecentFile>()
        val dropped = mutableListOf<RecentFile>()
        for (i in 1..25) {
            val (l, d) = RecentList.add(list, file(i))
            list = l; dropped += d
        }
        assertEquals(20, list.size)
        assertEquals("content://p/doc/25", list.first().uri)
        assertEquals("content://p/doc/6", list.last().uri)
        assertEquals((1..5).map { "content://p/doc/$it" }, dropped.map { it.uri })
    }

    @Test fun reopeningMovesToTopWithoutDropping() {
        var list = (1..20).map { file(it) }.reversed()
        val (l, d) = RecentList.add(list, file(3, time = 99))
        list = l
        assertTrue(d.isEmpty())
        assertEquals(20, list.size)
        assertEquals(file(3, 99), list.first())
        assertEquals(1, list.count { it.uri == "content://p/doc/3" })
    }

    @Test fun removing() {
        val list = listOf(file(1), file(2))
        assertEquals(listOf(file(2)), RecentList.remove(list, "content://p/doc/1"))
    }

    @Test fun encodingRoundTripsAwkwardNames() {
        val list = listOf(
            RecentFile("content://x/document/primary%3Aa%09b", "tab\there\nnewline 100%.txt", "Fold/er", 1_700_000_000_000),
            RecentFile("content://y/2", "日本語.md", null, 5),
        )
        assertEquals(list, RecentList.decode(RecentList.encode(list)))
        assertEquals(emptyList<RecentFile>(), RecentList.decode(null))
        assertEquals(emptyList<RecentFile>(), RecentList.decode(""))
    }

    @Test fun relativeTimes() {
        val now = 10L * 86_400_000
        assertEquals("Just now", RecentList.relativeTime(now - 5_000, now))
        assertEquals("5 min ago", RecentList.relativeTime(now - 5 * 60_000, now))
        assertEquals("3 h ago", RecentList.relativeTime(now - 3 * 3_600_000, now))
        assertEquals("Yesterday", RecentList.relativeTime(now - 30 * 3_600_000, now))
        assertEquals("4 days ago", RecentList.relativeTime(now - 4 * 86_400_000, now))
        assertNull(RecentList.relativeTime(now - 9 * 86_400_000L, now))
    }
}
