package com.asnidev.sysreadout.data

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test

class ThemeLimitsTest {

    private val base = Presets.default.theme

    private fun clock(spec: String) = Theme.fromJson(JSONObject("""{"clock":$spec}""")).clock

    @Test
    fun hugeSizeAndSpacingAreLimited() {
        val s = clock("""{"size":1e30,"spacing":9}""")
        assertEquals(Theme.MAX_SIZE, s.size, 0f)
        assertEquals(Theme.MAX_SPACING, s.spacing, 0f)
    }

    @Test
    fun doubleOverflowIsLimited() {
        assertEquals(Theme.MAX_SIZE, clock("""{"size":1e300}""").size, 0f)
    }

    @Test
    fun negativeValuesAreLimited() {
        val s = clock("""{"size":-5,"spacing":-3}""")
        assertEquals(Theme.MIN_SIZE, s.size, 0f)
        assertEquals(Theme.MIN_SPACING, s.spacing, 0f)
    }

    @Test
    fun nonFiniteValuesFallBack() {
        val s = clock("""{"size":"NaN","spacing":"Infinity"}""")
        assertEquals(base.clock.size, s.size, 0f)
        assertEquals(base.clock.spacing, s.spacing, 0f)
    }

    @Test
    fun valuesInRangeStay() {
        val s = clock("""{"size":24.5,"spacing":0.2}""")
        assertEquals(24.5f, s.size, 0f)
        assertEquals(0.2f, s.spacing, 0.0001f)
    }
}
