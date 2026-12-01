package com.asnidev.sysreadout.monitor

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShellServiceCallerTest {

    private val app = 10_123
    private val shell = 2_000

    @Test fun answersTheAppShizukuAndRoot() {
        assertTrue(callerAllowed(app, app, shell))
        assertTrue(callerAllowed(shell, app, shell)) // Shizuku's server: interface descriptor, destroy()
        assertTrue(callerAllowed(0, app, shell))
    }

    @Test fun refusesOtherApps() {
        assertFalse(callerAllowed(10_124, app, shell))
        assertFalse(callerAllowed(1_000, app, shell))
        // The same app in another user is another uid.
        assertFalse(callerAllowed(1_010_123, app, shell))
    }

    @Test fun aRootHelperRefusesTheShellUser() {
        assertFalse(callerAllowed(shell, app, 0))
    }
}
