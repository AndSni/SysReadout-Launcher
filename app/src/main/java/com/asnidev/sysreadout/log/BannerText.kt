package com.asnidev.sysreadout.log

import android.content.Context
import android.os.BatteryManager
import android.os.Build
import android.os.SystemClock
import android.provider.Settings
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/** Fills `{variables}` in the user's banner text. Unknown names are left as typed. */
object BannerText {

    /** Shown in settings as the list of what can be used. */
    val VARIABLES = listOf(
        "year", "date", "time", "weekday", "device", "model", "maker",
        "android", "api", "kernel", "build", "uptime", "battery",
    )

    /** All a private lock-screen snapshot fills in: nothing that names or identifies the phone. */
    val SAFE_VARIABLES = setOf("year", "date", "time", "weekday", "battery")

    private val PATTERN = Regex("\\{(\\w+)\\}")

    /** With [safeOnly], variables outside [SAFE_VARIABLES] are left out (empty), not filled in. */
    fun render(template: String, context: Context, safeOnly: Boolean = false): List<String> =
        fill(template, safeOnly) { resolve(it, context) }

    /** [render] without Android: [resolve] gives a variable's value, null for an unknown name. */
    fun fill(template: String, safeOnly: Boolean, resolve: (String) -> String?): List<String> {
        if (template.isBlank()) return emptyList()
        val values = HashMap<String, String?>()
        fun value(name: String): String? = values.getOrPut(name) { resolve(name) }
        val lines = template.lines().map { line ->
            PATTERN.replace(line) { m ->
                val name = m.groupValues[1]
                if (safeOnly && name !in SAFE_VARIABLES) "" else value(name) ?: m.value
            }
        }
        return if (safeOnly && lines.all { it.isBlank() }) emptyList() else lines
    }

    private fun resolve(name: String, context: Context): String? = when (name) {
        "year" -> LocalDate.now().year.toString()
        "date" -> LocalDate.now().toString()
        "time" -> LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))
        "weekday" -> LocalDate.now().dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault())
        // The name the user gave the phone (Settings › About), usually its marketing name.
        "device" -> Settings.Global.getString(context.contentResolver, Settings.Global.DEVICE_NAME)
            ?.takeIf { it.isNotBlank() } ?: Build.MODEL
        "model" -> Build.MODEL
        "maker" -> Build.MANUFACTURER
        "android" -> Build.VERSION.RELEASE
        "api" -> Build.VERSION.SDK_INT.toString()
        "kernel" -> System.getProperty("os.version")?.substringBefore('-')
        "build" -> Build.DISPLAY
        "uptime" -> (SystemClock.elapsedRealtime() / 60_000).let { m -> "${m / 1440}d ${m % 1440 / 60}h ${m % 60}m" }
        "battery" -> context.getSystemService(BatteryManager::class.java)
            .getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY).toString() + "%"
        else -> null
    }
}
