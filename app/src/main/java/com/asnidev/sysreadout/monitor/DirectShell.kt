package com.asnidev.sysreadout.monitor

import android.os.Binder
import android.os.Parcel
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.ThreadFactory
import java.util.concurrent.TimeUnit

/** `sh -c` script that runs [command] with stderr merged into stdout. */
internal fun directScript(command: String): String = "exec 2>&1\n$command"

/**
 * [ShellService]'s calls without the helper process, for when Shizuku can't start it:
 * Shizuku 13.6.0 crashes in `LoadedApk.makeApplication` on some ROMs before
 * [ShellService] exists (seen on a Lenovo tablet with Android 13). Shell-user work runs
 * as [RemoteProcess]es; reverse DNS needs no shell rights and runs here in the app.
 * This is a local binder that never leaves SysReadout's process.
 */
class DirectShell : IShellService.Stub() {

    // SysReadout calls this object directly, never through a transaction. Should it ever be
    // passed to another process by mistake, refuse: it runs commands with Shizuku's rights.
    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean =
        if (Binder.getCallingUid() != android.os.Process.myUid()) false else super.onTransact(code, data, reply, flags)

    override fun destroy() = Unit

    override fun protocol(): Int = ShellProtocol.VERSION

    // The same allow-list as ShellService: these processes also run with shell rights.
    override fun exec(command: String, timeoutMs: Long): String? =
        if (!ShellPolicy.allowsCommand(command)) {
            null
        } else {
            ShellExec.run(command, timeoutMs) { RemoteProcess.start("sh", "-c", directScript(it)) }
        }

    override fun readFile(path: String): String? {
        if (!ShellPolicy.allowsPath(path)) return null
        val process = runCatching { RemoteProcess.start("cat", "--", path) }.getOrNull() ?: return null
        val output = readers.submit<String> {
            process.inputStream.bufferedReader().use { ShellExec.readCapped(it, ShellExec.MAX_OUTPUT) }
        }
        return try {
            runCatching { process.outputStream.close() }
            val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(READ_FILE_MS)
            val text = output.get(READ_FILE_MS, TimeUnit.MILLISECONDS)
            val left = (deadline - System.nanoTime()).coerceAtLeast(0)
            // Unreadable is null, as in ShellService, not an empty file.
            text.takeIf { process.waitFor(left, TimeUnit.NANOSECONDS) && process.exitValue() == 0 }
        } catch (e: Exception) { // timeout, interrupted, read or binder failure
            null
        } finally {
            process.destroy()
            output.cancel(true)
        }
    }

    override fun resolve(ips: String): String =
        ShellExec.resolve(ips.lines().filter { it.isNotBlank() }, RESOLVE_BUDGET_MS)
            .entries.joinToString("\n") { (ip, host) -> "$ip\t$host" }

    private companion object {
        /** Same as ShellService: all lookups of one call together. */
        const val RESOLVE_BUDGET_MS = 3_000L
        /** The bridge gives readFile 3 s plus slack. */
        const val READ_FILE_MS = 2_500L

        val readers: ExecutorService = Executors.newCachedThreadPool(
            ThreadFactory { r -> Thread(r, "direct-shell-read").apply { isDaemon = true } },
        )
    }
}
