package com.asnidev.sysreadout.ui.settings

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.asnidev.sysreadout.LauncherViewModel
import com.asnidev.sysreadout.data.BackgroundEffect
import com.asnidev.sysreadout.data.GradientCenter
import com.asnidev.sysreadout.data.GradientShape
import com.asnidev.sysreadout.data.HomePages
import com.asnidev.sysreadout.data.PageBackground
import com.asnidev.sysreadout.system.BackgroundImages
import com.asnidev.sysreadout.ui.drawBackground
import com.asnidev.sysreadout.ui.toLinedStyle
import com.asnidev.sysreadout.ui.toStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private fun summary(b: PageBackground) = when (b) {
    PageBackground.FromTheme -> "main"
    is PageBackground.Solid -> "colour"
    is PageBackground.Gradient -> "gradient"
    is PageBackground.Image -> "image"
}

/** How many home pages there are, how they change, and the wallpaper of each. */
@Composable
fun PageConfigPage(vm: LauncherViewModel, open: (Page) -> Unit) {
    val prefs by vm.prefs.collectAsState()
    Section("pages")
    if (!prefs.pagesEnabled) {
        Note("pages are off; switch on \"enable pages\" on the main settings page.")
        return
    }
    val pages = HomePages.shownCount(prefs, safeMode = false)
    val addPages = { delta: Int -> vm.update { it.copy(pageCount = (it.pageCount + delta).coerceIn(2, HomePages.MAX)) } }
    Stepper("pages", "$pages", onMinus = { addPages(-1) }, onPlus = { addPages(1) })
    Toggle("loop pages", prefs.loopPages) { v -> vm.update { it.copy(loopPages = v) } }
    Toggle("page indicator", prefs.pageIndicator) { v -> vm.update { it.copy(pageIndicator = v) } }
    if (prefs.showClock || prefs.showDate) {
        val on = if (prefs.clockPage in 1..pages) prefs.clockPage else 0
        val choose = { delta: Int -> vm.update { it.copy(clockPage = (on + delta).coerceIn(0, pages)) } }
        Stepper("clock and date on", if (on == 0) "all pages" else "page $on", onMinus = { choose(-1) }, onPlus = { choose(1) })
    }
    Cycle("background effect", prefs.backgroundEffect, BackgroundEffect.entries) { v ->
        vm.update { it.copy(backgroundEffect = v) }
    }
    Note("fade: one wallpaper turns into the next as you swipe. slide: the wallpapers move with the pages.")

    Section("wallpapers")
    if (prefs.customWallpaper) {
        (0 until pages).forEach { page ->
            Link("page ${page + 1}", summary(PageBackground.of(prefs.pageBackgrounds, page)) + " ›") {
                open(Page.Background(page))
            }
        }
        Note("a page set to main shows the main wallpaper (appearance › wallpaper). colours and gradients are in your sysreadout backup; image files are not.")
    } else {
        Note("custom wallpaper is off, so every page has the preset's background.")
        Link("appearance") { open(Page.Appearance) }
    }
}

private enum class ColorSlot { COLOR, FROM, TO }

@Composable
fun BackgroundPage(vm: LauncherViewModel, page: Int?) {
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val prefs by vm.prefs.collectAsState()
    val theme by vm.theme.collectAsState()
    val current = if (page == null) prefs.mainBackground else PageBackground.of(prefs.pageBackgrounds, page)
    var picking by remember { mutableStateOf<ColorSlot?>(null) }
    val set = { value: PageBackground -> vm.updateBackground(page) { value } }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            // The whole window: what the background will cover.
            val width = view.rootView.width
            val height = view.rootView.height
            scope.launch {
                if (!vm.importBackground(uri, page, width, height)) {
                    Toast.makeText(context, "couldn't use that image", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }
    val pickImage = {
        picker.launchOr(
            context,
            "no app to pick an image with",
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
        )
    }

    // A page without its own wallpaper shows the main one.
    val shown = if (page != null && current == PageBackground.FromTheme) prefs.mainBackground else current
    Preview(vm, if (prefs.oled) theme.oled() else theme, shown)

    Section(if (page == null) "wallpaper" else "page ${page + 1}")
    if (!prefs.customWallpaper) Note("custom wallpaper is off; switch it on under appearance.")
    fun mark(on: Boolean) = if (on) "[x]" else "[ ]"
    Link(if (page == null) "theme colour" else "main", mark(current == PageBackground.FromTheme)) { set(PageBackground.FromTheme) }
    Link("colour", mark(current is PageBackground.Solid)) {
        if (current !is PageBackground.Solid) set(PageBackground.Solid(theme.background or 0xFF000000L))
    }
    Link("gradient", mark(current is PageBackground.Gradient)) {
        if (current !is PageBackground.Gradient) {
            set(PageBackground.Gradient(theme.background or 0xFF000000L, PageBackground.dimmed(theme.accent, 70)))
        }
    }
    Link("image", mark(current is PageBackground.Image)) { if (current !is PageBackground.Image) pickImage() }

    @Composable
    fun dimStepper(dim: Int, with: (Int) -> PageBackground) {
        val step = { delta: Int -> set(with((dim + delta).coerceIn(0, PageBackground.MAX_DIM))) }
        Stepper("dim", "$dim%", { step(-PageBackground.DIM_STEP) }) { step(PageBackground.DIM_STEP) }
    }

    when (current) {
        PageBackground.FromTheme -> Unit
        is PageBackground.Solid -> ColorRow("colour", current.color) { picking = ColorSlot.COLOR }
        is PageBackground.Gradient -> {
            Cycle("shape", current.shape, GradientShape.entries) { set(current.copy(shape = it)) }
            ColorRow("colour 1", current.from) { picking = ColorSlot.FROM }
            ColorRow("colour 2", current.to) { picking = ColorSlot.TO }
            if (current.shape == GradientShape.LINEAR) {
                val turn = { delta: Int -> set(current.copy(angle = (current.angle + delta).mod(360))) }
                Stepper("angle", "${current.angle}°", { turn(-PageBackground.ANGLE_STEP) }) { turn(PageBackground.ANGLE_STEP) }
            } else {
                Cycle("center", current.center, GradientCenter.entries) { set(current.copy(center = it)) }
            }
            dimStepper(current.dim) { current.copy(dim = it) }
        }
        is PageBackground.Image -> {
            Link("choose another image") { pickImage() }
            dimStepper(current.dim) { current.copy(dim = it) }
            Note("the image is cropped to the screen as you hold it now; sysreadout keeps its own copy.")
        }
    }

    picking?.let { which ->
        val initial = when (current) {
            is PageBackground.Solid -> current.color
            is PageBackground.Gradient -> if (which == ColorSlot.TO) current.to else current.from
            else -> theme.background
        }
        ColorDialog("wallpaper colour", initial, onDismiss = { picking = null }) { picked ->
            val c = picked or 0xFF000000L // a page background is never see-through
            picking = null
            vm.updateBackground(page) {
                when {
                    it is PageBackground.Solid && which == ColorSlot.COLOR -> it.copy(color = c)
                    it is PageBackground.Gradient && which == ColorSlot.FROM -> it.copy(from = c)
                    it is PageBackground.Gradient && which == ColorSlot.TO -> it.copy(to = c)
                    else -> it
                }
            }
        }
    }
}

/** The background with a menu entry and a log line on it, to judge readability. */
@Composable
private fun Preview(vm: LauncherViewModel, theme: com.asnidev.sysreadout.data.Theme, background: PageBackground) {
    val context = LocalContext.current
    val file = (background as? PageBackground.Image)?.file
    // A small copy is enough here; the full one is already held behind the settings.
    val image by produceState<ImageBitmap?>(null, file) {
        value = file?.let { name ->
            withContext(Dispatchers.IO) { BackgroundImages.load(context, name, sample = 4)?.asImageBitmap() }
        }
    }
    val menu = remember(theme.menu, vm.fontsVersion) { theme.menu.toStyle(context) }
    val log = remember(theme.log, vm.fontsVersion) { theme.log.toLinedStyle(context) }
    Box(
        Modifier.fillMaxWidth().padding(vertical = 12.dp).height(220.dp).background(Color(theme.background)).clipToBounds(),
    ) {
        Canvas(Modifier.matchParentSize()) { drawBackground(background, image) }
        Column(Modifier.align(Alignment.CenterStart).padding(12.dp)) {
            Text(theme.log.case.apply("mem   1.2G/2.4G avail  51% used"), style = log, maxLines = 1, overflow = TextOverflow.Clip)
            Text(theme.menu.case.apply("Firefox"), style = menu, maxLines = 1, modifier = Modifier.padding(top = 12.dp))
        }
    }
}
