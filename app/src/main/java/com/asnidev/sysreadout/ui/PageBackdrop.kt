package com.asnidev.sysreadout.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import com.asnidev.sysreadout.LauncherViewModel
import com.asnidev.sysreadout.data.BackgroundEffect
import com.asnidev.sysreadout.data.GradientCenter
import com.asnidev.sysreadout.data.GradientShape
import com.asnidev.sysreadout.data.HomePages
import com.asnidev.sysreadout.data.PageBackground
import com.asnidev.sysreadout.system.BackgroundImages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

/** The pager of the home pages, shared by the home screen and the backgrounds behind it. */
class HomePager(val state: PagerState, val pages: Int, val loop: Boolean)

/**
 * The wallpapers, behind the log. Draws nothing while custom wallpaper is off or
 * every page has the theme's background, and nothing in safe mode (an image may be what crashed).
 */
@Composable
fun PageBackdrop(vm: LauncherViewModel, pager: HomePager?, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val prefs by vm.prefs.collectAsState()
    val safe by vm.safeMode.collectAsState()
    val list = PageBackground.wallpapers(
        prefs.customWallpaper, prefs.mainBackground, prefs.pageBackgrounds, HomePages.shownCount(prefs, safe),
    )
    if (safe || list.isEmpty()) return
    val themeColor = LocalStyled.current.background

    val current by remember(pager) {
        derivedStateOf { pager?.let { HomePages.pageIndex(it.state.currentPage, it.pages) } ?: 0 }
    }
    // The page shown and its neighbours, so at most three images are held.
    val near = if (pager == null) {
        listOf(0)
    } else {
        listOf(current, current - 1, current + 1).map {
            if (pager.loop) HomePages.pageIndex(it, pager.pages) else it.coerceIn(0, pager.pages - 1)
        }
    }
    val wanted = PageBackground.files(near.map { PageBackground.of(list, it) })
    val images = remember { mutableStateMapOf<String, ImageBitmap>() }
    LaunchedEffect(wanted) {
        images.keys.retainAll(wanted)
        wanted.filter { it !in images }.forEach { name ->
            withContext(Dispatchers.IO) { BackgroundImages.load(context, name) }
                ?.let { images[name] = it.asImageBitmap() }
        }
    }

    Canvas(modifier) {
        fun draw(page: Int, alpha: Float, fillTheme: Boolean) {
            val background = PageBackground.of(list, page)
            val image = (background as? PageBackground.Image)?.let { images[it.file] }
            val empty = background == PageBackground.FromTheme || (background is PageBackground.Image && image == null)
            // Under it is the theme's background already; it is only painted to fade over another page.
            if (empty) {
                if (fillTheme) drawRect(themeColor, alpha = alpha)
            } else {
                drawBackground(background, image, alpha)
            }
        }
        if (pager == null) {
            draw(0, 1f, false)
            return@Canvas
        }
        // Read here, so a swipe only redraws.
        val blend = PageBackground.blend(
            pager.state.currentPage, pager.state.currentPageOffsetFraction, pager.pages, pager.loop,
        )
        // The same wallpaper on both pages stays still: sliding copies of it would show a seam.
        if (blend.fraction == 0f || PageBackground.of(list, blend.from) == PageBackground.of(list, blend.to)) {
            draw(blend.from, 1f, false)
        } else if (prefs.backgroundEffect == BackgroundEffect.FADE) {
            draw(blend.from, 1f, false)
            draw(blend.to, blend.fraction, true)
        } else {
            val step = if (layoutDirection == LayoutDirection.Rtl) -size.width else size.width
            translate(left = -blend.fraction * step) { draw(blend.from, 1f, false) }
            translate(left = (1f - blend.fraction) * step) { draw(blend.to, 1f, false) }
        }
    }
}

/** Fills the drawing area with [background]; the theme's (and an image not loaded) draws nothing. */
fun DrawScope.drawBackground(background: PageBackground, image: ImageBitmap?, alpha: Float = 1f) {
    when (background) {
        PageBackground.FromTheme -> Unit
        is PageBackground.Solid -> drawRect(Color(background.color), alpha = alpha)
        is PageBackground.Gradient -> {
            val colors = listOf(background.from, background.to).map { Color(PageBackground.dimmed(it, background.dim)) }
            val brush = if (background.shape == GradientShape.LINEAR) {
                val (x1, y1, x2, y2) = PageBackground.gradientLine(background.angle, size.width, size.height)
                Brush.linearGradient(colors, start = Offset(x1, y1), end = Offset(x2, y2))
            } else {
                val y = when (background.center) {
                    GradientCenter.CENTER -> size.height / 2f
                    GradientCenter.TOP -> 0f
                    GradientCenter.BOTTOM -> size.height
                }
                // Out to the farthest corner.
                val radius = hypot(size.width / 2f, max(y, size.height - y)).coerceAtLeast(1f)
                Brush.radialGradient(colors, center = Offset(size.width / 2f, y), radius = radius)
            }
            drawRect(brush, size = Size(size.width, size.height), alpha = alpha)
        }
        is PageBackground.Image -> {
            if (image == null || size.width < 1f || size.height < 1f) return
            // Center crop: the screen may have turned since the image was picked.
            val scale = max(size.width / image.width, size.height / image.height)
            val w = (size.width / scale).roundToInt().coerceIn(1, image.width)
            val h = (size.height / scale).roundToInt().coerceIn(1, image.height)
            drawImage(
                image,
                srcOffset = IntOffset((image.width - w) / 2, (image.height - h) / 2),
                srcSize = IntSize(w, h),
                dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
                alpha = alpha,
                // Dimming the image itself keeps a cross-fade between pages exact.
                colorFilter = if (background.dim > 0) {
                    ColorFilter.tint(Color.Black.copy(alpha = background.dim / 100f), BlendMode.SrcAtop)
                } else {
                    null
                },
            )
        }
    }
}
