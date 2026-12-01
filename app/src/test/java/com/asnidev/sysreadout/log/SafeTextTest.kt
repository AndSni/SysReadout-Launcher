package com.asnidev.sysreadout.log

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SafeTextTest {

    @Test
    fun plainTextIsUnchanged() {
        assertEquals("Hello world", SafeText.line("Hello world"))
    }

    @Test
    fun emptyStaysEmpty() {
        assertEquals("", SafeText.line(""))
        assertEquals("", SafeText.line(" \n \t "))
    }

    @Test
    fun newlineBecomesASpace() {
        assertEquals("title bat 5%", SafeText.line("title\nbat 5%"))
    }

    @Test
    fun crlfBecomesOneSpace() {
        assertEquals("a b", SafeText.line("a\r\nb"))
    }

    @Test
    fun unicodeLineSeparatorsBecomeASpace() {
        assertEquals("a b c", SafeText.line("a b c"))
    }

    @Test
    fun tabsAndOtherControlCharsBecomeASpace() {
        assertEquals("a b c d", SafeText.line("a\tb\u0000c\u001bd"))
    }

    @Test
    fun bidiMarksAreRemoved() {
        assertEquals("exe.txt", SafeText.line("‮exe.txt‬"))
        assertEquals("ab", SafeText.line("a⁦⁩‎‏b"))
    }

    @Test
    fun runsOfSpacesCollapseAndEndsAreTrimmed() {
        assertEquals("a b", SafeText.line("  a    b  "))
    }

    @Test
    fun longTextIsCutWithAnEllipsis() {
        val out = SafeText.line("x".repeat(500))
        assertEquals(200, out.length)
        assertTrue(out.endsWith("…"))
        assertEquals("abcd…", SafeText.line("abcdefgh", 5))
    }

    @Test
    fun textAtTheLimitIsKept() {
        assertEquals("abcde", SafeText.line("abcde", 5))
    }

    @Test
    fun invisibleFormatCharactersAreRemoved() {
        // Zero-width space and joiner, word joiner, BOM, soft hyphen, Arabic letter mark, a tag character.
        assertEquals("google.com", SafeText.line("goo​g‍l⁠e﻿.c­o؜m󠁁"))
    }

    @Test
    fun combiningMarksAreLimited() {
        assertEquals("é̂x", SafeText.line("é̂̃̄̅x"))
        assertEquals("Zoé", SafeText.line("Zoé")) // a real accent stays
    }

    @Test
    fun aCutDoesNotSplitASurrogatePair() {
        val out = SafeText.line("abc😀def", 5)
        assertFalse(out.any { it.isSurrogate() })
        assertTrue(out.endsWith("…"))
    }
}
