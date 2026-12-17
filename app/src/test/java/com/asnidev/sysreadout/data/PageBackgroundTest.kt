package com.asnidev.sysreadout.data

import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class PageBackgroundTest {

    private val file = "bg-01234567-89ab-cdef-0123-456789abcdef.jpg"
    private val list = listOf(
        PageBackground.FromTheme,
        PageBackground.Solid(0xFF102030),
        PageBackground.Gradient(0xFF000000, 0xFFFFFFFF, GradientShape.CIRCLE, 45, GradientCenter.TOP, 30),
        PageBackground.Image(file, 50),
        PageBackground.FromTheme,
    )

    @Test
    fun roundTripThroughTheStore() {
        val saved = LauncherPrefs(pageBackgrounds = list, backgroundEffect = BackgroundEffect.SLIDE)
        val p = mutablePreferencesOf()
        SettingsStore.writePages(p, saved)
        assertEquals(saved, SettingsStore.readPages(p, LauncherPrefs()))
        assertEquals("string", SettingsStore.knownTypes["page_backgrounds"])
        assertEquals("string", SettingsStore.knownTypes["background_effect"])
    }

    @Test
    fun brokenTextGivesTheTheme() {
        for (text in listOf("", "x", "{}", "[1,2]", "[".repeat(5_000), "[".repeat(100_000))) {
            assertEquals(emptyList<PageBackground>(), PageBackground.decode(text))
        }
        val p = mutablePreferencesOf(stringPreferencesKey("background_effect") to "SPIN")
        assertEquals(BackgroundEffect.FADE, SettingsStore.readPages(p, LauncherPrefs()).backgroundEffect)
    }

    @Test
    fun badEntriesGiveTheTheme() {
        val text = """[{"type":"color","color":"red"}, {"type":"image","file":"../datastore/x"},
            {"type":"gradient","from":"#000000"}, {"type":"video"}, 7]"""
        assertEquals(emptyList<PageBackground>(), PageBackground.decode(text))
    }

    @Test
    fun numbersAreClampedAndColoursOpaque() {
        val text = """[{"type":"gradient","from":"#00102030","to":"#FFFFFF","angle":-20,"dim":500,"shape":"X"},
            {"type":"image","file":"$file","dim":-4}]"""
        val read = PageBackground.decode(text)
        assertEquals(PageBackground.Gradient(0xFF102030, 0xFFFFFFFF, angle = 345, dim = 80), read[0])
        assertEquals(PageBackground.Image(file, 0), read[1])
    }

    @Test
    fun settingEveryPageToTheThemeGivesTheDefault() {
        val one = PageBackground.with(emptyList(), 2, PageBackground.Solid(0xFF000000))
        assertEquals(5, one.size)
        assertEquals(emptyList<PageBackground>(), PageBackground.with(one, 2, PageBackground.FromTheme))
        assertEquals(one, PageBackground.with(one, 9, PageBackground.FromTheme))
        assertEquals(setOf(file), PageBackground.files(list))
    }

    @Test
    fun theMainWallpaperRoundTripsThroughTheStore() {
        for (main in list) {
            val saved = LauncherPrefs(customWallpaper = true, mainBackground = main)
            val p = mutablePreferencesOf()
            SettingsStore.writePages(p, saved)
            assertEquals(saved, SettingsStore.readPages(p, LauncherPrefs()))
        }
    }

    @Test
    fun aBrokenMainWallpaperIsTheTheme() {
        val bad = listOf(
            "", "x", "[]", "{".repeat(5_000), "{\"a\":".repeat(100_000),
            """{"type":"image","file":"../datastore/x"}""", """{"type":"video"}""",
        )
        for (text in bad) {
            val p = mutablePreferencesOf(stringPreferencesKey("main_background") to text)
            val read = SettingsStore.readPages(p, LauncherPrefs())
            assertEquals(PageBackground.FromTheme, read.mainBackground)
            assertEquals(false, read.customWallpaper)
        }
    }

    @Test
    fun withCustomWallpaperOffNothingIsDrawn() {
        assertEquals(emptyList<PageBackground>(), PageBackground.wallpapers(false, list[1], list, 3))
    }

    @Test
    fun themePagesShowTheMainWallpaper() {
        val main = PageBackground.Image(file, 40)
        assertEquals(listOf(main, list[1], list[2]), PageBackground.wallpapers(true, main, list, 3))
        assertEquals(listOf(main, main), PageBackground.wallpapers(true, main, emptyList(), 2))
    }

    @Test
    fun withOnePageOnlyTheMainWallpaperApplies() {
        val pages = listOf<PageBackground>(PageBackground.Solid(0xFF000000))
        assertEquals(listOf(list[2]), PageBackground.wallpapers(true, list[2], pages, 1))
        assertEquals(emptyList<PageBackground>(), PageBackground.wallpapers(true, PageBackground.FromTheme, pages, 1))
    }

    @Test
    fun theMainImageIsKeptWithThePageImages() {
        val other = "bg-11111111-89ab-cdef-0123-456789abcdef.jpg"
        assertEquals(setOf(file, other), PageBackground.used(PageBackground.Image(other), list))
        assertEquals(setOf(other), PageBackground.used(PageBackground.Image(other), emptyList()))
    }

    @Test
    fun aNewImageIsDimmedAndAReplacedOneKeepsItsDim() {
        assertEquals(PageBackground.Image(file, 40), PageBackground.picked(PageBackground.FromTheme, file))
        assertEquals(PageBackground.Image(file, 40), PageBackground.picked(list[1], file))
        assertEquals(PageBackground.Image(file, 10), PageBackground.picked(PageBackground.Image(file, 10), file))
    }

    @Test
    fun blendFollowsThePager() {
        assertEquals(PageBackground.Blend(1, 2, 0.25f), PageBackground.blend(1, 0.25f, 3, false))
        assertEquals(PageBackground.Blend(0, 1, 0.75f), PageBackground.blend(1, -0.25f, 3, false))
        assertEquals(PageBackground.Blend(2, 0, 0.25f), PageBackground.blend(5, 0.25f, 3, true))
        assertEquals(PageBackground.Blend(2, 0, 0.5f), PageBackground.blend(3, -0.5f, 3, true))
    }

    @Test
    fun gradientLineCoversTheArea() {
        assertArrayEquals(floatArrayOf(50f, 0f, 50f, 200f), PageBackground.gradientLine(0, 100f, 200f), 0.01f)
        assertArrayEquals(floatArrayOf(0f, 100f, 100f, 100f), PageBackground.gradientLine(90, 100f, 200f), 0.01f)
    }

    @Test
    fun dimDarkens() {
        assertEquals(0xFF804020, PageBackground.dimmed(0xFF804020, 0))
        assertEquals(0xFF402010, PageBackground.dimmed(0xFF804020, 50))
        assertEquals(0xFF333333, PageBackground.dimmed(0xFFFFFFFF, 100))
    }
}
