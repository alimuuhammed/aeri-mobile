package io.github.grapedjuice.ytmrs.player

import io.github.grapedjuice.ytmrs.innertube.Link
import io.github.grapedjuice.ytmrs.innertube.PhoneId
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.onPhone
import io.github.grapedjuice.ytmrs.jam.JamWire
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneTasteTest {
    private fun song(n: Long, title: String, artist: String) = Track(PhoneId.of(n), title, if (artist.isEmpty()) emptyList() else listOf(Link(artist)))

    /** An id of the phone's is never taken for a video's, however long its number is. */
    @Test
    fun phoneIdsAreNoVideoIds() {
        for (n in listOf(1L, 12_345L, 1_000_012_345L)) assertFalse(JamWire.isVideoId(PhoneId.of(n)))
        assertEquals(12_345L, PhoneId.media(PhoneId.of(12_345)))
        assertNull(PhoneId.media("dQw4w9WgXcQ"))
        assertTrue(song(1, "a", "b").run { onPhone && uploaded })
    }

    @Test
    fun namesComeFromTheFileWithoutTags() {
        assertEquals("Hello" to "Adele", PhoneTaste.named("Hello", "Adele"))
        assertEquals("Hello" to "Adele", PhoneTaste.named("Adele - Hello", "<unknown>"))
        assertEquals("track01" to "", PhoneTaste.named("track01", "<unknown>"))
    }

    @Test
    fun voiceMessagesAndSoundsAreNoSongs() {
        assertTrue(PhoneTaste.isSong("/storage/emulated/0/Music/a.mp3", 200_000))
        assertTrue(PhoneTaste.isSong("/storage/emulated/0/Music/a.mp3", 0))
        assertFalse(PhoneTaste.isSong("/storage/emulated/0/Music/a.mp3", 4_000))
        assertFalse(PhoneTaste.isSong("/storage/emulated/0/Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Voice Notes/202652/a.opus", 90_000))
    }

    @Test
    fun favoritesAndPlaylistsComeFirstEachArtistOnce() {
        val songs = listOf(song(1, "one", "A"), song(2, "two", "A"), song(3, "three", "B"), song(4, "four", "C"), song(5, "five", "D"))
        val shelf = PhoneShelf(songs, listOf(PhoneList("favorites", "", PhoneList.Kind.Favorites, listOf(songs[3])), PhoneList("playlist:1", "x", PhoneList.Kind.Playlist, listOf(songs[2]))), true)
        val all = PhoneTaste.seeds(shelf, emptyMap(), day = 0, take = 4)
        assertEquals(listOf("four", "three", "one", "five"), all.map { it.title })
        assertEquals(listOf("four", "three"), PhoneTaste.seeds(shelf, emptyMap(), 0, 2).map { it.title })
        // Others the next day.
        assertEquals(listOf("one", "five"), PhoneTaste.seeds(shelf, emptyMap(), 1, 2).map { it.title })
        // Played a lot here, a song comes before them.
        assertEquals("five", PhoneTaste.seeds(shelf, mapOf(songs[4].id to 9), 0, 4).first().title)
        assertTrue(PhoneTaste.seeds(PhoneShelf(), emptyMap(), 0).isEmpty())
    }

    @Test
    fun picksTakeTurnsAndLeaveOutWhatThePhoneHas() {
        fun yt(id: String, title: String, artist: String) = Track(id, title, listOf(Link(artist)))
        val a = listOf(yt("a1", "One (Remastered)", "A"), yt("a2", "New", "A"))
        val b = listOf(yt("b1", "Other", "B"), yt("b2", "New", "A"))
        assertEquals(listOf("b1", "a2"), PhoneTaste.mix(listOf(a, b), listOf(song(1, "One", "A"))).map { it.id })
    }
}
