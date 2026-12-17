package com.asnidev.sysreadout.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomePagesTest {

    private fun key(name: String) = AppKey("pkg.$name", "Main", 0)
    private val a = key("a")
    private val b = key("b")
    private val c = key("c")
    private val three = LauncherPrefs(pageCount = 3, pagesEnabled = true)

    private fun list(p: LauncherPrefs, page: Int) = HomePages.listOf(p, page)

    @Test
    fun pageOneIsThePinnedListAndOtherPagesAreSeparate() {
        val p = HomePages.pin(HomePages.pin(three, 0, a), 2, b)
        assertEquals(listOf(a), p.pinned)
        assertEquals(listOf(a), list(p, 0))
        assertEquals(emptyList<AppKey>(), list(p, 1))
        assertEquals(listOf(b), list(p, 2))
        assertEquals(4, p.extraPages.size)
    }

    @Test
    fun noDuplicateOnOnePageButOneAppOnTwoPages() {
        var p = HomePages.pin(HomePages.pin(three, 1, a), 1, a)
        assertEquals(listOf(a), list(p, 1))
        p = HomePages.pin(p, 0, a)
        assertEquals(listOf(0, 1), HomePages.pagesOf(p, a))
    }

    @Test
    fun unpinTakesTheAppFromOnePageOnly() {
        val p = HomePages.unpin(HomePages.pin(HomePages.pin(three, 0, a), 1, a), 0, a)
        assertEquals(listOf(1), HomePages.pagesOf(p, a))
    }

    @Test
    fun unpinEverywhereAlsoClearsPagesThatAreNotShown() {
        var p = three.copy(pageCount = 5)
        for (page in 0..4) p = HomePages.pin(p, page, a)
        p = HomePages.unpinEverywhere(p.copy(pageCount = 2), a)
        for (page in 0..4) assertEquals(emptyList<AppKey>(), list(p, page))
    }

    @Test
    fun moveStaysInsideThePageAndStopsAtBothEnds() {
        var p = three
        for (k in listOf(a, b, c)) p = HomePages.pin(p, 1, k)
        assertEquals(listOf(b, a, c), list(HomePages.move(p, 1, b, -1), 1))
        assertEquals(listOf(a, c, b), list(HomePages.move(p, 1, b, 1), 1))
        assertEquals(p, HomePages.move(p, 1, a, -1))
        assertEquals(p, HomePages.move(p, 1, c, 1))
        assertEquals(p, HomePages.move(p, 0, a, 1)) // not on that page
    }

    @Test
    fun moveToPageAddsAtTheEndAndRemovesFromTheSource() {
        val p = HomePages.moveToPage(HomePages.pin(HomePages.pin(three, 0, a), 1, b), 0, 1, a)
        assertEquals(emptyList<AppKey>(), list(p, 0))
        assertEquals(listOf(b, a), list(p, 1))
    }

    @Test
    fun moveToPageNeedsTheAppOnTheSourceAndAValidTarget() {
        val p = HomePages.pin(three, 0, a)
        assertEquals(p, HomePages.moveToPage(p, 1, 2, a))
        assertEquals(p, HomePages.moveToPage(p, 0, 5, a))
        assertEquals(p, HomePages.moveToPage(p, 0, 0, a))
    }

    @Test
    fun aPageOutsideTheLimitsIsEmptyAndChangesNothing() {
        val p = HomePages.pin(three, 0, a)
        for (page in listOf(-1, HomePages.MAX)) {
            assertEquals(emptyList<AppKey>(), list(p, page))
            assertEquals(p, HomePages.pin(p, page, b))
            assertEquals(p, HomePages.unpin(p, page, a))
        }
    }

    @Test
    fun hiddenPagesKeepTheirAppsButAreNotCounted() {
        val p = HomePages.pin(three, 2, a).copy(pageCount = 1)
        assertEquals(emptyList<Int>(), HomePages.pagesOf(p, a))
        assertEquals(listOf(a), list(p.copy(pageCount = 3), 2))
    }

    @Test
    fun pagesSwitchedOffShowOnePageAndKeepTheLists() {
        val off = HomePages.pin(three, 2, a).copy(pagesEnabled = false)
        assertEquals(1, HomePages.shownCount(off, safeMode = false))
        assertEquals(emptyList<Int>(), HomePages.pagesOf(off, a))
        assertEquals(listOf(a), list(off.copy(pagesEnabled = true), 2))
    }

    @Test
    fun shownCountIsLimitedAndSafeModeShowsOnePage() {
        assertEquals(3, HomePages.shownCount(three, safeMode = false))
        assertEquals(1, HomePages.shownCount(three, safeMode = true))
        assertEquals(5, HomePages.shownCount(LauncherPrefs(pageCount = 99, pagesEnabled = true), false))
        assertEquals(1, HomePages.shownCount(LauncherPrefs(pageCount = -3, pagesEnabled = true), false))
    }

    @Test
    fun swipeActionsOnlyWithOnePage() {
        assertTrue(HomePages.swipeActionsActive(1))
        assertFalse(HomePages.swipeActionsActive(2))
    }

    @Test
    fun loopStartsNearTheMiddleOnTheWantedPage() {
        for (n in 2..5) for (page in 0 until n) {
            val start = HomePages.pagerPage(page, n, loop = true)
            assertEquals(page, HomePages.pageIndex(start, n))
            assertTrue(start > Int.MAX_VALUE / 4 && start < Int.MAX_VALUE / 4 * 3)
        }
    }

    @Test
    fun withoutLoopThePagerPageIsThePage() {
        assertEquals(2, HomePages.pagerPage(2, 3, loop = false))
        assertEquals(1, HomePages.pagerPage(4, 2, loop = false)) // fewer pages than before
        assertEquals(1, HomePages.pageIndex(HomePages.pagerPage(4, 2, loop = true), 2))
    }

    @Test
    fun theFirstPageIsReachedByTheShortestWayInALoop() {
        for (n in 2..5) for (page in 0 until n) {
            val from = HomePages.pagerPage(page, n, loop = true)
            val to = HomePages.firstPagerPage(from, n, loop = true)
            assertEquals(0, HomePages.pageIndex(to, n))
            assertTrue(kotlin.math.abs(to - from) <= n / 2)
        }
        assertEquals(0, HomePages.firstPagerPage(2, 3, loop = false))
    }

    @Test
    fun theClockIsOnEveryPageOrOnTheChosenOne() {
        for (page in 0..2) assertTrue(HomePages.showsClock(page, 3, 0))
        assertEquals(listOf(false, true, false), (0..2).map { HomePages.showsClock(it, 3, 2) })
        // The chosen page is gone: every page shows it again.
        for (page in 0..1) assertTrue(HomePages.showsClock(page, 2, 3))
        assertTrue(HomePages.showsClock(0, 1, 2))
    }
}
