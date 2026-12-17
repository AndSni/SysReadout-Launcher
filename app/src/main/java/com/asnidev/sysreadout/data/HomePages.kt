package com.asnidev.sysreadout.data

import org.json.JSONArray

/**
 * The home pages. Pages are counted from 0: page 0 is [LauncherPrefs.pinned],
 * the others are in [LauncherPrefs.extraPages]. Lists of pages above the page
 * count are kept, so they come back when the count goes up again.
 */
object HomePages {
    const val MAX = 5

    fun shownCount(prefs: LauncherPrefs, safeMode: Boolean): Int =
        if (safeMode || !prefs.pagesEnabled) 1 else prefs.pageCount.coerceIn(1, MAX)

    /**
     * Whether [page] has the clock and date. A chosen page that is not shown (the page
     * count went down) puts them on every page, so they never just disappear.
     */
    fun showsClock(page: Int, shown: Int, clockPage: Int): Boolean =
        clockPage !in 1..shown || clockPage == page + 1

    /** With more than one page, a swipe left or right turns the page instead. */
    fun swipeActionsActive(pageCount: Int): Boolean = pageCount <= 1

    fun listOf(prefs: LauncherPrefs, page: Int): List<AppKey> =
        if (page == 0) prefs.pinned else prefs.extraPages.getOrNull(page - 1).orEmpty()

    private fun withList(prefs: LauncherPrefs, page: Int, list: List<AppKey>): LauncherPrefs = when (page) {
        0 -> prefs.copy(pinned = list)
        in 1 until MAX -> prefs.copy(extraPages = List(MAX - 1) { if (it == page - 1) list else listOf(prefs, it + 1) })
        else -> prefs
    }

    fun pin(prefs: LauncherPrefs, page: Int, key: AppKey): LauncherPrefs {
        val list = listOf(prefs, page)
        return if (key in list) prefs else withList(prefs, page, list + key)
    }

    fun unpin(prefs: LauncherPrefs, page: Int, key: AppKey): LauncherPrefs {
        val list = listOf(prefs, page)
        return if (key in list) withList(prefs, page, list - key) else prefs
    }

    fun unpinEverywhere(prefs: LauncherPrefs, key: AppKey): LauncherPrefs =
        (0 until MAX).fold(prefs) { p, page -> unpin(p, page, key) }

    /** Moves [key] up or down inside its page. */
    fun move(prefs: LauncherPrefs, page: Int, key: AppKey, delta: Int): LauncherPrefs {
        val list = listOf(prefs, page).toMutableList()
        val from = list.indexOf(key)
        // Not in the saved list (any more): nothing to move. Checked first, as an empty
        // list has no index range to clamp to.
        if (from < 0) return prefs
        val to = (from + delta).coerceIn(0, list.lastIndex)
        return if (from == to) prefs else withList(prefs, page, list.apply { add(to, removeAt(from)) })
    }

    fun moveToPage(prefs: LauncherPrefs, from: Int, to: Int, key: AppKey): LauncherPrefs =
        if (from == to || to !in 0 until MAX || key !in listOf(prefs, from)) prefs
        else pin(unpin(prefs, from, key), to, key)

    /** The shown pages that have [key]. */
    fun pagesOf(prefs: LauncherPrefs, key: AppKey): List<Int> =
        (0 until shownCount(prefs, safeMode = false)).filter { key in listOf(prefs, it) }

    // --- pager positions. A looping pager is a very long one that repeats the pages. ---

    /** The page shown at [pagerPage]. */
    fun pageIndex(pagerPage: Int, count: Int): Int = pagerPage.mod(count)

    /** Where a new pager starts to show [page]: for a loop, near the middle. */
    fun pagerPage(page: Int, count: Int, loop: Boolean): Int {
        val index = page.coerceIn(0, count - 1)
        return if (loop) Int.MAX_VALUE / 2 / count * count + index else index
    }

    /** The pager page closest to [current] that shows page 0. */
    fun firstPagerPage(current: Int, count: Int, loop: Boolean): Int {
        if (!loop) return 0
        val index = pageIndex(current, count)
        return if (index <= count / 2) current - index else current + (count - index)
    }

    // --- storage ---

    /** The pages after the first as JSON: always [MAX] - 1 arrays of encoded app keys. */
    fun encodeExtra(pages: List<List<AppKey>>): String =
        JSONArray(List(MAX - 1) { i -> JSONArray(pages.getOrNull(i).orEmpty().map { it.encode() }) }).toString()

    /** Broken text or entries are dropped; no apps at all gives an empty list, the default. */
    fun decodeExtra(text: String): List<List<AppKey>> {
        // A hand-made backup can nest deep enough to overflow the parser; runCatching takes that too.
        val root = runCatching { JSONArray(text) }.getOrNull() ?: return emptyList()
        val pages = List(MAX - 1) { i ->
            val a = root.optJSONArray(i) ?: return@List emptyList<AppKey>()
            (0 until a.length()).mapNotNull { (a.opt(it) as? String)?.let(AppKey::decode) }
        }
        return if (pages.all { it.isEmpty() }) emptyList() else pages
    }
}
