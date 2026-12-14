package com.asnidev.sysreadout.monitor

import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

enum class RootState(override val label: String) : AccessState {
    OFF("off"),
    /** Root is the method in settings that came from elsewhere (a restore): never used until allowed here. */
    NOT_ALLOWED("not allowed here yet"),
    NO_ROOT("su not found"),
    DENIED("root was refused"),
    CONNECTING("asking for root…"),
    FAILING("root keeps failing, retrying"),
    READY("connected");

    override val isReady: Boolean get() = this == READY

    companion object {
        /** The state after a check of root gave [check]. */
        fun after(check: RootCheck): RootState = when (check) {
            RootCheck.MISSING -> NO_ROOT
            RootCheck.DENIED -> DENIED
            RootCheck.GRANTED -> READY
        }
    }
}

/**
 * Optional shell access as root, for rooted phones, the user's choice instead of Shizuku.
 *
 * The same rules as [ShizukuBridge]: nothing here runs on the main thread, every call is
 * bounded in time, at most [MAX_CALLS] are in flight, and calls that keep failing are
 * followed by a pause (30 s, doubling up to 5 min) instead of a tight retry loop.
 *
 * When there is no `su`, or the root manager refuses (or its prompt goes unanswered),
 * SysReadout never asks again by itself: only the user's "check root" ([check]) or
 * switching shell access or the method off and on again does. Asking for root runs beside
 * the state worker: the prompt can take up to [CHECK_TIMEOUT_MS] and must hold up nothing
 * else. While switched off with [setEnabled] no `su` runs at all.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RootBridge(
    /** Starts `su`; a test or a phone without root throws IOException here. */
    private val startSu: () -> Process = { ProcessBuilder("su").redirectErrorStream(true).start() },
) : ShellAccess {

    private val _state = MutableStateFlow(RootState.OFF)
    override val state: StateFlow<RootState> = _state

    override val isSui: Boolean get() = false

    @Volatile private var enabled = false
    @Volatile private var shell: RootShell? = null

    private val worker = Dispatchers.IO.limitedParallelism(1)
    private val scope = CoroutineScope(
        SupervisorJob() + CoroutineExceptionHandler { _, e -> Log.w(TAG, "root task failed", e) },
    )

    // Only touched on the worker.
    private var checking: Job? = null
    /** Bumped by [release], so a check that ends after it is thrown away. */
    private var generation = 0
    /** NO_ROOT or DENIED from the last check: no new check until the user asks. */
    private var refused: RootState? = null
    private var timer: Job? = null

    @Volatile private var pausedUntil = 0L
    private val failures = FailureCount(MAX_FAILURES, FIRST_PAUSE_MS, MAX_PAUSE_MS)
    private val permits = Semaphore(MAX_CALLS)

    override fun setEnabled(on: Boolean) {
        if (on == enabled) return
        enabled = on
        scope.launch(worker) {
            if (on) {
                // Switched on (again) by the user: a fresh start, also after a refusal.
                refused = null
                pausedUntil = 0L
                failures.reset()
            } else {
                release()
            }
        }
        refresh()
    }

    override fun refresh() {
        scope.launch(worker) { recompute() }
    }

    /** Never waits for the root manager: a check only starts here and ends by itself. */
    override suspend fun refreshNow() = withContext(worker) { recompute() }

    /** Asks for root now, ending any pause or refusal: the user tapped "check root" or "retry". */
    fun check() {
        scope.launch(worker) {
            if (!enabled || shell?.alive == true) return@launch
            refused = null
            pausedUntil = 0L
            failures.reset()
            timer?.cancel()
            recompute()
        }
    }

    private fun recompute() {
        if (!enabled) {
            _state.value = RootState.OFF
            return
        }
        val s = shell
        if (s != null && s.alive) {
            _state.value = RootState.READY
            return
        }
        // The shell ended: root was taken away, or a command ran too long. Ask again.
        if (s != null) release()
        _state.value = when {
            checking != null -> RootState.CONNECTING
            refused != null -> refused!!
            SystemClock.elapsedRealtime() < pausedUntil -> RootState.FAILING
            else -> {
                startCheck()
                RootState.CONNECTING
            }
        }
    }

    private fun startCheck() {
        val gen = generation
        checking = scope.launch(Dispatchers.IO) {
            val (result, session) = RootSession.open(startSu, CHECK_TIMEOUT_MS)
            // Not cancellable: release() only bumps the generation, so the session is always closed or kept.
            withContext(worker) {
                if (gen == generation) checking = null
                if (gen != generation || !enabled) {
                    session?.close()
                } else if (session != null) {
                    // No reset of the failure count: a grant whose commands keep failing must still
                    // reach the pause, not open a new su session on every log tick.
                    shell = RootShell(session)
                    Log.i(TAG, "root granted")
                } else {
                    // Asking again by itself would mean a new prompt or toast: wait for the user.
                    refused = RootState.after(result).also { Log.i(TAG, "no root: ${it.label}") }
                }
                recompute()
            }
        }
    }

    /** Leaves root alone for a while; a timer checks again when the pause ends. */
    private fun pause(backoff: Long) {
        pausedUntil = SystemClock.elapsedRealtime() + backoff
        timer?.cancel()
        timer = scope.launch(worker) {
            delay(backoff + TIMER_SLACK_MS)
            recompute()
        }
    }

    private fun release() {
        generation++
        checking = null
        shell?.destroy()
        shell = null
    }

    override val ready: Boolean get() = shell?.alive == true && _state.value == RootState.READY

    override suspend fun exec(command: String, timeoutMs: Long): String? =
        call(timeoutMs + CALL_SLACK_MS) { it.exec(command, timeoutMs) }

    override suspend fun readFile(path: String): String? = call(3_000) { it.readFile(path) }

    override suspend fun resolve(ips: List<String>): Map<String, String> =
        call(3_000 + CALL_SLACK_MS) { it.resolve(ips.joinToString("\n")) }?.lineSequence()?.mapNotNull { line ->
            line.split('\t').takeIf { it.size == 2 }?.let { it[0] to it[1] }
        }?.toMap().orEmpty()

    /** One call into the root shell, as in [ShizukuBridge]: on its own IO job, bounded by [timeoutMs]. */
    private suspend fun <T> call(timeoutMs: Long, block: (RootShell) -> T?): T? {
        val s = shell ?: return null
        if (SystemClock.elapsedRealtime() < pausedUntil) return null
        if (!permits.tryAcquire()) {
            callFailed("root calls are stuck")
            return null
        }
        val job = scope.async(Dispatchers.IO) { block(s) }
        job.invokeOnCompletion { permits.release() }
        return try {
            val result = withTimeoutOrNull(timeoutMs) { job.await() }
            when {
                // A command that ran too long ends the session; refresh() opens a new one.
                !s.alive -> callFailed("the root shell ended")
                result != null || job.isCompleted -> failures.succeeded()
                else -> callFailed("timed out")
            }
            result
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            callFailed(e.javaClass.simpleName)
            null
        }
    }

    private fun callFailed(reason: String) {
        Log.w(TAG, "root call failed: $reason")
        val backoff = failures.failed()
        if (backoff != null) {
            scope.launch(worker) {
                release()
                pause(backoff)
                recompute()
            }
        } else {
            refresh()
        }
    }

    override fun close() = setEnabled(false)

    companion object {
        private const val TAG = "Root"
        private const val MAX_CALLS = 3
        private const val MAX_FAILURES = 3
        private const val CALL_SLACK_MS = 2_000L
        /** The root manager may ask the user first. */
        const val CHECK_TIMEOUT_MS = 15_000L
        private const val TIMER_SLACK_MS = 500L
        private const val FIRST_PAUSE_MS = 30_000L
        private const val MAX_PAUSE_MS = 5 * 60_000L
    }
}

/**
 * Failed root calls in a row and the pauses they lead to. Only a call that worked, or the
 * user, resets it; a new grant of root does not, so a command that always fails still
 * ends in ever longer pauses instead of a new `su` session on every log tick.
 */
internal class FailureCount(private val max: Int, private val firstPauseMs: Long, private val maxPauseMs: Long) {
    private var failures = 0
    private var pauses = 0

    /** Counts one failure; the pause to take now, or null while under [max] in a row. */
    @Synchronized
    fun failed(): Long? {
        if (++failures < max) return null
        failures = 0
        return (firstPauseMs shl pauses++.coerceAtMost(4)).coerceAtMost(maxPauseMs)
    }

    @Synchronized
    fun succeeded() {
        failures = 0
        pauses = 0
    }

    /** The user asked to try again. */
    fun reset() = succeeded()
}
