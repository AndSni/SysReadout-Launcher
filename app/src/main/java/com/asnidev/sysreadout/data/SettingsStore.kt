package com.asnidev.sysreadout.data

import android.content.Context
import android.util.Log
import androidx.datastore.core.DataMigration
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import org.json.JSONObject
import java.io.IOException

// A corrupt settings file is replaced by defaults: a launcher that can't read its
// settings must still start, or the phone has no home screen.
private val Context.dataStore by preferencesDataStore(
    name = "launcher",
    corruptionHandler = ReplaceFileCorruptionHandler {
        Log.w("SettingsStore", "settings file was corrupt; starting from defaults", it)
        emptyPreferences()
    },
)

/**
 * Settings that must stay on this phone, in their own file so Android's own
 * backup and device transfer leave it out too (see backup_rules.xml and
 * data_extraction_rules.xml). Hidden contacts moved here from "launcher" in 0.2.6.
 */
private val Context.localStore by preferencesDataStore(
    name = "local_only",
    corruptionHandler = ReplaceFileCorruptionHandler {
        Log.w("SettingsStore", "local settings file was corrupt; starting from defaults", it)
        emptyPreferences()
    },
    produceMigrations = { context -> listOf(HiddenContactsMove(context)) },
)

private val hiddenContactsKey = stringSetPreferencesKey(SettingsStore.HIDDEN_CONTACTS)

/** Moves hidden contacts out of the "launcher" file once, then removes them there. */
private class HiddenContactsMove(private val context: Context) : DataMigration<Preferences> {
    private suspend fun old(): Set<String>? =
        runCatching { context.dataStore.data.first().typed(hiddenContactsKey) }.getOrNull()

    override suspend fun shouldMigrate(currentData: Preferences): Boolean =
        runCatching { hiddenContactsKey in context.dataStore.data.first() }.getOrDefault(false)

    override suspend fun migrate(currentData: Preferences): Preferences {
        val old = old() ?: return currentData
        return currentData.toMutablePreferences().apply {
            this[hiddenContactsKey] = (typed(hiddenContactsKey) ?: emptySet()) + old
        }.toPreferences()
    }

    override suspend fun cleanUp() {
        context.dataStore.edit { it.remove(hiddenContactsKey) }
    }
}

/** The value at [key], or null when it's missing or of another type (a hand-made or damaged backup). */
private inline fun <reified T> Preferences.typed(key: Preferences.Key<T>): T? = asMap()[key] as? T

class SettingsStore(private val context: Context) {

    private val data: Flow<Preferences> = context.dataStore.data.catch { e ->
        if (e !is IOException) throw e
        Log.w("SettingsStore", "couldn't read settings", e)
        emit(emptyPreferences())
    }

    private val localData: Flow<Preferences> = context.localStore.data.catch { e ->
        if (e !is IOException) throw e
        Log.w("SettingsStore", "couldn't read local settings", e)
        emit(emptyPreferences())
    }

    private object K {
        /** Every key by name, with its type as a backup file names it (see Backup.typeOf). */
        val types = HashMap<String, String>()

        val pinned = str("pinned")
        val pagesExtra = str("pages_extra")
        val pagesEnabled = bool("pages_enabled")
        val pageCount = int("page_count")
        val loopPages = bool("loop_pages")
        val pageIndicator = bool("page_indicator")
        val clockPage = int("clock_page")
        val customWallpaper = bool("custom_wallpaper")
        val mainBackground = str("main_background")
        val pageBackgrounds = str("page_backgrounds")
        val backgroundEffect = str("background_effect")
        val hidden = strs("hidden")
        val renames = strs("renames")
        val showClock = bool("show_clock")
        val showDate = bool("show_date")
        val showHint = bool("show_hint")
        val showLog = bool("show_log")
        val entryStyle = str("entry_style")
        val hAlign = str("h_align")
        val vAlign = str("v_align")
        val swipeLeft = str("swipe_left")
        val swipeRight = str("swipe_right")
        val doubleTapLock = bool("double_tap_lock")
        val autoKeyboard = bool("auto_keyboard")
        val autoLaunch = bool("auto_launch")
        val searchContacts = bool("search_contacts")
        val contactAction = str("contact_action")
        val webSearch = bool("web_search")
        val appShortcuts = bool("app_shortcuts")
        val sortByHistory = bool("sort_by_history")
        val history = str("launch_history")
        val logRows = str("log_rows")
        val logInterval = int("log_interval")
        val showStream = bool("show_stream")
        val streamTimestamps = bool("stream_timestamps")
        val theme = str("theme")
        val presets = str("presets")
        val monitor = str("monitor")
        val showBanner = bool("show_banner")
        val banner = str("banner")
        val bannerAlign = str("banner_align")
        val lockMode = str(LOCK_MODE)
        val snapshotPrivate = bool(SNAPSHOT_PRIVATE)
        val oled = bool("oled")
        val hideStatusBar = bool("hide_status_bar")
        val topGap = int("top_gap")
        val logLayout = str("log_layout")
        val feedTop = bool("feed_newest_at_top")

        private fun bool(name: String) = booleanPreferencesKey(name).also { types[name] = "bool" }
        private fun int(name: String) = intPreferencesKey(name).also { types[name] = "int" }
        private fun str(name: String) = stringPreferencesKey(name).also { types[name] = "string" }
        private fun strs(name: String) = stringSetPreferencesKey(name).also { types[name] = "strings" }
    }

    val prefs: Flow<LauncherPrefs> =
        combine(data, localData) { p, local -> read(p, local.typed(hiddenContactsKey) ?: emptySet()) }

    val theme: Flow<Theme> = data.map(::readTheme)

    val presets: Flow<List<Preset>> = data.map { presetsFromJson(it.typed(K.presets)) }

    val history: Flow<Map<String, Usage>> = data.map { LaunchHistory.fromJson(it.typed(K.history)) }

    suspend fun updateHistory(transform: (Map<String, Usage>) -> Map<String, Usage>) {
        context.dataStore.edit { p ->
            val next = transform(LaunchHistory.fromJson(p.typed(K.history)))
            if (next.isEmpty()) p.remove(K.history) else p[K.history] = LaunchHistory.toJson(next)
        }
    }

    val monitor: Flow<MonitorPrefs> = data.map { MonitorPrefs.fromJson(it.typed(K.monitor)) }

    suspend fun update(transform: (LauncherPrefs) -> LauncherPrefs) {
        // Always the local file first, then "launcher" (nothing edits them the other way round).
        context.localStore.edit { local ->
            context.dataStore.edit { p ->
                val next = transform(read(p, local.typed(hiddenContactsKey) ?: emptySet()))
                write(p, next)
                if (next.hiddenContacts.isEmpty()) local.remove(hiddenContactsKey) else local[hiddenContactsKey] = next.hiddenContacts
            }
        }
    }

    suspend fun updateTheme(transform: (Theme) -> Theme) {
        context.dataStore.edit { p -> p[K.theme] = transform(readTheme(p)).toJson().toString() }
    }

    suspend fun updatePresets(transform: (List<Preset>) -> List<Preset>) {
        context.dataStore.edit { p -> p[K.presets] = transform(presetsFromJson(p.typed(K.presets))).toJson() }
    }

    suspend fun updateMonitor(transform: (MonitorPrefs) -> MonitorPrefs) {
        context.dataStore.edit { p -> p[K.monitor] = transform(MonitorPrefs.fromJson(p.typed(K.monitor))).toJson() }
    }

    /** Every saved setting by key, for a backup. */
    suspend fun snapshot(): Map<String, Any> =
        context.dataStore.data.first().asMap().mapKeys { it.key.name } - NOT_BACKED_UP

    /**
     * Replaces every setting with [values] from a backup: anything the backup
     * doesn't have goes back to its default. Keys this version doesn't know
     * (from a newer backup) are written as they are and simply not read; a known
     * key with a value of another type is skipped (see Backup.restorable).
     * Settings that never go into backups, and the lock-screen settings
     * ([KEPT_ON_RESTORE]), are kept as they are on this phone.
     * Returns how many known keys were skipped for a wrong type.
     */
    suspend fun restore(values: Map<String, Any>): Int {
        val local = NOT_BACKED_UP + KEPT_ON_RESTORE
        val skipped = Backup.skipped(values, knownTypes, local)
        val usable = Backup.restorable(values, knownTypes, local)
        context.dataStore.edit { p ->
            val kept = p.asMap().filterKeys { it.name in local }
            p.clear()
            @Suppress("UNCHECKED_CAST")
            kept.forEach { (k, v) -> p[k as Preferences.Key<Any>] = v }
            usable.forEach { (name, v) ->
                @Suppress("UNCHECKED_CAST")
                when (v) {
                    is Boolean -> p[booleanPreferencesKey(name)] = v
                    is Int -> p[intPreferencesKey(name)] = v
                    is Long -> p[longPreferencesKey(name)] = v
                    is Float -> p[floatPreferencesKey(name)] = v
                    is String -> p[stringPreferencesKey(name)] = v
                    is Set<*> -> p[stringSetPreferencesKey(name)] = v as Set<String>
                }
            }
        }
        return skipped
    }

    private fun readTheme(p: Preferences): Theme =
        p.typed(K.theme)?.let { runCatching { Theme.fromJson(JSONObject(it)) }.getOrNull() } ?: Presets.default.theme

    private fun read(p: Preferences, hiddenContacts: Set<String>): LauncherPrefs {
        val d = LauncherPrefs()
        val prefs = LauncherPrefs(
            pinned = p.typed(K.pinned)?.lines()?.mapNotNull(AppKey::decode) ?: d.pinned,
            hidden = p.typed(K.hidden)?.mapNotNull(AppKey::decode)?.toSet() ?: d.hidden,
            renames = p.typed(K.renames)?.mapNotNull { line ->
                val tab = line.indexOf('\t')
                if (tab < 0) null else AppKey.decode(line.substring(0, tab))?.let { it to line.substring(tab + 1) }
            }?.toMap() ?: d.renames,
            showClock = p.typed(K.showClock) ?: d.showClock,
            showDate = p.typed(K.showDate) ?: d.showDate,
            showHint = p.typed(K.showHint) ?: d.showHint,
            showLog = p.typed(K.showLog) ?: d.showLog,
            entryStyle = enumOr(p.typed(K.entryStyle), d.entryStyle),
            hAlign = enumOr(p.typed(K.hAlign), d.hAlign),
            vAlign = enumOr(p.typed(K.vAlign), d.vAlign),
            swipeLeft = Gesture.decode(p.typed(K.swipeLeft)),
            swipeRight = Gesture.decode(p.typed(K.swipeRight)),
            doubleTapLock = p.typed(K.doubleTapLock) ?: d.doubleTapLock,
            autoKeyboard = p.typed(K.autoKeyboard) ?: d.autoKeyboard,
            autoLaunch = p.typed(K.autoLaunch) ?: d.autoLaunch,
            searchContacts = p.typed(K.searchContacts) ?: d.searchContacts,
            contactAction = enumOr(p.typed(K.contactAction), d.contactAction),
            hiddenContacts = hiddenContacts,
            webSearch = p.typed(K.webSearch) ?: d.webSearch,
            appShortcuts = p.typed(K.appShortcuts) ?: d.appShortcuts,
            sortByHistory = p.typed(K.sortByHistory) ?: d.sortByHistory,
            logRows = p.typed(K.logRows)?.split(',')?.filter { it.isNotBlank() } ?: d.logRows,
            logIntervalSec = (p.typed(K.logInterval) ?: d.logIntervalSec).coerceIn(LauncherPrefs.INTERVALS.first(), LauncherPrefs.INTERVALS.last()),
            showStream = p.typed(K.showStream) ?: d.showStream,
            streamTimestamps = p.typed(K.streamTimestamps) ?: d.streamTimestamps,
            showBanner = p.typed(K.showBanner) ?: d.showBanner,
            banner = LauncherPrefs.bannerFrom(p.typed(K.banner)),
            bannerAlign = enumOr(p.typed(K.bannerAlign), d.bannerAlign),
            lockMode = enumOr(p.typed(K.lockMode), d.lockMode),
            snapshotPrivate = p.typed(K.snapshotPrivate) ?: d.snapshotPrivate,
            oled = p.typed(K.oled) ?: d.oled,
            hideStatusBar = p.typed(K.hideStatusBar) ?: d.hideStatusBar,
            topGapDp = (p.typed(K.topGap) ?: d.topGapDp).coerceIn(0, LauncherPrefs.MAX_TOP_GAP),
            logLayout = enumOr(p.typed(K.logLayout), d.logLayout),
            feedNewestAtTop = p.typed(K.feedTop) ?: d.feedNewestAtTop,
        )
        return readPages(p, prefs)
    }

    private fun write(p: MutablePreferences, v: LauncherPrefs) {
        p[K.pinned] = v.pinned.joinToString("\n") { it.encode() }
        p[K.hidden] = v.hidden.map { it.encode() }.toSet()
        p[K.renames] = v.renames.map { (k, label) -> "${k.encode()}\t$label" }.toSet()
        p[K.showClock] = v.showClock
        p[K.showDate] = v.showDate
        p[K.showHint] = v.showHint
        p[K.showLog] = v.showLog
        p[K.entryStyle] = v.entryStyle.name
        p[K.hAlign] = v.hAlign.name
        p[K.vAlign] = v.vAlign.name
        v.swipeLeft.encode()?.let { p[K.swipeLeft] = it } ?: p.remove(K.swipeLeft)
        v.swipeRight.encode()?.let { p[K.swipeRight] = it } ?: p.remove(K.swipeRight)
        p[K.doubleTapLock] = v.doubleTapLock
        p[K.autoKeyboard] = v.autoKeyboard
        p[K.autoLaunch] = v.autoLaunch
        p[K.searchContacts] = v.searchContacts
        p[K.contactAction] = v.contactAction.name
        p[K.webSearch] = v.webSearch
        p[K.appShortcuts] = v.appShortcuts
        p[K.sortByHistory] = v.sortByHistory
        p[K.logRows] = v.logRows.joinToString(",")
        p[K.logInterval] = v.logIntervalSec
        p[K.showStream] = v.showStream
        p[K.streamTimestamps] = v.streamTimestamps
        p[K.showBanner] = v.showBanner
        p[K.banner] = v.banner
        p[K.bannerAlign] = v.bannerAlign.name
        p[K.lockMode] = v.lockMode.name
        p[K.snapshotPrivate] = v.snapshotPrivate
        p[K.oled] = v.oled
        p[K.hideStatusBar] = v.hideStatusBar
        p[K.topGap] = v.topGapDp.coerceIn(0, LauncherPrefs.MAX_TOP_GAP)
        p[K.logLayout] = v.logLayout.name
        p[K.feedTop] = v.feedNewestAtTop
        writePages(p, v)
    }

    private inline fun <reified E : Enum<E>> enumOr(name: String?, default: E): E =
        name?.let { runCatching { enumValueOf<E>(it) }.getOrNull() } ?: default

    companion object {
        const val HIDDEN_CONTACTS = "hidden_contacts"
        const val LOCK_MODE = "lock_mode"
        const val SNAPSHOT_PRIVATE = "snapshot_private"

        /**
         * Stay on this phone: contact ids are personal and mean nothing on another phone.
         * They live in the "local_only" file; the name is still refused from a backup.
         */
        val NOT_BACKED_UP = setOf(HIDDEN_CONTACTS)

        /**
         * May be in a backup file, but a restore never changes them: a shared file must not
         * switch off the private lock-screen snapshot. This phone's value stays (or stays unset).
         */
        val KEPT_ON_RESTORE = setOf(SNAPSHOT_PRIVATE, LOCK_MODE)

        /** [base] with the home page settings from [p]; separate so unit tests can run it. */
        internal fun readPages(p: Preferences, base: LauncherPrefs): LauncherPrefs {
            val count = (p.typed(K.pageCount) ?: base.pageCount).coerceIn(1, HomePages.MAX)
            return base.copy(
                extraPages = p.typed(K.pagesExtra)?.let(HomePages::decodeExtra) ?: base.extraPages,
                // 0.3.2 had no switch: more than one page means pages were in use.
                pagesEnabled = p.typed(K.pagesEnabled) ?: (count > 1),
                pageCount = count,
                loopPages = p.typed(K.loopPages) ?: base.loopPages,
                pageIndicator = p.typed(K.pageIndicator) ?: base.pageIndicator,
                clockPage = (p.typed(K.clockPage) ?: base.clockPage).coerceIn(0, HomePages.MAX),
                customWallpaper = p.typed(K.customWallpaper) ?: base.customWallpaper,
                mainBackground = p.typed(K.mainBackground)?.let(PageBackground::decodeOne) ?: base.mainBackground,
                pageBackgrounds = p.typed(K.pageBackgrounds)?.let(PageBackground::decode) ?: base.pageBackgrounds,
                backgroundEffect = BackgroundEffect.entries.firstOrNull { it.name == p.typed(K.backgroundEffect) }
                    ?: base.backgroundEffect,
            )
        }

        internal fun writePages(p: MutablePreferences, v: LauncherPrefs) {
            p[K.pagesExtra] = HomePages.encodeExtra(v.extraPages)
            p[K.pagesEnabled] = v.pagesEnabled
            p[K.pageCount] = v.pageCount.coerceIn(1, HomePages.MAX)
            p[K.loopPages] = v.loopPages
            p[K.pageIndicator] = v.pageIndicator
            p[K.clockPage] = v.clockPage.coerceIn(0, HomePages.MAX)
            p[K.customWallpaper] = v.customWallpaper
            p[K.mainBackground] = PageBackground.encodeOne(v.mainBackground)
            p[K.pageBackgrounds] = PageBackground.encode(v.pageBackgrounds)
            p[K.backgroundEffect] = v.backgroundEffect.name
        }

        /** Every key this version reads, by name, with its type name (see Backup.typeOf). */
        val knownTypes: Map<String, String> get() = K.types
    }
}
