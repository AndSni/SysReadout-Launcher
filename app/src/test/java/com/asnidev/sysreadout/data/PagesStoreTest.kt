package com.asnidev.sysreadout.data

import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Base64

class PagesStoreTest {

    private val a = AppKey("pkg.a", "Main", 0)
    private val b = AppKey("pkg.b", "pkg.b.Main", 10)
    private val extraKey = stringPreferencesKey("pages_extra")

    @Test
    fun pageSettingsRoundTrip() {
        val saved = LauncherPrefs(
            pageCount = 3, loopPages = true, pageIndicator = false, clockPage = 2,
            extraPages = listOf(listOf(a, b), emptyList(), listOf(b), emptyList()),
        )
        val p = mutablePreferencesOf()
        SettingsStore.writePages(p, saved)
        assertEquals(saved, SettingsStore.readPages(p, LauncherPrefs()))
    }

    @Test
    fun missingKeysAreOnePageNoLoopAndTheIndicatorOn() {
        val read = SettingsStore.readPages(mutablePreferencesOf(), LauncherPrefs())
        assertEquals(1, read.pageCount)
        assertEquals(false, read.loopPages)
        assertEquals(true, read.pageIndicator)
        assertEquals(emptyList<List<AppKey>>(), read.extraPages)
    }

    @Test
    fun fourListsAreAlwaysStored() {
        val p = mutablePreferencesOf()
        SettingsStore.writePages(p, LauncherPrefs())
        assertEquals("[[],[],[],[]]", p[extraKey])
    }

    @Test
    fun brokenTextGivesEmptyPages() {
        for (text in listOf("", "x", "{}", "[1,2]", "[".repeat(100_000))) {
            val read = SettingsStore.readPages(mutablePreferencesOf(extraKey to text), LauncherPrefs())
            assertEquals(emptyList<List<AppKey>>(), read.extraPages)
        }
    }

    @Test
    fun brokenEntriesAndExtraListsAreDropped() {
        val text = """[["junk", 5, null, "${a.encode()}"], 7, [], [], ["${b.encode()}"]]"""
        val read = SettingsStore.readPages(mutablePreferencesOf(extraKey to text), LauncherPrefs())
        assertEquals(listOf(listOf(a), emptyList(), emptyList(), emptyList()), read.extraPages)
    }

    @Test
    fun thePageCountIsClamped() {
        for ((saved, shown) in listOf(99 to 5, -3 to 1, 0 to 1)) {
            val p = mutablePreferencesOf(intPreferencesKey("page_count") to saved)
            assertEquals(shown, SettingsStore.readPages(p, LauncherPrefs()).pageCount)
        }
    }

    @Test
    fun aBackupKeepsThePageSettings() {
        val b = Backup(mapOf("page_count" to 3, "loop_pages" to true, "page_indicator" to false, "pages_extra" to "[[],[],[],[]]"))
        val json = b.toJson { Base64.getEncoder().encodeToString(it) }
        assertEquals(b, Backup.fromJson(json) { Base64.getDecoder().decode(it) })
        assertEquals(b.settings, Backup.restorable(b.settings, SettingsStore.knownTypes, emptySet()))
    }

    @Test
    fun aMissingEnabledKeyFollowsThePageCount() {
        for ((count, on) in listOf(1 to false, 2 to true, 5 to true)) {
            val p = mutablePreferencesOf(intPreferencesKey("page_count") to count)
            assertEquals(on, SettingsStore.readPages(p, LauncherPrefs()).pagesEnabled)
        }
        assertEquals(false, SettingsStore.readPages(mutablePreferencesOf(), LauncherPrefs()).pagesEnabled)
    }

    @Test
    fun aSavedEnabledKeyWins() {
        val p = mutablePreferencesOf(
            intPreferencesKey("page_count") to 3,
            booleanPreferencesKey("pages_enabled") to false,
        )
        assertEquals(false, SettingsStore.readPages(p, LauncherPrefs()).pagesEnabled)
    }

    @Test
    fun theStoreKnowsThePageKeyTypes() {
        val types = SettingsStore.knownTypes
        assertEquals("int", types["page_count"])
        assertEquals("bool", types["pages_enabled"])
        assertEquals("bool", types["custom_wallpaper"])
        assertEquals("string", types["main_background"])
        assertEquals("bool", types["loop_pages"])
        assertEquals("bool", types["page_indicator"])
        assertEquals("string", types["pages_extra"])
    }
}
