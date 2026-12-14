package com.asnidev.sysreadout.monitor

import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.BeforeClass
import org.junit.Test
import java.io.File
import java.io.IOException
import java.io.Reader
import java.io.StringReader
import java.nio.file.Files

/** [RootSession] with the host's `sh` in place of `su`; a fake `id` and `top` stand in for root's. */
class RootShellTest {

    companion object {
        private const val TOP = "top -b -n 1 -q -o PID,UID,%CPU,RES,NAME"
        private lateinit var bin: File

        @BeforeClass @JvmStatic
        fun fakeTools() {
            bin = Files.createTempDirectory("fake-su").toFile()
            tool("id", "echo 'uid=0(root) gid=0(root) groups=0(root)'")
            tool("top", "echo fake top")
        }

        @AfterClass @JvmStatic
        fun cleanUp() {
            bin.deleteRecursively()
        }

        private fun tool(name: String, body: String) {
            File(bin, name).apply { writeText("#!/bin/sh\n$body\n") }.setExecutable(true)
        }

        /** A "su" that gives a root shell: sh with the fake tools first in PATH. */
        private fun rootSu(): Process = su(bin.path + File.pathSeparator + System.getenv("PATH"))

        private fun su(path: String): Process = ProcessBuilder("sh").redirectErrorStream(true).also {
            it.environment()["PATH"] = path
        }.start()

        private fun granted(start: () -> Process = ::rootSu): RootSession {
            val (check, session) = RootSession.open(start, 5_000)
            assertEquals(RootCheck.GRANTED, check)
            return session!!
        }
    }

    @Test fun grantedWhenIdSaysUidZero() {
        val session = granted()
        assertTrue(session.alive)
        session.close()
        assertFalse(session.alive)
    }

    @Test fun missingSuIsNoRootNotACrash() {
        val (check, session) = RootSession.open({ throw IOException("Cannot run program \"su\": error=2") }, 5_000)
        assertEquals(RootCheck.MISSING, check)
        assertNull(session)
    }

    @Test fun anotherUidIsDenied() {
        // The host's real id: not root (the tests don't run as root).
        val (check, session) = RootSession.open({ ProcessBuilder("sh").redirectErrorStream(true).start() }, 5_000)
        assertEquals(RootCheck.DENIED, check)
        assertNull(session)
    }

    @Test fun suThatRefusesAndExitsIsDenied() {
        val refuse = { ProcessBuilder("sh", "-c", "echo 'su: uid 10123 not allowed to su'; exit 1").redirectErrorStream(true).start() }
        assertEquals(RootCheck.DENIED, RootSession.open(refuse, 5_000).first)
    }

    @Test fun anUnansweredPromptTimesOut() {
        val started = System.nanoTime()
        val (check, session) = RootSession.open({ ProcessBuilder("sh", "-c", "sleep 30").start() }, 300)
        assertEquals(RootCheck.DENIED, check)
        assertNull(session)
        assertTrue("gave up in time", (System.nanoTime() - started) / 1_000_000 < 3_000)
    }

    @Test fun runsAllowedCommandsOnly() {
        val session = granted()
        try {
            assertEquals("fake top\n", session.exec(TOP, 5_000))
            assertNull(session.exec("id", 5_000))
            assertNull(session.exec("echo hi", 5_000))
            assertNull(session.exec("$TOP; rm -rf /", 5_000))
            assertNull(session.exec("$TOP\nid", 5_000))
            // The refusals didn't end the session.
            assertEquals("fake top\n", session.exec(TOP, 5_000))
        } finally {
            session.close()
        }
    }

    @Test fun readsAllowedFilesOnly() {
        val session = granted()
        try {
            assertNull(session.readFile("/etc/passwd", 5_000))
            assertNull(session.readFile("/proc/self/environ", 5_000))
            if (File("/proc/loadavg").canRead()) assertNotNull(session.readFile("/proc/loadavg", 5_000))
        } finally {
            session.close()
        }
    }

    @Test fun aCommandThatRunsTooLongEndsTheSession() {
        tool("top", "sleep 10")
        try {
            val session = granted()
            val started = System.nanoTime()
            assertNull(session.exec(TOP, 300))
            assertTrue("gave up in time", (System.nanoTime() - started) / 1_000_000 < 3_000)
            assertFalse(session.alive)
            assertNull(session.exec(TOP, 300))
        } finally {
            tool("top", "echo fake top")
        }
    }

    @Test fun timeoutEndsAHungCommandAfterTheSessionGaveUp() {
        val pidFile = File(bin, "pid")
        tool("top", "echo \$\$ > '${pidFile.path}'; sleep 30")
        try {
            val session = granted()
            assertNull(session.exec(TOP, 500))
            assertFalse(session.alive)
            val pid = waitFor { pidFile.readText().trim().takeIf { it.isNotEmpty() } }!!.toLong()
            // timeout gets ceil(0.5 s) + 1 = 2 s.
            val ended = waitFor(6_000) { if (File("/proc/$pid").exists()) null else true }
            assertTrue("hung command ended", ended == true)
        } finally {
            tool("top", "echo fake top")
            pidFile.delete()
        }
    }

    @Test fun runsWithoutTimeoutWhenThePhoneHasNone() {
        // A PATH with sh and the fake tools only: no timeout binary.
        val bare = Files.createTempDirectory("bare-su").toFile()
        try {
            Files.createSymbolicLink(File(bare, "sh").toPath(), File(shPath()).toPath())
            File(bin, "id").copyTo(File(bare, "id")).setExecutable(true)
            File(bin, "top").copyTo(File(bare, "top")).setExecutable(true)
            val session = granted { su(bare.path) }
            try {
                assertEquals("fake top\n", session.exec(TOP, 5_000))
            } finally {
                session.close()
            }
        } finally {
            bare.deleteRecursively()
        }
    }

    @Test fun waitingForTheLockCountsTowardTheTimeout() {
        tool("top", "sleep 2; echo slow")
        try {
            val session = granted()
            var first: String? = null
            val t = Thread { first = session.exec(TOP, 5_000) }.apply { start() }
            Thread.sleep(300)
            val started = System.nanoTime()
            assertNull(session.exec(TOP, 300))
            assertTrue("gave up in time", (System.nanoTime() - started) / 1_000_000 < 1_500)
            // Only the wait timed out: the session and the first command go on.
            assertTrue(session.alive)
            t.join(10_000)
            assertEquals("slow\n", first)
            session.close()
        } finally {
            tool("top", "echo fake top")
        }
    }

    @Test fun theCommandLineQuotesTheCommandAsOneWord() {
        val line = RootSession.commandLine("logcat -d -v epoch -t 12 '*:E'", 5_000, "--m--", withTimeout = true)
        val word = RootSession.quote("logcat -d -v epoch -t 12 '*:E'")
        assertTrue(line, line.startsWith("timeout 6 sh -c $word </dev/null 2>&1;"))
        assertTrue(line, line.endsWith("echo \"--m-- \$__r\"\n"))
        assertEquals(1, line.count { it == '\n' })
        assertTrue(RootSession.commandLine("x", 1, "m", true).startsWith("timeout 2 sh"))
        assertTrue(RootSession.commandLine("x", 1_001, "m", true).startsWith("timeout 3 sh"))
        assertTrue(RootSession.commandLine("x", 1_001, "m", false).startsWith("sh -c 'x' </dev/null"))
    }

    @Test fun aBrokenTimeoutIsNotUsed() {
        // An old busybox timeout (-t SECS) first in PATH: `timeout 1 true` fails with 127.
        val old = Files.createTempDirectory("old-timeout").toFile()
        try {
            File(old, "timeout").apply { writeText("#!/bin/sh\necho 'timeout: invalid option'; exit 127\n") }.setExecutable(true)
            val session = granted { su(old.path + File.pathSeparator + bin.path + File.pathSeparator + System.getenv("PATH")) }
            try {
                assertEquals("fake top\n", session.exec(TOP, 5_000))
            } finally {
                session.close()
            }
        } finally {
            old.deleteRecursively()
        }
    }

    @Test fun aCutOffOrMissingCommandGivesNoAnswer() {
        val session = granted()
        try {
            tool("top", "echo partial; exit 124")
            assertNull(session.exec(TOP, 5_000))
            tool("top", "echo 'top: not found'; exit 127")
            assertNull(session.exec(TOP, 5_000))
            tool("top", "echo 'not executable'; exit 126")
            assertNull(session.exec(TOP, 5_000))
            // Other failures are answers, as with Shizuku's helper.
            tool("top", "echo some; exit 1")
            assertEquals("some\n", session.exec(TOP, 5_000))
            assertTrue(session.alive)
        } finally {
            tool("top", "echo fake top")
            session.close()
        }
    }

    @Test fun aGrantDoesNotResetTheFailureCount() {
        val count = FailureCount(3, 30_000, 300_000)
        assertNull(count.failed())
        assertNull(count.failed())
        assertEquals(30_000L, count.failed())
        // A new su session after the pause (a grant) changes nothing: the next streak pauses longer.
        assertNull(count.failed())
        assertNull(count.failed())
        assertEquals(60_000L, count.failed())
        repeat(20) { count.failed() }
        assertTrue((count.failed() ?: 0L) <= 300_000L)
        // A call that worked starts over.
        count.succeeded()
        assertNull(count.failed())
        assertNull(count.failed())
        assertEquals(30_000L, count.failed())
    }

    @Test fun failuresBetweenSuccessesNeverPause() {
        val count = FailureCount(3, 30_000, 300_000)
        repeat(10) {
            assertNull(count.failed())
            assertNull(count.failed())
            count.succeeded()
        }
    }

    private fun shPath(): String =
        System.getenv("PATH").split(File.pathSeparator).map { File(it, "sh") }.first { it.canExecute() }.canonicalPath

    private fun <T> waitFor(ms: Long = 3_000, probe: () -> T?): T? {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            runCatching(probe).getOrNull()?.let { return it }
            Thread.sleep(50)
        }
        return null
    }

    @Test fun uidZeroCheck() {
        assertTrue(RootSession.isRoot("uid=0(root) gid=0(root) groups=0(root) context=u:r:magisk:s0"))
        assertTrue(RootSession.isRoot("warning: something\nuid=0(root) gid=0(root)"))
        assertFalse(RootSession.isRoot("uid=10123(u0_a123) gid=10123(u0_a123)"))
        assertFalse(RootSession.isRoot("uid=2000(shell) gid=2000(shell) euid=0(root)"))
        assertFalse(RootSession.isRoot("uid=01(x)"))
        assertFalse(RootSession.isRoot("Permission denied"))
        assertFalse(RootSession.isRoot(""))
    }

    @Test fun replyEndsAtTheMarkerWithItsStatus() {
        val reply = RootSession.readReply(StringReader("line 1\nline 2\n\n--m-- 3\n"), "--m--", 1_000)!!
        assertEquals("line 1\nline 2\n", reply.output)
        assertEquals(3, reply.status)
    }

    @Test fun replyIsNullWhenTheShellEndsFirst() {
        assertNull(RootSession.readReply(StringReader("half an answer"), "--m--", 1_000))
        assertNull(RootSession.readReply(StringReader("out\n--m-- "), "--m--", 1_000))
    }

    @Test fun replyCapsLongOutputAndStillFindsTheMarker() {
        val text = "abcdefghij".repeat(5_000) + "\n--m-- 0\n"
        assertEquals("abcd", RootSession.readReply(StringReader(text), "--m--", 4)!!.output)
        // Three chars at a time: the marker and the status line arrive in pieces.
        val reply = RootSession.readReply(Trickle(text), "--m--", 4)!!
        assertEquals("abcd", reply.output)
        assertEquals(0, reply.status)
        assertEquals("ab\n", RootSession.readReply(Trickle("ab\n\n--m-- 1\n"), "--m--", 100)!!.output)
    }

    @Test fun quotingSurvivesTheShell() {
        val word = RootSession.quote("echo 'it'\\''s' \"\$HOME\" ; x")
        val process = ProcessBuilder("sh", "-c", "printf %s $word").start()
        val output = process.inputStream.bufferedReader().use { it.readText() }
        process.waitFor()
        assertEquals("echo 'it'\\''s' \"\$HOME\" ; x", output)
    }

    @Test fun stateAfterACheck() {
        assertEquals(RootState.NO_ROOT, RootState.after(RootCheck.MISSING))
        assertEquals(RootState.DENIED, RootState.after(RootCheck.DENIED))
        assertEquals(RootState.READY, RootState.after(RootCheck.GRANTED))
        assertTrue(RootState.READY.isReady)
        assertFalse(RootState.CONNECTING.isReady)
    }

    private class Trickle(text: String) : Reader() {
        private val inner = StringReader(text)
        override fun read(cbuf: CharArray, off: Int, len: Int): Int = inner.read(cbuf, off, minOf(len, 3))
        override fun close() = inner.close()
    }
}
