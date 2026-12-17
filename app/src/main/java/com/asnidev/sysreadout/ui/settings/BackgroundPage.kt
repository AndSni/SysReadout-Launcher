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
    PageBackground.FromTheme -> "theme"
    is PageBackground.Solid -> "colour"
    is PageBackground.Gradient -> "gradient"
    is PageBackground.Image -> "image"
}

/** One row for each home page, and how they change on a swipe. */
@Composable
fun BackgroundsPage(vm: LauncherViewModel, open: (Page) -> Unit) {
    val prefs by vm.prefs.collectAsState()
    Section("page backgrounds")
    (0 until prefs.pageCount.coerceIn(1, HomePages.MAX)).forEach { page ->
        Link("page ${page + 1}", summary(PageBackground.of(prefs.pageBackgrounds, page)) + " ›") {
            open(Page.Background(page))
        }
    }
    if (prefs.pageCount > 1) {
        Cycle("background effect", prefs.backgroundEffect, BackgroundEffect.entries) { v ->
            vm.update { it.copy(backgroundEffect = v) }
        }
        Note("fade: one background turns into the next as you swipe. slide: the backgrounds move with the pages.")
    }
    Note("a page with its own background uses it instead of the theme's, and of oled black. colours and gradients are in your sysreadout backup; image files are not.")
}

private enum class ColorSlot { COLOR, FROM, TO }

@Composable
fun BackgroundPage(vm: LauncherViewModel, page: Int) {
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val prefs by vm.prefs.collectAsState()
    val theme by vm.theme.collectAsState()
    val current = PageBackground.of(prefs.pageBackgrounds, page)
    var picking by remember { mutableStateOf<ColorSlot?>(null) }
    val set = { value: PageBackground -> vm.updatePageBackground(page) { value } }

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

    Preview(vm, if (prefs.oled) theme.oled() else theme, current)

    Section("page ${page + 1}")
    fun mark(on: Boolean) = if (on) "[x]" else "[ ]"
    Link("theme", mark(current == PageBackground.FromTheme)) { set(PageBackground.FromTheme) }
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
        ColorDialog("background colour", initial, onDismiss = { picking = null }) { picked ->
            val c = picked or 0xFF000000L // a page background is never see-through
            picking = null
            vm.updatePageBackground(page) {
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
