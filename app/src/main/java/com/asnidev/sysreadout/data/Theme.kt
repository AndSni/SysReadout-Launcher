package com.asnidev.sysreadout.data

import org.json.JSONArray
import org.json.JSONObject

enum class TextCase {
    AS_IS, LOWER, UPPER;

    fun apply(s: String): String = when (this) {
        AS_IS -> s
        LOWER -> s.lowercase()
        UPPER -> s.uppercase()
    }
}

enum class StyleElement(val title: String) {
    CLOCK("clock"), DATE("date"), MENU("menu entries"), DRAWER("drawer"), LOG("log"), BANNER("banner")
}

/**
 * CRT screen effects, each 0..1. Glow, scanlines and vignette work everywhere;
 * curvature and fringe need Android 13's shaders. Flicker and grain redraw
 * continuously, so they cost battery and default to off.
 */
data class Crt(
    val glow: Float = 0f,
    val scanlines: Float = 0f,
    val curvature: Float = 0f,
    val vignette: Float = 0f,
    val fringe: Float = 0f,
    val flicker: Float = 0f,
    val grain: Float = 0f,
    /** Also run the menu, clock and date through the effects, not just the log. */
    val menuToo: Boolean = false,
) {
    val isOff: Boolean get() = glow + scanlines + curvature + vignette + fringe + flicker + grain == 0f
    val animated: Boolean get() = flicker > 0f || grain > 0f

    fun toJson(): JSONObject = JSONObject()
        .put("glow", glow.toDouble()).put("scanlines", scanlines.toDouble()).put("curvature", curvature.toDouble())
        .put("vignette", vignette.toDouble()).put("fringe", fringe.toDouble()).put("flicker", flicker.toDouble())
        .put("grain", grain.toDouble()).put("menuToo", menuToo)

    companion object {
        fun fromJson(o: JSONObject?): Crt {
            val d = Crt()
            if (o == null) return d
            // coerceIn lets NaN through: a non-number from a file falls back instead.
            fun f(key: String, def: Float) =
                o.optDouble(key, def.toDouble()).takeIf { it.isFinite() }?.toFloat()?.coerceIn(0f, 1f) ?: def
            return Crt(
                glow = f("glow", d.glow), scanlines = f("scanlines", d.scanlines), curvature = f("curvature", d.curvature),
                vignette = f("vignette", d.vignette), fringe = f("fringe", d.fringe), flicker = f("flicker", d.flicker),
                grain = f("grain", d.grain), menuToo = o.optBoolean("menuToo", d.menuToo),
            )
        }
    }
}

/** Typography and colour of one element. [color] is ARGB. */
data class TextSpec(
    val font: String,
    val size: Float,
    val bold: Boolean = false,
    val spacing: Float = 0f, // em
    /** Space between rows, as a multiple of [size]; null is automatic: the font's own spacing, as before 0.3.1. */
    val lineHeight: Float? = null,
    val case: TextCase = TextCase.AS_IS,
    val color: Long,
)

data class Theme(
    val background: Long,
    val accent: Long,
    val backing: Long,
    val clock: TextSpec,
    val date: TextSpec,
    val menu: TextSpec,
    val drawer: TextSpec,
    val log: TextSpec,
    val banner: TextSpec = log,
    /** Put before each menu entry; `{n}` becomes the entry's position. */
    val prefix: String = "",
    val crt: Crt = Crt(),
) {
    fun spec(e: StyleElement): TextSpec = when (e) {
        StyleElement.CLOCK -> clock
        StyleElement.DATE -> date
        StyleElement.MENU -> menu
        StyleElement.DRAWER -> drawer
        StyleElement.LOG -> log
        StyleElement.BANNER -> banner
    }

    fun with(e: StyleElement, s: TextSpec): Theme = when (e) {
        StyleElement.CLOCK -> copy(clock = s)
        StyleElement.DATE -> copy(date = s)
        StyleElement.MENU -> copy(menu = s)
        StyleElement.DRAWER -> copy(drawer = s)
        StyleElement.LOG -> copy(log = s)
        StyleElement.BANNER -> copy(banner = s)
    }

    /** This theme on a pure black background (OLED mode); text, accent and backing keep their colours. */
    fun oled(on: Boolean = true): Theme = if (on) copy(background = OLED_BLACK) else this

    /** Swaps every use of a font, e.g. after the user deletes an imported one. */
    fun replacingFont(old: String, new: String): Theme =
        StyleElement.entries.fold(this) { t, e ->
            val s = t.spec(e)
            if (s.font == old) t.with(e, s.copy(font = new)) else t
        }

    fun toJson(): JSONObject = JSONObject()
        .put("background", hex(background))
        .put("accent", hex(accent))
        .put("backing", hex(backing))
        .put("prefix", prefix)
        .put("crt", crt.toJson())
        .apply { StyleElement.entries.forEach { put(it.name.lowercase(), spec(it).toJson()) } }

    companion object {
        const val OLED_BLACK = 0xFF000000

        /** Missing or malformed fields fall back to [fallback], so old saves keep loading. */
        fun fromJson(o: JSONObject, fallback: Theme = Presets.default.theme): Theme {
            var t = fallback.copy(
                background = color(o.optString("background"), fallback.background),
                accent = color(o.optString("accent"), fallback.accent),
                backing = color(o.optString("backing"), fallback.backing),
                prefix = o.optString("prefix", fallback.prefix),
                crt = if (o.has("crt")) Crt.fromJson(o.optJSONObject("crt")) else fallback.crt,
            )
            StyleElement.entries.forEach { e ->
                o.optJSONObject(e.name.lowercase())?.let { t = t.with(e, specFromJson(it, fallback.spec(e))) }
            }
            // Saved before the banner existed: style it like that theme's log.
            if (!o.has(StyleElement.BANNER.name.lowercase())) t = t.copy(banner = t.log)
            return t
        }

        fun hex(c: Long): String = "#%08X".format(c and 0xFFFFFFFFL)

        /** Accepts #RRGGBB or #AARRGGBB. */
        fun parseColor(s: String): Long? {
            val h = s.trim().removePrefix("#")
            val v = h.toLongOrNull(16) ?: return null
            return when (h.length) {
                6 -> 0xFF000000L or v
                8 -> v
                else -> null
            }
        }

        private fun color(s: String, fallback: Long) = parseColor(s) ?: fallback

        private fun TextSpec.toJson(): JSONObject = JSONObject()
            .put("font", font)
            .put("size", size.toDouble())
            .put("bold", bold)
            .put("spacing", spacing.toDouble())
            .put("case", case.name)
            .put("color", hex(color))
            .apply { lineHeight?.let { put("lineHeight", it.toDouble()) } }

        /** The limits of the size and spacing steppers in the settings. */
        const val MIN_SIZE = 6f
        const val MAX_SIZE = 160f
        const val MIN_SPACING = -0.10f
        const val MAX_SPACING = 0.50f
        const val MIN_LINE_HEIGHT = 0.9f
        const val MAX_LINE_HEIGHT = 2.0f
        /** The factor automatic spacing was written with, and where the line spacing stepper starts. */
        const val DEFAULT_LINE_HEIGHT = 1.25f

        /** A number from [o], limited to [min]..[max]; [fallback] when it is missing or not finite. */
        private fun limited(o: JSONObject, key: String, fallback: Float, min: Float, max: Float): Float {
            val v = o.optDouble(key, fallback.toDouble())
            return if (v.isFinite()) v.coerceIn(min.toDouble(), max.toDouble()).toFloat() else fallback
        }

        /** The saved line height; no key (or a broken value) keeps [fallback], null being automatic. */
        private fun lineHeight(o: JSONObject, fallback: Float?): Float? {
            if (!o.has("lineHeight") || o.isNull("lineHeight")) return fallback
            val v = o.optDouble("lineHeight", Double.NaN)
            return if (v.isFinite()) v.coerceIn(MIN_LINE_HEIGHT.toDouble(), MAX_LINE_HEIGHT.toDouble()).toFloat() else fallback
        }

        private fun specFromJson(o: JSONObject, f: TextSpec) = TextSpec(
            font = o.optString("font", f.font),
            size = limited(o, "size", f.size, MIN_SIZE, MAX_SIZE),
            bold = o.optBoolean("bold", f.bold),
            spacing = limited(o, "spacing", f.spacing, MIN_SPACING, MAX_SPACING),
            lineHeight = lineHeight(o, f.lineHeight),
            case = runCatching { TextCase.valueOf(o.optString("case")) }.getOrDefault(f.case),
            color = color(o.optString("color"), f.color),
        )
    }
}

data class Preset(val name: String, val theme: Theme)

fun List<Preset>.toJson(): String =
    JSONArray().apply { forEach { put(JSONObject().put("name", it.name).put("theme", it.theme.toJson())) } }.toString()

fun presetsFromJson(s: String?): List<Preset> = runCatching {
    val a = JSONArray(s ?: return emptyList())
    (0 until a.length()).map { i ->
        val o = a.getJSONObject(i)
        Preset(o.getString("name"), Theme.fromJson(o.getJSONObject("theme")))
    }
}.getOrDefault(emptyList())

object Presets {
    private fun spec(font: String, size: Float, color: Long, case: TextCase = TextCase.AS_IS, bold: Boolean = false, spacing: Float = 0f) =
        TextSpec(font = font, size = size, bold = bold, spacing = spacing, case = case, color = color)

    val default = Preset(
        "sysreadout",
        Theme(
            background = 0xFF050807, accent = 0xFF3DDC84, backing = 0xFF050807,
            clock = spec("system-mono", 48f, 0xFFE8ECE9),
            date = spec("system-mono", 16f, 0xFF8A938D, TextCase.LOWER),
            menu = spec("system-mono", 20f, 0xFFE8ECE9),
            drawer = spec("system-mono", 20f, 0xFFE8ECE9),
            log = spec("system-mono", 11f, 0xFF3DDC84),
        ),
    )

    /** P1 green phosphor, the classic monochrome terminal, with the full CRT treatment. */
    val greenP1 = Preset(
        "green p1",
        Theme(
            background = 0xFF020E05, accent = 0xFF1AFF80, backing = 0xFF031A09,
            clock = spec("vt323", 88f, 0xFF1AFF80),
            date = spec("vt323", 26f, 0xFF12B85C, TextCase.UPPER, spacing = 0.05f),
            menu = spec("vt323", 32f, 0xFF1AFF80, TextCase.UPPER, spacing = 0.04f),
            drawer = spec("vt323", 30f, 0xFF1AFF80, TextCase.UPPER),
            log = spec("vt323", 16f, 0xFF16D96C),
            banner = spec("vt323", 20f, 0xFF1AFF80, TextCase.UPPER),
            prefix = "> ",
            crt = Crt(glow = 0.6f, scanlines = 0.45f, curvature = 0.35f, vignette = 0.6f, fringe = 0.2f, menuToo = true),
        ),
    )

    val amber = Preset(
        "amber p3",
        Theme(
            background = 0xFF0E0800, accent = 0xFFFFB000, backing = 0xFF140C00,
            clock = spec("px437-vga", 60f, 0xFFFFB000),
            date = spec("px437-vga", 16f, 0xFFB37B00, TextCase.UPPER),
            menu = spec("px437-vga", 22f, 0xFFFFB000),
            drawer = spec("px437-vga", 22f, 0xFFFFB000),
            log = spec("px437-vga", 12f, 0xFFE09A00),
            banner = spec("px437-vga", 14f, 0xFFFFB000, TextCase.UPPER),
            prefix = "C:\\> ",
            crt = Crt(glow = 0.5f, scanlines = 0.5f, curvature = 0.25f, vignette = 0.5f, menuToo = true),
        ),
    )

    val paper = Preset(
        "paper p4",
        Theme(
            background = 0xFF0A0C10, accent = 0xFFE8F0FF, backing = 0xFF0A0C10,
            clock = spec("ibm-plex-mono", 52f, 0xFFE8F0FF),
            date = spec("ibm-plex-mono", 15f, 0xFF7F8AA3, TextCase.LOWER),
            menu = spec("ibm-plex-mono", 20f, 0xFFE8F0FF),
            drawer = spec("ibm-plex-mono", 20f, 0xFFE8F0FF),
            log = spec("ibm-plex-mono", 10.5f, 0xFF8FA3C8),
            crt = Crt(glow = 0.25f, scanlines = 0.2f, vignette = 0.3f),
        ),
    )

    val minimal = Preset(
        "minimal",
        Theme(
            background = 0xFF000000, accent = 0xFFFFFFFF, backing = 0xFF000000,
            clock = spec("jetbrains-mono", 44f, 0xFFFFFFFF),
            date = spec("jetbrains-mono", 14f, 0xFF7A7A7A, TextCase.LOWER),
            menu = spec("jetbrains-mono", 22f, 0xFFFFFFFF, TextCase.LOWER),
            drawer = spec("jetbrains-mono", 20f, 0xFFFFFFFF, TextCase.LOWER),
            log = spec("jetbrains-mono", 10f, 0xFF4A4A4A),
        ),
    )

    val arcade = Preset(
        "arcade",
        Theme(
            background = 0xFF0B0221, accent = 0xFFFF3EA5, backing = 0xFF12052E,
            clock = spec("press-start", 34f, 0xFFFF3EA5),
            date = spec("silkscreen", 16f, 0xFF7A5CFF, TextCase.UPPER),
            menu = spec("press-start", 14f, 0xFF00F0FF, TextCase.UPPER),
            drawer = spec("silkscreen", 20f, 0xFF00F0FF, TextCase.UPPER),
            log = spec("silkscreen", 11f, 0xFF7A5CFF),
            prefix = "{n} ",
        ),
    )

    val lime = Preset(
        "lime",
        Theme(
            background = 0xFF0A0A0A, accent = 0xFFB4FF39, backing = 0xFF0A0A0A,
            clock = spec("major-mono", 46f, 0xFFB4FF39),
            date = spec("space-mono", 14f, 0xFF6E7B5A, TextCase.LOWER),
            menu = spec("major-mono", 22f, 0xFFE6F5CC),
            drawer = spec("space-mono", 19f, 0xFFE6F5CC, TextCase.LOWER),
            log = spec("space-mono", 10f, 0xFF5E6B48),
            prefix = "./",
        ),
    )

    /** Hot pink and sunset orange on a night-purple grid, glowing like neon. */
    val synthwave = Preset(
        "synthwave",
        Theme(
            background = 0xFF140A26, accent = 0xFFFF2E97, backing = 0xFF1E0F38,
            clock = spec("share-tech-mono", 64f, 0xFFFF2E97, spacing = 0.06f),
            date = spec("share-tech-mono", 16f, 0xFFFF9E3D, TextCase.UPPER, spacing = 0.2f),
            menu = spec("share-tech-mono", 22f, 0xFF44E1FF, TextCase.UPPER, spacing = 0.08f),
            drawer = spec("share-tech-mono", 21f, 0xFF44E1FF, TextCase.UPPER),
            log = spec("share-tech-mono", 11f, 0xFFB46CFF),
            banner = spec("share-tech-mono", 14f, 0xFFFF9E3D, TextCase.UPPER, spacing = 0.15f),
            prefix = "// ",
            crt = Crt(glow = 0.7f, scanlines = 0.15f, vignette = 0.45f, fringe = 0.3f, menuToo = true),
        ),
    )

    /** P7 blue-white phosphor on a radar-room navy, with a slow cold glow. */
    val iceP7 = Preset(
        "ice p7",
        Theme(
            background = 0xFF020A14, accent = 0xFF9FE8FF, backing = 0xFF041424,
            clock = spec("vt323", 84f, 0xFFCFF4FF),
            date = spec("vt323", 24f, 0xFF5FA8C8, TextCase.UPPER, spacing = 0.05f),
            menu = spec("vt323", 30f, 0xFF9FE8FF, TextCase.UPPER, spacing = 0.04f),
            drawer = spec("vt323", 28f, 0xFF9FE8FF, TextCase.UPPER),
            log = spec("vt323", 15f, 0xFF6CC6E8),
            banner = spec("vt323", 20f, 0xFFCFF4FF, TextCase.UPPER),
            prefix = "] ",
            crt = Crt(glow = 0.55f, scanlines = 0.4f, curvature = 0.3f, vignette = 0.55f, fringe = 0.15f, menuToo = true),
        ),
    )

    /** Submarine battle stations: everything red, nothing that ruins night vision. */
    val redAlert = Preset(
        "red alert",
        Theme(
            background = 0xFF0C0000, accent = 0xFFFF2A1A, backing = 0xFF180200,
            clock = spec("px437-vga", 64f, 0xFFFF2A1A),
            date = spec("px437-vga", 16f, 0xFF9E1A10, TextCase.UPPER),
            menu = spec("px437-vga", 22f, 0xFFFF5040, TextCase.UPPER),
            drawer = spec("px437-vga", 22f, 0xFFFF5040, TextCase.UPPER),
            log = spec("px437-vga", 12f, 0xFFC81E12),
            banner = spec("px437-vga", 14f, 0xFFFF2A1A, TextCase.UPPER),
            prefix = "! ",
            crt = Crt(glow = 0.5f, scanlines = 0.55f, vignette = 0.65f, flicker = 0.1f, menuToo = true),
        ),
    )

    /** A teletype printout: warm ink on old coffee-stained paper, no glass at all. */
    val teletype = Preset(
        "teletype",
        Theme(
            background = 0xFF1A140C, accent = 0xFFE9C58A, backing = 0xFF241B10,
            clock = spec("ibm-plex-mono", 50f, 0xFFF2E3C6, bold = true),
            date = spec("ibm-plex-mono", 15f, 0xFFA08A66, TextCase.LOWER),
            menu = spec("ibm-plex-mono", 20f, 0xFFF2E3C6),
            drawer = spec("ibm-plex-mono", 20f, 0xFFF2E3C6),
            log = spec("ibm-plex-mono", 10.5f, 0xFF9C8259),
            banner = spec("ibm-plex-mono", 12f, 0xFFE9C58A, TextCase.UPPER, spacing = 0.1f),
            prefix = "- ",
            crt = Crt(grain = 0.25f, vignette = 0.35f),
        ),
    )

    /** Pastel candy-shop pixels: bubblegum, mint and lemon. */
    val bubblegum = Preset(
        "bubblegum",
        Theme(
            background = 0xFF1C1424, accent = 0xFFFF8FD8, backing = 0xFF281C34,
            clock = spec("press-start", 32f, 0xFFFF8FD8),
            date = spec("silkscreen", 16f, 0xFFFFE680, TextCase.LOWER),
            menu = spec("silkscreen", 22f, 0xFF8FFFD2, TextCase.LOWER),
            drawer = spec("silkscreen", 20f, 0xFF8FFFD2, TextCase.LOWER),
            log = spec("silkscreen", 11f, 0xFFC8A0FF),
            banner = spec("silkscreen", 14f, 0xFFFF8FD8, TextCase.UPPER),
            prefix = "* ",
            crt = Crt(glow = 0.35f),
        ),
    )

    val builtIn = listOf(default, greenP1, amber, paper, minimal, arcade, lime, synthwave, iceP7, redAlert, teletype, bubblegum)

    /** Choices offered for the menu-entry prefix. */
    val prefixes = listOf("", "> ", "$ ", "./", "- ", "• ", "~/", "C:\\> ", "[{n}] ", "{n}. ", "{n} ", "// ", "] ", "! ", "* ")
}
