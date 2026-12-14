package com.asnidev.sysreadout.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MonitorPrefsTest {

    @Test
    fun newInstallsStartWithoutShizuku() {
        assertFalse(MonitorPrefs.fromJson(null).shizuku)
        assertFalse(MonitorPrefs().shizuku)
    }

    @Test
    fun settingsFromBeforeTheSwitchKeepUsingShizuku() {
        assertTrue(MonitorPrefs.fromJson("""{"procs":true,"conns":false}""").shizuku)
    }

    @Test
    fun roundTrip() {
        val m = MonitorPrefs(shizuku = true, shizukuTip = true, procSort = ProcSort.MEM, connRows = 9, dnsVpn = true)
        assertEquals(m, MonitorPrefs.fromJson(m.toJson()))
    }

    @Test
    fun backendRoundTrip() {
        val m = MonitorPrefs(shizuku = true, backend = ShellBackend.ROOT)
        assertEquals(ShellBackend.ROOT, MonitorPrefs.fromJson(m.toJson()).backend)
        assertEquals(m, MonitorPrefs.fromJson(m.toJson()))
    }

    @Test
    fun missingOrUnknownBackendIsShizuku() {
        assertEquals(ShellBackend.SHIZUKU, MonitorPrefs().backend)
        assertEquals(ShellBackend.SHIZUKU, MonitorPrefs.fromJson("""{"shizuku":true}""").backend)
        assertEquals(ShellBackend.SHIZUKU, MonitorPrefs.fromJson("""{"backend":"ADB"}""").backend)
        assertEquals(ShellBackend.SHIZUKU, MonitorPrefs.fromJson("""{"backend":"root"}""").backend)
        assertEquals(ShellBackend.SHIZUKU, MonitorPrefs.fromJson("""{"backend":null}""").backend)
    }

    @Test
    fun aRestoredBackupNeverSwitchesRootOn() {
        val root = MonitorPrefs(shizuku = true, backend = ShellBackend.ROOT, procRows = 9).toJson()
        val restored = MonitorPrefs.fromJson(MonitorPrefs.restorable(root))
        assertFalse(restored.shizuku)
        assertEquals(ShellBackend.ROOT, restored.backend)
        assertEquals(9, restored.procRows)
        // A missing "shizuku" key reads as on: it must come back off too.
        assertFalse(MonitorPrefs.fromJson(MonitorPrefs.restorable("""{"backend":"ROOT"}""")).shizuku)
    }

    @Test
    fun aRestoredBackupKeepsShizukuAsItWas() {
        val shizuku = MonitorPrefs(shizuku = true).toJson()
        assertEquals(shizuku, MonitorPrefs.restorable(shizuku))
        val rootOff = MonitorPrefs(shizuku = false, backend = ShellBackend.ROOT).toJson()
        assertEquals(rootOff, MonitorPrefs.restorable(rootOff))
        assertEquals("not json", MonitorPrefs.restorable("not json"))
    }

    @Test
    fun garbageFallsBackToDefaults() {
        assertEquals(MonitorPrefs(), MonitorPrefs.fromJson("not json"))
    }
}
