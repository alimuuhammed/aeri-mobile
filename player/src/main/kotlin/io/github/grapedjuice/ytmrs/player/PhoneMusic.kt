package io.github.grapedjuice.ytmrs.player

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import io.github.grapedjuice.ytmrs.innertube.Link
import io.github.grapedjuice.ytmrs.innertube.PhoneId
import io.github.grapedjuice.ytmrs.innertube.SongMatch
import io.github.grapedjuice.ytmrs.innertube.Thumb
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.TrackJson
import io.github.grapedjuice.ytmrs.innertube.songsNamed
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/** A list the phone has: a playlist another player left there, its favorites, or a folder of songs. */
data class PhoneList(val id: String, val name: String, val kind: Kind, val tracks: List<Track>) {
    enum class Kind { Favorites, Playlist, Folder }
}

/** A video on the phone. */
data class PhoneVideo(val id: Long, val title: String, val durationMs: Long) {
    val uri: Uri get() = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id)
}

/** The music on the phone, as it was read last. */
data class PhoneShelf(
    val songs: List<Track> = emptyList(),
    val lists: List<PhoneList> = emptyList(),
    /** It was looked at. */
    val ready: Boolean = false,
) {
    fun list(id: String): PhoneList? = lists.firstOrNull { it.id == id }
}

/**
 * The phone's own songs, playlists and videos, read from its media store, and songs to try that go
 * with them. Android keeps what one player counts (how often a song was played) from every other
 * app, so taste is told by what they share: the songs there are, the playlists they are in and the
 * ones marked as favorites, besides what was played here.
 */
class PhoneMusic(context: Context, private val services: YtmServices) {
    private val app = context.applicationContext
    private val reading = Mutex()
    private val picking = Mutex()
    private val picksFile by lazy { File(app.filesDir, "phone_picks.json") }
    private val picksJson = JsonFile { picksFile }

    private val _shelf = MutableStateFlow(PhoneShelf())
    val shelf: StateFlow<PhoneShelf> = _shelf.asStateFlow()

    /** Null until they are read. */
    private val _videos = MutableStateFlow<List<PhoneVideo>?>(null)
    val videos: StateFlow<List<PhoneVideo>?> = _videos.asStateFlow()

    private val _picks = MutableStateFlow<List<Track>>(emptyList())

    /** Songs of YouTube Music that go with the phone's own. */
    val picks: StateFlow<List<Track>> = _picks.asStateFlow()

    val mayReadSongs: Boolean get() = allowed(AUDIO)
    val mayReadVideos: Boolean get() = allowed(VIDEO)

    private fun allowed(permission: String) = app.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    /** Reads the songs and lists again; without the permission there are none. */
    suspend fun refresh() = reading.withLock {
        _shelf.value = if (mayReadSongs) withContext(Dispatchers.IO) { readShelf() } else PhoneShelf(ready = true)
    }

    suspend fun refreshVideos() {
        if (!mayReadVideos) {
            _videos.value = null
            return
        }
        _videos.value = withContext(Dispatchers.IO) { readVideos() }
    }

    private fun readShelf(): PhoneShelf {
        val columns = buildList {
            add(MediaStore.Audio.Media._ID)
            add(MediaStore.Audio.Media.TITLE)
            add(MediaStore.Audio.Media.ARTIST)
            add(MediaStore.Audio.Media.ALBUM)
            add(MediaStore.Audio.Media.ALBUM_ID)
            add(MediaStore.Audio.Media.DURATION)
            @Suppress("DEPRECATION")
            add(MediaStore.Audio.Media.DATA)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) add(MediaStore.MediaColumns.IS_FAVORITE)
        }
        val songs = LinkedHashMap<Long, Track>()
        val folders = LinkedHashMap<String, MutableList<Track>>()
        val favorites = ArrayList<Track>()
        ask(
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, columns, "${MediaStore.Audio.Media.IS_MUSIC} != 0",
            "${MediaStore.Audio.Media.DATE_ADDED} DESC",
        ) { c ->
            val id = c.getLong(0)
            val ms = c.getLong(5)
            val path = c.getString(6).orEmpty()
            if (!PhoneTaste.isSong(path, ms)) return@ask
            val (title, artist) = PhoneTaste.named(c.getString(1).orEmpty(), c.getString(2).orEmpty())
            val track = Track(
                id = PhoneId.of(id),
                title = title,
                artists = if (artist.isEmpty()) emptyList() else listOf(Link(artist)),
                album = c.getString(3)?.takeIf { it.isNotBlank() && it != UNKNOWN }?.let { Link(it) },
                duration = (ms / 1000).toInt().takeIf { it > 0 },
                thumbs = listOf(Thumb(ContentUris.withAppendedId(COVERS, c.getLong(4)).toString(), 512, 512)),
            )
            songs[id] = track
            File(path).parentFile?.path?.let { folders.getOrPut(it) { ArrayList() } += track }
            if (c.columnCount > 7 && c.getInt(7) != 0) favorites += track
        }
        val lists = ArrayList<PhoneList>()
        if (favorites.isNotEmpty()) lists += PhoneList("favorites", "", PhoneList.Kind.Favorites, favorites)
        lists += playlists(songs)
        // A folder with everything in it is only the list of songs again.
        if (folders.size > 1) lists += folders.map { (path, l) -> PhoneList("folder:$path", File(path).name, PhoneList.Kind.Folder, l) }.sortedByDescending { it.tracks.size }
        return PhoneShelf(songs.values.toList(), lists, ready = true)
    }

    /** The playlists other players share. Android would have apps keep their own now, but still hands out what there is. */
    @Suppress("DEPRECATION")
    private fun playlists(songs: Map<Long, Track>): List<PhoneList> {
        val found = ArrayList<Pair<Long, String>>()
        ask(MediaStore.Audio.Playlists.EXTERNAL_CONTENT_URI, listOf(MediaStore.Audio.Playlists._ID, MediaStore.Audio.Playlists.NAME), null, null) { c ->
            found += c.getLong(0) to c.getString(1).orEmpty()
        }
        return found.mapNotNull { (id, name) ->
            val tracks = ArrayList<Track>()
            ask(
                MediaStore.Audio.Playlists.Members.getContentUri("external", id), listOf(MediaStore.Audio.Playlists.Members.AUDIO_ID),
                null, MediaStore.Audio.Playlists.Members.PLAY_ORDER,
            ) { c -> songs[c.getLong(0)]?.let(tracks::add) }
            // A song may be in there twice; a page lists it once.
            if (tracks.isEmpty()) null else PhoneList("playlist:$id", name, PhoneList.Kind.Playlist, tracks.distinctBy { it.id })
        }
    }

    private fun readVideos(): List<PhoneVideo> {
        val out = ArrayList<PhoneVideo>()
        ask(
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
            listOf(MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME, MediaStore.Video.Media.DURATION),
            null, "${MediaStore.Video.Media.DATE_ADDED} DESC",
        ) { c -> out += PhoneVideo(c.getLong(0), c.getString(1).orEmpty().substringBeforeLast('.'), c.getLong(2)) }
        return out
    }

    /** Each row of an answer. A store that refuses or does not know what is asked has none. */
    private fun ask(uri: Uri, columns: List<String>, where: String?, order: String?, row: (Cursor) -> Unit) {
        try {
            app.contentResolver.query(uri, columns.toTypedArray(), where, null, order)?.use { c -> while (c.moveToNext()) row(c) }
        } catch (e: RuntimeException) {
            Log.w("aeri", "the phone's media store did not answer: ${e.javaClass.simpleName}")
        }
    }

    /**
     * Looks for songs that go with the phone's own: the radios of a few of them, others each day.
     * Asked for a few times a day at most; [again] asks now.
     */
    suspend fun pick(again: Boolean = false) = picking.withLock {
        val now = System.currentTimeMillis()
        if (_picks.value.isEmpty()) _picks.value = withContext(Dispatchers.IO) { TrackJson.decodeList(picksJson.read()) }
        val shelf = _shelf.value
        if (shelf.songs.isEmpty()) {
            // The permission was taken back, or the music is gone.
            if (shelf.ready) _picks.value = emptyList()
            return@withLock
        }
        val age = now - withContext(Dispatchers.IO) { picksFile.lastModified() }
        if ((!again && _picks.value.isNotEmpty() && age in 0 until AGAIN_MS) || !services.online.value) return@withLock
        val plays = services.listening.plays().filter { it.counts }.groupingBy { it.song.id }.eachCount()
        val seeds = withContext(Dispatchers.Default) { PhoneTaste.seeds(shelf, plays, now / DAY_MS) }
        val radios = coroutineScope {
            seeds.map { s ->
                async(Dispatchers.IO) {
                    try {
                        radioOf(s)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        emptyList()
                    }
                }
            }.awaitAll()
        }
        val found = withContext(Dispatchers.Default) { PhoneTaste.mix(radios, shelf.songs) }
        if (found.isEmpty()) return@withLock
        _picks.value = found
        withContext(Dispatchers.IO) { picksJson.write(TrackJson.encodeList(found)) }
    }

    /** What goes on after the phone's song [seed]; nothing when YouTube Music doesn't have it. */
    internal suspend fun radio(seed: String): List<Track> {
        if (!_shelf.value.ready) refresh()
        val song = _shelf.value.songs.firstOrNull { it.id == seed } ?: return emptyList()
        // The first of a radio is the song itself, which is playing already.
        return radioOf(song).filterNot { PhoneTaste.key(it) == PhoneTaste.key(song) }
    }

    private suspend fun radioOf(song: Track): List<Track> = withContext(Dispatchers.IO) {
        val hit = online(song) ?: return@withContext emptyList()
        services.api.radio(hit.id)
    }

    /** [song] as YouTube Music has it. Looked for signed out: it is nothing the listener searched for. */
    private suspend fun online(song: Track): Track? {
        val artist = song.artistLine
        val hits = services.api.songsNamed("${song.title} $artist".trim()).take(5)
        // With no artist to go by, the first answer is as good as it gets.
        return if (artist.isEmpty()) hits.firstOrNull() else hits.firstOrNull { SongMatch.heardAs(song.title, artist, it) }
    }

    companion object {
        /** What has to be allowed to read the songs, and the videos. */
        val AUDIO: String = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) Manifest.permission.READ_MEDIA_AUDIO else Manifest.permission.READ_EXTERNAL_STORAGE
        val VIDEO: String = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) Manifest.permission.READ_MEDIA_VIDEO else Manifest.permission.READ_EXTERNAL_STORAGE

        private const val UNKNOWN = "<unknown>"
        private val COVERS = Uri.parse("content://media/external/audio/albumart")
        private const val DAY_MS = 86_400_000L
        private const val AGAIN_MS = 12 * 3_600_000L

        internal fun uriOf(media: Long): Uri = ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, media)
    }
}

/** How the phone's songs are read and what is made of them, with no Android in it. */
internal object PhoneTaste {
    /** Shorter ones are sounds. */
    private const val SHORTEST_MS = 30_000L

    /** The songs the day's few are taken from. */
    private const val POOL = 20

    /** Where voice messages and recordings are kept. */
    private val VOICES = listOf("/whatsapp voice notes/", "/recordings/", "/voice recorder/", "/call recordings/", "/callrecordings/")

    fun isSong(path: String, ms: Long): Boolean {
        val p = path.lowercase()
        // A file whose length is not known (0) may be one.
        return (ms <= 0 || ms >= SHORTEST_MS) && VOICES.none { it in p }
    }

    /** The title and the artist. A file with no tags is often called "Artist - Title". */
    fun named(title: String, artist: String): Pair<String, String> {
        val a = artist.trim().takeUnless { it == "<unknown>" }.orEmpty()
        val t = title.trim()
        if (a.isNotEmpty()) return t to a
        val parts = t.split(" - ", limit = 2).map { it.trim() }
        return if (parts.size == 2 && parts.all { it.isNotEmpty() }) parts[1] to parts[0] else t to ""
    }

    /** What two entries of one song have in common. */
    fun key(t: Track): String = plain(t.title.substringBefore('(').substringBefore('[')) + "|" + plain(t.artists.firstOrNull()?.name.orEmpty())

    private fun plain(s: String): String = s.lowercase().filter { it.isLetterOrDigit() }

    /**
     * [take] songs that stand for the listener's taste, each by another artist, and others each
     * [day] while there are more. A favorite counts most, then being in playlists, being played
     * here ([plays], by id), and how many songs of its artist there are.
     */
    fun seeds(shelf: PhoneShelf, plays: Map<String, Int>, day: Long, take: Int = 5): List<Track> {
        val points = HashMap<String, Int>()
        for (l in shelf.lists) {
            val n = when (l.kind) {
                PhoneList.Kind.Favorites -> 6
                PhoneList.Kind.Playlist -> 3
                PhoneList.Kind.Folder -> 0
            }
            if (n > 0) for (t in l.tracks) points.merge(t.id, n, Int::plus)
        }
        val by = shelf.songs.groupingBy { it.artistLine.lowercase() }.eachCount()
        fun score(t: Track): Int {
            val who = t.artistLine.lowercase()
            return (points[t.id] ?: 0) + (plays[t.id] ?: 0).coerceAtMost(10) * 2 + if (who.isEmpty()) 0 else by.getValue(who).coerceAtMost(8)
        }
        val best = shelf.songs.sortedByDescending(::score).distinctBy { it.artistLine.lowercase().ifEmpty { it.id } }.take(POOL)
        if (best.size <= take) return best
        val from = Math.floorMod(day * take, best.size.toLong()).toInt()
        return List(take) { best[(from + it) % best.size] }
    }

    /** One song from each radio in turn, without those that are on the phone ([own]). */
    fun mix(radios: List<List<Track>>, own: List<Track>, max: Int = 40): List<Track> {
        val seen = own.mapTo(HashSet(), ::key)
        val most = radios.maxOfOrNull { it.size } ?: 0
        return (0 until most).flatMap { i -> radios.mapNotNull { it.getOrNull(i) } }.filter { !it.video && seen.add(key(it)) }.take(max)
    }
}
