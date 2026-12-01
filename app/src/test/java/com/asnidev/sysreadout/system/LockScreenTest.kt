package com.asnidev.sysreadout.system

import com.asnidev.sysreadout.log.FeedItem
import com.asnidev.sysreadout.log.LogFrame
import com.asnidev.sysreadout.log.LogTable
import com.asnidev.sysreadout.log.ProbeCatalog
import com.asnidev.sysreadout.log.ProbeReader
import com.asnidev.sysreadout.log.StreamLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LockScreenTest {

    /** Same format as ProbeReader.sample: the id padded to the key column, then the value. */
    private fun row(id: String) = id.padEnd(ProbeReader.KEY_WIDTH) + "value"

    @Test
    fun everyPrivateIdIsARealProbe() {
        LockScreen.PRIVATE_ROWS.forEach { assertTrue(it, it in ProbeCatalog.byId) }
    }

    @Test
    fun privateRowsAreDroppedAndOthersKept() {
        val ids = ProbeCatalog.all.map { it.id }
        val frame = LogFrame(banner = listOf("banner"), pinned = ids.map(::row))
        assertEquals(ids.filter { it !in LockScreen.PRIVATE_ROWS }.map(::row), LockScreen.privateOnly(frame).pinned)
        assertEquals(listOf("banner"), LockScreen.privateOnly(frame).banner)
    }

    @Test
    fun tablesStreamAndFeedAreDropped() {
        val frame = LogFrame(
            tables = listOf(LogTable("apps", "", listOf("x"))),
            stream = listOf(StreamLine(0, "x")),
            feed = listOf(FeedItem("k", "x")),
        )
        val out = LockScreen.privateOnly(frame)
        assertTrue(out.tables.isEmpty() && out.stream.isEmpty() && out.feed.isEmpty())
    }
}
