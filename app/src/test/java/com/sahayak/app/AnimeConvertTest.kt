package com.sahayak.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Video to Anime ke download file ke naam ki jaanch. */
class AnimeConvertTest {
    @Test fun keepsSimpleNames() {
        assertEquals("anime.mp4", AnimeConvertActivity.safeName("anime.mp4"))
        assertEquals("anime.webm", AnimeConvertActivity.safeName("anime.webm"))
    }

    @Test fun cleansBadCharacters() {
        assertEquals("my_video_.webm", AnimeConvertActivity.safeName("my video!.webm"))
        assertEquals("a_b_c.mp4", AnimeConvertActivity.safeName("a/b\\c.mp4"))
        assertEquals("anime.mp4", AnimeConvertActivity.safeName("🎨 anime.mp4"))
    }

    @Test fun fillsMissingNameAndExtension() {
        assertEquals("anime.webm", AnimeConvertActivity.safeName(null))
        assertEquals("anime.webm", AnimeConvertActivity.safeName(""))
        assertEquals("anime.webm", AnimeConvertActivity.safeName("  ...  "))
        assertEquals("clip.webm", AnimeConvertActivity.safeName("clip"))
    }

    @Test fun keepsExtensionWhenNameIsLong() {
        val name = AnimeConvertActivity.safeName("x".repeat(200) + ".webm")
        assertTrue(name.length <= 80)
        assertTrue(name.endsWith(".webm"))
    }
}
