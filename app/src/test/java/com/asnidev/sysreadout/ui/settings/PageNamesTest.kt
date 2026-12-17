package com.asnidev.sysreadout.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PageNamesTest {

    @Test
    fun settingsPagesOpenByName() {
        val names = mapOf(
            "appearance" to Page.Appearance, "home" to Page.Home, "pages" to Page.Pages, "Log" to Page.Log,
            "drawer" to Page.Drawer, "lock" to Page.Lock, "gestures" to Page.Gestures, "backup" to Page.Backup,
            "wallpaper" to Page.Wallpaper, "about" to Page.About, "crt" to Page.Crt,
            "shizuku" to Page.Shizuku, "shell" to Page.Shizuku,
        )
        names.forEach { (name, page) -> assertEquals(name, page, Page.byName(name)) }
        assertNull(Page.byName("root"))
        assertNull(Page.byName(""))
    }
}
