package com.asnidev.sysreadout.monitor

import android.content.Context
import com.asnidev.sysreadout.data.MonitorPrefs
import com.asnidev.sysreadout.data.ShellBackend
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext

/**
 * Whether the user chose root on this phone. Settings can come from another phone (Android's
 * own backup or device transfer, or a backup file), and those must never make SysReadout run
 * `su` by itself. So the choice is also kept here, in a file that no backup contains
 * (see res/xml/backup_rules.xml and data_extraction_rules.xml), and only the user's own
 * taps on the shell access page set it.
 */
class RootConsent(private val context: Context) {

    private val _given = MutableStateFlow(false)
    val given: StateFlow<Boolean> = _given

    private val prefs by lazy { context.getSharedPreferences(PREFS, Context.MODE_PRIVATE) }

    /** Reads the saved choice; off the main thread. */
    suspend fun load() {
        _given.value = withContext(Dispatchers.IO) { prefs.getBoolean(KEY, false) }
    }

    fun set(on: Boolean) {
        if (_given.value == on) return
        _given.value = on
        prefs.edit().putBoolean(KEY, on).apply()
    }

    companion object {
        /** Also named in the backup rule files: keep in step. */
        const val PREFS = "root_consent"
        private const val KEY = "given"
    }
}

/** The rules behind [RootConsent], free of Android classes so they can be unit-tested. */
object ShellConsent {

    /** Shell access runs: switched on, not in safe mode, and for root only with this phone's consent. */
    fun runs(m: MonitorPrefs, safe: Boolean, consent: Boolean): Boolean =
        m.shizuku && !safe && (m.backend != ShellBackend.ROOT || consent)

    /** Root is on in the settings but not yet allowed on this phone (settings from elsewhere). */
    fun waiting(m: MonitorPrefs, safe: Boolean, consent: Boolean): Boolean =
        m.shizuku && !safe && m.backend == ShellBackend.ROOT && !consent

    /** The consent after the user picked [backend] as the method: root sets it, shizuku clears it. */
    fun afterMethod(backend: ShellBackend): Boolean = backend == ShellBackend.ROOT

    /** The consent after the user switched shell access [on] or off with [backend] as the method. */
    fun afterToggle(on: Boolean, backend: ShellBackend): Boolean = on && backend == ShellBackend.ROOT
}
