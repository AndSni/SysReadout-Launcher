package com.asnidev.sysreadout.ui.settings

import android.Manifest
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.MaterialTheme
import androidx.compose.foundation.background
import com.asnidev.sysreadout.system.Torch
import com.asnidev.sysreadout.data.GestureKind
import com.asnidev.sysreadout.data.Gesture
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.asnidev.sysreadout.LauncherViewModel
import com.asnidev.sysreadout.Screen
import com.asnidev.sysreadout.data.AppKey
import com.asnidev.sysreadout.data.Backup
import com.asnidev.sysreadout.data.ContactAction
import com.asnidev.sysreadout.data.HAlign
import com.asnidev.sysreadout.data.HomePages
import com.asnidev.sysreadout.data.LockMode
import com.asnidev.sysreadout.data.StyleElement
import com.asnidev.sysreadout.data.VAlign
import com.asnidev.sysreadout.system.LockScreen
import com.asnidev.sysreadout.system.LockService
import com.asnidev.sysreadout.system.SystemActions
import com.asnidev.sysreadout.ui.AppPickerDialog
import com.asnidev.sysreadout.ui.Palette
import com.asnidev.sysreadout.ui.Type
import com.asnidev.sysreadout.ui.safePadding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

sealed interface Page {
    val title: String

    data object Root : Page { override val title = "" }
    data object Log : Page { override val title = "log" }
    data object Appearance : Page { override val title = "appearance" }
    data class Element(val element: StyleElement) : Page { override val title get() = element.title }
    data object About : Page { override val title = "about" }
    data object Crt : Page { override val title = "crt effects" }
    data object Shizuku : Page { override val title = "shell access" }
    data object Home : Page { override val title = "home screen" }
    data object Pages : Page { override val title = "page configuration" }
    data object Drawer : Page { override val title = "app drawer" }
    data object Gestures : Page { override val title = "gestures" }
    data object Lock : Page { override val title = "lock screen" }
    data object Backup : Page { override val title = "backup" }
    data object Wallpaper : Page { override val title = "wallpaper" }
    data class Background(val page: Int) : Page { override val title get() = "page ${page + 1}" }

    companion object {
        /** Top-level pages by name, for `--es page <name>`. */
        fun byName(name: String): Page? = when (name.lowercase()) {
            "appearance" -> Appearance
            "home" -> Home
            "pages" -> Pages
            "log" -> Log
            "drawer" -> Drawer
            "lock" -> Lock
            "gestures" -> Gestures
            "shizuku", "shell" -> Shizuku
            "backup" -> Backup
            "about" -> About
            "crt" -> Crt
            "wallpaper" -> Wallpaper
            else -> null
        }
    }
}

@Composable
fun SettingsScreen(vm: LauncherViewModel) {
    var stack by remember { mutableStateOf(listOf<Page>(Page.Root)) }
    val page = stack.last()
    val open: (Page) -> Unit = { stack = stack + it }
    val back = { stack = stack.dropLast(1) }

    LaunchedEffect(vm.requestedPage) {
        vm.requestedPage?.let {
            stack = listOf(Page.Root, it)
            vm.requestedPage = null
        }
    }

    BackHandler(enabled = stack.size > 1, onBack = back)

    // See-through over the live log, except in OLED black, where the log would light pixels behind it.
    val oled = vm.prefs.collectAsState().value.oled
    val panel = MaterialTheme.colorScheme.background.copy(alpha = if (oled) 1f else 0.94f)
    Column(Modifier.fillMaxSize().background(panel).safePadding()) {
        // Each page gets its own scroll position.
        key(page) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 16.dp)) {
                Header(
                    stack.drop(1).map { it.title },
                    onBack = if (stack.size > 1) back else { { vm.screen = Screen.HOME } },
                    closes = stack.size == 1,
                )
                when (page) {
                    Page.Root -> RootPage(vm, open)
                    Page.Log -> LogPage(vm, open)
                    Page.Appearance -> AppearancePage(vm, open)
                    is Page.Element -> ElementPage(vm, page.element)
                    Page.About -> AboutPage()
                    Page.Crt -> CrtPage(vm)
                    Page.Shizuku -> ShizukuPage(vm)
                    Page.Home -> HomeSettingsPage(vm)
                    Page.Pages -> PageConfigPage(vm, open)
                    Page.Drawer -> DrawerPage(vm)
                    Page.Gestures -> GesturesPage(vm)
                    Page.Lock -> LockScreenSection(vm)
                    Page.Backup -> BackupSection(vm)
                    Page.Wallpaper -> BackgroundPage(vm, null)
                    is Page.Background -> BackgroundPage(vm, page.page)
                }
            }
        }
    }
}

private const val KOFI_URL = "https://ko-fi.com/asnidev"

private enum class Picking { LEFT, RIGHT }

@Composable
private fun RootPage(vm: LauncherViewModel, open: (Page) -> Unit) {
    val context = LocalContext.current
    val prefs by vm.prefs.collectAsState()
    val monitor by vm.monitor.collectAsState()
    val shell by vm.shell.state.collectAsState()
    val safe by vm.safeMode.collectAsState()

    if (safe) {
        Section("safe mode")
        Note(
            "sysreadout crashed twice right after starting, so the log, the system monitor, shell access, " +
                "the dns monitor and your look are paused. the crash report is under about.",
        )
        Link("resume", "switch everything back on ›") { vm.leaveSafeMode() }
    }

    if (!SystemActions.isDefaultLauncher(context)) {
        Section("launcher")
        Link("set as default home app") { SystemActions.openHomeSettings(context) }
    }

    Section("screens")
    Link("appearance", "fonts · colours · presets ›") { open(Page.Appearance) }
    Link("home screen") { open(Page.Home) }
    Toggle("enable pages", prefs.pagesEnabled) { v ->
        vm.update { it.copy(pagesEnabled = v, pageCount = if (v) it.pageCount.coerceAtLeast(2) else it.pageCount) }
    }
    if (prefs.pagesEnabled) Link("page configuration") { open(Page.Pages) }
    Link("log", "${prefs.logRows.size} rows ›") { open(Page.Log) }
    Link("app drawer") { open(Page.Drawer) }
    Link("lock screen") { open(Page.Lock) }

    Section("system")
    Link("gestures") { open(Page.Gestures) }
    Link("shell access", shellSummary(monitor, shell) + " ›") { open(Page.Shizuku) }
    Link("backup") { open(Page.Backup) }
    Link("about & licenses") { open(Page.About) }
    Link("support me on ko-fi") { SystemActions.openUrl(context, KOFI_URL) }
}

@Composable
private fun HomeSettingsPage(vm: LauncherViewModel) {
    val prefs by vm.prefs.collectAsState()
    Section("home screen")
    Toggle("clock", prefs.showClock) { v -> vm.update { it.copy(showClock = v) } }
    Toggle("date", prefs.showDate) { v -> vm.update { it.copy(showDate = v) } }
    Toggle("empty home hint", prefs.showHint) { v -> vm.update { it.copy(showHint = v) } }
    Cycle("horizontal align", prefs.hAlign, HAlign.entries) { v -> vm.update { it.copy(hAlign = v) } }
    Cycle("vertical position", prefs.vAlign, VAlign.entries) { v -> vm.update { it.copy(vAlign = v) } }
}

@Composable
private fun DrawerPage(vm: LauncherViewModel) {
    val context = LocalContext.current
    val prefs by vm.prefs.collectAsState()
    val apps by vm.apps.collectAsState()

    Section("app drawer")
    Toggle("open keyboard", prefs.autoKeyboard) { v -> vm.update { it.copy(autoKeyboard = v) } }
    Toggle("launch single match", prefs.autoLaunch) { v -> vm.update { it.copy(autoLaunch = v) } }
    Toggle("sort by history", prefs.sortByHistory) { v -> vm.update { it.copy(sortByHistory = v) } }
    if (prefs.sortByHistory) {
        Link("clear history") {
            vm.clearHistory()
            Toast.makeText(context, "history cleared", Toast.LENGTH_SHORT).show()
        }
        Note("among equally good matches, what you open most (lately) comes first. kept on this phone and in your backups only, apps and shortcuts only, never contacts. switching this off also stops recording.")
    }
    ContactSearchToggle(vm)
    Toggle("app shortcuts in search", prefs.appShortcuts) { v -> vm.update { it.copy(appShortcuts = v) } }
    Note(
        if (vm.shortcuts.hasAccess) {
            "shortcuts you add from other apps (e.g. a web page from chrome › add to home screen) are listed in the drawer; long-press to remove. this switch adds apps' own shortcuts, like \"new incognito tab\", while you search."
        } else {
            "shortcuts need sysreadout to be your default home app. shortcuts added to another launcher stay with it: add them again once sysreadout is the home app."
        },
    )
    Toggle("google search fallback", prefs.webSearch) { v -> vm.update { it.copy(webSearch = v) } }
    if (prefs.webSearch) {
        Note("when nothing matches, the drawer offers to search google for what you typed (tap it or press go). it opens in your browser; nothing is sent until you do.")
    }

    Section("hidden apps")
    val hidden = apps.filter { it.key in prefs.hidden }
    if (hidden.isEmpty()) Text("  (none)", style = Type.row, color = Palette.dim)
    hidden.forEach { app -> Link(vm.label(app), "[unhide]") { vm.unhide(app.key) } }
}

@Composable
private fun GesturesPage(vm: LauncherViewModel) {
    val context = LocalContext.current
    val prefs by vm.prefs.collectAsState()
    val apps by vm.apps.collectAsState()
    val safe by vm.safeMode.collectAsState()
    var picking by remember { mutableStateOf<Picking?>(null) }

    fun appName(key: AppKey?): String =
        key?.let { k -> apps.firstOrNull { it.key == k }?.let(vm::label) } ?: "none"

    fun describe(g: Gesture): String = when (g.kind) {
        GestureKind.NONE -> "none"
        GestureKind.APP -> appName(g.app)
        else -> g.kind.title
    }
    var choosing by remember { mutableStateOf<Picking?>(null) }

    Section("gestures")
    val swipes = HomePages.swipeActionsActive(HomePages.shownCount(prefs, safe))
    fun swipeValue(g: Gesture) = if (swipes) describe(g) else "off while pages are on"
    Link("swipe left", swipeValue(prefs.swipeLeft), enabled = swipes) { choosing = Picking.LEFT }
    Link("swipe right", swipeValue(prefs.swipeRight), enabled = swipes) { choosing = Picking.RIGHT }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        Toggle("double-tap to lock", prefs.doubleTapLock) { v ->
            vm.update { it.copy(doubleTapLock = v) }
            if (v && !LockService.isRunning) SystemActions.openAccessibilitySettings(context)
        }
        // Not observable: re-read after coming back from the accessibility settings.
        var lockRunning by remember { mutableStateOf(LockService.isRunning) }
        LifecycleResumeEffect(Unit) {
            lockRunning = LockService.isRunning
            onPauseOrDispose {}
        }
        if (prefs.doubleTapLock && !lockRunning) {
            Note("the lock service is off, so double-tap does nothing yet.")
            Link("open accessibility settings") { SystemActions.openAccessibilitySettings(context) }
        }
    } else {
        Note("double-tap to lock needs Android 9 or newer.")
    }

    picking?.let { side ->
        AppPickerDialog(
            apps = apps.filter { it.key !in prefs.hidden },
            label = vm::label,
            onDismiss = { picking = null },
        ) { app ->
            val g = Gesture.app(app?.key)
            vm.update { if (side == Picking.LEFT) it.copy(swipeLeft = g) else it.copy(swipeRight = g) }
            picking = null
        }
    }

    choosing?.let { side ->
        GesturePickerDialog(onDismiss = { choosing = null }) { kind ->
            choosing = null
            if (kind == GestureKind.APP) {
                picking = side
            } else {
                val g = Gesture(kind)
                vm.update { if (side == Picking.LEFT) it.copy(swipeLeft = g) else it.copy(swipeRight = g) }
                if (kind == GestureKind.LOCK && !LockService.isRunning) SystemActions.openAccessibilitySettings(context)
            }
        }
    }
}

/** The actions a swipe can do on this phone. */
@Composable
private fun GesturePickerDialog(onDismiss: () -> Unit, onPick: (GestureKind) -> Unit) {
    val context = LocalContext.current
    val kinds = remember {
        GestureKind.entries.filter {
            when (it) {
                GestureKind.LOCK -> Build.VERSION.SDK_INT >= Build.VERSION_CODES.P
                GestureKind.FLASHLIGHT -> Torch.available(context)
                else -> true
            }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("cancel", style = Type.row) } },
        title = { Text("swipe does", style = Type.row) },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(kinds) { kind ->
                    Text(
                        kind.title,
                        style = Type.row,
                        modifier = Modifier.fillMaxWidth().clickable { onPick(kind) }.padding(vertical = 8.dp),
                    )
                }
            }
        },
    )
}

@Composable
private fun BackupSection(vm: LauncherViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var restoring by remember { mutableStateOf<Backup?>(null) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        if (uri != null) {
            scope.launch {
                val ok = vm.saveBackup(uri)
                Toast.makeText(context, if (ok) "backup saved" else "couldn't write the backup", Toast.LENGTH_SHORT).show()
            }
        }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        // Read and check the file first: a file that isn't a backup gets the error and no dialog.
        if (uri != null) {
            scope.launch {
                when (val r = vm.readBackup(uri)) {
                    is LauncherViewModel.BackupRead.Ok -> restoring = r.backup
                    is LauncherViewModel.BackupRead.Failed -> Toast.makeText(context, r.message, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    Section("backup")
    Link("save backup", "to a file ›") {
        save.launchOr(context, "no app to save a file with", "sysreadout-backup-${LocalDate.now()}.json")
    }
    // Some file pickers label .json as text or as nothing at all.
    Link("restore backup", "from a file ›") {
        pick.launchOr(context, "no app to pick a file with", arrayOf("application/json", "text/plain", "application/octet-stream"))
    }
    Note("home, drawer, log, look, presets, monitor settings, launch history and imported fonts. no contacts, log data or wallpaper images are in it. restoring keeps this phone's lock-screen settings.")

    restoring?.let { backup ->
        AlertDialog(
            onDismissRequest = { restoring = null },
            title = { Text("restore backup?", style = Type.row) },
            text = { Text("this replaces your current settings and pinned apps. lock-screen settings stay as they are.", style = Type.small) },
            confirmButton = {
                TextButton(onClick = {
                    restoring = null
                    scope.launch {
                        val problem = vm.applyBackup(backup)
                        Toast.makeText(context, problem ?: "backup restored", Toast.LENGTH_LONG).show()
                    }
                }) { Text("restore", style = Type.row) }
            },
            dismissButton = { TextButton(onClick = { restoring = null }) { Text("cancel", style = Type.row) } },
        )
    }
}

@Composable
private fun ContactSearchToggle(vm: LauncherViewModel) {
    val context = LocalContext.current
    val prefs by vm.prefs.collectAsState()
    // Not observable by itself: re-read here and after each permission answer.
    var permitted by remember { mutableStateOf(vm.contacts.hasPermission()) }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        permitted = vm.contacts.hasPermission()
        if (granted) {
            vm.update { it.copy(searchContacts = true) }
            vm.refreshContacts()
        } else {
            Toast.makeText(context, "without the contacts permission there's nothing to search", Toast.LENGTH_SHORT).show()
        }
    }
    Toggle("search contacts", prefs.searchContacts) { v ->
        when {
            !v -> vm.update { it.copy(searchContacts = false) }
            permitted -> vm.update { it.copy(searchContacts = true) }
            else -> ask.launchOr(context, "this phone has no permission screen", Manifest.permission.READ_CONTACTS)
        }
    }
    if (prefs.searchContacts) {
        Cycle(
            "tapping a contact",
            prefs.contactAction,
            ContactAction.entries,
            show = {
                when (it) {
                    ContactAction.OPEN -> "opens it"
                    ContactAction.CALL -> "calls"
                    ContactAction.TEXT -> "texts"
                }
            },
        ) { v -> vm.update { it.copy(contactAction = v) } }
        if (prefs.hiddenContacts.isNotEmpty()) {
            val contacts by vm.contacts.contacts.collectAsState()
            val names = remember(contacts) { contacts.associate { it.lookupKey to it.name } }
            Text("  hidden contacts", style = Type.row, color = Palette.dim, modifier = Modifier.padding(top = 6.dp))
            prefs.hiddenContacts.sortedBy { names[it]?.lowercase() ?: "\uFFFF" }.forEach { key ->
                Link("  " + (names[key] ?: "(not on this phone)"), "[unhide]") { vm.unhideContact(key) }
            }
        }
        if (permitted) {
            Note("contacts show under the apps while you type; long-press one for the other actions or to hide it. calling opens the dialer with the number filled in. a contact without a number always opens. contacts stay on this phone and are never saved by sysreadout.")
        } else {
            Note("the contacts permission was taken away, so no contacts show.")
            Link("allow again") { ask.launchOr(context, "this phone has no permission screen", Manifest.permission.READ_CONTACTS) }
        }
    }
}

@Composable
private fun LockScreenSection(vm: LauncherViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val prefs by vm.prefs.collectAsState()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            scope.launch {
                val ok = withContext(Dispatchers.IO) { LockScreen.setImage(context, uri) }
                Toast.makeText(context, if (ok) "lock screen set" else "couldn't use that image", Toast.LENGTH_SHORT).show()
            }
        }
    }

    Section("lock screen")
    Cycle(
        "wallpaper",
        prefs.lockMode,
        LockMode.entries,
        show = {
            when (it) {
                LockMode.OFF -> "leave alone"
                LockMode.IMAGE -> "your image"
                LockMode.SNAPSHOT -> "log snapshot"
            }
        },
    ) { v ->
        val was = prefs.lockMode
        vm.update { it.copy(lockMode = v) }
        if (v == LockMode.SNAPSHOT) vm.updateLockSnapshot()
        // Leaving image or snapshot: take SysReadout's picture off the lock screen again.
        if (v == LockMode.OFF && was != LockMode.OFF) scope.launch(Dispatchers.IO) { LockScreen.clear(context) }
    }
    when (prefs.lockMode) {
        LockMode.OFF -> Note("SysReadout doesn't touch your lock-screen wallpaper. switching here from image or snapshot gives the lock screen your home wallpaper back.")
        LockMode.IMAGE -> Link("choose image") { picker.launchOr(context, "no app to pick an image with", arrayOf("image/*")) }
        LockMode.SNAPSHOT -> {
            Link("update now") {
                vm.updateLockSnapshot()
                Toast.makeText(context, "lock screen updated", Toast.LENGTH_SHORT).show()
            }
            Toggle("private snapshot", prefs.snapshotPrivate) { v -> vm.setSnapshotPrivate(v) }
            Note(
                "the log, drawn with your theme and crt effects, redrawn each time the screen turns off (at most once a minute). android draws its clock and notifications on top. " +
                    if (prefs.snapshotPrivate) {
                        "private: only time, moon, cpu, memory, temperatures, battery, storage, display and compass. every other row, all tables and the stream stay off, and the banner shows only {year}, {date}, {time}, {weekday} and {battery}."
                    } else {
                        "not private: anyone holding the locked phone can read everything the log shows, including notification titles, dns lookups, network names and location."
                    },
            )
        }
    }
}
