package com.asnidev.sysreadout.data

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

enum class GradientShape { LINEAR, CIRCLE }
enum class GradientCenter { CENTER, TOP, BOTTOM }

/** How page backgrounds follow a swipe: a cross-fade, or they move with the pages. */
enum class BackgroundEffect { FADE, SLIDE }

/** What is behind one home page. Colours are opaque ARGB. */
sealed interface PageBackground {
    /** No wallpaper of its own: the theme's background, or for a page the main wallpaper. */
    data object FromTheme : PageBackground

    data class Solid(val color: Long) : PageBackground

    data class Gradient(
        val from: Long,
        val to: Long,
        val shape: GradientShape = GradientShape.LINEAR,
        /** Linear only: 0 runs top to bottom, 90 left to right. */
        val angle: Int = 0,
        /** Circle only. */
        val center: GradientCenter = GradientCenter.CENTER,
        val dim: Int = 0,
    ) : PageBackground

    /** [file] is a file name made by BackgroundImages, never a path. */
    data class Image(val file: String, val dim: Int = 0) : PageBackground

    companion object {
        const val MAX_DIM = 80
        const val DIM_STEP = 5
        const val ANGLE_STEP = 15
        const val NEW_IMAGE_DIM = 40

        // Far above what five entries need; a backup's text is not parsed beyond it.
        private const val MAX_TEXT = 8 * 1024
        private val FILE_NAME = Regex("bg-[0-9a-f-]{36}\\.jpg")

        fun isFileName(name: String): Boolean = FILE_NAME.matches(name)

        fun of(list: List<PageBackground>, page: Int): PageBackground = list.getOrNull(page) ?: FromTheme

        /** [list] with [page] set; a list of only theme pages is the empty list, the default. */
        fun with(list: List<PageBackground>, page: Int, value: PageBackground): List<PageBackground> {
            if (page !in 0 until HomePages.MAX) return list
            val next = List(HomePages.MAX) { if (it == page) value else of(list, it) }
            return if (next.all { it == FromTheme }) emptyList() else next
        }

        fun files(list: List<PageBackground>): Set<String> = list.mapNotNull { (it as? Image)?.file }.toSet()

        /** Every image file in use, also while custom wallpaper is off. */
        fun used(main: PageBackground, pages: List<PageBackground>): Set<String> = files(pages + main)

        /** What to draw on each of the [count] shown pages; empty draws the theme's background everywhere. */
        fun wallpapers(custom: Boolean, main: PageBackground, pages: List<PageBackground>, count: Int): List<PageBackground> {
            if (!custom) return emptyList()
            // With one page, a page's own wallpaper does not apply.
            val list = if (count <= 1) {
                listOf(main)
            } else {
                List(count) { page -> of(pages, page).takeUnless { it == FromTheme } ?: main }
            }
            return if (list.all { it == FromTheme }) emptyList() else list
        }

        /** A newly picked [file]; an image that replaces an image keeps its dim. */
        fun picked(previous: PageBackground, file: String): Image =
            Image(file, (previous as? Image)?.dim ?: NEW_IMAGE_DIM)

        /** [color] darkened by [dim] percent. */
        fun dimmed(color: Long, dim: Int): Long {
            val keep = (100 - dim.coerceIn(0, MAX_DIM)) / 100f
            fun channel(shift: Int) = (((color shr shift) and 0xFF) * keep).roundToInt().toLong() shl shift
            return 0xFF000000L or channel(16) or channel(8) or channel(0)
        }

        /** Start and end (x1, y1, x2, y2) of a linear gradient that covers a [width] by [height] area. */
        fun gradientLine(angle: Int, width: Float, height: Float): FloatArray {
            val a = Math.toRadians(angle.toDouble())
            val dx = sin(a).toFloat()
            val dy = cos(a).toFloat()
            val half = (abs(dx) * width + abs(dy) * height) / 2f
            val cx = width / 2f
            val cy = height / 2f
            return floatArrayOf(cx - dx * half, cy - dy * half, cx + dx * half, cy + dy * half)
        }

        /**
         * The two pages a pager is between, and how far it is from the first to the
         * second (0 to 1). [current] is the pager's page, [offset] its offset fraction.
         */
        fun blend(current: Int, offset: Float, count: Int, loop: Boolean): Blend {
            val from = if (offset < 0f) current - 1 else current
            val fraction = (if (offset < 0f) 1f + offset else offset).coerceIn(0f, 1f)
            fun page(at: Int) = if (loop) HomePages.pageIndex(at, count) else at.coerceIn(0, count - 1)
            return Blend(page(from), page(from + 1), fraction)
        }

        fun encode(list: List<PageBackground>): String =
            JSONArray(List(HomePages.MAX) { toJson(of(list, it)) }).toString()

        /** Untrusted text (a backup): anything broken gives the theme, numbers are clamped. */
        fun decode(text: String): List<PageBackground> {
            if (text.length > MAX_TEXT) return emptyList()
            // runCatching takes the stack overflow of deeply nested text too.
            val root = runCatching { JSONArray(text) }.getOrNull() ?: return emptyList()
            val list = List(HomePages.MAX) { i -> root.optJSONObject(i)?.let(::fromJson) ?: FromTheme }
            return if (list.all { it == FromTheme }) emptyList() else list
        }

        fun encodeOne(background: PageBackground): String = toJson(background).toString()

        /** One entry, as untrusted as [decode]'s text. */
        fun decodeOne(text: String): PageBackground {
            if (text.length > MAX_TEXT) return FromTheme
            return runCatching { JSONObject(text) }.getOrNull()?.let(::fromJson) ?: FromTheme
        }

        private fun toJson(b: PageBackground): JSONObject = when (b) {
            FromTheme -> JSONObject().put("type", "theme")
            is Solid -> JSONObject().put("type", "color").put("color", Theme.hex(b.color))
            is Gradient -> JSONObject().put("type", "gradient")
                .put("from", Theme.hex(b.from)).put("to", Theme.hex(b.to))
                .put("shape", b.shape.name).put("angle", b.angle).put("center", b.center.name)
                .put("dim", b.dim)
            is Image -> JSONObject().put("type", "image").put("file", b.file).put("dim", b.dim)
        }

        private fun fromJson(o: JSONObject): PageBackground? {
            fun color(key: String) = Theme.parseColor(o.optString(key))?.let { it or 0xFF000000L }
            val dim = o.optInt("dim", 0).coerceIn(0, MAX_DIM)
            return when (o.optString("type")) {
                "color" -> color("color")?.let(::Solid)
                "gradient" -> {
                    val from = color("from") ?: return null
                    val to = color("to") ?: return null
                    val angle = (o.optInt("angle", 0).mod(360) + ANGLE_STEP / 2) / ANGLE_STEP * ANGLE_STEP % 360
                    Gradient(
                        from, to,
                        GradientShape.entries.firstOrNull { it.name == o.optString("shape") } ?: GradientShape.LINEAR,
                        angle,
                        GradientCenter.entries.firstOrNull { it.name == o.optString("center") } ?: GradientCenter.CENTER,
                        dim,
                    )
                }
                "image" -> o.optString("file").takeIf(::isFileName)?.let { Image(it, dim) }
                else -> null
            }
        }
    }

    data class Blend(val from: Int, val to: Int, val fraction: Float)
}
