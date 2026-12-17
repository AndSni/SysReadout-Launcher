package com.asnidev.sysreadout

import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.asnidev.sysreadout.ui.Drawer
import com.asnidev.sysreadout.ui.HomePager
import com.asnidev.sysreadout.ui.HomeScreen
import com.asnidev.sysreadout.ui.LogBackdrop
import com.asnidev.sysreadout.ui.PageBackdrop
import com.asnidev.sysreadout.data.HomePages
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.key
import com.asnidev.sysreadout.data.EntryStyle
import com.asnidev.sysreadout.data.HAlign
import com.asnidev.sysreadout.data.LogLayout
import com.asnidev.sysreadout.data.VAlign
import com.asnidev.sysreadout.data.Presets
import com.asnidev.sysreadout.ui.LocalStyled
import com.asnidev.sysreadout.ui.crt
import com.asnidev.sysreadout.ui.SysReadoutTheme
import com.asnidev.sysreadout.ui.rememberStyled
import com.asnidev.sysreadout.ui.settings.Page
import com.asnidev.sysreadout.ui.settings.SettingsScreen
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.haze
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update

class MainActivity : ComponentActivity() {

    private val vm: LauncherViewModel by viewModels()
    private var hideStatusBar = false

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        preview(intent)
        setContent {
            val oled by remember { vm.prefs.map { it.oled }.distinctUntilChanged() }.collectAsState(false)
            val hide by remember { vm.prefs.map { it.hideStatusBar }.distinctUntilChanged() }.collectAsState(false)
            // The window shows behind everything while starting and during transitions.
            LaunchedEffect(oled) { window.setBackgroundDrawable(ColorDrawable(if (oled) Color.BLACK else getColor(R.color.bg))) }
            LaunchedEffect(hide) {
                hideStatusBar = hide
                applyStatusBar()
            }
            SysReadoutTheme(oled) { LauncherRoot(vm, this) }
        }
    }

    /**
     * Debug aids: look at a preset (e.g. its CRT effects) or a set of log rows without
     * touching saved settings, open a screen (home/drawer/settings) or a settings page,
     * draw the lock-screen snapshot to cache/snapshot.png instead of the wallpaper, or
     * crash on purpose (`--ez crash true`, twice in a row to try safe mode).
     * Home settings for screenshots, also unsaved: `--es pinned "Phone,Chrome"`,
     * `--es style bare`, `--ez log false`, `--ez clock false`, `--ez date false`,
     * `--es halign center`, `--es valign top`, `--ei pages 3`, `--ez loop true`,
     * `--ez shizuku true`. Force-stopping the app drops all of them.
     */
    private fun preview(intent: Intent?) {
        if (!BuildConfig.DEBUG) return
        if (intent?.getBooleanExtra("crash", false) == true) error("crash requested over adb")
        intent?.getStringExtra("preview")?.let { name ->
            vm.previewTheme = Presets.builtIn.firstOrNull { it.name == name }?.theme
        }
        intent?.getStringExtra("rows")?.let { rows ->
            vm.engine.rowsOverride = if (rows == "none") null else rows.split(',').map { it.trim() }
        }
        if (intent?.getBooleanExtra("snapshot", false) == true) vm.snapshotToFile()
        intent?.getStringExtra("layout")?.let { name ->
            LogLayout.entries.firstOrNull { it.name.equals(name, ignoreCase = true) }.let {
                vm.previewLayout = it
                vm.engine.layoutOverride = it
            }
        }
        intent?.getStringExtra("feed")?.let { edge ->
            val top = when (edge) { "top" -> true; "bottom" -> false; else -> null }
            vm.previewFeedTop = top
            vm.engine.feedTopOverride = top
        }
        intent?.getStringExtra("screen")?.let { name ->
            Screen.entries.firstOrNull { it.name.equals(name, ignoreCase = true) }?.let { vm.screen = it }
        }
        intent?.getStringExtra("pinned")?.let { labels ->
            vm.homePreview.update { it.copy(pinned = if (labels == "none") null else labels.split(',').map(String::trim)) }
        }
        intent?.getStringExtra("style")?.let { name ->
            vm.homePreview.update { it.copy(style = EntryStyle.entries.firstOrNull { e -> e.name.equals(name, ignoreCase = true) }) }
        }
        intent?.getStringExtra("halign")?.let { name ->
            vm.homePreview.update { it.copy(hAlign = HAlign.entries.firstOrNull { e -> e.name.equals(name, ignoreCase = true) }) }
        }
        intent?.getStringExtra("valign")?.let { name ->
            vm.homePreview.update { it.copy(vAlign = VAlign.entries.firstOrNull { e -> e.name.equals(name, ignoreCase = true) }) }
        }
        if (intent?.hasExtra("log") == true) {
            val show = intent.getBooleanExtra("log", true)
            vm.homePreview.update { it.copy(showLog = show) }
        }
        if (intent?.hasExtra("clock") == true) {
            val show = intent.getBooleanExtra("clock", true)
            vm.homePreview.update { it.copy(showClock = show) }
        }
        if (intent?.hasExtra("date") == true) {
            val show = intent.getBooleanExtra("date", true)
            vm.homePreview.update { it.copy(showDate = show) }
        }
        if (intent?.hasExtra("shizuku") == true) {
            val on = intent.getBooleanExtra("shizuku", false)
            vm.homePreview.update { it.copy(shizuku = on) }
        }
        if (intent?.hasExtra("pages") == true) {
            val pages = intent.getIntExtra("pages", 1)
            vm.homePreview.update { it.copy(pages = pages) }
        }
        if (intent?.hasExtra("loop") == true) {
            val loop = intent.getBooleanExtra("loop", false)
            vm.homePreview.update { it.copy(loop = loop) }
        }
        intent?.getStringExtra("page")?.let { name ->
            Page.byName(name)?.let {
                vm.requestedPage = it
                vm.screen = Screen.SETTINGS
            }
        }
    }

    /**
     * Pressing Home while already home closes the drawer or settings; on the home
     * screen itself it goes back to the first page. Coming from another app keeps the page.
     */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val inFront = hasWindowFocus() && (intent.flags and Intent.FLAG_ACTIVITY_BROUGHT_TO_FRONT) == 0
        if (inFront && vm.screen == Screen.HOME) vm.showFirstPage()
        vm.screen = Screen.HOME
        preview(intent)
    }

    override fun onResume() {
        super.onResume()
        vm.repo.refresh()
        vm.shortcuts.refresh() // access to shortcuts starts when SysReadout becomes the home app
        applyStatusBar()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) applyStatusBar()
    }

    /**
     * Hides or shows the status bar as the pref says. With hiding on, a swipe down
     * from the top edge shows the bar again, so the notification panel still opens.
     */
    private fun applyStatusBar() {
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        if (hideStatusBar) {
            controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            controller.hide(WindowInsetsCompat.Type.statusBars())
        } else {
            controller.show(WindowInsetsCompat.Type.statusBars())
        }
    }
}

@Composable
private fun LauncherRoot(vm: LauncherViewModel, activity: ComponentActivity) {
    val prefs by vm.prefs.collectAsState()
    val saved by vm.theme.collectAsState()
    val safe by vm.safeMode.collectAsState()
    // Safe mode draws with the default look: an imported font or CRT shader may be what crashed.
    val theme = (if (safe) Presets.default.theme else vm.previewTheme ?: saved).oled(prefs.oled)
    val styled = rememberStyled(theme, vm.fontsVersion)
    val haze = remember { HazeState() }

    // Light backgrounds need dark status/navigation bar icons.
    LaunchedEffect(styled.background) {
        val transparent = android.graphics.Color.TRANSPARENT
        val bars = if (styled.background.luminance() > 0.5f) {
            SystemBarStyle.light(transparent, transparent)
        } else {
            SystemBarStyle.dark(transparent)
        }
        activity.enableEdgeToEdge(bars, bars)
    }

    // Up here because the backgrounds follow the home pager.
    val pages = HomePages.shownCount(prefs, safe)
    val loop = prefs.loopPages
    val pager = key(pages, loop) {
        remember {
            if (HomePages.swipeActionsActive(pages)) return@remember null
            // Not saveable: the view model holds the page.
            val state = PagerState(HomePages.pagerPage(vm.currentPage, pages, loop)) { if (loop) Int.MAX_VALUE else pages }
            HomePager(state, pages, loop)
        }
    }

    // A launcher never backs out of itself; Back only closes overlays.
    BackHandler { vm.screen = Screen.HOME }

    CompositionLocalProvider(LocalStyled provides styled) {
        val crt = theme.crt
        Box(Modifier.fillMaxSize().background(styled.background)) {
            // With "menu too", one CRT layer covers log + menu; otherwise only the log.
            Box(Modifier.fillMaxSize().then(if (crt.menuToo) Modifier.crt(crt) else Modifier)) {
                Box(Modifier.fillMaxSize().haze(haze).background(styled.background)) {
                    Box(Modifier.fillMaxSize().then(if (crt.menuToo) Modifier else Modifier.crt(crt)).background(styled.background)) {
                        PageBackdrop(vm, pager, Modifier.fillMaxSize())
                        if (prefs.showLog) LogBackdrop(vm, Modifier.fillMaxSize())
                    }
                }
                AnimatedVisibility(vm.screen == Screen.HOME, enter = fadeIn(), exit = fadeOut()) {
                    HomeScreen(vm, haze, pager)
                }
            }
            AnimatedVisibility(
                vm.screen == Screen.DRAWER,
                enter = fadeIn() + slideInVertically { it / 8 },
                exit = fadeOut() + slideOutVertically { it / 8 },
            ) {
                Drawer(vm)
            }
            AnimatedVisibility(vm.screen == Screen.SETTINGS, enter = fadeIn(), exit = fadeOut()) {
                SettingsScreen(vm)
            }
        }
    }
}
