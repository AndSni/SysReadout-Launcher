package com.asnidev.sysreadout.log

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BlankRowsTest {

    /** The same parsing as SettingsStore: a comma list, empty parts dropped. */
    private fun parse(saved: String) = saved.split(',').filter { it.isNotBlank() }

    @Test
    fun onlyBlankPlusNumberIsABlankId() {
        assertTrue(ProbeCatalog.isBlank("blank:1"))
        assertTrue(ProbeCatalog.isBlank("blank:120"))
        for (odd in listOf("blank", "blank:", "blank:x", "blank:-1", "blank:1 ", "blank:1234567", "xblank:1", "time", "")) {
            assertFalse(odd, ProbeCatalog.isBlank(odd))
        }
    }

    @Test
    fun infoKnowsBlankAndRealIdsOnly() {
        assertEquals("blank:7", ProbeCatalog.info("blank:7")?.id)
        assertNotNull(ProbeCatalog.info("time"))
        assertNull(ProbeCatalog.info("blank:x"))
        assertNull(ProbeCatalog.byId["blank:1"])
    }

    @Test
    fun savedListWithBlanksParsesInOrder() {
        val rows = parse("up,blank:1,cpu,blank:2,,blank:1")
        assertEquals(listOf("up", "blank:1", "cpu", "blank:2", "blank:1"), rows)
        assertEquals(rows.joinToString(","), parse(rows.joinToString(",")).joinToString(","))
    }

    @Test
    fun newIdsAreUnique() {
        var rows = listOf("up", "cpu")
        repeat(5) { rows = rows + ProbeCatalog.newBlankId(rows) }
        assertEquals(5, rows.count { ProbeCatalog.isBlank(it) })
        assertEquals(rows.size, rows.toSet().size)
    }

    @Test
    fun newIdFillsAGapAfterARemove() {
        assertEquals("blank:2", ProbeCatalog.newBlankId(listOf("blank:1", "blank:3")))
    }

    @Test
    fun removeAndMoveActOnOneBlankOfSeveral() {
        val rows = listOf("up", "blank:1", "blank:2", "cpu", "blank:3")
        assertEquals(listOf("up", "blank:1", "cpu", "blank:3"), toggle(rows, "blank:2"))
        assertEquals(listOf("up", "blank:2", "blank:1", "cpu", "blank:3"), move(rows, "blank:2", -1))
        assertEquals(listOf("up", "blank:1", "blank:2", "blank:3", "cpu"), move(rows, "blank:3", -1))
    }

    // Same list operations as LauncherViewModel.toggleRow and moveRow.
    private fun toggle(rows: List<String>, id: String) = if (id in rows) rows - id else rows + id

    private fun move(rows: List<String>, id: String, delta: Int): List<String> {
        val list = rows.toMutableList()
        val from = list.indexOf(id)
        if (from < 0) return rows
        val to = (from + delta).coerceIn(0, list.lastIndex)
        return list.apply { add(to, removeAt(from)) }
    }
}
