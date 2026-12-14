package com.asnidev.sysreadout.log

import android.content.Context
import android.util.Log
import com.asnidev.sysreadout.apps.AppEntry
import com.asnidev.sysreadout.data.LauncherPrefs
import com.asnidev.sysreadout.data.LogLayout
import com.asnidev.sysreadout.data.MonitorPrefs
import com.asnidev.sysreadout.data.ProcSort
import com.asnidev.sysreadout.log.ProbeReader.Companion.bytes
import com.asnidev.sysreadout.monitor.CoreTicks
import com.asnidev.sysreadout.monitor.DnsLog
import com.asnidev.sysreadout.monitor.FIRST_APP_UID
import com.asnidev.sysreadout.monitor.PER_USER_RANGE
import com.asnidev.sysreadout.monitor.appIdOf
import com.asnidev.sysreadout.monitor.userOf
import com.asnidev.sysreadout.monitor.NotifLog
import com.asnidev.sysreadout.monitor.Parsers
import com.asnidev.sysreadout.monitor.Proc
import com.asnidev.sysreadout.monitor.AccessState
import com.asnidev.sysreadout.monitor.RootState
import com.asnidev.sysreadout.monitor.ShellAccess
import com.asnidev.sysreadout.monitor.ShizukuState
import com.asnidev.sysreadout.monitor.Sock
import com.asnidev.sysreadout.monitor.UsageEvent
import com.asnidev.sysreadout.monitor.UsageSource
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale

/** One line of the feed layout; [key] identifies what it describes, [time] is set for events. */
data class FeedItem(val key: String, val text: String, val time: Long? = null)

/** [rows] are the classic layout's columns; [items] the same data as self-describing feed lines. */
data class LogTable(val title: String, val header: String, val rows: List<String>, val items: List<FeedItem> = emptyList())
data class StreamLine(val time: Long, val text: String, val seq: Long = 0)
data class LogFrame(
    val banner: List<String> = emptyList(),
    val pinned: List<String> = emptyList(),
    val tables: List<LogTable> = emptyList(),
    val stream: List<StreamLine> = emptyList(),
    val feed: List<FeedItem> = emptyList(),
)

/**
 * Produces what the log shows. [run] does all the work and only runs while
 * the home screen is visible; on the next visit it reports what changed in
 * between ("while away"), so nothing polls in the background. The DNS
 * monitor, when on, is the one thing that records while hidden.
 *
 * Each data source is its own [supervised] loop: one that throws is reported
 * in the stream and restarted after a pause, and never reaches the home screen.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LogEngine(
    private val context: Context,
    private val prefs: StateFlow<LauncherPrefs>,
    private val monitor: StateFlow<MonitorPrefs>,
    private val apps: StateFlow<List<AppEntry>>,
    /** Shell access through Shizuku or root ([com.asnidev.sysreadout.monitor.ShellSwitch]). */
    val shell: ShellAccess,
    /** Called once the one-time tip about shell access has been shown, so it isn't shown again. */
    private val onShizukuTip: () -> Unit = {},
    /** Returns once the saved settings are loaded; until then [prefs] and [monitor] hold defaults. */
    private val awaitSettings: suspend () -> Unit = {},
) {
    val usage = UsageSource(context)
    private val reader = ProbeReader(context)
    private val pm = context.packageManager
    private val myUser = userOf(android.os.Process.myUid())

    // Every mutation below happens on this one thread, so no locking is needed.
    // IO, not Default: the work blocks on PackageManager, usage stats and /proc reads.
    private val serial = Dispatchers.IO.limitedParallelism(1)

    private val _frame = MutableStateFlow(LogFrame())
    val frame: StateFlow<LogFrame> = _frame

    private val stream = ArrayDeque<StreamLine>()
    private var banner = emptyList<String>()
    private var pinned = emptyList<String>()
    private var pinnedKeys = emptyList<String>() // one feed key for each row in [pinned]
    private var procTable: LogTable? = null
    private var connTable: LogTable? = null
    private var wakeTable: LogTable? = null
    private var screenTable: LogTable? = null
    private var trafficTable: LogTable? = null
    private var notifTable: LogTable? = null
    private var batteryTable: LogTable? = null
    private var batteryAt = 0L

    /** Debug builds: rows to show instead of the saved ones (adb `--es rows a,b,c`). */
    @Volatile var rowsOverride: List<String>? = null
    private val activeRows: List<String> get() = rowsOverride ?: prefs.value.logRows

    private val feed = Feed()
    private var eventSeq = 0L

    /** How many feed lines fit on screen; set by the UI. */
    @Volatile var feedCapacity = 60

    /** Debug builds: layout to show instead of the saved one. */
    @Volatile var layoutOverride: LogLayout? = null
    @Volatile var feedTopOverride: Boolean? = null

    /** Values for rows the engine gathers itself (usage access / Shizuku), keyed by row id. */
    private val external = HashMap<String, String>()

    private var lastSys: SysState? = null
    private var lastApps: Map<Int, Proc>? = null
    private var lastConns: Set<Pair<Int, String>>? = null
    private var lastSocks = emptyList<Sock>()
    private var lastPackages: Map<String, String>? = null
    private var lastForeground: String? = null
    private var lastTicks: Map<Int, CoreTicks>? = null
    private var usageSince = System.currentTimeMillis() - 15 * 60_000L
    private var usageRowsAt = 0L
    private var slowShellAt = 0L
    private var logcatLast: Double? = null
    private var dnsSeen = 0L // DnsLog sequence number, not a time
    private var notifSeen = System.currentTimeMillis()
    private val dnsEmitted = HashMap<String, Long>()
    /** Last time each logcat error was shown, to hold back repeats. */
    private val logcatShown = HashMap<String, Long>()
    private var started = false
    private var lastShizuku: AccessState? = null
    /** /proc/net files read successfully at least once (a phone without IPv6 has no tcp6). */
    private val netSeen = HashSet<String>()

    // Last resort for anything a supervised loop's children throw: log it, keep going.
    private val errors = CoroutineExceptionHandler { _, e -> Log.w(TAG, "log engine task failed", e) }

    private val ptr = object : LinkedHashMap<String, String>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > 1024
    }
    private val unresolvable = HashSet<String>()
    private val resolving = HashSet<String>()
    private val labels = HashMap<String, String?>()
    private val uidNames = HashMap<Int, String>()

    init {
        reader.appsSummary = {
            val list = apps.value
            val work = list.count { it.isWork }
            "${list.size} launchable  ${prefs.value.hidden.size} hidden" + if (work > 0) "  $work work" else ""
        }
        reader.appName = ::pkgLabel
        reader.external = { id ->
            // Shizuku rows are simply left out while it's unavailable; one status row says why.
            external[id] ?: when (ProbeCatalog.byId[id]?.needs) {
                Access.USAGE -> if (usage.hasAccess()) "…" else "needs usage access"
                Access.SHIZUKU -> if (shell.ready) "…" else null
                else -> null
            }
        }
    }

    suspend fun run() = withContext(serial + errors) {
        awaitSettings()
        // Shizuku's own process can hang (and root may wait for a prompt); the log must start regardless.
        withTimeoutOrNull(2_000) { shell.refreshNow() }
        if (!started) {
            started = true
            val m = monitor.value
            // Kept short: stream lines don't wrap, and these must fit a narrow phone.
            emit("log", "sysreadout up")
            emit(
                "log",
                "${shellName()} ${shell.state.value.label}" +
                    " · usage access ${if (usage.hasAccess()) "on" else "off"}" +
                    " · dns ${if (DnsLog.running.value) "on" else "off"}",
            )
            if (!m.shizuku && !m.shizukuTip) {
                emit("tip", "shizuku or root adds processes,")
                emit("tip", "connections, wakelocks and more")
                emit("tip", "settings › shell access")
                onShizukuTip()
            }
        }
        supervisorScope {
            launch { supervised("rows", ::loopFailed) { pinnedLoop() } }
            launch { supervised("shizuku", ::loopFailed) { shellLoop(this@supervisorScope) } }
            launch { supervised("usage", ::loopFailed) { usageLoop() } }
            launch { supervised("dns", ::loopFailed) { dnsLoop() } }
            launch { supervised("notifications", ::loopFailed) { notifLoop() } }
            launch { supervised("packages", ::loopFailed) { packagesLoop() } }
        }
    }

    /** A data source threw: say so in the stream; [supervised] restarts it after [retryMs]. */
    private fun loopFailed(name: String, e: Throwable, retryMs: Long) {
        Log.w(TAG, "$name loop failed", e)
        runCatching {
            emit("err", "$name stopped (${e.javaClass.simpleName}) · retrying in ${retryMs / 1000}s")
            publish()
        }
    }

    /** Up-to-date banner and rows plus the last tables and stream, for the lock-screen snapshot. */
    suspend fun freshFrame(): LogFrame = withContext(serial) {
        val p = prefs.value
        banner = if (p.showBanner) BannerText.render(p.banner, context) else emptyList()
        samplePinned(activeRows)
        publish()
        _frame.value
    }

    private fun samplePinned(rows: List<String>) {
        val head = shizukuRow()
        val sampled = reader.sampleKeyed(rows)
        pinned = listOfNotNull(head) + sampled.map { it.second }
        // A key twice (a hand-edited list with the same blank id twice) would merge two rows in the feed.
        val seen = HashSet<String>()
        pinnedKeys = (listOfNotNull(head?.let { "shell" }) + sampled.map { it.first })
            .mapIndexed { i, key -> if (seen.add(key)) key else "$key#$i" }
    }

    /** "shizuku" or "root": where shell access comes from. */
    private fun shellName(): String = if (shell.state.value is RootState) "root" else "shizuku"

    /**
     * One row that says why the shell tables are missing, while the user has
     * shell access switched on but it isn't connected. Gone once it connects.
     */
    private fun shizukuRow(): String? {
        if (!monitor.value.shizuku) return null
        val text = when (val state = shell.state.value) {
            ShizukuState.READY, ShizukuState.OFF, RootState.READY, RootState.OFF -> return null
            ShizukuState.NOT_INSTALLED -> "not installed · settings › shell access"
            ShizukuState.NOT_RUNNING -> "not running · start it in the shizuku app"
            ShizukuState.UNSUPPORTED -> "too old · update the shizuku app"
            ShizukuState.NO_PERMISSION -> "waiting for access · settings › shell access"
            ShizukuState.CONNECTING -> "connecting…"
            ShizukuState.FAILING -> "helper keeps failing · retrying by itself"
            RootState.NOT_ALLOWED -> "root not allowed here yet · settings › shell access"
            RootState.NO_ROOT -> "root: su not found · settings › shell access"
            RootState.DENIED -> "root was refused · settings › shell access"
            RootState.CONNECTING -> "asking for root…"
            RootState.FAILING -> "root keeps failing · retrying by itself"
            else -> state.label
        }
        return ProbeReader.key("shell") + text
    }

    /** Stream lines when shell access connects or goes away. */
    private fun shizukuEvents(m: MonitorPrefs) {
        val state = shell.state.value
        val now = if (m.shizuku) state else if (state is RootState) RootState.OFF else ShizukuState.OFF
        // After a switch between shizuku and root the old method's state says nothing about the new one.
        val was = lastShizuku?.takeIf { it.javaClass == now.javaClass }
        lastShizuku = now
        if (was == null || was == now) return
        when {
            now == RootState.READY -> emit("shell", "connected as root")
            now == ShizukuState.READY -> emit("shell", "connected" + if (shell.isSui) " through sui" else "")
            was.isReady -> emit("shell", "${now.label} · processes and connections paused")
        }
    }

    // --- banner, pinned rows, system events ---

    private suspend fun pinnedLoop() {
        try {
            while (true) {
                val p = prefs.value
                val rows = activeRows
                reader.updateWatchers(rows)
                banner = if (p.showBanner) BannerText.render(p.banner, context) else emptyList()
                samplePinned(rows)
                if (monitor.value.evSystem) systemEvents(reader.state())
                publish()
                delay(p.logIntervalSec * 1000L)
            }
        } finally {
            reader.stopWatchers()
        }
    }

    private fun systemEvents(now: SysState) {
        val was = lastSys
        lastSys = now
        if (was == null) return
        if (now.net != was.net) emit("net", "${was.net} → ${now.net}")
        if (now.power != was.power) emit("power", if (now.power == "battery") "unplugged" else "plugged in (${now.power})")
        if (now.level / 5 != was.level / 5) emit("bat", "${now.level}%")
        if (now.thermal != was.thermal) emit("therm", "${was.thermal} → ${now.thermal}")
        if (now.lowMemory != was.lowMemory) emit("mem", if (now.lowMemory) "LOW MEMORY" else "memory ok")
    }

    private suspend fun packagesLoop() {
        apps.collect { list ->
            labels.clear()
            uidNames.clear()
            val now = list.associate { it.key.pkg to SafeText.line(it.label, 60) }
            val was = lastPackages
            lastPackages = now
            if (was == null || !monitor.value.evSystem) return@collect
            (now.keys - was.keys).forEach { emit("pkg", "+ ${now[it]} installed") }
            (was.keys - now.keys).forEach { emit("pkg", "- ${was[it]} removed") }
            publish()
        }
    }

    // --- Shizuku: processes, connections, wakelocks, logcat, extra rows ---

    /**
     * Every sample below treats a failed read (null) as "no news": the table
     * and the state events compare against stay as they were. Reading it as
     * "no processes" would report every app as exited, then started again.
     */
    private suspend fun shellLoop(scope: CoroutineScope) {
        while (true) {
            val m = monitor.value
            val rows = activeRows
            shizukuEvents(m)
            if (m.shizuku && shell.ready) {
                if (m.procs || m.evProcs) sampleProcs(m) else procTable = null
                if (m.conns || m.evConns) sampleConns(m, scope) else connTable = null
                if (m.evLogcat) sampleLogcat(m)
                if ("load" in rows) sampleLoad()
                if ("cores" in rows) sampleCores()
                // dumpsys calls cost more; every other round is plenty.
                val now = System.currentTimeMillis()
                if (now - slowShellAt >= 2 * m.intervalSec * 1000L) {
                    slowShellAt = now
                    if (m.wakelocks) sampleWakelocks(m)?.let { wakeTable = it } else wakeTable = null
                    if ("temps" in rows) sampleTemps()
                }
                // batterystats only moves slowly: every 5 minutes, or a minute after a failed read.
                if (!m.battery) {
                    batteryTable = null
                } else if (now - batteryAt > if (batteryTable == null) 60_000L else 5 * 60_000L) {
                    batteryAt = now
                    batteryTable = sampleBattery(m) ?: batteryTable
                }
            } else {
                // Keeps the state moving, so the tables come back by themselves when shell access does.
                if (m.shizuku) shell.refresh()
                procTable = null
                connTable = null
                wakeTable = null
                batteryTable = null
                batteryAt = 0L
                lastApps = null
                lastConns = null
                lastTicks = null
                listOf("load", "cores", "temps").forEach { external.remove(it) }
            }
            publish()
            delay(m.intervalSec * 1000L)
        }
    }

    private suspend fun sampleProcs(m: MonitorPrefs) {
        val out = shell.exec("top -b -n 1 -q -o PID,UID,%CPU,RES,NAME") ?: return
        // Hide the sampler itself (sh + top running as shell).
        val procs = Parsers.top(out).filterNot { it.uid == SHELL_UID && (it.name == "top" || it.name == "sh") }
        // A phone always runs processes: an empty list means top's output was cut short or garbled.
        if (procs.isEmpty()) return

        val appProcs = procs.filter { it.isApp }.associateBy { it.pid }
        val was = lastApps
        lastApps = appProcs
        if (was != null && m.evProcs) {
            (appProcs.keys - was.keys).forEach { emit("proc", "+ ${procLabel(appProcs.getValue(it))}  pid $it") }
            (was.keys - appProcs.keys).forEach { emit("proc", "- ${procLabel(was.getValue(it))}  pid $it") }
        }

        procTable = if (!m.procs) null else {
            val sorted = procs.filter { !m.appsOnly || it.isApp }.sortedWith(
                if (m.procSort == ProcSort.CPU) compareByDescending<Proc> { it.cpu }.thenByDescending { it.resBytes }
                else compareByDescending { it.resBytes },
            )
            val top = sorted.take(m.procRows)
            LogTable(
                "procs · ${procs.size} · by ${m.procSort.name.lowercase()}",
                "  PID  CPU%    RES  PROCESS",
                top.map { String.format(Locale.US, "%5d %5.1f %6s  %s", it.pid, it.cpu, bytes(it.resBytes), procLabel(it)) },
                top.map {
                    item("proc:${it.pid}", "proc", String.format(Locale.US, "%s  cpu %.1f%%  rss %s  pid %d", procLabel(it), it.cpu, bytes(it.resBytes), it.pid))
                },
            )
        }
    }

    private suspend fun sampleConns(m: MonitorPrefs, scope: CoroutineScope) {
        val files = NET_PROTOS.associateWith { shell.readFile("/proc/net/$it") }
        // A file that was readable before and isn't now is a failed read, not "no connections".
        if (files.all { it.value == null } || files.any { (proto, text) -> text == null && proto in netSeen }) return
        netSeen += files.filterValues { it != null }.keys
        val socks = files.flatMap { (proto, text) -> Parsers.procNet(text.orEmpty(), proto) }
            .distinctBy { it.uid to it.remote }
        lastSocks = socks

        val keys = socks.map { it.uid to it.remote }.toSet()
        val was = lastConns
        lastConns = keys
        val fresh = if (was == null || !m.evConns) emptyList() else socks.filter { (it.uid to it.remote) !in was }

        // Names the DNS monitor saw beat reverse DNS; only look up what it didn't.
        val unknown = if (!m.resolveHosts) emptyList() else socks.map { it.remoteIp }.distinct()
            .filter { DnsLog.host(it) == null && it !in ptr && it !in unresolvable && it !in resolving }.take(32)
        if (unknown.isEmpty()) {
            fresh.forEach { emit("conn", connLine(it)) }
        } else {
            // Lookups can take seconds, so they run beside the loop. New-connection
            // events wait for them so they can show the hostname.
            resolving += unknown
            scope.launch {
                try {
                    val found = shell.resolve(unknown)
                    ptr.putAll(found)
                    unresolvable.addAll(unknown.filter { it !in found })
                    if (unresolvable.size > 4096) unresolvable.clear()
                    fresh.forEach { emit("conn", connLine(it)) }
                    connTable = connTable(lastSocks, monitor.value)
                    publish()
                } finally {
                    // Also when the home screen was left mid-lookup: those IPs get another try.
                    resolving -= unknown.toSet()
                }
            }
        }
        connTable = connTable(socks, m)
    }

    private fun host(ip: String): String? = (DnsLog.host(ip) ?: ptr[ip])?.let { SafeText.line(it, 253) }

    private fun connTable(socks: List<Sock>, m: MonitorPrefs): LogTable? {
        if (!m.conns) return null
        val shown = socks
            .map { it to uidLabel(it.uid) }
            .sortedWith(compareBy({ it.second.lowercase() }, { it.first.remote }))
            .take(m.connRows)
        return LogTable(
            "connections · ${socks.size}",
            "APP           REMOTE                HOST",
            shown.map { (s, app) ->
                String.format(Locale.US, "%-13s %-21s %s", app.take(13), s.remote.take(21), host(s.remoteIp).orEmpty())
            },
            shown.map { (s, _) -> item("conn:${s.uid}/${s.remote}", "conn", connLine(s)) },
        )
    }

    private fun connLine(s: Sock): String =
        "${uidLabel(s.uid)} → ${s.remote}" + (host(s.remoteIp)?.let { "  $it" } ?: "") + if (s.proto == "udp") "  udp" else ""

    /** Null when `dumpsys power` couldn't be read. */
    private suspend fun sampleWakelocks(m: MonitorPrefs): LogTable? {
        val locks = Parsers.wakeLocks(shell.exec("dumpsys power") ?: return null)
        val shown = locks.take(m.wakeRows)
        return LogTable(
            "wakelocks · ${locks.size}",
            if (locks.isEmpty()) "" else "TYPE          APP              TAG",
            if (locks.isEmpty()) listOf("none held") else shown.map {
                String.format(Locale.US, "%-13s %-16s %s", it.level.take(13), uidLabel(it.uid).take(16), SafeText.line(it.tag, 80))
            },
            shown.map { item("wake:${it.uid}/${it.tag}", "wake", "${uidLabel(it.uid)}  ${it.level}  ${SafeText.line(it.tag, 80)}") },
        )
    }

    private suspend fun sampleLogcat(m: MonitorPrefs) {
        val level = if (m.logcatWarnings) "W" else "E"
        val since = logcatLast
        val command = if (since == null) {
            "logcat -d -v epoch -t 12 '*:$level'"
        } else {
            "logcat -d -v epoch -T ${String.format(Locale.US, "%.3f", since)} '*:$level' | tail -n 60"
        }
        val lines = Parsers.logcat(shell.exec(command) ?: return)
        lines.filter { since == null || it.time > since }
            .filterNot { Parsers.isStackTraceLine(it.message) } // one line per error, not its stack trace
            .forEach {
                val text = SafeText.line("${it.tag}: ${it.message}")
                val time = (it.time * 1000).toLong()
                // An app stuck repeating the same error shows once a minute, not on every line.
                val last = logcatShown[text]
                if (last != null && time - last < LOGCAT_REPEAT_MS) return@forEach
                logcatShown[text] = time
                emit("log${it.level}", text, time)
            }
        if (logcatShown.size > 500) logcatShown.entries.removeAll { System.currentTimeMillis() - it.value > LOGCAT_REPEAT_MS }
        logcatLast = lines.maxOfOrNull { it.time } ?: since ?: (System.currentTimeMillis() / 1000.0)
    }

    private suspend fun sampleLoad() {
        val f = shell.readFile("/proc/loadavg")?.trim()?.split(' ') ?: return
        if (f.size >= 4) external["load"] = "${f[0]} ${f[1]} ${f[2]}  run/total ${f[3]}"
    }

    private suspend fun sampleCores() {
        val now = Parsers.cpuTicks(shell.readFile("/proc/stat") ?: return)
        val was = lastTicks
        lastTicks = now
        if (was == null) return
        val cores = (0..(now.keys.maxOrNull() ?: 0)).map { core ->
            val a = was[core]
            val b = now[core]
            if (a == null || b == null || b.total <= a.total) null
            else (b.busy - a.busy).toDouble() / (b.total - a.total)
        }
        // Percent per core, "--" for an offline one.
        val each = cores.joinToString(" ") { u -> u?.let { "%2d".format((it * 100).toInt().coerceAtMost(99)) } ?: "--" }
        val avg = cores.filterNotNull().average().takeIf { !it.isNaN() } ?: 0.0
        external["cores"] = "$each  avg ${(avg * 100).toInt()}%"
    }

    private suspend fun sampleTemps() {
        val temps = Parsers.temperatures(shell.exec("dumpsys thermalservice") ?: return)
        external["temps"] = temps.entries.joinToString("  ") { (k, v) -> String.format(Locale.US, "%s %.1f°", k, v) }
            .ifEmpty { "no sensors reported" }
    }

    private suspend fun sampleBattery(m: MonitorPrefs): LogTable? {
        val drains = Parsers.batteryUsage(shell.exec("dumpsys batterystats --usage") ?: return null)
            .filter { it.mah >= 0.01 }.sortedByDescending { it.mah }
        val shown = drains.take(m.batteryRows)
        return LogTable(
            "battery since charge",
            "APP                      mAh  MOSTLY",
            shown.map {
                String.format(Locale.US, "%-20s %8.1f  %s", uidLabel(it.uid).take(20), it.mah, it.mostly.orEmpty())
            }.ifEmpty { listOf("nothing measured yet") },
            shown.map {
                item("drain:${it.uid}", "drain", String.format(Locale.US, "%s  %.1fmAh since charge", uidLabel(it.uid), it.mah) +
                    (it.mostly?.let { m -> "  mostly $m" } ?: ""))
            },
        )
    }

    // --- notifications ---

    private suspend fun notifLoop() {
        while (true) {
            val m = monitor.value
            var changed = false
            if (m.evNotif) {
                NotifLog.since(notifSeen).forEach { n ->
                    notifSeen = maxOf(notifSeen, n.time)
                    val what = n.category?.let { " · ${SafeText.line(it, 40)}" } ?: ""
                    val title = if (m.notifTitles) n.title?.let { "  \"${SafeText.line(it)}\"" } ?: "" else ""
                    emit("ntf", pkgLabel(n.pkg) + what + title, n.time)
                    changed = true
                }
            } else {
                notifSeen = System.currentTimeMillis()
            }
            val table = if (m.notifTable && NotifLog.connected) {
                val shown = NotifLog.todayByApp().take(m.notifRows)
                LogTable(
                    "notifications today · ${NotifLog.todayTotal()}",
                    "",
                    shown.map { (pkg, n) -> String.format(Locale.US, "%-20s %8d", pkgLabel(pkg).take(20), n) }
                        .ifEmpty { listOf("none yet") },
                    shown.map { (pkg, n) -> item("ntfs:$pkg", "ntfs", "${pkgLabel(pkg)}  $n notifications today") },
                )
            } else null
            if (table != notifTable) {
                notifTable = table
                changed = true
            }
            if (changed) publish()
            delay(2_000)
        }
    }

    // --- DNS monitor ---

    private suspend fun dnsLoop() {
        while (true) {
            val m = monitor.value
            if (m.evDns) {
                var emitted = false
                DnsLog.since(dnsSeen).forEach { l ->
                    dnsSeen = maxOf(dnsSeen, l.seq)
                    // Reverse lookups (…in-addr.arpa) are tools resolving IPs, not apps reaching servers.
                    val name = SafeText.line(l.name, 253)
                    if (name.endsWith(".arpa") || name.isEmpty()) return@forEach
                    val key = "${l.uid}/$name"
                    // Apps repeat lookups constantly; show each app+name once every few minutes.
                    if (l.time - (dnsEmitted[key] ?: 0L) > DNS_REPEAT_MS) {
                        dnsEmitted[key] = l.time
                        emit("dns", "${uidLabel(l.uid)} → $name", l.time)
                        emitted = true
                    }
                }
                dnsEmitted.entries.removeAll { System.currentTimeMillis() - it.value > 2 * DNS_REPEAT_MS }
                if (emitted) publish()
            } else {
                dnsSeen = DnsLog.latestSeq()
            }
            delay(2_000)
        }
    }

    // --- usage access: app switches, services, screen time, traffic ---

    private suspend fun usageLoop() {
        while (true) {
            val m = monitor.value
            val rows = activeRows
            if (usage.hasAccess()) {
                val now = System.currentTimeMillis()
                if (m.evApps || m.evServices || m.evScreen) {
                    usage.events(usageSince, now).forEach { usageEvent(it, m) }
                }
                usageSince = now
                if (now - usageRowsAt > 60_000L) {
                    usageRowsAt = now
                    screenTable = if (m.screenTime) screenTable(m) else null
                    trafficTable = if (m.traffic) trafficTable(m) else null
                    if ("today" in rows) {
                        val (onMs, unlocks) = usage.today()
                        external["today"] = "screen on ${duration(onMs)}  $unlocks unlocks"
                    }
                    if ("month" in rows) {
                        val (wifi, mobile) = usage.dataThisMonth()
                        external["month"] = "wifi ${bytes(wifi)}  mobile ${bytes(mobile)}"
                    }
                }
                if (!m.screenTime) screenTable = null
                if (!m.traffic) trafficTable = null
            } else {
                screenTable = null
                trafficTable = null
                external.remove("today")
                external.remove("month")
            }
            publish()
            delay(maxOf(m.intervalSec, 5) * 1000L)
        }
    }

    private fun usageEvent(e: UsageEvent, m: MonitorPrefs) {
        when (e.kind) {
            UsageEvent.Kind.FOREGROUND -> {
                // Skip ourselves and activity changes inside the same app.
                if (e.pkg == context.packageName) {
                    lastForeground = e.pkg
                } else if (m.evApps && e.pkg != lastForeground) {
                    lastForeground = e.pkg
                    emit("fg", pkgLabel(e.pkg), e.time)
                }
            }
            UsageEvent.Kind.SERVICE_START -> if (m.evServices) emit("svc", "+ ${pkgLabel(e.pkg)}", e.time)
            UsageEvent.Kind.SERVICE_STOP -> if (m.evServices) emit("svc", "- ${pkgLabel(e.pkg)}", e.time)
            UsageEvent.Kind.SCREEN_ON -> if (m.evScreen) emit("scrn", "on", e.time)
            UsageEvent.Kind.SCREEN_OFF -> if (m.evScreen) emit("scrn", "off", e.time)
            UsageEvent.Kind.UNLOCKED -> if (m.evScreen) emit("lock", "unlocked", e.time)
            UsageEvent.Kind.LOCKED -> if (m.evScreen) emit("lock", "locked", e.time)
        }
    }

    private fun screenTable(m: MonitorPrefs): LogTable {
        val shown = usage.screenTimeToday().take(m.screenRows)
        return LogTable(
            "screen time today",
            "",
            shown.map { (pkg, ms) -> String.format(Locale.US, "%-20s %8s", pkgLabel(pkg).take(20), duration(ms)) },
            shown.map { (pkg, ms) -> item("scrn:$pkg", "scrn", "${pkgLabel(pkg)}  ${duration(ms)} on screen today") },
        )
    }

    private fun trafficTable(m: MonitorPrefs): LogTable {
        val shown = usage.trafficToday().entries.sortedByDescending { it.value.first + it.value.second }.take(m.trafficRows)
        return LogTable(
            "traffic today",
            "APP                     ↓RX     ↑TX",
            shown.map { (uid, t) -> String.format(Locale.US, "%-20s %7s %7s", uidLabel(uid).take(20), bytes(t.first), bytes(t.second)) },
            shown.map { (uid, t) -> item("traf:$uid", "traf", "${uidLabel(uid)}  ↓${bytes(t.first)} ↑${bytes(t.second)} today") },
        )
    }

    // --- names ---

    /** The name the user sees for a package: their rename, the launcher label, or the app's own label. */
    private fun appLabel(pkg: String): String? {
        apps.value.firstOrNull { it.key.pkg == pkg }?.let { return SafeText.line(prefs.value.renames[it.key] ?: it.label, 60) }
        if (pkg in labels) return labels[pkg]
        val label = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }.getOrNull()
            ?.let { SafeText.line(it, 60) }
            ?.takeIf { it.isNotBlank() && it != pkg }
        labels[pkg] = label
        return label
    }

    private fun pkgLabel(pkg: String): String = appLabel(pkg) ?: shortPkg(pkg)

    /** Packages without a label: trim the vendor prefix instead. */
    private fun shortPkg(pkg: String): String =
        PKG_PREFIXES.firstOrNull { pkg.startsWith(it) && pkg.length > it.length }?.let { pkg.removePrefix(it) } ?: pkg

    /**
     * "Google Play services:persistent" for com.google.android.gms.persistent: some
     * processes are named package.part without the usual ":" separator.
     */
    private fun procLabel(p: Proc): String {
        if (!p.isApp) return SafeText.line(p.name, 60)
        var pkg = p.name.substringBefore(':')
        val parts = ArrayDeque<String>()
        while (appLabel(pkg) == null && parts.size < 2 && '.' in pkg) {
            parts.addFirst(pkg.substringAfterLast('.'))
            pkg = pkg.substringBeforeLast('.')
        }
        val label = appLabel(pkg) ?: return SafeText.line(shortPkg(p.name), 60)
        val suffix = listOf(parts.joinToString("."), p.name.substringAfter(':', "")).filter { it.isNotEmpty() }
        // The process name comes from the app itself: sanitized like the label.
        return SafeText.line(if (suffix.isEmpty()) label else label + ":" + suffix.joinToString(":"), 60)
    }

    /**
     * The name for a uid from /proc/net, top, dumpsys or network stats. Those
     * include the work profile's apps (uids like 1010123), and Android refuses
     * package lookups across users: asking about one threw and crashed the
     * launcher. So a uid from another user is named through the launcher's own
     * app list, or through the same app id in SysReadout's user (an app has the
     * same app id in every user), and marked [w] (or [u<n>] for another user).
     */
    private fun uidLabel(uid: Int): String = uidNames.getOrPut(uid) {
        when (uid) {
            -4 -> return@getOrPut "removed apps" // NetworkStats.Bucket.UID_REMOVED
            -5 -> return@getOrPut "tethering" // NetworkStats.Bucket.UID_TETHERING
        }
        if (uid < 0) return@getOrPut "?"
        val user = userOf(uid)
        val appId = appIdOf(uid)
        val name = when (appId) {
            0 -> "root"
            1000 -> "system"
            SHELL_UID -> "shell"
            else -> apps.value.firstOrNull { it.uid == uid }?.let { SafeText.line(prefs.value.renames[it.key] ?: it.label, 60) }
                ?: packagesFor(myUser * PER_USER_RANGE + appId).let { pkgs ->
                    // Shared uids list several packages; prefer one with a real name.
                    pkgs.firstNotNullOfOrNull { appLabel(it) } ?: pkgs.firstOrNull()?.let(::shortPkg)
                }
                ?: if (appId < FIRST_APP_UID) "uid $appId" else "app $appId"
        }
        when {
            user == myUser -> name
            apps.value.any { it.isWork && userOf(it.uid) == user } -> "$name [w]"
            else -> "$name [u$user]"
        }
    }

    private fun packagesFor(uid: Int): List<String> =
        runCatching { pm.getPackagesForUid(uid)?.toList() }.getOrNull().orEmpty()

    // --- output ---

    private fun emit(key: String, text: String, time: Long = System.currentTimeMillis()) {
        val line = StreamLine(time, ProbeReader.key(key) + text, ++eventSeq)
        // Late events (usage, DNS, logcat) arrive with their original time: keep the stream in time order.
        var i = stream.size
        while (i > 0 && stream[i - 1].time > time) i--
        stream.add(i, line)
        while (stream.size > STREAM_MAX) stream.removeFirst()
    }

    private fun publish() {
        val tables = listOfNotNull(procTable, connTable, wakeTable, batteryTable, screenTable, trafficTable, notifTable)
        updateFeed(tables)
        _frame.value = LogFrame(banner, pinned, tables, stream.toList(), feed.rows.toList())
    }

    private fun updateFeed(tables: List<LogTable>) {
        if ((layoutOverride ?: prefs.value.logLayout) != LogLayout.FEED) {
            if (feed.rows.isNotEmpty()) feed.clear(eventSeq)
            return
        }
        // Everything with a live value, in reading order.
        val live = LinkedHashMap<String, String>()
        pinned.forEachIndexed { i, row -> live["row:" + pinnedKeys[i]] = row }
        tables.forEach { t -> t.items.forEach { live[it.key] = it.text } }
        feed.update(live, stream, feedTopOverride ?: prefs.value.feedNewestAtTop, feedCapacity, prefs.value.showStream)
    }

    private fun item(key: String, tag: String, text: String) = FeedItem(key, ProbeReader.key(tag) + text)

    private fun duration(ms: Long): String {
        val m = ms / 60_000
        return if (m >= 60) "${m / 60}h${"%02d".format(m % 60)}m" else "${m}m"
    }

    companion object {
        private const val TAG = "LogEngine"
        private val NET_PROTOS = listOf("tcp", "tcp6", "udp", "udp6")
        private const val STREAM_MAX = 300
        private const val SHELL_UID = 2000
        private const val DNS_REPEAT_MS = 5 * 60_000L
        private const val LOGCAT_REPEAT_MS = 60_000L
        private val PKG_PREFIXES = listOf("com.google.android.apps.", "com.google.android.", "com.android.", "com.", "org.")
    }
}
