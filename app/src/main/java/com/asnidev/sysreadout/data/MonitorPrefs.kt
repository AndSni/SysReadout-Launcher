package com.asnidev.sysreadout.data

import org.json.JSONObject

enum class ProcSort { CPU, MEM }

/** Where shell access comes from when it's on. */
enum class ShellBackend(val title: String) { SHIZUKU("shizuku"), ROOT("root") }

/** What the system monitor shows. Tables whose data source isn't available stay hidden. */
data class MonitorPrefs(
    /** Use Shizuku at all. Off: no Shizuku code runs and its tables, rows and events stay hidden. */
    val shizuku: Boolean = false,
    /** Shell access through Shizuku or through root; only used while [shizuku] is on. */
    val backend: ShellBackend = ShellBackend.SHIZUKU,
    /** The one-time log tip about what Shizuku adds has been shown. */
    val shizukuTip: Boolean = false,
    val procs: Boolean = true,
    val procSort: ProcSort = ProcSort.CPU,
    val procRows: Int = 6,
    val appsOnly: Boolean = false,
    val conns: Boolean = true,
    val connRows: Int = 6,
    val resolveHosts: Boolean = true,
    val screenTime: Boolean = true,
    val screenRows: Int = 4,
    val traffic: Boolean = false,
    val trafficRows: Int = 4,
    val wakelocks: Boolean = true,
    val wakeRows: Int = 4,
    /** The optional local-VPN DNS monitor: real hostnames per app. */
    val dnsVpn: Boolean = false,
    val evDns: Boolean = true,
    val evLogcat: Boolean = true,
    val logcatWarnings: Boolean = false,
    val evNotif: Boolean = true,
    val notifTitles: Boolean = false,
    val notifTable: Boolean = true,
    val notifRows: Int = 4,
    val battery: Boolean = false,
    val batteryRows: Int = 5,
    val evApps: Boolean = true,
    val evServices: Boolean = true,
    val evScreen: Boolean = false,
    val evProcs: Boolean = true,
    val evConns: Boolean = true,
    val evSystem: Boolean = true,
    val intervalSec: Int = 5,
) {
    fun toJson(): String = JSONObject()
        .put("shizuku", shizuku).put("backend", backend.name).put("shizukuTip", shizukuTip)
        .put("procs", procs).put("procSort", procSort.name).put("procRows", procRows).put("appsOnly", appsOnly)
        .put("conns", conns).put("connRows", connRows).put("resolveHosts", resolveHosts)
        .put("screenTime", screenTime).put("screenRows", screenRows)
        .put("traffic", traffic).put("trafficRows", trafficRows)
        .put("wakelocks", wakelocks).put("wakeRows", wakeRows)
        .put("dnsVpn", dnsVpn).put("evDns", evDns)
        .put("evLogcat", evLogcat).put("logcatWarnings", logcatWarnings)
        .put("evNotif", evNotif).put("notifTitles", notifTitles).put("notifTable", notifTable).put("notifRows", notifRows)
        .put("battery", battery).put("batteryRows", batteryRows)
        .put("evApps", evApps).put("evServices", evServices).put("evScreen", evScreen)
        .put("evProcs", evProcs).put("evConns", evConns).put("evSystem", evSystem)
        .put("intervalSec", intervalSec)
        .toString()

    companion object {
        val INTERVALS = listOf(2, 5, 10, 30)
        /** The most rows a table can be set to in settings; also enforced on read (e.g. a hand-edited backup). */
        const val MAX_ROWS = 30

        /**
         * Monitor settings [json] as a restored backup may write them: with root as the
         * method, shell access comes back switched off, so a backup file can never make
         * SysReadout ask for root by itself. Anything else stays exactly as it was.
         */
        fun restorable(json: String): String {
            val o = runCatching { JSONObject(json) }.getOrNull() ?: return json
            if (fromJson(json).let { it.backend != ShellBackend.ROOT || !it.shizuku }) return json
            return o.put("shizuku", false).toString()
        }

        fun fromJson(s: String?): MonitorPrefs {
            val d = MonitorPrefs()
            val o = runCatching { JSONObject(s ?: return d) }.getOrElse { return d }
            return MonitorPrefs(
                // Settings saved before the switch existed used Shizuku whenever it was there.
                shizuku = o.optBoolean("shizuku", true),
                // Missing (saved before 0.3.0) or unknown: Shizuku, as before.
                backend = runCatching { ShellBackend.valueOf(o.optString("backend")) }.getOrDefault(d.backend),
                shizukuTip = o.optBoolean("shizukuTip", d.shizukuTip),
                procs = o.optBoolean("procs", d.procs),
                procSort = runCatching { ProcSort.valueOf(o.optString("procSort")) }.getOrDefault(d.procSort),
                procRows = o.optInt("procRows", d.procRows).coerceIn(1, MAX_ROWS),
                appsOnly = o.optBoolean("appsOnly", d.appsOnly),
                conns = o.optBoolean("conns", d.conns),
                connRows = o.optInt("connRows", d.connRows).coerceIn(1, MAX_ROWS),
                resolveHosts = o.optBoolean("resolveHosts", d.resolveHosts),
                screenTime = o.optBoolean("screenTime", d.screenTime),
                screenRows = o.optInt("screenRows", d.screenRows).coerceIn(1, MAX_ROWS),
                traffic = o.optBoolean("traffic", d.traffic),
                trafficRows = o.optInt("trafficRows", d.trafficRows).coerceIn(1, MAX_ROWS),
                wakelocks = o.optBoolean("wakelocks", d.wakelocks),
                wakeRows = o.optInt("wakeRows", d.wakeRows).coerceIn(1, MAX_ROWS),
                dnsVpn = o.optBoolean("dnsVpn", d.dnsVpn),
                evDns = o.optBoolean("evDns", d.evDns),
                evLogcat = o.optBoolean("evLogcat", d.evLogcat),
                logcatWarnings = o.optBoolean("logcatWarnings", d.logcatWarnings),
                evNotif = o.optBoolean("evNotif", d.evNotif),
                notifTitles = o.optBoolean("notifTitles", d.notifTitles),
                notifTable = o.optBoolean("notifTable", d.notifTable),
                notifRows = o.optInt("notifRows", d.notifRows).coerceIn(1, MAX_ROWS),
                battery = o.optBoolean("battery", d.battery),
                batteryRows = o.optInt("batteryRows", d.batteryRows).coerceIn(1, MAX_ROWS),
                evApps = o.optBoolean("evApps", d.evApps),
                evServices = o.optBoolean("evServices", d.evServices),
                evScreen = o.optBoolean("evScreen", d.evScreen),
                evProcs = o.optBoolean("evProcs", d.evProcs),
                evConns = o.optBoolean("evConns", d.evConns),
                evSystem = o.optBoolean("evSystem", d.evSystem),
                intervalSec = o.optInt("intervalSec", d.intervalSec).coerceIn(INTERVALS.first(), INTERVALS.last()),
            )
        }
    }
}
