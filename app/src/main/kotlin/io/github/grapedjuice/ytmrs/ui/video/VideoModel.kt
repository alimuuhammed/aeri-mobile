package io.github.grapedjuice.ytmrs.ui.video

import androidx.media3.common.Player
import kotlinx.serialization.json.JsonObject
import io.github.grapedjuice.ytmrs.innertube.CommentReader
import io.github.grapedjuice.ytmrs.innertube.CommentPage
import java.util.concurrent.ConcurrentHashMap
import java.util.Optional
import io.github.grapedjuice.ytmrs.innertube.videoOf
import io.github.grapedjuice.ytmrs.innertube.Track
import androidx.compose.foundation.lazy.LazyListState
import android.content.Context
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.InnerTube
import io.github.grapedjuice.ytmrs.innertube.Video
import io.github.grapedjuice.ytmrs.innertube.VideoList
import io.github.grapedjuice.ytmrs.innertube.VideoSite
import io.github.grapedjuice.ytmrs.innertube.YtLocale
import io.github.grapedjuice.ytmrs.innertube.get
import io.github.grapedjuice.ytmrs.innertube.items
import io.github.grapedjuice.ytmrs.innertube.str
import io.github.grapedjuice.ytmrs.innertube.videosNamed
import io.github.grapedjuice.ytmrs.player.JsonFile
import io.github.grapedjuice.ytmrs.player.YtmServices
import io.github.grapedjuice.ytmrs.ui.AppModel
import io.github.grapedjuice.ytmrs.ui.np.formatTime
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File

/** What the front page can be about. YouTube is searched for the words, in Arabic where that is what people there watch. */
internal enum class VideoTopic(val label: Int, private val english: String = "", private val arabic: String = "") {
    ForYou(R.string.video_for_you),
    Music(R.string.video_t_music, "new songs", "اغاني جديدة"),
    Comedy(R.string.video_t_comedy, "comedy", "كوميديا مضحك"),
    Football(R.string.video_t_football, "football highlights", "ملخص مباريات كرة القدم"),
    News(R.string.video_t_news, "news today", "اخبار اليوم"),
    Games(R.string.video_t_games, "gameplay", "العاب"),
    Cooking(R.string.video_t_cooking, "cooking recipes", "وصفات طبخ"),
    Series(R.string.video_t_series, "full episode", "مسلسل الحلقة كاملة");

    fun words(where: YtLocale): String = if (where.hl == "ar" || where.gl in ARAB) arabic else english

    private companion object {
        val ARAB = setOf("IQ", "SA", "AE", "KW", "QA", "BH", "OM", "YE", "JO", "SY", "LB", "PS", "EG", "LY", "TN", "DZ", "MA", "SD")
    }
}

/** The parts of the Videos tab: the front page, what was watched, and the phone's own. */
internal enum class VideoPart { Front, Watched, Later, Phone }

/** A channel whose videos are looked at. */
internal data class VideoChannel(val id: String, val name: String, val avatar: String?)

/** How far a video was watched, in ms. */
internal data class Place(val at: Long, val length: Long) {
    val part: Float get() = (at.toFloat() / length.coerceAtLeast(1)).coerceIn(0f, 1f)
}

/** A list as it loads. */
internal data class VideoFeed(
    val videos: List<Video> = emptyList(),
    val loading: Boolean = false,
    /** Why the last try failed, in the app's words. */
    val failed: Int? = null,
    val more: Boolean = false,
)

/** The videos' side of the app: its lists and what was watched. Kept for the whole process. */
internal class VideoModel private constructor(context: Context) {
    private val app = context.applicationContext
    private val services = YtmServices.get(app)
    val site = VideoSite(services.api)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val disk = Dispatchers.IO.limitedParallelism(1)
    private val file = JsonFile { File(app.filesDir, "videos_watched.json") }

    /** The front page as it was last, to show at once while a new one comes. */
    private val frontFile = JsonFile { File(app.cacheDir, "videos_front.json") }
    private var kept: List<Video> = emptyList()

    /** Where the front page is scrolled to. */
    val list = LazyListState()

    /** Which part of the page shows. */
    val part = MutableStateFlow(VideoPart.Front)

    private val _watched = MutableStateFlow<List<Video>>(emptyList())

    /** The latest first. */
    val watched: StateFlow<List<Video>> = _watched.asStateFlow()

    private val _topic = MutableStateFlow(VideoTopic.ForYou)
    val topic: StateFlow<VideoTopic> = _topic.asStateFlow()

    private val _query = MutableStateFlow<String?>(null)

    /** What was searched for; null on the front page. */
    val query: StateFlow<String?> = _query.asStateFlow()

    private val _feed = MutableStateFlow(VideoFeed())
    val feed: StateFlow<VideoFeed> = _feed.asStateFlow()
    private var job: Job? = null
    private var next: (suspend () -> VideoList)? = null

    private val _channel = MutableStateFlow<VideoChannel?>(null)

    /** The channel whose videos show in place of the front page. */
    val channel: StateFlow<VideoChannel?> = _channel.asStateFlow()

    private val _later = MutableStateFlow<List<Video>>(emptyList())
    private val laterFile = JsonFile { File(app.filesDir, "videos_later.json") }

    /** Put aside to watch later, the latest first. */
    val later: StateFlow<List<Video>> = _later.asStateFlow()

    private val _places = MutableStateFlow<Map<String, Place>>(emptyMap())
    private val placesFile = JsonFile { File(app.filesDir, "videos_places.json") }

    /** How far each video was watched. */
    val places: StateFlow<Map<String, Place>> = _places.asStateFlow()

    /** The video that is loaded in the player; null when there is none. The service says. */
    val now = MutableStateFlow<Video?>(null)

    /** What plays the videos, for the views that show them. The service says. */
    val player = MutableStateFlow<Player?>(null)

    val screens = Screens()

    private val prefs by lazy { app.getSharedPreferences("video", Context.MODE_PRIVATE) }

    /** The picture's height that was picked; 0 leaves it to the connection. */
    val quality: MutableStateFlow<Int> by lazy { MutableStateFlow(prefs.getInt("quality", 0)) }

    fun setQuality(height: Int) {
        quality.value = height
        prefs.edit().putInt("quality", height).apply()
    }

    /** Plays what comes next by itself. */
    val autoplay: MutableStateFlow<Boolean> by lazy { MutableStateFlow(prefs.getBoolean("autoplay", true)) }

    fun setAutoplay(on: Boolean) {
        autoplay.value = on
        prefs.edit().putBoolean("autoplay", on).apply()
    }

    fun toggleLater(v: Video) {
        val l = _later.value
        val to = if (l.any { it.id == v.id }) l.filter { it.id != v.id } else listOf(v) + l
        _later.value = to
        scope.launch {
            read.join()
            withContext(disk) { laterFile.write(JsonArray(_later.value.map(::encode))) }
        }
    }

    /** Notes that [id], [length] ms long, was watched as far as [at]. */
    fun notePlace(id: String, at: Long, length: Long) {
        if (length < SHORT_MS) return
        // The latest last, so that the oldest go.
        val to = LinkedHashMap(_places.value)
        to.remove(id)
        to[id] = Place(at, length)
        while (to.size > KEPT) to.remove(to.keys.first())
        _places.value = to
        scope.launch(disk) {
            placesFile.write(buildJsonObject { for ((k, p) in to) put(k, "${p.at}/${p.length}") })
        }
    }

    /** Where to go on with [id]: its beginning, when it was hardly begun or is as good as done. */
    fun resumeAt(id: String): Long = _places.value[id]?.takeIf { it.part in 0.03f..0.94f }?.at ?: 0

    /** What people say about a video, read signed out. */
    private val remarks = CommentReader(services.api, null)

    /** The first comments; null when they are turned off. */
    suspend fun comments(id: String): CommentPage? = remarks.first(id)

    suspend fun moreComments(token: String): CommentPage = remarks.more(token)

    private val _account = MutableStateFlow(VideoFeed())

    /** What the account watched on YouTube. */
    val account: StateFlow<VideoFeed> = _account.asStateFlow()
    private var accountJob: Job? = null
    private var accountNext: String? = null

    /** Someone else is signed in, or nobody: the lists were another one's. */
    fun accountIs(epoch: Int) {
        if (epoch == accountEpoch) return
        val first = accountEpoch < 0
        accountEpoch = epoch
        if (!first) accountChanged()
    }

    private var accountEpoch = -1

    private fun accountChanged() {
        accountJob?.cancel()
        accountNext = null
        _account.value = VideoFeed()
        kept = emptyList()
        if (_channel.value == null && _query.value == null && _topic.value == VideoTopic.ForYou) load()
    }

    fun loadAccount() {
        accountJob?.cancel()
        accountNext = null
        readAccount(emptyList()) { site.history() }
    }

    fun moreAccount() {
        val token = accountNext ?: return
        if (_account.value.loading) return
        readAccount(_account.value.videos) { site.homeMore(token) }
    }

    private fun readAccount(had: List<Video>, get: suspend () -> VideoList) {
        _account.value = VideoFeed(had, loading = true)
        accountJob = scope.launch {
            _account.value = try {
                val got = withContext(Dispatchers.IO) { get() }
                val all = (had + got.videos).distinctBy { it.id }
                accountNext = got.next.takeIf { all.size > had.size }
                VideoFeed(all, more = accountNext != null)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                VideoFeed(had, failed = AppModel.messageFor(e))
            }
        }
    }

    private val read = scope.launch {
        val (list, front) = withContext(disk) { file.read().items.mapNotNull(::decode) to frontFile.read().items.mapNotNull(::decode) }
        kept = front
        val (put, how) = withContext(disk) { laterFile.read().items.mapNotNull(::decode) to placesFile.read() }
        _later.value = (_later.value + put).distinctBy { it.id }
        val old = (how as? JsonObject)?.mapNotNull { (k, v) ->
            val (a, l) = v.str?.split('/')?.mapNotNull(String::toLongOrNull)?.takeIf { it.size == 2 } ?: return@mapNotNull null
            k to Place(a, l)
        }.orEmpty().toMap()
        _places.value = old + _places.value
        _watched.value = (_watched.value + list).distinctBy { it.id }
    }

    fun pick(t: VideoTopic) {
        _topic.value = t
        _query.value = null
        _channel.value = null
        load()
    }

    fun search(words: String) {
        val q = words.trim()
        if (q.isEmpty()) return
        _query.value = q
        _channel.value = null
        load()
    }

    /** The videos of the channel of [v]. */
    fun openChannel(v: Video) {
        if (v.channelId.isEmpty()) return
        _channel.value = VideoChannel(v.channelId, v.channel, v.avatar)
        part.value = VideoPart.Front
        load()
    }

    /** Back to the front page from a search. */
    fun leaveSearch() {
        if (_query.value == null && _channel.value == null) return
        // From a channel that was opened out of a search, back to that search.
        if (_channel.value == null) _query.value = null
        _channel.value = null
        load()
    }

    fun load() {
        job?.cancel()
        next = null
        _feed.value = VideoFeed(loading = true)
        val q = _query.value
        val t = _topic.value
        val c = _channel.value
        run(emptyList()) {
            read.join()
            if (c == null && q == null && t == VideoTopic.ForYou && kept.isNotEmpty()) _feed.value = VideoFeed(kept, loading = true)
            services.accountLoaded.await()
            when {
                c != null -> pages(site.channel(c.id, c.name, c.avatar)) { site.channelMore(it, c.id, c.name, c.avatar) }
                q != null -> found(q)
                t == VideoTopic.ForYou -> forYou()
                else -> found(t.words(services.api.locale))
            }
        }
    }

    fun more() {
        val go = next ?: return
        if (_feed.value.loading) return
        val had = _feed.value.videos
        _feed.value = _feed.value.copy(loading = true, failed = null)
        run(had, go)
    }

    private fun run(had: List<Video>, get: suspend () -> VideoList) {
        job = scope.launch {
            try {
                val got = withContext(Dispatchers.IO) { get() }
                val all = (had + got.videos).distinctBy { it.id }
                // One that brings nothing new would be asked for without an end.
                if (got.next == null || all.size == had.size) next = null
                _feed.value = VideoFeed(all, more = next != null)
                if (had.isEmpty() && _channel.value == null && _query.value == null && _topic.value == VideoTopic.ForYou && all.isNotEmpty()) {
                    kept = all.take(FRONT)
                    val front = JsonArray(kept.map(::encode))
                    scope.launch(disk) { frontFile.write(front) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _feed.value = VideoFeed(had.ifEmpty { _feed.value.videos }, failed = AppModel.messageFor(e), more = false)
            }
        }
    }

    private fun pages(l: VideoList, more: suspend (String) -> VideoList): VideoList {
        next = l.next?.let { t -> { pages(more(t), more) } }
        return l
    }

    /** YouTube's own search, and YouTube Music's videos when that has nothing to say. */
    private suspend fun found(words: String): VideoList {
        val l = try {
            site.search(words)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            musicVideos(words).takeIf { it.videos.isNotEmpty() } ?: throw e
        }
        return if (l.videos.isEmpty()) musicVideos(words) else pages(l, site::searchMore)
    }

    private suspend fun musicVideos(words: String): VideoList = VideoList(
        services.api.videosNamed(words).map { Video(it.id, it.title, it.artistLine, length = it.duration?.let { s -> formatTime(s * 1000L) }.orEmpty()) },
    )

    /** The account's front page; else what goes with the videos watched last; else a little of everything. */
    private suspend fun forYou(): VideoList {
        quiet { site.home() }?.takeIf { it.videos.isNotEmpty() }?.let { return pages(it, site::homeMore) }
        val last = _watched.value.take(SEEDS)
        val near = coroutineScope { last.map { v -> async { quiet { site.page(v).related.videos }.orEmpty() } }.awaitAll() }
        val seen = _watched.value.mapTo(HashSet()) { it.id }
        val taken = turns(near).filter { it.id !in seen }
        if (taken.isNotEmpty()) return VideoList(taken)
        val some = listOf(VideoTopic.Music, VideoTopic.Comedy, VideoTopic.Football, VideoTopic.Series)
        val each = coroutineScope { some.map { t -> async { quiet { site.search(t.words(services.api.locale)).videos }.orEmpty() } }.awaitAll() }
        return turns(each).takeIf { it.isNotEmpty() }?.let { VideoList(it) } ?: found(VideoTopic.Music.words(services.api.locale))
    }

    private suspend fun <T> quiet(get: suspend () -> T): T? = try {
        get()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private class Address(val url: String, val at: Long)

    private val addresses = ConcurrentHashMap<String, Address>()

    /** Where the video [id] is played from. Kept for a while: YouTube's addresses live for hours. */
    suspend fun address(id: String): String {
        addresses[id]?.takeIf { System.currentTimeMillis() - it.at < ADDRESS_MS }?.let { return it.url }
        services.accountLoaded.await()
        return services.resolver.videoPlaylist(id).also { addresses[id] = Address(it, System.currentTimeMillis()) }
    }

    fun forgetAddress(id: String) {
        addresses.remove(id)
    }

    /** The video found for each song; an empty one where there is none. */
    private val songs = ConcurrentHashMap<String, Optional<Video>>()

    fun knowsVideoOf(t: Track): Boolean = t.video || t.musicVideo || songs.containsKey(t.id)

    /** The video of the song [t]: its official one, else one YouTube finds by its name. Null when there is none. */
    suspend fun videoOf(t: Track): Video? = withContext(Dispatchers.IO) {
        fun of(v: Track) = Video(v.id, v.title, v.artistLine, length = v.duration?.let { formatTime(it * 1000L) }.orEmpty())
        if (t.video || t.musicVideo) return@withContext of(t)
        songs[t.id]?.let { return@withContext it.orElse(null) }
        val found = services.api.videoOf(t)?.let(::of) ?: site.search("${t.title} ${t.artistLine}".trim()).videos.take(5).firstOrNull { names(it.title, t.title) }
        songs[t.id] = Optional.ofNullable(found)
        found
    }

    /** Has the video of [t] ready, so that it opens at once. */
    suspend fun warm(t: Track) {
        quiet { videoOf(t)?.let { address(it.id) } }
    }

    fun noteWatched(v: Video) {
        // One known by its name alone does not take the place of what is known already.
        if (_watched.value.firstOrNull()?.id == v.id) return
        val whole = (_feed.value.videos + _watched.value + _account.value.videos).firstOrNull { it.id == v.id } ?: v
        keep((listOf(whole) + _watched.value.filter { it.id != v.id }).take(KEPT))
    }

    fun forgetWatched() = keep(emptyList())

    private fun keep(l: List<Video>) {
        _watched.value = l
        scope.launch(disk) { file.write(JsonArray(l.map(::encode))) }
    }

    companion object {
        private const val KEPT = 200
        private const val SEEDS = 4
        private const val FRONT = 30

        /** Too short to go on with later. */
        private const val SHORT_MS = 60_000L
        private const val ADDRESS_MS = 2 * 3_600_000L

        /** Whether [title], a video's, has the name of the song [song] in it, whatever stands in brackets there. */
        fun names(title: String, song: String): Boolean {
            fun plain(s: String) = s.lowercase().filter { it.isLetterOrDigit() }
            val name = plain(song.substringBefore('(').substringBefore('['))
            return name.isNotEmpty() && name in plain(title)
        }

        @Volatile private var instance: VideoModel? = null

        fun get(context: Context): VideoModel = instance ?: synchronized(this) { instance ?: VideoModel(context).also { instance = it } }

        /** One from each list in turn, each video once. */
        fun turns(lists: List<List<Video>>): List<Video> =
            (0 until (lists.maxOfOrNull { it.size } ?: 0)).flatMap { i -> lists.mapNotNull { it.getOrNull(i) } }.distinctBy { it.id }

        fun encode(v: Video): JsonElement = buildJsonObject {
            put("id", v.id); put("title", v.title); put("channel", v.channel); put("avatar", v.avatar)
            put("length", v.length); put("views", v.views); put("published", v.published); put("channelId", v.channelId)
        }

        fun decode(e: JsonElement?): Video? = Video(
            e["id"].str ?: return null, e["title"].str.orEmpty(), e["channel"].str.orEmpty(), e["avatar"].str,
            e["length"].str.orEmpty(), e["views"].str.orEmpty(), e["published"].str.orEmpty(), e["channelId"].str.orEmpty(),
        )

        fun write(v: Video): String = InnerTube.json.encodeToString(JsonElement.serializer(), encode(v))

        fun read(s: String): Video? = runCatching { decode(InnerTube.json.parseToJsonElement(s)) }.getOrNull()
    }
}
