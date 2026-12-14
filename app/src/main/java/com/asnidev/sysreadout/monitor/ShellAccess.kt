package com.asnidev.sysreadout.monitor

import kotlinx.coroutines.flow.StateFlow

/** A backend's state as the log and the settings show it ([ShizukuState] or [RootState]). */
interface AccessState {
    val label: String
    val isReady: Boolean
}

/**
 * Shell-level access, whichever way it comes: through Shizuku ([ShizukuBridge]) or
 * through root ([RootBridge]). [ShellSwitch] picks one of them from the settings.
 * Every call is bounded in time and safe to call from any thread; only [refreshNow],
 * [exec], [readFile] and [resolve] suspend.
 */
interface ShellAccess {
    val state: StateFlow<AccessState>

    /** Connected and usable right now. */
    val ready: Boolean

    /** True when Shizuku's binder comes from Sui (root) rather than the Shizuku app. */
    val isSui: Boolean

    /** Switches the backend on or off. Off: none of its code runs. */
    fun setEnabled(on: Boolean)

    /** Re-checks in the background; cheap enough to call often. */
    fun refresh()

    suspend fun refreshNow()

    /** Output of `sh -c command`; null when it failed, wasn't allowed or the backend isn't ready. */
    suspend fun exec(command: String, timeoutMs: Long = 5_000): String?

    suspend fun readFile(path: String): String?

    /** Reverse-DNS names for [ips]; IPs without a PTR record are left out. */
    suspend fun resolve(ips: List<String>): Map<String, String>

    fun close()
}
