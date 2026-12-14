package com.asnidev.sysreadout.monitor

import android.os.Binder
import android.os.Parcel
import java.io.Reader
import java.util.UUID
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ThreadFactory
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock

/** What asking for root gave. */
enum class RootCheck { MISSING, DENIED, GRANTED }

/**
 * One `su` shell, kept open while root is in use. A new `su` for every command would make
 * Magisk show its "granted" toast and write a log entry each time, several times a second.
 *
 * Commands go in one at a time over stdin, each run by its own `sh -c` with stdin from
 * /dev/null, under `timeout` where the phone has one that works as expected (checked
 * once when the session opens), and each answer ends with a
 * random marker line plus the exit status. Only commands and files that [ShellPolicy]
 * allows get in. A command that runs past its time ends the whole session; [RootBridge]
 * opens a new one, and `timeout` ends the hung command as well. Free of Android classes so it can
 * be unit-tested with a plain `sh` in place of `su`.
 */
internal class RootSession private constructor(private val process: Process) {

    internal class Reply(val output: String, val status: Int)

    private val lock = ReentrantLock()
    // One reader for the whole session, so nothing it buffered is lost between commands.
    private val reader = process.inputStream.bufferedReader()
    @Volatile private var closed = false
    /** `timeout <seconds> command` works in this shell (toybox; not an old busybox `-t`). */
    @Volatile private var useTimeout = false

    val alive: Boolean get() = !closed && process.isAlive

    /**
     * stdout+stderr of an allowed [command]; null when refused, failed to answer in time, closed,
     * or when it was cut off by `timeout` (124) or couldn't run (126, 127): that output is no answer.
     */
    fun exec(command: String, timeoutMs: Long): String? =
        if (!ShellPolicy.allowsCommand(command)) null else send(command, timeoutMs)?.takeIf { it.status !in NO_ANSWER }?.output

    /** An allowed file's text; null when refused or unreadable (not an empty file). */
    fun readFile(path: String, timeoutMs: Long): String? =
        if (!ShellPolicy.allowsPath(path)) null else send("cat -- $path", timeoutMs)?.takeIf { it.status == 0 }?.output

    fun close() {
        closed = true
        // Our end of stdin first: the root shell reads its end and exits after the current command.
        runCatching { process.outputStream.close() }
        runCatching { process.inputStream.close() }
        process.destroy()
    }

    /** Waiting for an earlier command counts toward [timeoutMs]; that wait alone doesn't end the session. */
    private fun send(script: String, timeoutMs: Long): Reply? {
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs)
        val locked = try {
            lock.tryLock(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (e: InterruptedException) {
            false
        }
        if (!locked) return null
        try {
            return sendLocked(script, timeoutMs, deadline - System.nanoTime())
        } finally {
            lock.unlock()
        }
    }

    private fun sendLocked(script: String, timeoutMs: Long, leftNs: Long): Reply? {
        if (!alive || leftNs <= 0) return null
        val marker = "--sysreadout-${UUID.randomUUID()}--"
        val line = commandLine(script, timeoutMs, marker, useTimeout)
        val reply = readers.submit<Reply?> {
            readReply(reader, marker, ShellExec.MAX_OUTPUT)
        }
        return try {
            process.outputStream.write(line.toByteArray())
            process.outputStream.flush()
            val answer = reply.get(leftNs, TimeUnit.NANOSECONDS)
            if (answer == null) close() // the shell ended
            answer
        } catch (e: Exception) { // broken pipe (su refused and exited), timeout, interrupted
            close()
            null
        } finally {
            reply.cancel(true)
        }
    }

    companion object {
        private val readers: ExecutorService = Executors.newCachedThreadPool(
            ThreadFactory { r -> Thread(r, "root-shell-read").apply { isDaemon = true } },
        )

        private val uidZero = Regex("(^|\\s)uid=0(\\(|\\s|$)")

        /**
         * The line the root shell gets for [script]: run by its own `sh -c`, with [withTimeout]
         * under `timeout` (whole seconds, one more than [timeoutMs]), then the marker line with
         * the exit status. [script] is one single-quoted word, never parsed here.
         */
        fun commandLine(script: String, timeoutMs: Long, marker: String, withTimeout: Boolean): String {
            val seconds = (timeoutMs + 999) / 1000 + 1
            val run = (if (withTimeout) "timeout $seconds " else "") + "sh -c " + quote(script)
            return "$run </dev/null 2>&1; __r=\$?; echo; echo \"$marker \$__r\"\n"
        }

        /** Exit statuses that mean the command gave no answer: cut off by timeout, not runnable, not found. */
        private val NO_ANSWER = setOf(124, 126, 127)

        /** Exits 0 only where `timeout <seconds> command` works the way [commandLine] uses it. */
        private const val TIMEOUT_PROBE = "command -v timeout >/dev/null 2>&1 && timeout 1 true"
        private const val PROBE_MS = 3_000L

        /**
         * Starts `su` with [start] and asks for `id`; [timeoutMs] leaves the root manager time
         * to ask the user. GRANTED comes with the open session, the others with null.
         */
        fun open(start: () -> Process, timeoutMs: Long): Pair<RootCheck, RootSession?> {
            val process = try {
                start()
            } catch (e: Exception) { // IOException: no su binary
                return RootCheck.MISSING to null
            }
            val session = RootSession(process)
            val reply = session.send("id", timeoutMs)
            if (reply != null && isRoot(reply.output)) {
                session.useTimeout = session.send(TIMEOUT_PROBE, PROBE_MS)?.status == 0
                if (session.alive) return RootCheck.GRANTED to session
            }
            session.close()
            return RootCheck.DENIED to null
        }

        /** True when `id` printed uid 0. */
        fun isRoot(idOutput: String): Boolean = uidZero.containsMatchIn(idOutput)

        /** [s] as one single-quoted shell word. */
        fun quote(s: String): String = "'" + s.replace("'", "'\\''") + "'"

        /**
         * The output before "\n[marker] <status>\n" (at most [limit] chars, the rest drained),
         * or null when the stream ends first.
         */
        fun readReply(reader: Reader, marker: String, limit: Int): Reply? {
            val end = "\n$marker "
            val buf = StringBuilder()
            val chunk = CharArray(8192)
            var from = 0 // no marker starts before this index
            while (true) {
                val n = reader.read(chunk)
                if (n < 0) return null
                buf.appendRange(chunk, 0, n)
                val at = buf.indexOf(end, from)
                if (at >= 0) {
                    val eol = buf.indexOf("\n", at + end.length)
                    if (eol < 0) {
                        from = at // the status line isn't complete yet
                        continue
                    }
                    val status = buf.substring(at + end.length, eol).trim().toIntOrNull() ?: return null
                    return Reply(buf.substring(0, minOf(at, limit)), status)
                }
                // Keep the first [limit] chars and the tail a marker could start in.
                val tail = maxOf(0, buf.length - end.length + 1)
                if (tail > limit) buf.delete(limit, tail)
                from = maxOf(0, buf.length - end.length + 1)
            }
        }
    }
}

/**
 * [IShellService]'s calls as root, through one open `su` session ([RootSession]). Same
 * allow-list as [ShellService] and [DirectShell]; reverse DNS needs no rights and runs
 * here in the app. This is a local binder that never leaves SysReadout's process.
 */
class RootShell internal constructor(private val session: RootSession) : IShellService.Stub() {

    // SysReadout calls this object directly, never through a transaction. Should it ever be
    // passed to another process by mistake, refuse: it runs commands as root.
    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean =
        if (Binder.getCallingUid() != android.os.Process.myUid()) false else super.onTransact(code, data, reply, flags)

    val alive: Boolean get() = session.alive

    override fun destroy() = session.close()

    override fun protocol(): Int = ShellProtocol.VERSION

    override fun exec(command: String, timeoutMs: Long): String? = session.exec(command, timeoutMs)

    override fun readFile(path: String): String? = session.readFile(path, READ_FILE_MS)

    override fun resolve(ips: String): String =
        ShellExec.resolve(ips.lines().filter { it.isNotBlank() }, RESOLVE_BUDGET_MS)
            .entries.joinToString("\n") { (ip, host) -> "$ip\t$host" }

    private companion object {
        /** Same as ShellService: all lookups of one call together. */
        const val RESOLVE_BUDGET_MS = 3_000L
        /** The bridge gives readFile 3 s plus slack. */
        const val READ_FILE_MS = 2_500L
    }
}
