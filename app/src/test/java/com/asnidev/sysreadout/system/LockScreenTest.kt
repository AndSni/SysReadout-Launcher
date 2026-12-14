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

    /**
     * Rows checked and kept off a private snapshot. A new probe must go here or
     * into LockScreen.SAFE_ROWS, or [everyProbeIsClassified] fails.
     */
    private val REVIEWED_PRIVATE = setOf(
        "gps", "gnss", "sun", "env", "tower", "cell", "rf", "link", "ssid", "aps", "wifi", "ip", "net", "data", "bt", // place, network
        "media", "audio", "ntf", "apps", "alarm", "today", "month", "steps", // habits
        "mode", "debug", "radio", "os", "kern", "props", // device state an attacker could use
        "dev", "boot", "up", "soc", "gpu", "chg", // identity, device age, exploit targets
    )

    /** Same format as ProbeReader.sample: the id padded to the key column, then the value. */
    private fun row(id: String) = id.padEnd(ProbeReader.KEY_WIDTH) + " value"

    @Test
    fun everySafeIdIsARealProbe() {
        LockScreen.SAFE_ROWS.forEach { assertTrue(it, it in ProbeCatalog.byId) }
    }

    @Test
    fun everyReviewedPrivateIdIsARealProbe() {
        REVIEWED_PRIVATE.forEach { assertTrue(it, it in ProbeCatalog.byId) }
    }

    @Test
    fun everyProbeIsClassified() {
        ProbeCatalog.all.forEach {
            val safe = it.id in LockScreen.SAFE_ROWS
            val hidden = it.id in REVIEWED_PRIVATE
            assertTrue("${it.id}: add it to SAFE_ROWS or REVIEWED_PRIVATE, not both", safe != hidden)
        }
    }

    @Test
    fun onlySafeRowsAreKeptInOrder() {
        val ids = ProbeCatalog.all.map { it.id }
        val frame = LogFrame(banner = listOf("banner"), pinned = ids.map(::row))
        val out = LockScreen.privateOnly(frame)
        assertEquals(ids.filter { it in LockScreen.SAFE_ROWS }.map(::row), out.pinned)
        assertEquals(listOf("banner"), out.banner)
    }

    @Test
    fun unknownRowsAreDropped() {
        val frame = LogFrame(pinned = listOf(row("future"), row("time"), "nospace"))
        assertEquals(listOf(row("time")), LockScreen.privateOnly(frame).pinned)
    }

    @Test
    fun blankRowsAreKeptInPlace() {
        val blank = ProbeCatalog.BLANK_LINE
        val frame = LogFrame(pinned = listOf(row("time"), blank, row("gps"), blank, row("mem")))
        assertEquals(listOf(row("time"), blank, blank, row("mem")), LockScreen.privateOnly(frame).pinned)
    }

    @Test
    fun blankIdsAreNotCatalogIds() {
        assertTrue(ProbeCatalog.all.none { ProbeCatalog.isBlank(it.id) })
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
