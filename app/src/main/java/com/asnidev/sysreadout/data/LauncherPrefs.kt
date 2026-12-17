package com.asnidev.sysreadout.data

import com.asnidev.sysreadout.log.ProbeCatalog

/**
 * One launchable activity in one user profile. The profile is stored as its
 * serial number because UserHandle itself isn't stable across reboots.
 */
data class AppKey(val pkg: String, val cls: String, val user: Long) {
    fun encode(): String = "$pkg/$cls#$user"

    companion object {
        fun decode(s: String): AppKey? {
            val slash = s.indexOf('/')
            val hash = s.lastIndexOf('#')
            if (slash <= 0 || hash <= slash) return null
            val user = s.substring(hash + 1).toLongOrNull() ?: return null
            return AppKey(s.substring(0, slash), s.substring(slash + 1, hash), user)
        }
    }
}

enum class EntryStyle { FROSTED, HIGHLIGHT, INVERTED, BARE }
enum class HAlign { START, CENTER, END }
enum class VAlign { TOP, CENTER, BOTTOM }

/**
 * CLASSIC: rows, tables and stream in fixed places. FEED: one list without
 * headers, new rows push older ones off the screen, rows on screen update in place.
 */
enum class LogLayout { CLASSIC, FEED }

/** What SysReadout does with the lock-screen wallpaper. OFF leaves it alone. */
enum class LockMode { OFF, IMAGE, SNAPSHOT }

/** What tapping a contact in the drawer does. Without a phone number, CALL and TEXT open the contact. */
enum class ContactAction { OPEN, CALL, TEXT }

data class LauncherPrefs(
    /** Home page 1. */
    val pinned: List<AppKey> = emptyList(),
    /** Home pages 2 to 5 (see HomePages). */
    val extraPages: List<List<AppKey>> = emptyList(),
    /** Off shows one page; the count, lists and page settings stay. */
    val pagesEnabled: Boolean = false,
    val pageCount: Int = 1,
    val loopPages: Boolean = false,
    val pageIndicator: Boolean = true,
    /** Off shows the theme's background on every page; the wallpapers stay saved. */
    val customWallpaper: Boolean = false,
    /** The wallpaper of every page that has none of its own. */
    val mainBackground: PageBackground = PageBackground.FromTheme,
    /** By page from 0; empty means every page shows the main wallpaper. */
    val pageBackgrounds: List<PageBackground> = emptyList(),
    val backgroundEffect: BackgroundEffect = BackgroundEffect.FADE,
    /** The home page with the clock and date, from 1; 0 puts them on every page. */
    val clockPage: Int = 0,
    val hidden: Set<AppKey> = emptySet(),
    val renames: Map<AppKey, String> = emptyMap(),
    val showClock: Boolean = true,
    val showDate: Boolean = true,
    val showHint: Boolean = true,
    val showLog: Boolean = true,
    val entryStyle: EntryStyle = EntryStyle.FROSTED,
    val hAlign: HAlign = HAlign.START,
    val vAlign: VAlign = VAlign.CENTER,
    val swipeLeft: Gesture = Gesture.NONE,
    val swipeRight: Gesture = Gesture.NONE,
    val doubleTapLock: Boolean = false,
    val autoKeyboard: Boolean = true,
    val autoLaunch: Boolean = true,
    /** Drawer search also lists contacts (needs the contacts permission; off until switched on). */
    val searchContacts: Boolean = false,
    val contactAction: ContactAction = ContactAction.OPEN,
    /**
     * Contacts left out of drawer search, by Android's lookup key: an opaque id,
     * no name or number. Not in backups, neither ours nor Android's (the keys mean
     * nothing on another phone): SettingsStore keeps them in a file of their own.
     */
    val hiddenContacts: Set<String> = emptySet(),
    /** A search with no app or contact match offers to search Google for it (off until switched on). */
    val webSearch: Boolean = false,
    /** Drawer search also lists apps' own shortcuts ("new incognito tab"), not only pinned ones. */
    val appShortcuts: Boolean = false,
    /** Among equally good matches, the apps and shortcuts opened most (and lately) come first. */
    val sortByHistory: Boolean = true,
    /** Pinned log rows, in display order (ids from ProbeCatalog). */
    val logRows: List<String> = ProbeCatalog.defaultIds,
    val logIntervalSec: Int = 2,
    val showStream: Boolean = true,
    val streamTimestamps: Boolean = false,
    /** Header text above the log; {variables} are filled in live (see BannerText). */
    val showBanner: Boolean = true,
    val banner: String = DEFAULT_BANNER,
    val bannerAlign: HAlign = HAlign.CENTER,
    val lockMode: LockMode = LockMode.OFF,
    /** The lock-screen snapshot leaves out location, network names, notifications, tables and stream. */
    val snapshotPrivate: Boolean = true,
    /** Pure black background over any theme, so an OLED screen leaves those pixels off. */
    val oled: Boolean = false,
    /** Hides the status bar; a swipe down from the top still shows it for a moment. */
    val hideStatusBar: Boolean = false,
    /** Extra space (dp) between the top edge or camera and the home screen, log and drawer. */
    val topGapDp: Int = 0,
    val logLayout: LogLayout = LogLayout.CLASSIC,
    /** Feed layout: new rows enter at the top (true) or at the bottom. */
    val feedNewestAtTop: Boolean = true,
) {
    companion object {
        val INTERVALS = listOf(1, 2, 5, 10)
        const val MAX_TOP_GAP = 160
        const val TOP_GAP_STEP = 4
        const val DEFAULT_BANNER =
            "SYSREADOUT INDUSTRIES OPERATING SYSTEM\nCOPYRIGHT 2026-{year} SYSREADOUT INC.\n- {device} -"

        /** The default text before 0.2.2. A banner still set to it was never edited, so it follows the new default. */
        internal const val PREVIOUS_DEFAULT_BANNER =
            "SYSREADOUT INDUSTRIES UNIFIED OPERATING SYSTEM\nCOPYRIGHT 2026-{year} SYSREADOUT INC.\n- {device} -"

        /** The banner to show for a saved value: the user's own text, or the current default. */
        fun bannerFrom(saved: String?): String =
            if (saved == null || saved == PREVIOUS_DEFAULT_BANNER) DEFAULT_BANNER else saved
    }
}
