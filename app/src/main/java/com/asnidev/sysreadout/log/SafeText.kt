package com.asnidev.sysreadout.log

/**
 * Text from other apps or the network (notification titles, app labels, DNS names,
 * logcat messages, device names) is shown in the log as one line. A line break or a
 * bidi override in it could fake a log row or reorder the text around it.
 */
object SafeText {
    /**
     * [s] as one plain line: control characters and line separators become a space,
     * bidi marks are removed, runs of spaces become one, the ends are trimmed, and
     * more than [max] characters end with "…" (the result is never longer than [max]).
     */
    fun line(s: String, max: Int = 200): String {
        val out = StringBuilder(minOf(s.length, max + 2))
        for (c in s) {
            when {
                isBidi(c) -> Unit
                c.isISOControl() || c == ' ' || c == ' ' || c == '\u0085' -> out.append(' ')
                else -> out.append(c)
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

    private fun isBidi(c: Char) =
        c in '‪'..'‮' || c in '⁦'..'⁩' || c == '‎' || c == '‏'
}
