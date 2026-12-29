package io.github.grapedjuice.ytmrs.player

import java.io.ByteArrayInputStream
import java.net.URLDecoder
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.util.zip.ZipInputStream

/** A song as another player's playlist file names it: where it was, and what it is called when the file says. */
data class FileSong(val path: String, val title: String = "", val artist: String = "")

/** A playlist read from such a file. */
data class FileList(val name: String, val songs: List<FileSong>)

/** The playlist files other players export: M3U, PLS, XSPF, WPL, and a zip of them. */
object PlaylistFiles {
    private val ENDINGS = setOf("m3u", "m3u8", "pls", "xspf", "wpl", "zpl")
    private const val MOST_BYTES = 8 * 1024 * 1024
    private const val MOST_SONGS = 20_000

    /** Names of the lists players make of what is played most. */
    private val MOST = listOf("most played", "mostplayed", "most_played", "top played", "top tracks", "most listened", "الأكثر", "الاكثر")

    fun handles(name: String): Boolean = ending(name).let { it in ENDINGS || it == "zip" }

    fun isMostPlayed(name: String): Boolean = name.lowercase().let { n -> MOST.any { it in n } }

    fun read(fileName: String, bytes: ByteArray): List<FileList> {
        if (bytes.size >= 2 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte()) return zip(bytes)
        if (ending(fileName) !in ENDINGS) return emptyList()
        val text = decode(bytes).removePrefix("\uFEFF")
        val name = fileName.substringAfterLast('/').substringBeforeLast('.').trim().ifEmpty { fileName }
        val songs = when (ending(fileName)) {
            "pls" -> pls(text)
            "xspf" -> xspf(text)
            "wpl", "zpl" -> WPL.findAll(text).map { FileSong(place(unescape(it.groupValues[1]))) }.toList()
            else -> return listOfNotNull(m3u(text, name))
        }
        return if (songs.isEmpty()) emptyList() else listOf(FileList(name, songs.take(MOST_SONGS)))
    }

    private fun ending(name: String) = name.substringAfterLast('.', "").lowercase()

    private fun zip(bytes: ByteArray): List<FileList> {
        val out = ArrayList<FileList>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            var left = MOST_BYTES
            while (true) {
                val e = zip.nextEntry ?: break
                if (e.isDirectory || ending(e.name) !in ENDINGS) continue
                val part = zip.readAtMost(left) ?: break
                left -= part.size
                out += read(e.name, part)
            }
        }
        return out
    }

    /** All that is left of the entry; null when that is more than [most]. */
    private fun java.io.InputStream.readAtMost(most: Int): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        val b = ByteArray(16 * 1024)
        while (true) {
            val n = read(b)
            if (n < 0) return out.toByteArray()
            if (out.size() + n > most) return null
            out.write(b, 0, n)
        }
    }

    /** UTF-8, else what older players write Arabic names in. */
    private fun decode(bytes: ByteArray): String = try {
        Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
    } catch (_: CharacterCodingException) {
        String(bytes, if (Charset.isSupported("windows-1256")) Charset.forName("windows-1256") else Charsets.ISO_8859_1)
    }

    private fun m3u(text: String, fileName: String): FileList? {
        var name = fileName
        var about: String? = null
        val songs = ArrayList<FileSong>()
        for (raw in text.lineSequence()) {
            val line = raw.trim()
            when {
                line.isEmpty() -> {}
                line.startsWith("#PLAYLIST:", ignoreCase = true) -> line.substring(10).trim().ifEmpty { null }?.let { name = it }
                line.startsWith("#EXTINF:", ignoreCase = true) -> about = line.substringAfter(',', "").trim()
                line.startsWith("#") -> {}
                songs.size < MOST_SONGS -> {
                    songs += song(place(line), about.orEmpty())
                    about = null
                }
            }
        }
        return if (songs.isEmpty()) null else FileList(name, songs)
    }

    private fun pls(text: String): List<FileSong> {
        val files = sortedMapOf<Int, String>()
        val titles = HashMap<Int, String>()
        for (line in text.lineSequence()) {
            val key = line.substringBefore('=').trim().lowercase()
            val value = line.substringAfter('=', "").trim()
            if (value.isEmpty()) continue
            if (key.startsWith("file")) key.substring(4).toIntOrNull()?.let { files[it] = value }
            if (key.startsWith("title")) key.substring(5).toIntOrNull()?.let { titles[it] = value }
        }
        return files.map { (n, f) -> song(place(f), titles[n].orEmpty()) }
    }

    private fun xspf(text: String): List<FileSong> = TRACK.findAll(text).mapNotNull { t ->
        fun part(tag: String) = Regex("<$tag>(.*?)</$tag>", RegexOption.DOT_MATCHES_ALL).find(t.groupValues[1])?.groupValues?.get(1)?.trim()?.let(::unescape).orEmpty()
        FileSong(place(part("location")), part("title"), part("creator")).takeIf { it.path.isNotEmpty() || it.title.isNotEmpty() }
    }.toList()

    /** "Artist - Title", or the title alone. */
    private fun song(path: String, about: String): FileSong {
        val (title, artist) = PhoneTaste.named(about, "")
        return FileSong(path, title, artist)
    }

    /** A path as a file has it: a link's %20 is a space, and Windows' slashes are turned. */
    private fun place(s: String): String {
        val plain = if (s.startsWith("file:", ignoreCase = true)) {
            // A plus is a plus in a path.
            runCatching { URLDecoder.decode(s.substring(5).replace("+", "%2B"), "UTF-8") }.getOrDefault(s)
        } else s
        return plain.replace('\\', '/')
    }

    private fun unescape(s: String) = s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&#39;", "'").replace("&amp;", "&")

    private val WPL = Regex("<media\\s[^>]*src=\"(.*?)\"", RegexOption.IGNORE_CASE)
    private val TRACK = Regex("<track>(.*?)</track>", RegexOption.DOT_MATCHES_ALL)

    /** Finds the phone's songs that the lines of playlist files are. */
    internal class Finder<T>(songs: List<Triple<String, String, T>>) {
        private val byFile = songs.groupBy { it.first.substringAfterLast('/').lowercase() }
        private val byName = songs.associate { it.second to it.third }

        /** [songs] are each a path, what [name] makes of the title and artist, and the song itself. */
        fun find(s: FileSong): T? {
            val same = byFile[s.path.substringAfterLast('/').lowercase()].orEmpty()
            // Of several files of that name, the one with the most folders in common.
            same.maxByOrNull { it.first.lowercase().commonSuffixWith(s.path.lowercase()).length }?.let { return it.third }
            return if (s.title.isEmpty()) null else byName[name(s.title, s.artist)]
        }
    }

    internal fun name(title: String, artist: String): String = plain(title) + "|" + plain(artist)

    private fun plain(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
}
