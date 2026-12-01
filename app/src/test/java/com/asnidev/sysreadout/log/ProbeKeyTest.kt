package com.asnidev.sysreadout.log

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProbeKeyTest {

    @Test
    fun everyCatalogKeyEndsWithASpace() {
        ProbeCatalog.all.forEach { assertTrue(it.id, ProbeReader.key(it.id).endsWith(" ")) }
    }

    @Test
    fun shortIdsPadToTheKeyWidth() {
        assertEquals(ProbeReader.KEY_WIDTH, ProbeReader.key("cpu").length)
    }

    @Test
    fun longIdsKeepOneSpace() {
        assertEquals("compass ", ProbeReader.key("compass"))
    }
}
