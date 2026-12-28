package io.github.grapedjuice.ytmrs.ui.video

import android.content.Context
import androidx.core.content.edit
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

/** A list as it loads. */
internal data class VideoFeed(
    val videos: List<Video> = emptyList(),
    val loading: Boolean = false,
    /** Why the last try failed, in the app's words. */
    val failed: Int? = null,
    val more: Boolean = false,
)

/** The videos' side of the app: whether it shows, its lists and what was watched. Kept for the whole process. */
internal class VideoModel private constructor(context: Context) {
    private val app = context.applicationContext
    private val services = YtmServices.get(app)
    val site = VideoSite(services.api)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val disk = Dispatchers.IO.limitedParallelism(1)
    private val prefs by lazy { app.getSharedPreferences("video", Context.MODE_PRIVATE) }
    private val file = JsonFile { File(app.filesDir, "videos_watched.json") }

    private val _on = MutableStateFlow(false)

    /** The app shows videos, and not music. */
    val on: StateFlow<Boolean> = _on.asStateFlow()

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

    private val _account = MutableStateFlow(VideoFeed())

    /** What the account watched on YouTube. */
    val account: StateFlow<VideoFeed> = _account.asStateFlow()
    private var accountJob: Job? = null
    private var accountNext: String? = null

    /** Someone else is signed in, or nobody: the lists were another one's. */
    fun accountChanged() {
        accountJob?.cancel()
        accountNext = null
        _account.value = VideoFeed()
        if (_query.value == null && _topic.value == VideoTopic.ForYou) load()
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
        val (was, list) = withContext(disk) { prefs.getBoolean(ON, false) to file.read().items.mapNotNull(::decode) }
        if (was) _on.value = true
        _watched.value = (_watched.value + list).distinctBy { it.id }
    }

    fun show(videos: Boolean) {
        _on.value = videos
        scope.launch(disk) { prefs.edit { putBoolean(ON, videos) } }
    }

    fun pick(t: VideoTopic) {
        _topic.value = t
        _query.value = null
        load()
    }

    fun search(words: String) {
        val q = words.trim()
        if (q.isEmpty()) return
        _query.value = q
        load()
    }

    /** Back to the front page from a search. */
    fun leaveSearch() {
        if (_query.value == null) return
        _query.value = null
        load()
    }

    fun load() {
        job?.cancel()
        next = null
        _feed.value = VideoFeed(loading = true)
        val q = _query.value
        val t = _topic.value
        run(emptyList()) {
            read.join()
            services.accountLoaded.await()
            when {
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
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _feed.value = VideoFeed(had, failed = AppModel.messageFor(e), more = false)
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

    fun noteWatched(v: Video) {
        keep((listOf(v) + _watched.value.filter { it.id != v.id }).take(KEPT))
    }

    fun forgetWatched() = keep(emptyList())

    private fun keep(l: List<Video>) {
        _watched.value = l
        scope.launch(disk) { file.write(JsonArray(l.map(::encode))) }
    }

    companion object {
        private const val ON = "on"
        private const val KEPT = 200
        private const val SEEDS = 4

        @Volatile private var instance: VideoModel? = null

        fun get(context: Context): VideoModel = instance ?: synchronized(this) { instance ?: VideoModel(context).also { instance = it } }

        /** One from each list in turn, each video once. */
        fun turns(lists: List<List<Video>>): List<Video> =
            (0 until (lists.maxOfOrNull { it.size } ?: 0)).flatMap { i -> lists.mapNotNull { it.getOrNull(i) } }.distinctBy { it.id }

        fun encode(v: Video): JsonElement = buildJsonObject {
            put("id", v.id); put("title", v.title); put("channel", v.channel); put("avatar", v.avatar)
            put("length", v.length); put("views", v.views); put("published", v.published)
        }

        fun decode(e: JsonElement?): Video? = Video(
            e["id"].str ?: return null, e["title"].str.orEmpty(), e["channel"].str.orEmpty(), e["avatar"].str,
            e["length"].str.orEmpty(), e["views"].str.orEmpty(), e["published"].str.orEmpty(),
        )

        fun write(v: Video): String = InnerTube.json.encodeToString(JsonElement.serializer(), encode(v))

        fun read(s: String): Video? = runCatching { decode(InnerTube.json.parseToJsonElement(s)) }.getOrNull()
    }
}
