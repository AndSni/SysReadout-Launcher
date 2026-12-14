package com.asnidev.sysreadout.monitor

import com.asnidev.sysreadout.data.MonitorPrefs
import com.asnidev.sysreadout.data.ShellBackend
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShellConsentTest {

    private val root = MonitorPrefs(shizuku = true, backend = ShellBackend.ROOT)
    private val shizuku = MonitorPrefs(shizuku = true, backend = ShellBackend.SHIZUKU)

    @Test fun restoredRootSettingsAloneNeverRunRoot() {
        // Settings say root and on (from Android's backup or a transfer), but this phone never agreed.
        assertFalse(ShellConsent.runs(root, safe = false, consent = false))
        assertTrue(ShellConsent.waiting(root, safe = false, consent = false))
    }

    @Test fun rootRunsWithThisPhonesConsent() {
        assertTrue(ShellConsent.runs(root, safe = false, consent = true))
        assertFalse(ShellConsent.waiting(root, safe = false, consent = true))
    }

    @Test fun shizukuNeedsNoConsent() {
        assertTrue(ShellConsent.runs(shizuku, safe = false, consent = false))
        assertFalse(ShellConsent.waiting(shizuku, safe = false, consent = false))
    }

    @Test fun offOrSafeModeRunsNothingAndWaitsForNothing() {
        for (consent in listOf(true, false)) {
            assertFalse(ShellConsent.runs(root.copy(shizuku = false), false, consent))
            assertFalse(ShellConsent.runs(root, safe = true, consent = consent))
            assertFalse(ShellConsent.runs(shizuku, safe = true, consent = consent))
            assertFalse(ShellConsent.waiting(root.copy(shizuku = false), false, consent))
            assertFalse(ShellConsent.waiting(root, safe = true, consent = consent))
        }
    }

    @Test fun onlyTheUsersChoiceSetsOrClearsIt() {
        assertTrue(ShellConsent.afterMethod(ShellBackend.ROOT))
        assertFalse(ShellConsent.afterMethod(ShellBackend.SHIZUKU))
        assertTrue(ShellConsent.afterToggle(on = true, backend = ShellBackend.ROOT))
        assertFalse(ShellConsent.afterToggle(on = false, backend = ShellBackend.ROOT))
        assertFalse(ShellConsent.afterToggle(on = true, backend = ShellBackend.SHIZUKU))
    }
}
