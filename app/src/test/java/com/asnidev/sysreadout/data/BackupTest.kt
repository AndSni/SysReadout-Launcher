package com.asnidev.sysreadout.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.Base64

class BackupTest {

    // android.util.Base64 is a stub in unit tests; java.util's does the same job here.
    private val enc: (ByteArray) -> String = { Base64.getEncoder().encodeToString(it) }
    private val dec: (String) -> ByteArray = { Base64.getDecoder().decode(it) }

    @Test
    fun roundTripKeepsEveryTypeAndFont() {
        val b = Backup(
            settings = mapOf(
                "show_clock" to false,
                "log_interval" to 5,
                "big" to 1_099_511_627_776L,
                "ratio" to 0.5f,
                "banner" to "MY PHONE\n{date}",
                "hidden" to setOf("a/b#0", "c/d#10"),
            ),
            fonts = mapOf("Mine.ttf" to byteArrayOf(1, 2, 3)),
            appVersion = "0.2.5",
        )
        assertEquals(b, Backup.fromJson(b.toJson(enc), dec))
    }

    @Test
    fun blankRowIdsSurviveARoundTrip() {
        val rows = "up,blank:1,cpu,blank:2,blank:10"
        val b = Backup(settings = mapOf("log_rows" to rows))
        assertEquals(rows, Backup.fromJson(b.toJson(enc), dec).settings["log_rows"])
    }

    @Test
    fun otherFilesAreRefused() {
        for (text in listOf("not json", "{}", """{"format":"something-else"}""")) {
            try {
                Backup.fromJson(text, dec)
                fail("accepted $text")
            } catch (_: Backup.InvalidBackup) {
            }
        }
    }

    @Test
    fun aNewerFormatIsRefused() {
        try {
            Backup.fromJson("""{"format":"sysreadout-backup","version":99}""", dec)
            fail()
        } catch (e: Backup.InvalidBackup) {
            assertTrue(e.message!!.contains("newer"))
        }
    }

    @Test
    fun unknownTypesAndUnsafeFontNamesAreSkipped() {
        val text = """{"format":"sysreadout-backup","version":1,
            "settings":{"ok":{"t":"bool","v":true},"future":{"t":"blob","v":"x"}},
            "fonts":{"../../evil.ttf":"AQI=","notafont.sh":"AQI="}}"""
        val b = Backup.fromJson(text, dec)
        assertEquals(mapOf("ok" to true), b.settings)
        assertEquals(setOf("_.._evil.ttf"), b.fonts.keys)
    }

    @Test
    fun fontNames() {
        assertEquals("My_Font.otf", Backup.fontName("My Font.otf"))
        assertNull(Backup.fontName("..."))
        assertNull(Backup.fontName("x.exe"))
    }

    private val known = mapOf("show_clock" to "bool", "log_interval" to "int", "banner" to "string", "hidden" to "strings")

    @Test
    fun aKnownKeyWithAnotherTypeIsNotRestored() {
        val values = mapOf("show_clock" to "x", "log_interval" to true, "banner" to 5, "hidden" to "a/b#0")
        assertEquals(emptyMap<String, Any>(), Backup.restorable(values, known, emptySet()))
    }

    @Test
    fun aKnownKeyWithItsOwnTypeIsRestored() {
        val values = mapOf("show_clock" to false, "log_interval" to 5, "banner" to "MY PHONE", "hidden" to setOf("a/b#0"))
        assertEquals(values, Backup.restorable(values, known, emptySet()))
    }

    @Test
    fun anUnknownKeyIsRestoredAsItIs() {
        val values = mapOf("from_a_newer_version" to 1_099_511_627_776L, "another" to 0.5f)
        assertEquals(values, Backup.restorable(values, known, emptySet()))
    }

    @Test
    fun aLocalOnlyKeyIsNeverRestored() {
        val values = mapOf("hidden_contacts" to setOf("lookup-key"), "show_clock" to true)
        assertEquals(
            mapOf("show_clock" to true),
            Backup.restorable(values, known + ("hidden_contacts" to "strings"), setOf("hidden_contacts")),
        )
    }

    @Test
    fun aWrongTypeFromAFileIsDropped() {
        val text = """{"format":"sysreadout-backup","version":1,
            "settings":{"show_clock":{"t":"string","v":"x"},"show_date":{"t":"bool","v":false}}}"""
        val b = Backup.fromJson(text, dec)
        assertEquals(
            mapOf("show_date" to false),
            Backup.restorable(b.settings, mapOf("show_clock" to "bool", "show_date" to "bool"), emptySet()),
        )
    }

    @Test
    fun wrongTypesAreCountedAsSkipped() {
        val values = mapOf("show_clock" to "x", "log_interval" to true, "banner" to "ok", "from_newer" to 1)
        assertEquals(2, Backup.skipped(values, known, emptySet()))
    }

    @Test
    fun nothingIsSkippedForAGoodBackup() {
        val values = mapOf("show_clock" to false, "from_newer" to 0.5f)
        assertEquals(0, Backup.skipped(values, known, emptySet()))
    }

    @Test
    fun aLocalOnlyKeyIsNotCountedAsSkipped() {
        val values = mapOf("hidden_contacts" to setOf("k"), "show_clock" to "x")
        assertEquals(1, Backup.skipped(values, known + ("hidden_contacts" to "strings"), setOf("hidden_contacts")))
    }

    private val lockKnown = known + mapOf("snapshot_private" to "bool", "lock_mode" to "string")

    @Test
    fun lockScreenKeysAreNeverRestored() {
        val values = mapOf("snapshot_private" to false, "lock_mode" to "SNAPSHOT", "show_clock" to false)
        assertEquals(
            mapOf("show_clock" to false),
            Backup.restorable(values, lockKnown, SettingsStore.NOT_BACKED_UP + SettingsStore.KEPT_ON_RESTORE),
        )
    }

    @Test
    fun lockScreenKeysAreNotCountedAsSkipped() {
        val values = mapOf("snapshot_private" to false, "lock_mode" to "SNAPSHOT", "show_clock" to "x")
        assertEquals(
            1,
            Backup.skipped(values, lockKnown, SettingsStore.NOT_BACKED_UP + SettingsStore.KEPT_ON_RESTORE),
        )
    }

    @Test
    fun lockScreenKeysStayInTheBackupFile() {
        val b = Backup(mapOf("snapshot_private" to false, "lock_mode" to "SNAPSHOT"))
        assertEquals(b, Backup.fromJson(b.toJson(enc), dec))
    }

    @Test
    fun hideStatusBarRoundTripsAndMissingKeyKeepsTheDefault() {
        val b = Backup(mapOf("hide_status_bar" to true))
        assertEquals(b, Backup.fromJson(b.toJson(enc), dec))
        assertNull(Backup.fromJson(Backup(emptyMap()).toJson(enc), dec).settings["hide_status_bar"])
    }

    @Test
    fun theStoreKnowsItsKeyTypes() {
        val types = SettingsStore.knownTypes
        assertEquals("bool", types["hide_status_bar"])
        assertEquals("bool", types["show_clock"])
        assertEquals("int", types["log_interval"])
        assertEquals("int", types["top_gap"])
        assertEquals("string", types["theme"])
        assertEquals("strings", types["hidden"])
        assertNull(types[SettingsStore.HIDDEN_CONTACTS]) // in the local-only file now
    }

    @Test
    fun restoreSwitchesRootAccessOff() {
        val monitor = MonitorPrefs(shizuku = true, backend = ShellBackend.ROOT).toJson()
        val known = mapOf(Backup.MONITOR_KEY to "string", "show_clock" to "bool")
        val out = Backup.restorable(mapOf(Backup.MONITOR_KEY to monitor, "show_clock" to true), known, emptySet())
        assertEquals(false, MonitorPrefs.fromJson(out[Backup.MONITOR_KEY] as String).shizuku)
        assertEquals(true, out["show_clock"])
        // Shizuku as the method is restored as it was.
        val shizuku = MonitorPrefs(shizuku = true).toJson()
        assertEquals(shizuku, Backup.restorable(mapOf(Backup.MONITOR_KEY to shizuku), known, emptySet())[Backup.MONITOR_KEY])
    }
}
