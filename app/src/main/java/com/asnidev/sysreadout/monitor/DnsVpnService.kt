package com.asnidev.sysreadout.monitor

import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import android.util.Log
import com.asnidev.sysreadout.system.CrashGuard
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.SocketTimeoutException
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * The optional DNS monitor: a VPN that routes nothing but DNS. Android sends
 * every app's lookups to a fake resolver address inside this interface; each
 * query is noted (which app, which name, which addresses came back) and
 * relayed unchanged to the network's real DNS server. All other traffic
 * bypasses it. SysReadout itself is excluded so its relaying can't loop.
 */
class DnsVpnService : VpnService() {

    @Volatile private var tun: ParcelFileDescriptor? = null
    @Volatile private var running = false
    // Bounded: while the network is down, queries back up; drop the oldest (the app retries) rather than pile up.
    private val pool = ThreadPoolExecutor(
        4, 4, 30, TimeUnit.SECONDS, ArrayBlockingQueue(128), ThreadPoolExecutor.DiscardOldestPolicy(),
    )
    private val cm by lazy { getSystemService(ConnectivityManager::class.java) }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Android restarts this service on its own (sticky, always-on VPN): in safe mode, refuse.
        if (intent?.action == ACTION_STOP || CrashGuard.isSafeMode(this)) {
            shutdown()
            stopSelf()
            return START_NOT_STICKY
        }
        if (tun == null && !establish()) {
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onRevoke() {
        // Another VPN took over, or the user switched us off in system settings.
        shutdown()
        stopSelf()
    }

    override fun onDestroy() {
        shutdown()
        pool.shutdownNow()
        super.onDestroy()
    }

    private fun establish(): Boolean {
        // establish() only works for the app Android last "prepared"; doing it here
        // also covers starts that didn't come through the settings switch (always-on VPN).
        if (prepare(this) != null) {
            Log.w(TAG, "not allowed to run a VPN: the user hasn't approved it")
            return false
        }
        val fd = runCatching {
            Builder()
                .setSession("SysReadout DNS monitor")
                .setMtu(MTU)
                .addAddress(VPN_ADDRESS, 32)
                .addRoute(DNS_ADDRESS, 32)
                .addDnsServer(DNS_ADDRESS)
                .setBlocking(false)
                .apply { runCatching { addDisallowedApplication(packageName) } }
                .establish()
        }.onFailure { Log.w(TAG, "couldn't start the DNS monitor", it) }.getOrNull() ?: return false
        tun = fd
        running = true
        DnsLog.running.value = true
        thread(name = "dns-monitor") { loop(fd) }
        return true
    }

    private fun shutdown() {
        running = false
        DnsLog.running.value = false
        runCatching { tun?.close() }
        tun = null
    }

    private fun loop(fd: ParcelFileDescriptor) {
        val input = FileInputStream(fd.fileDescriptor)
        val output = FileOutputStream(fd.fileDescriptor)
        val poll = StructPollfd().apply {
            this.fd = fd.fileDescriptor
            events = OsConstants.POLLIN.toShort()
        }
        val buf = ByteArray(MTU)
        while (running) {
            try {
                // Wake up every second so shutdown() never waits on a blocked read.
                if (Os.poll(arrayOf(poll), 1000) <= 0) continue
                val n = input.read(buf)
                if (n <= 0) continue
                val rst = Packets.tcpResetFor(buf, n)
                if (rst != null) {
                    synchronized(output) { runCatching { output.write(rst) } }
                    continue
                }
                val query = Packets.parseUdp4(buf, n) ?: continue
                if (query.dstPort != 53) continue // e.g. the DNS-over-TLS probe to :853: let it time out
                val uid = ownerUid(query) // must be asked while the app's socket still exists
                pool.execute { answer(query, uid, output) }
            } catch (e: ErrnoException) {
                if (e.errno != OsConstants.EINTR) {
                    if (running) Log.w(TAG, "tun read failed", e)
                    break
                }
            } catch (e: IOException) {
                if (running) Log.w(TAG, "tun read failed", e)
                break
            } catch (e: RejectedExecutionException) { // the service is being destroyed
                break
            } catch (e: Exception) {
                if (running) Log.w(TAG, "dns monitor loop failed", e)
                break
            }
        }
        // Ending on its own leaves the VPN up with nobody answering: every lookup on
        // the phone would hang. Take it down instead.
        if (running) {
            Log.w(TAG, "dns monitor stopped reading; shutting it down")
            shutdown()
            stopSelf()
        }
    }

    private fun answer(query: UdpPacket, uid: Int, output: FileOutputStream) {
        try {
            val full = relay(query.payload) ?: return
            // A reply must fit one packet on the tun; bigger answers go back marked truncated.
            val response = Dns.truncated(full, MTU - 28)
            val reply = Packets.buildUdp4(query.dstIp, query.srcIp, query.dstPort, query.srcPort, response)
            synchronized(output) { runCatching { output.write(reply) } }
            Dns.question(query.payload)?.let { q ->
                DnsLog.add(DnsLog.Lookup(System.currentTimeMillis(), uid, q.name, Dns.addresses(full)))
            }
        } catch (e: Exception) { // a thrown exception on a pool thread would crash the launcher
            Log.w(TAG, "couldn't answer a lookup", e)
        }
    }

    /** Sends the query to the real resolver(s) and returns the raw answer. */
    private fun relay(message: ByteArray): ByteArray? {
        for (server in upstream()) {
            try {
                DatagramSocket().use { socket ->
                    protect(socket)
                    // Connected: the kernel drops datagrams from any other address or port.
                    socket.connect(InetSocketAddress(server, 53)) // throws here, so the next server is tried
                    socket.send(DatagramPacket(message, message.size))
                    val buf = ByteArray(65_535) // the largest UDP answer, so none comes back cut off
                    val deadline = SystemClock.elapsedRealtime() + RELAY_TIMEOUT_MS
                    while (true) {
                        val left = deadline - SystemClock.elapsedRealtime()
                        if (left <= 0) throw SocketTimeoutException()
                        socket.soTimeout = left.toInt()
                        val packet = DatagramPacket(buf, buf.size)
                        socket.receive(packet)
                        val reply = buf.copyOf(packet.length)
                        // A forged reply must also guess the ID and the question; ignore it and wait on.
                        if (matchesQuery(message, reply)) return reply
                    }
                }
            } catch (_: IOException) {
                // try the next server
            }
        }
        return null
    }

    /**
     * SysReadout is excluded from its own VPN, so its default network is the real one.
     * Only that network's own servers: with none (offline), the lookup goes unanswered
     * as it would without the monitor, rather than to some public resolver.
     */
    private fun upstream(): List<InetAddress> =
        cm.getLinkProperties(cm.activeNetwork)?.dnsServers.orEmpty()
            .filterNot { it.hostAddress == DNS_ADDRESS }

    private fun ownerUid(p: UdpPacket): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return -1
        return runCatching {
            cm.getConnectionOwnerUid(
                OsConstants.IPPROTO_UDP,
                InetSocketAddress(InetAddress.getByAddress(p.srcIp), p.srcPort),
                InetSocketAddress(InetAddress.getByAddress(p.dstIp), p.dstPort),
            )
        }.getOrDefault(-1)
    }

    companion object {
        private const val TAG = "DnsMonitor"
        private const val ACTION_STOP = "com.asnidev.sysreadout.DNS_STOP"
        private const val MTU = 4096
        /** How long one resolver gets to answer, wrong replies included. */
        private const val RELAY_TIMEOUT_MS = 4_000L
        /** The DNS monitor's own tun address (the ip row leaves it out). */
        const val TUN_ADDRESS = "10.111.222.1"
        private const val VPN_ADDRESS = TUN_ADDRESS
        const val DNS_ADDRESS = "10.111.222.2"

        /** Null when the user has already allowed the VPN; otherwise the consent screen to show. */
        fun consentIntent(context: Context): Intent? = prepare(context)

        /** False when Android refused (e.g. SysReadout isn't in the foreground). */
        fun start(context: Context): Boolean = runCatching {
            context.startService(Intent(context, DnsVpnService::class.java)) != null
        }.onFailure { Log.w(TAG, "couldn't start the DNS monitor", it) }.getOrDefault(false)

        fun stop(context: Context) {
            if (!DnsLog.running.value) return
            runCatching { context.startService(Intent(context, DnsVpnService::class.java).setAction(ACTION_STOP)) }
                .onFailure { Log.w(TAG, "couldn't stop the DNS monitor", it) }
        }
    }
}

/**
 * True when [reply] answers [query]: a response with the same 16-bit ID and the same
 * question (name, type, class). Names compare without case: some resolvers change it.
 */
internal fun matchesQuery(query: ByteArray, reply: ByteArray): Boolean {
    if (query.size < 12 || reply.size < 12) return false
    if (query[0] != reply[0] || query[1] != reply[1]) return false // the ID
    if (reply[2].toInt() and 0x80 == 0) return false // QR: not a response
    val count = Packets.u16(query, 4)
    if (count < 1 || Packets.u16(reply, 4) != count) return false
    // The first question as the query has it: plain labels (no compression), then type and class.
    var i = 12
    while (true) {
        if (i >= query.size) return false
        val len = query[i].toInt() and 0xFF
        if (len == 0) break
        if (len > 63) return false
        i += len + 1
    }
    val end = i + 1 + 4
    if (end > query.size || end > reply.size) return false
    for (k in 12 until end) {
        val a = query[k]
        val b = reply[k]
        if (a != b && (k >= end - 4 || lower(a) != lower(b))) return false
    }
    return true
}

private fun lower(b: Byte): Int {
    val c = b.toInt() and 0xFF
    return if (c in 'A'.code..'Z'.code) c + 32 else c
}
