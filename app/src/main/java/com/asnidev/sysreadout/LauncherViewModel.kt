package com.asnidev.sysreadout

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import androidx.core.content.ContextCompat
import android.net.Uri
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.asnidev.sysreadout.apps.AppEntry
import com.asnidev.sysreadout.apps.AppRepository
import com.asnidev.sysreadout.apps.ContactEntry
import com.asnidev.sysreadout.apps.ContactRepository
import com.asnidev.sysreadout.apps.ShortcutEntry
import com.asnidev.sysreadout.apps.ShortcutRepository
import com.asnidev.sysreadout.data.AppKey
import com.asnidev.sysreadout.data.Backup
import com.asnidev.sysreadout.data.ContactAction
import com.asnidev.sysreadout.data.EntryStyle
import com.asnidev.sysreadout.data.Gesture
import com.asnidev.sysreadout.data.GestureKind
import com.asnidev.sysreadout.data.HAlign
import com.asnidev.sysreadout.data.HomePages
import com.asnidev.sysreadout.data.VAlign
import com.asnidev.sysreadout.data.LauncherPrefs
import com.asnidev.sysreadout.data.LaunchHistory
import com.asnidev.sysreadout.data.Usage
import com.asnidev.sysreadout.data.LockMode
import com.asnidev.sysreadout.data.LogLayout
import com.asnidev.sysreadout.data.MonitorPrefs
import com.asnidev.sysreadout.data.PageBackground
import com.asnidev.sysreadout.data.Preset
import com.asnidev.sysreadout.data.Presets
import com.asnidev.sysreadout.data.SettingsStore
import com.asnidev.sysreadout.data.ShellBackend
import com.asnidev.sysreadout.data.StyleElement
import com.asnidev.sysreadout.data.Theme
import com.asnidev.sysreadout.log.LogEngine
import com.asnidev.sysreadout.log.ProbeCatalog
import com.asnidev.sysreadout.monitor.DnsLog
import com.asnidev.sysreadout.monitor.DnsVpnService
import com.asnidev.sysreadout.monitor.NotifLog
import com.asnidev.sysreadout.monitor.SetupItem
import com.asnidev.sysreadout.monitor.RootBridge
import com.asnidev.sysreadout.monitor.RootConsent
import com.asnidev.sysreadout.monitor.ShellConsent
import com.asnidev.sysreadout.monitor.ShellSwitch
import com.asnidev.sysreadout.monitor.ShizukuBridge
import com.asnidev.sysreadout.monitor.ShellSetup
import com.asnidev.sysreadout.system.BackgroundImages
import com.asnidev.sysreadout.system.CrashGuard
import com.asnidev.sysreadout.system.Torch
import com.asnidev.sysreadout.system.SystemActions
import com.asnidev.sysreadout.system.LockScreen
import com.asnidev.sysreadout.system.LockService
import com.asnidev.sysreadout.ui.Fonts
import com.asnidev.sysreadout.ui.settings.Page
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

enum class Screen { HOME, DRAWER, SETTINGS }

/**
 * Debug builds only: home-screen settings to show without saving them, for
 * screenshots and quick looks. Null fields keep the saved value.
 */
data class HomePreview(
    /** App labels, in order. */
    val pinned: List<String>? = null,
    val style: EntryStyle? = null,
    val showLog: Boolean? = null,
    val showClock: Boolean? = null,
    val showDate: Boolean? = null,
    val hAlign: HAlign? = null,
    val vAlign: VAlign? = null,
    val shizuku: Boolean? = null,
    val pages: Int? = null,
    val loop: Boolean? = null,
) {
    fun applyTo(m: MonitorPrefs): MonitorPrefs = shizuku?.let { m.copy(shizuku = it) } ?: m

    fun applyTo(p: LauncherPrefs, apps: List<AppEntry>): LauncherPrefs = if (this == HomePreview()) p else p.copy(
        pinned = pinned?.mapNotNull { label -> apps.firstOrNull { !it.isWork && it.label.equals(label, ignoreCase = true) }?.key }
            ?: p.pinned,
        entryStyle = style ?: p.entryStyle,
        showLog = showLog ?: p.showLog,
        showClock = showClock ?: p.showClock,
        showDate = showDate ?: p.showDate,
        hAlign = hAlign ?: p.hAlign,
        vAlign = vAlign ?: p.vAlign,
        pagesEnabled = pages?.let { it > 1 } ?: p.pagesEnabled,
        pageCount = pages?.coerceIn(1, HomePages.MAX) ?: p.pageCount,
        loopPages = loop ?: p.loopPages,
    )
}

class LauncherViewModel(app: Application) : AndroidViewModel(app) {

    // Background work that fails is logged, never allowed to crash the home screen.
    private val scope: CoroutineScope =
        viewModelScope + CoroutineExceptionHandler { _, e -> Log.w(TAG, "background task failed", e) }

    /**
     * Set by [CrashGuard] after SysReadout crashed repeatedly right after starting:
     * a plain launcher with the default look, and no log, Shizuku or DNS monitor.
     */
    val safeMode = MutableStateFlow(CrashGuard.isSafeMode(app))

    val repo = AppRepository(app, scope)
    private val store = SettingsStore(app)

    val apps: StateFlow<List<AppEntry>> = repo.apps
    /** Debug builds only: home settings shown without being saved (`--es pinned …`, see MainActivity). */
    val homePreview = MutableStateFlow(HomePreview())

    val prefs: StateFlow<LauncherPrefs> =
        combine(store.prefs, homePreview, repo.apps) { p, preview, apps -> preview.applyTo(p, apps) }
            .stateIn(scope, SharingStarted.Eagerly, LauncherPrefs())
    val theme: StateFlow<Theme> =
        store.theme.stateIn(scope, SharingStarted.Eagerly, Presets.default.theme)
    val userPresets: StateFlow<List<Preset>> =
        store.presets.stateIn(scope, SharingStarted.Eagerly, emptyList())
    /** Launch history for drawer ordering (see LaunchHistory). */
    val history: StateFlow<Map<String, Usage>> =
        store.history.stateIn(scope, SharingStarted.Eagerly, emptyMap())

    private fun recordLaunch(key: String) {
        if (!prefs.value.sortByHistory) return // switched off: nothing is recorded either
        val now = System.currentTimeMillis()
        scope.launch { store.updateHistory { LaunchHistory.bump(it, key, now) } }
    }

    fun clearHistory() {
        scope.launch { store.updateHistory { emptyMap() } }
    }

    val monitor: StateFlow<MonitorPrefs> =
        combine(store.monitor, homePreview) { m, preview -> preview.applyTo(m) }
            .stateIn(scope, SharingStarted.Eagerly, MonitorPrefs())

    /** Pinned (and optionally apps' own) shortcuts; empty unless SysReadout is the home app. */
    val shortcuts = ShortcutRepository(app, scope)

    /** Contacts for drawer search; empty unless "search contacts" is on and allowed. */
    val contacts = ContactRepository(app, scope)

    /** Completed once the saved settings have reached [prefs] and [monitor] (they start as defaults). */
    private val settingsLoaded = CompletableDeferred<Unit>()

    /** Shell access through Shizuku or root, whichever the settings choose. */
    val shell = ShellSwitch(ShizukuBridge(app), RootBridge())
    /** Root runs only once the user chose it on this phone; restored settings alone never start su. */
    val rootConsent = RootConsent(app)
    val engine = LogEngine(
        app, prefs, monitor, apps, shell,
        onShizukuTip = { updateMonitor { it.copy(shizukuTip = true) } },
        awaitSettings = { settingsLoaded.await() },
    )

    private var snapshotAt = 0L
    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (prefs.value.lockMode == LockMode.SNAPSHOT) updateLockSnapshot(force = false)
        }
    }

    /** The theme as drawn: the one being previewed or saved, in OLED black when that's on. */
    private fun shownTheme(): Theme = (previewTheme ?: theme.value).oled(prefs.value.oled)

    /** Redraws the lock-screen snapshot; at most once a minute unless [force]d. */
    fun updateLockSnapshot(force: Boolean = true) {
        if (safeMode.value) return
        val now = System.currentTimeMillis()
        if (!force && now - snapshotAt < 60_000L) return
        snapshotAt = now
        scope.launch(Dispatchers.Default) {
            LockScreen.setSnapshot(getApplication(), engine.freshFrame(), shownTheme(), prefs.value) {
                prefs.value.lockMode == LockMode.SNAPSHOT && !safeMode.value
            }
        }
    }

    /** Switches private snapshots on or off and redraws once the setting has been saved. */
    fun setSnapshotPrivate(on: Boolean) {
        scope.launch {
            store.update { it.copy(snapshotPrivate = on) }
            withTimeoutOrNull(2_000) { prefs.first { it.snapshotPrivate == on } }
            if (prefs.value.lockMode == LockMode.SNAPSHOT) updateLockSnapshot()
        }
    }

    /** Debug builds: the snapshot as a file (cache/snapshot.png) rather than the wallpaper. */
    fun snapshotToFile() {
        scope.launch(Dispatchers.Default) {
            val app = getApplication<Application>()
            val bitmap = LockScreen.render(app, engine.freshFrame(), shownTheme(), prefs.value)
            File(app.cacheDir, "snapshot.png").outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }

    init {
        ContextCompat.registerReceiver(
            app, screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF), ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        scope.launch {
            try {
                val m = store.monitor.first()
                val p = store.prefs.first()
                // The StateFlows catch up on this same main thread a moment later.
                withTimeoutOrNull(2_000) {
                    monitor.first { it == homePreview.value.applyTo(m) }
                    prefs.first { it == homePreview.value.applyTo(p, repo.apps.value) }
                }
                rootConsent.load()
                // Before the log starts, so its first line already knows whether shell access is on.
                configureShell(monitor.value, safeMode.value, rootConsent.given.value)
            } finally {
                settingsLoaded.complete(Unit)
            }
            // Shell access runs only while the user wants it, never in safe mode, and root only
            // with this phone's consent.
            combine(monitor, safeMode, rootConsent.given) { m, safe, consent ->
                Triple(m.backend, ShellConsent.runs(m, safe, consent), ShellConsent.waiting(m, safe, consent))
            }
                .distinctUntilChanged()
                .collect { (backend, on, waiting) -> shell.configure(backend, on, waiting) }
        }
        restoreDnsMonitor()
        scope.launch {
            prefs.map { it.searchContacts }.distinctUntilChanged().collect { contacts.setEnabled(it) }
        }
        scope.launch {
            prefs.map { it.appShortcuts }.distinctUntilChanged().collect { shortcuts.setIncludeAppShortcuts(it) }
        }
    }

    /** Writes every setting and imported font to [uri] (a file the user picked). */
    suspend fun saveBackup(uri: Uri): Boolean = withContext(Dispatchers.IO) {
        val app = getApplication<Application>()
        runCatching {
            val backup = Backup(store.snapshot(), Fonts.exportImported(app), BuildConfig.VERSION_NAME)
            app.contentResolver.openOutputStream(uri, "wt")?.use { it.write(backup.toJson().toByteArray(Charsets.UTF_8)) } != null
        }.onFailure { Log.w(TAG, "backup failed", it) }.getOrDefault(false)
    }

    /** What [readBackup] found: a valid backup, or what went wrong, for the user. */
    sealed interface BackupRead {
        class Ok(val backup: Backup) : BackupRead
        class Failed(val message: String) : BackupRead
    }

    /** Reads and checks a backup from [uri]. Changes nothing; see [applyBackup]. */
    suspend fun readBackup(uri: Uri): BackupRead = withContext(Dispatchers.IO) {
        val app = getApplication<Application>()
        // Under the size limit a file can still be too big for a small heap once read and parsed.
        val text = try {
            app.contentResolver.openInputStream(uri)?.use { input ->
                // A real backup is a few kB plus fonts; refuse anything absurd before reading it all.
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    out.write(buf, 0, n)
                    if (out.size() > MAX_BACKUP_BYTES) return@use null
                }
                out.toString(Charsets.UTF_8.name())
            }
        } catch (e: OutOfMemoryError) {
            return@withContext BackupRead.Failed("that file is too big")
        } catch (e: Exception) {
            null
        } ?: return@withContext BackupRead.Failed("couldn't read that file")
        try {
            BackupRead.Ok(Backup.fromJson(text))
        } catch (e: Backup.InvalidBackup) {
            BackupRead.Failed(e.message ?: "not a sysreadout backup")
        } catch (e: OutOfMemoryError) {
            BackupRead.Failed("that file is too big")
        }
    }

    /**
     * Replaces the current settings and fonts with [backup]. Returns null on
     * success, or a note for the user when something was left out.
     */
    suspend fun applyBackup(backup: Backup): String? = withContext(Dispatchers.IO) {
        val app = getApplication<Application>()
        val badFonts = backup.fonts.count { (name, bytes) -> !Fonts.restore(app, name, bytes) }
        val skipped = store.restore(backup.settings)
        withContext(Dispatchers.Main) { fontsVersion++ }
        val left = listOfNotNull(
            if (skipped > 0) "$skipped setting${if (skipped == 1) "" else "s"} skipped" else null,
            if (badFonts > 0) "$badFonts font(s) couldn't be used" else null,
        )
        if (left.isEmpty()) null else "restored; " + left.joinToString(", ")
    }

    /** Re-reads contacts if search is on: the permission may have been granted or revoked meanwhile. */
    fun refreshContacts() = contacts.setEnabled(prefs.value.searchContacts)

    /** Brings the DNS monitor back after the launcher restarts, if the user left it on. */
    private fun restoreDnsMonitor() {
        scope.launch {
            val m = store.monitor.first()
            if (safeMode.value || !m.dnsVpn || DnsLog.running.value) return@launch
            val allowed = withContext(Dispatchers.IO) { DnsVpnService.consentIntent(getApplication()) == null }
            if (allowed) DnsVpnService.start(getApplication())
        }
    }

    /** Whether the access behind a one-tap setup item is on already. */
    fun isGranted(item: SetupItem): Boolean = when (item) {
        SetupItem.USAGE -> engine.usage.hasAccess()
        SetupItem.NOTIFICATIONS -> NotifLog.connected
        SetupItem.LOCK -> LockService.isRunning
    }

    /**
     * Switches [items] on through shell access and reports, per item, whether
     * it's really on afterwards (Android binds the services a moment later).
     */
    suspend fun setUpWithShell(items: Set<SetupItem>): Map<SetupItem, Boolean> {
        val app = getApplication<Application>()
        val user = android.os.Process.myUid() / 100_000
        val ran = items.associateWith { ShellSetup.apply(it, shell, app.packageName, user) }
        for (i in 0 until 20) {
            if (items.all { ran[it] != true || isGranted(it) }) break
            delay(250)
        }
        val results = items.associateWith { ran[it] == true && isGranted(it) }
        if (results[SetupItem.LOCK] == true) update { it.copy(doubleTapLock = true) }
        return results
    }

    /** Back to normal after safe mode: the log, Shizuku and the DNS monitor start again. */
    fun leaveSafeMode() {
        CrashGuard.leaveSafeMode(getApplication())
        safeMode.value = false
        restoreDnsMonitor()
    }

    /** Bumped when imported fonts change, so font lists re-read the directory. */
    var fontsVersion by mutableIntStateOf(0)

    var screen by mutableStateOf(Screen.HOME)

    /** A settings page to open next time settings show (debug `--es page …`). */
    var requestedPage by mutableStateOf<Page?>(null)

    /** Debug builds only: a preset shown without being saved (`adb shell am start … --es preview <name>`). */
    var previewTheme by mutableStateOf<Theme?>(null)

    /** Debug builds only: a log layout shown without being saved (`--es layout feed`, `--es feed bottom`). */
    var previewLayout by mutableStateOf<LogLayout?>(null)
    var previewFeedTop by mutableStateOf<Boolean?>(null)

    /** How many menu entries fit in the home screen's free vertical space; set by the home layout. */
    var menuCapacity by mutableIntStateOf(Int.MAX_VALUE)

    /** The same for a page without the clock and date, which has more room. */
    var menuCapacityNoClock by mutableIntStateOf(Int.MAX_VALUE)

    private fun capacityOf(page: Int): Int {
        val p = prefs.value
        return if (HomePages.showsClock(page, HomePages.shownCount(p, safeMode.value), p.clockPage)) menuCapacity else menuCapacityNoClock
    }

    /** The home page on screen, from 0; set by the home pager. */
    var currentPage by mutableIntStateOf(0)

    /** Bumped to send the home pager back to the first page. */
    var firstPageRequests by mutableIntStateOf(0)
        private set

    fun showFirstPage() {
        currentPage = 0
        firstPageRequests++
    }

    fun label(entry: AppEntry): String = prefs.value.renames[entry.key] ?: entry.label

    fun launch(key: AppKey): Boolean {
        val ok = repo.launch(key)
        if (ok) recordLaunch(LaunchHistory.appKey(key))
        if (ok) screen = Screen.HOME
        return ok
    }

    /** Does a swipe's action; returns what to tell the user if it couldn't. */
    fun perform(gesture: Gesture): String? {
        val app = getApplication<Application>()
        return when (gesture.kind) {
            GestureKind.NONE -> null
            GestureKind.APP -> gesture.app?.let { if (launch(it)) null else "can't open that app" }
            GestureKind.DRAWER -> { screen = Screen.DRAWER; null }
            GestureKind.NOTIFICATIONS -> { SystemActions.expandNotifications(app); null }
            GestureKind.QUICK_SETTINGS -> { SystemActions.expandQuickSettings(app); null }
            GestureKind.LAUNCHER_SETTINGS -> { screen = Screen.SETTINGS; null }
            GestureKind.LOCK -> if (LockService.lock()) null else {
                SystemActions.openAccessibilitySettings(app)
                "enable the lock service in accessibility settings"
            }
            GestureKind.FLASHLIGHT -> if (Torch.toggle(app)) null else "no flashlight to switch"
            GestureKind.CAMERA -> if (SystemActions.openCamera(app)) null else "no camera app"
            GestureKind.DIALER -> if (SystemActions.openDialer(app)) null else "no phone app"
            GestureKind.ALARMS -> if (SystemActions.openAlarms(app)) null else "no clock app"
            GestureKind.CALENDAR -> if (SystemActions.openCalendar(app)) null else "no calendar app"
        }
    }

    fun launchShortcut(s: ShortcutEntry): Boolean {
        val ok = shortcuts.launch(s)
        if (ok) recordLaunch(LaunchHistory.shortcutKey(s.key))
        if (ok) screen = Screen.HOME
        return ok
    }

    fun hideContact(contact: ContactEntry) = update { it.copy(hiddenContacts = it.hiddenContacts + contact.lookupKey) }

    fun unhideContact(lookupKey: String) = update { it.copy(hiddenContacts = it.hiddenContacts - lookupKey) }

    /** Does the tap action chosen in settings; a contact without a number is opened instead. */
    fun openContact(contact: ContactEntry, action: ContactAction = prefs.value.contactAction): Boolean {
        val ok = when {
            contact.number == null -> contacts.open(contact)
            action == ContactAction.CALL -> contacts.dial(contact)
            action == ContactAction.TEXT -> contacts.message(contact)
            else -> contacts.open(contact)
        }
        if (ok) screen = Screen.HOME
        return ok
    }

    fun update(transform: (LauncherPrefs) -> LauncherPrefs) {
        scope.launch { store.update(transform) }
    }

    // --- wallpapers. A null page is the main wallpaper. ---

    // One change at a time, so a cleanup never deletes an image that is being set.
    private val backgroundFiles = Mutex()

    private suspend fun setBackground(page: Int?, transform: (PageBackground) -> PageBackground) {
        var files = emptySet<String>()
        store.update {
            val next = if (page == null) {
                it.copy(mainBackground = transform(it.mainBackground))
            } else {
                val value = transform(PageBackground.of(it.pageBackgrounds, page))
                it.copy(pageBackgrounds = PageBackground.with(it.pageBackgrounds, page, value))
            }
            files = PageBackground.used(next.mainBackground, next.pageBackgrounds)
            next
        }
        // Only after the change is saved: replaced images go.
        withContext(Dispatchers.IO) { BackgroundImages.prune(getApplication(), files) }
    }

    fun updateBackground(page: Int?, transform: (PageBackground) -> PageBackground) {
        scope.launch { backgroundFiles.withLock { setBackground(page, transform) } }
    }

    /**
     * Puts a copy of the image at [uri] behind [page], sized for a [width] by [height]
     * screen. False if it can't be used. Runs on even if the settings are closed.
     */
    suspend fun importBackground(uri: Uri, page: Int?, width: Int, height: Int): Boolean = scope.async {
        backgroundFiles.withLock {
            val name = withContext(Dispatchers.IO) { BackgroundImages.import(getApplication(), uri, width, height) }
                ?: return@withLock false
            runCatching { setBackground(page) { PageBackground.picked(it, name) } }
                .onFailure { Log.w(TAG, "couldn't save the background", it) }
                .isSuccess
        }
    }.await()

    /** False when that home page has no vertical room left. */
    fun pin(key: AppKey, page: Int = 0): Boolean {
        val list = HomePages.listOf(prefs.value, page)
        if (key in list) return true
        if (list.size >= capacityOf(page)) return false
        update { HomePages.pin(it, page, key) }
        return true
    }

    fun unpin(key: AppKey, page: Int = 0) = update { HomePages.unpin(it, page, key) }

    fun move(key: AppKey, page: Int, delta: Int) = update { HomePages.move(it, page, key, delta) }

    /** False when the target page has no vertical room left. */
    fun moveToPage(key: AppKey, from: Int, to: Int): Boolean {
        val target = HomePages.listOf(prefs.value, to)
        if (key !in target && target.size >= capacityOf(to)) return false
        update { HomePages.moveToPage(it, from, to, key) }
        return true
    }

    fun rename(key: AppKey, label: String) = update {
        it.copy(renames = if (label.isBlank()) it.renames - key else it.renames + (key to label.trim()))
    }

    fun hide(key: AppKey) = update { HomePages.unpinEverywhere(it.copy(hidden = it.hidden + key), key) }
    fun unhide(key: AppKey) = update { it.copy(hidden = it.hidden - key) }

    // --- log rows ---

    fun toggleRow(id: String) = update {
        it.copy(logRows = if (id in it.logRows) it.logRows - id else it.logRows + id)
    }

    /** Adds one more blank row at the end. Each blank row has its own id, so they can be moved and removed one by one. */
    fun addBlankRow() = update { it.copy(logRows = it.logRows + ProbeCatalog.newBlankId(it.logRows)) }

    fun moveRow(id: String, delta: Int) = update {
        val list = it.logRows.toMutableList()
        val from = list.indexOf(id)
        // Not in the saved list (any more): nothing to move. Checked first, as an empty
        // list has no index range to clamp to.
        if (from < 0) return@update it
        val to = (from + delta).coerceIn(0, list.lastIndex)
        if (from == to) it else it.copy(logRows = list.apply { add(to, removeAt(from)) })
    }

    private fun configureShell(m: MonitorPrefs, safe: Boolean, consent: Boolean) =
        shell.configure(m.backend, ShellConsent.runs(m, safe, consent), ShellConsent.waiting(m, safe, consent))

    /** The user picked the shell access method on its page: root gives this phone's consent, shizuku takes it back. */
    fun chooseShellMethod(backend: ShellBackend) {
        rootConsent.set(ShellConsent.afterMethod(backend))
        updateMonitor { it.copy(backend = backend) }
    }

    /** The user switched shell access on or off on its page. */
    fun setShellAccess(on: Boolean) {
        rootConsent.set(ShellConsent.afterToggle(on, monitor.value.backend))
        updateMonitor { it.copy(shizuku = on) }
    }

    /** The user tapped "check root" or "retry": allows root on this phone and asks for it now. */
    fun checkRoot() {
        if (rootConsent.given.value) shell.root.check() else rootConsent.set(true) // switching on asks
    }

    fun updateMonitor(transform: (MonitorPrefs) -> MonitorPrefs) {
        scope.launch { store.updateMonitor(transform) }
    }

    // --- appearance ---

    fun updateTheme(transform: (Theme) -> Theme) {
        scope.launch { store.updateTheme(transform) }
    }

    /** A preset brings its own background, so custom wallpaper goes off. True if it was on. */
    fun applyPreset(preset: Theme): Boolean {
        val wasCustom = prefs.value.customWallpaper
        updateTheme { preset }
        if (wasCustom) update { it.copy(customWallpaper = false) }
        return wasCustom
    }

    fun savePreset(name: String) {
        val preset = Preset(name.trim(), theme.value)
        scope.launch { store.updatePresets { list -> list.filter { it.name != preset.name } + preset } }
    }

    fun deletePreset(name: String) {
        scope.launch { store.updatePresets { list -> list.filter { it.name != name } } }
    }

    /** Imports a font file and applies it to [element]; false if the file isn't a font. */
    suspend fun importFont(uri: Uri, element: StyleElement): Boolean {
        val font = withContext(Dispatchers.IO) { Fonts.import(getApplication(), uri) } ?: return false
        fontsVersion++
        updateTheme { it.with(element, it.spec(element).copy(font = font.id)) }
        return true
    }

    fun deleteFont(id: String) {
        Fonts.delete(getApplication(), id)
        fontsVersion++
        updateTheme { it.replacingFont(id, "system-mono") }
        scope.launch {
            store.updatePresets { list -> list.map { p -> p.copy(theme = p.theme.replacingFont(id, "system-mono")) } }
        }
    }

    override fun onCleared() {
        runCatching { getApplication<Application>().unregisterReceiver(screenOff) }
        repo.close()
        contacts.close()
        shortcuts.close()
        shell.close()
    }

    private companion object {
        const val TAG = "SysReadout"
        const val MAX_BACKUP_BYTES = 16 * 1024 * 1024
    }
}
