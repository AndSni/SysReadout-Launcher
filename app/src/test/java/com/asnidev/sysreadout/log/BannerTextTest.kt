package com.asnidev.sysreadout.log

import org.junit.Assert.assertEquals
import org.junit.Test

class BannerTextTest {

    private val values = mapOf("device" to "Asni's Pixel", "build" to "AP4A.1", "year" to "2026", "battery" to "80%")
    private fun fill(template: String, safeOnly: Boolean) = BannerText.fill(template, safeOnly) { values[it] }

    @Test
    fun everyVariableIsFilledNormally() {
        assertEquals(listOf("- Asni's Pixel -", "AP4A.1 2026"), fill("- {device} -\n{build} {year}", safeOnly = false))
    }

    @Test
    fun privateBannerLeavesOutIdentifyingVariables() {
        assertEquals(listOf("-  -", " 2026 80%"), fill("- {device} -\n{build} {year} {battery}", safeOnly = true))
    }

    @Test
    fun privateBannerWithOnlyIdentifyingVariablesIsEmpty() {
        assertEquals(emptyList<String>(), fill("{device}\n{build}", safeOnly = true))
    }

    @Test
    fun unknownNamesStayAsTyped() {
        assertEquals(listOf("{nope}"), fill("{nope}", safeOnly = false))
    }
}
