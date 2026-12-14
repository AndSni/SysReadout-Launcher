package com.asnidev.sysreadout.monitor

import com.asnidev.sysreadout.data.ShellBackend
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * The shell access the log and the one-tap setup use: [shizuku] or [root], as chosen in
 * settings. Only the chosen one is ever switched on; [configure] switches the other off
 * before it switches the chosen one on.
 */
class ShellSwitch(val shizuku: ShizukuBridge, val root: RootBridge) : ShellAccess {

    private val _backend = MutableStateFlow(ShellBackend.SHIZUKU)
    val backend: StateFlow<ShellBackend> = _backend

    @Volatile private var enabled = false
    /** Root is on in the settings but not allowed on this phone yet (see [RootConsent]). */
    @Volatile private var notAllowed = false

    private val _state = MutableStateFlow<AccessState>(ShizukuState.OFF)
    /** The chosen backend's state. */
    override val state: StateFlow<AccessState> = _state

    // Unconfined: the state follows the backends' own at once, in the thread that changed it.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    init {
        scope.launch { shizuku.state.collect { sync() } }
        scope.launch { root.state.collect { sync() } }
    }

    private val active: ShellAccess get() = if (_backend.value == ShellBackend.ROOT) root else shizuku

    private fun sync() {
        val root = _backend.value == ShellBackend.ROOT
        _state.value = if (root && notAllowed && !enabled) RootState.NOT_ALLOWED else active.state.value
    }

    /**
     * Uses [backend], switched on when [on]; the other backend is switched off.
     * [notAllowed]: root is chosen in the settings but this phone hasn't allowed it (stays off).
     */
    @Synchronized
    fun configure(backend: ShellBackend, on: Boolean, notAllowed: Boolean = false) {
        enabled = on
        this.notAllowed = notAllowed
        (if (backend == ShellBackend.ROOT) shizuku else root).setEnabled(false)
        _backend.value = backend
        active.setEnabled(on)
        sync()
    }

    override fun setEnabled(on: Boolean) = configure(_backend.value, on, notAllowed)

    override val ready: Boolean get() = enabled && active.ready

    override val isSui: Boolean get() = active.isSui

    override fun refresh() = active.refresh()

    override suspend fun refreshNow() {
        active.refreshNow()
        sync()
    }

    override suspend fun exec(command: String, timeoutMs: Long): String? = active.exec(command, timeoutMs)

    override suspend fun readFile(path: String): String? = active.readFile(path)

    override suspend fun resolve(ips: List<String>): Map<String, String> = active.resolve(ips)

    override fun close() {
        shizuku.close()
        root.close()
        scope.cancel()
    }
}
