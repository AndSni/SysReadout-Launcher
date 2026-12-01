package com.asnidev.sysreadout.monitor

import android.content.Context
import android.os.Binder
import android.os.Parcel
import android.os.Process
import java.io.File
import kotlin.system.exitProcess

/**
 * Shizuku "user service": Shizuku starts this class in its own process with
 * the shell uid, which can see every process and socket. Keep it free of
 * Android app state: the Context is only read for SysReadout's uid, and it gives
 * no access to SysReadout's storage. The work itself is in [ShellExec].
 *
 * Shizuku (13+, and Sui) calls the Context constructor when there is one. There is
 * no no-arg constructor on purpose: a Shizuku that can't pass the Context fails to
 * start the helper, and [ShizukuBridge] then uses [DirectShell] instead.
 */
class ShellService(context: Context) : IShellService.Stub() {

    /** SysReadout in the user that started the helper: the only app that may call it. */
    private val appUid = context.applicationInfo.uid

    // Any process that gets this binder could run commands with shell rights. Besides
    // SysReadout, only Shizuku's server (same uid as this process, or root) may call:
    // it asks for the interface descriptor and sends destroy().
    override fun onTransact(code: Int, data: Parcel, reply: Parcel?, flags: Int): Boolean =
        if (callerAllowed(Binder.getCallingUid(), appUid, Process.myUid())) {
            super.onTransact(code, data, reply, flags)
        } else {
            false
        }

    override fun destroy() {
        ShellExec.shutdown()
        exitProcess(0)
    }

    override fun protocol(): Int = ShellProtocol.VERSION

    override fun exec(command: String, timeoutMs: Long): String? =
        if (ShellPolicy.allowsCommand(command)) ShellExec.run(command, timeoutMs) else null

    override fun readFile(path: String): String? =
        if (ShellPolicy.allowsPath(path)) runCatching { File(path).readText() }.getOrNull() else null

    override fun resolve(ips: String): String =
        ShellExec.resolve(ips.lines().filter { it.isNotBlank() }, RESOLVE_BUDGET_MS)
            .entries.joinToString("\n") { (ip, host) -> "$ip\t$host" }

    private companion object {
        /** All lookups of one call together; the caller gives up a little after this. */
        const val RESOLVE_BUDGET_MS = 3_000L
    }
}

/** The callers [ShellService] answers: [appUid], its own uid, and root (which has these rights anyway). */
internal fun callerAllowed(caller: Int, appUid: Int, ownUid: Int): Boolean =
    caller == appUid || caller == ownUid || caller == 0
