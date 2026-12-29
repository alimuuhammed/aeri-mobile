package io.github.grapedjuice.ytmrs.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.charset.Charset
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class PlaylistFilesTest {
    private val m3u = "#EXTM3U\n#EXTINF:200,Kadim - Ana\n/storage/emulated/0/Music/ana.mp3\n\n/storage/emulated/0/Music/two.mp3\n"

    @Test
    fun anM3uHasItsNameAndSongs() {
        val l = PlaylistFiles.read("Most played.m3u", m3u.toByteArray()).single()
        assertEquals("Most played", l.name)
        assertEquals(listOf(FileSong("/storage/emulated/0/Music/ana.mp3", "Ana", "Kadim"), FileSong("/storage/emulated/0/Music/two.mp3")), l.songs)
        assertTrue(PlaylistFiles.isMostPlayed(l.name))
        assertTrue(PlaylistFiles.isMostPlayed("الأكثر تشغيلاً"))
        assertFalse(PlaylistFiles.isMostPlayed("Road trip"))
    }

    @Test
    fun arabicNamesOfOlderPlayersAreRead() {
        val l = PlaylistFiles.read("a.m3u", "/Music/اغنية.mp3".toByteArray(Charset.forName("windows-1256"))).single()
        assertEquals("/Music/اغنية.mp3", l.songs.single().path)
    }

    @Test
    fun theOtherKindsAreRead() {
        assertEquals(listOf("/a.mp3", "/b.mp3"), PlaylistFiles.read("x.pls", "[playlist]\nFile2=/b.mp3\nFile1=/a.mp3\nTitle1=A - B\n".toByteArray()).single().songs.map { it.path })
        assertEquals(FileSong("///Music/a b.mp3", "T & U", "C"), PlaylistFiles.read("x.xspf", "<trackList><track><location>file:///Music/a%20b.mp3</location><title>T &amp; U</title><creator>C</creator></track></trackList>".toByteArray()).single().songs.single())
        assertEquals("C:/Music/a.mp3", PlaylistFiles.read("x.wpl", "<seq><media src=\"C:\\Music\\a.mp3\"/></seq>".toByteArray()).single().songs.single().path)
        assertTrue(PlaylistFiles.read("photo.jpg", byteArrayOf(1, 2, 3)).isEmpty())
    }

    @Test
    fun aZipHasThemAll() {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            for (n in listOf("one.m3u", "notes.txt", "in/two.m3u8")) {
                z.putNextEntry(ZipEntry(n))
                z.write(m3u.toByteArray())
                z.closeEntry()
            }
        }
        assertEquals(listOf("one", "two"), PlaylistFiles.read("backup.zip", out.toByteArray()).map { it.name })
    }

    @Test
    fun songsAreFoundByFileThenByName() {
        val f = PlaylistFiles.Finder(listOf(
            Triple("/sd/Music/A/song.mp3", PlaylistFiles.name("Song", "A"), 1),
            Triple("/sd/Music/B/song.mp3", PlaylistFiles.name("Song", "B"), 2),
        ))
        assertEquals(2, f.find(FileSong("/other/B/Song.mp3")))
        assertEquals(1, f.find(FileSong("/gone.mp3", "song", "a")))
        assertNull(f.find(FileSong("/gone.mp3")))
    }

    @Test
    fun whatsAppAndRecordingsAreNoSongs() {
        for (p in listOf(
            "/storage/emulated/0/Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Audio/song.mp3",
            "/storage/emulated/0/WhatsApp Business/Media/x.m4a", "/storage/emulated/0/Download/AUD-20261201-WA0003.mp3",
            "/storage/emulated/0/Music/PTT-20261201-WA0003.opus", "/storage/emulated/0/MIUI/sound_recorder/a.mp3",
            "/storage/emulated/0/Telegram/Telegram Audio/1_2.ogg", "/storage/emulated/0/Music/call.amr",
        )) assertFalse(p, PhoneTaste.isSong(p, 200_000))
        for (p in listOf("/storage/emulated/0/Telegram/Telegram Audio/song.mp3", "/storage/emulated/0/Download/song.mp3")) assertTrue(p, PhoneTaste.isSong(p, 200_000))
    }
}
