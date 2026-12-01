package com.asnidev.sysreadout.log

/**
 * Text from other apps or the network (notification titles, app labels, DNS names,
 * logcat messages, device names) is shown in the log as one line. A line break or a
 * bidi override in it could fake a log row or reorder the text around it; invisible
 * characters could make a name look like another; a pile of combining marks could
 * draw over the rows above and below.
 */
object SafeText {
    /** Combining marks kept after one base character (enough for real scripts). */
    private const val MAX_MARKS = 2

    /**
     * [s] as one plain line: control characters and line separators become a space;
     * format characters (bidi marks, zero-width characters, soft hyphen, BOM, tags) are
     * removed; at most [MAX_MARKS] combining marks follow a character; runs of spaces
     * become one; the ends are trimmed; and more than [max] characters end with "…"
     * (the result is never longer than [max]).
     */
    fun line(s: String, max: Int = 200): String {
        val out = StringBuilder(minOf(s.length, max + 2))
        var marks = 0
        var i = 0
        while (i < s.length) {
            val cp = s.codePointAt(i)
            i += Character.charCount(cp)
            when (Character.getType(cp)) {
                Character.CONTROL.toInt(), Character.LINE_SEPARATOR.toInt(), Character.PARAGRAPH_SEPARATOR.toInt() -> {
                    out.append(' ')
                    marks = 0
                }
                Character.FORMAT.toInt(), Character.UNASSIGNED.toInt(), Character.PRIVATE_USE.toInt() -> Unit
                Character.NON_SPACING_MARK.toInt(), Character.ENCLOSING_MARK.toInt() ->
                    if (marks++ < MAX_MARKS) out.appendCodePoint(cp)
                else -> {
                    out.appendCodePoint(cp)
                    marks = 0
                }
            }
        }
        val clean = out.toString().replace(SPACES, " ").trim()
        if (clean.length <= max) return clean
        if (max <= 0) return ""
        var cut = max - 1
        if (cut > 0 && clean[cut - 1].isHighSurrogate()) cut-- // do not split a surrogate pair
        return clean.substring(0, cut).trimEnd() + "…"
    }

    private val SPACES = Regex(" {2,}")
}
