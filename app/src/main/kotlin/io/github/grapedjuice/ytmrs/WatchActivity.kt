package io.github.grapedjuice.ytmrs

import io.github.grapedjuice.ytmrs.ui.video.shareVideo
import io.github.grapedjuice.ytmrs.ui.video.picture
import io.github.grapedjuice.ytmrs.ui.video.VideoIcons
import io.github.grapedjuice.ytmrs.ui.video.VideoControls
import io.github.grapedjuice.ytmrs.ui.video.VideoBones
import io.github.grapedjuice.ytmrs.ui.video.LocalPlaces
import io.github.grapedjuice.ytmrs.ui.Icons
import io.github.grapedjuice.ytmrs.ui.FilterChip
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.Link
import io.github.grapedjuice.ytmrs.innertube.Comment
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.clip
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.Icon
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.layout.size
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.animateFloatAsState
import android.content.ComponentName
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import io.github.grapedjuice.ytmrs.player.PhoneVideo
import io.github.grapedjuice.ytmrs.player.PlayerController
import android.app.PictureInPictureParams
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Color
import android.os.Bundle
import android.util.Rational
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.PlayerView
import io.github.grapedjuice.ytmrs.innertube.Video
import io.github.grapedjuice.ytmrs.innertube.VideoPage
import io.github.grapedjuice.ytmrs.player.PlayerState
import io.github.grapedjuice.ytmrs.ui.AppLook
import io.github.grapedjuice.ytmrs.ui.AppModel
import io.github.grapedjuice.ytmrs.ui.PillButton
import io.github.grapedjuice.ytmrs.ui.Ytm
import io.github.grapedjuice.ytmrs.ui.video.Avatar
import io.github.grapedjuice.ytmrs.ui.video.Loading
import io.github.grapedjuice.ytmrs.ui.video.SmallVideo
import io.github.grapedjuice.ytmrs.ui.video.VideoModel
import io.github.grapedjuice.ytmrs.ui.video.line
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * A video being watched: the picture on top, what it is and what to watch next under it. On its side
 * the phone shows the picture alone. [VideoService] plays it, so it goes on without this: left with
 * Home in a small window, with the screen off as sound. Opened from a song, going back goes on with
 * the song from where the video was; any other goes on small in the Videos tab.
 */
@OptIn(UnstableApi::class)
class WatchActivity : ComponentActivity() {
    private lateinit var videos: VideoModel
    private lateinit var music: PlayerController
    private var connecting: ListenableFuture<MediaController>? = null
    private var player by mutableStateOf<MediaController?>(null)

    private var video by mutableStateOf<Video?>(null)
    private var page by mutableStateOf<VideoPage?>(null)
    private var related by mutableStateOf<List<Video>>(emptyList())
    private var more by mutableStateOf<String?>(null)
    private var busy by mutableStateOf(false)
    private var failed by mutableStateOf(false)
    private var small by mutableStateOf(false)
    private var asking: Job? = null

    /** The song this is the video of, and the video that is. */
    private var song: String? = null
    private var songVideo: String? = null

    /** Leaving ends the video too, rather than have it go on in the app. */
    private var ending = false
    private var quality by mutableIntStateOf(0)
    private var filled by mutableStateOf(false)

    /** How far a finger has pulled the page down. */
    private var pulled by mutableFloatStateOf(0f)
    private var section by mutableStateOf(Section.Next)

    private enum class Section { Next, Comments, Channel }

    /** The video goes with the song second for second. */
    private var inStep = false

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT), navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        videos = VideoModel.get(this)
        music = PlayerController(this)
        // Made again, or opened from the notification: what plays is shown as it is.
        val asked = if (savedInstanceState == null) intent.video() else null
        readSong(intent)
        asked?.let(::show)
        val future = MediaController.Builder(this, SessionToken(this, ComponentName(this, VideoService::class.java))).buildAsync()
        connecting = future
        future.addListener({
            val c = runCatching { future.get() }.getOrNull() ?: return@addListener finish()
            c.addListener(listener)
            player = c
            if (asked != null && song == null && c.currentMediaItem?.mediaId == asked.id && c.playbackState != Player.STATE_IDLE) c.play()
            else if (asked != null) start(asked, intent.getLongExtra(PLACE, 0)) else c.currentMediaItem?.toVideo()?.let(::show) ?: finish()
            limit(videos.quality)
            c.picture(lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
            queueUp()
        }, ContextCompat.getMainExecutor(this))
        val model = AppModel.get(this)
        setContent { AppLook(model, PlayerState()) { Watch() } }
    }

    private fun Intent.video(): Video? = getStringExtra(VIDEO)?.let(VideoModel::read)

    private fun readSong(i: Intent) {
        song = i.getStringExtra(SONG)
        songVideo = i.video()?.id
        inStep = i.getBooleanExtra(IN_STEP, false)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        val v = intent.video() ?: return
        setIntent(intent)
        readSong(intent)
        start(v, intent.getLongExtra(PLACE, 0))
    }

    private val listener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            mediaItem?.toVideo()?.let(::show)
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            if (playbackState == Player.STATE_READY || playbackState == Player.STATE_BUFFERING) failed = false
            // Its one more try did not help either.
            if (playbackState == Player.STATE_IDLE && player?.playerError != null) failed = true
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            // The screen stays lit only while something moves on it.
            if (isPlaying) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && smallWindow) runCatching { setPictureInPictureParams(shape().setAutoEnterEnabled(isPlaying).build()) }
        }
    }

    /** Plays [v] in place of what there is. */
    private fun start(v: Video, from: Long = 0) {
        val c = player ?: return
        show(v)
        failed = false
        // One begun before goes on from there; one of a song's goes by the song.
        c.setMediaItem(v.toItem(), if (from == 0L && song == null) videos.resumeAt(v.id) else from)
        c.prepare()
        c.play()
        queueUp()
    }

    /** Shows what [v] is, and asks for what goes with it. */
    private fun show(v: Video) {
        if (video?.id == v.id) return
        video = v
        page = null
        related = emptyList()
        more = null
        section = Section.Next
        busy = false
        failed = false
        asking?.cancel()
        if (v.id.startsWith(VideoService.PHONE)) return
        asking = lifecycleScope.launch {
            val p = quiet { videos.site.page(v) } ?: return@launch
            page = p
            related = p.related.videos
            more = p.related.next
            queueUp()
        }
    }

    /** What to watch next plays by itself, also with the screen off. */
    private fun queueUp() {
        val c = player ?: return
        if (!videos.autoplay.value || c.hasNextMediaItem() || c.currentMediaItem?.mediaId != video?.id) return
        // One with no length is live, and would never end.
        val next = related.filter { it.length.isNotEmpty() }.take(QUEUED)
        if (next.isNotEmpty()) c.addMediaItems(next.map { it.toItem() })
    }

    private fun loadMore() {
        val token = more ?: return
        if (busy) return
        busy = true
        asking = lifecycleScope.launch {
            val l = quiet { videos.site.relatedMore(token) }
            val all = (related + l?.videos.orEmpty()).distinctBy { it.id }
            more = l?.next.takeIf { all.size > related.size }
            related = all
            busy = false
        }
    }

    private suspend fun <T> quiet(get: suspend () -> T): T? = try {
        withContext(Dispatchers.IO) { get() }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    /** Has the picture be [height] high, or as high as the connection allows with 0. */
    private fun limit(height: Int) {
        quality = height
        val c = player ?: return
        val p = c.trackSelectionParameters.buildUpon()
        if (height == 0) p.clearVideoSizeConstraints().setMinVideoSize(0, 0).setViewportSizeToPhysicalDisplaySize(true)
        else p.setMaxVideoSize(Int.MAX_VALUE, height).setMinVideoSize(0, height).clearViewportSizeConstraints()
        c.trackSelectionParameters = p.build()
    }

    private fun goOnAlone(on: Boolean) {
        videos.setAutoplay(on)
        val c = player ?: return
        if (on) queueUp() else if (c.hasNextMediaItem()) c.removeMediaItems(c.currentMediaItemIndex + 1, c.mediaItemCount)
    }

    /** Goes on as music alone, with what the music player has to offer. */
    private fun listen(v: Video) {
        val at = player?.currentPosition ?: 0
        player?.pause()
        music.play(Track(v.id, v.title, listOf(Link(v.channel)), video = true), at)
        ending = true
        finish()
    }

    /** Leaves the video. A song it was opened from goes on, from the same place where the two run alike. */
    private fun leave() {
        val c = player
        val s = song
        if (c != null && s != null && c.currentMediaItem?.mediaId == songVideo && music.state.value.mediaId == s) {
            val at = c.currentPosition
            val went = c.isPlaying
            c.pause()
            if (inStep) music.seekTo(at)
            if (went && !music.ownPlaying) music.togglePlayPause()
            ending = true
        }
        finish()
    }

    private fun turn(side: Boolean) {
        requestedOrientation = if (side) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
    }

    @Composable
    private fun Watch() {
        val side = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
        val full = side || small
        LaunchedEffect(side) {
            WindowCompat.getInsetsController(window, window.decorView).apply {
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                if (side) hide(WindowInsetsCompat.Type.systemBars()) else show(WindowInsetsCompat.Type.systemBars())
            }
        }
        BackHandler { if (side) turn(false) else leave() }
        val density = LocalDensity.current
        val far = with(density) { 90.dp.toPx() }
        val places by videos.places.collectAsState()
        val sink by animateFloatAsState(if (full) 0f else pulled.coerceAtLeast(0f), if (pulled > 0f) snap() else tween(180), label = "pull")
        CompositionLocalProvider(LocalPlaces provides places) { Column(Modifier.fillMaxSize().graphicsLayer {
            translationY = sink
            alpha = 1f - (sink / size.height).coerceIn(0f, 0.6f)
        }.background(if (full) androidx.compose.ui.graphics.Color.Black else Ytm.bg)) {
            // One place in the tree whichever way up the phone is, so the picture goes on as it turns.
            Box(
                (if (full) Modifier.fillMaxSize() else Modifier.background(androidx.compose.ui.graphics.Color.Black).statusBarsPadding().fillMaxWidth().aspectRatio(16f / 9f)),
                contentAlignment = Alignment.Center,
            ) {
                val c = player
                AndroidView(
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            setBackgroundColor(Color.BLACK)
                            useController = false
                        }
                    },
                    update = {
                        it.setPlayer(c)
                        it.resizeMode = if (side && filled) AspectRatioFrameLayout.RESIZE_MODE_ZOOM else AspectRatioFrameLayout.RESIZE_MODE_FIT
                    },
                    onRelease = { it.setPlayer(null) },
                    modifier = Modifier.fillMaxSize(),
                )
                if (c != null && !small && !failed) VideoControls(
                    c, video?.title.orEmpty(), side, quality,
                    onQuality = {
                        videos.quality = it
                        limit(it)
                    },
                    filled = filled, onFill = { filled = !filled },
                    onFull = { turn(!side) },
                    onClose = { if (side) turn(false) else leave() },
                    onPull = { if (!side) pulled = it },
                    onPulled = {
                        pulled = 0f
                        when {
                            it > far -> if (side) turn(false) else leave()
                            it < -far -> turn(true)
                        }
                    },
                )
                if (failed && !small) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(stringResource(R.string.video_failed), color = androidx.compose.ui.graphics.Color.White, fontSize = 15.sp, textAlign = TextAlign.Center)
                        PillButton(stringResource(R.string.retry), onClick = {
                            video?.let {
                                videos.forgetAddress(it.id)
                                start(it)
                            }
                        })
                    }
                }
            }
            if (!full) Under()
        } }
    }

    @Composable
    private fun Under() {
        val v = page?.video ?: video ?: return
        val list = rememberLazyListState()
        LaunchedEffect(v.id) { list.scrollToItem(0) }
        var remarks by remember(v.id) { mutableStateOf<List<Comment>?>(null) }
        var remarksNext by remember(v.id) { mutableStateOf<String?>(null) }
        var channel by remember(v.id) { mutableStateOf<List<Video>?>(null) }
        var channelNext by remember(v.id) { mutableStateOf<String?>(null) }
        val onYouTube = !v.id.startsWith(VideoService.PHONE)
        LaunchedEffect(v.id, section) {
            if (section == Section.Comments && remarks == null) {
                val p = quiet { videos.comments(v.id) }
                remarksNext = p?.next
                remarks = p?.comments.orEmpty()
            }
            if (section == Section.Channel && channel == null) {
                val l = quiet { videos.site.channel(v.channelId, v.channel, v.avatar) }
                channelNext = l?.next
                channel = l?.videos.orEmpty()
            }
        }
        LazyColumn(state = list, modifier = Modifier.fillMaxSize().navigationBarsPadding(), contentPadding = PaddingValues(bottom = 20.dp)) {
            item(key = "about") { About(v, page) }
            if (onYouTube) item(key = "sections") {
                LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 8.dp)) {
                    item { FilterChip(stringResource(R.string.video_up_next), section == Section.Next) { section = Section.Next } }
                    item { FilterChip(stringResource(R.string.comments), section == Section.Comments) { section = Section.Comments } }
                    if (v.channelId.isNotEmpty()) item { FilterChip(v.channel, section == Section.Channel) { section = Section.Channel } }
                }
            }
            when (section) {
                Section.Next -> {
                    items(related, key = { it.id }) { r -> SmallVideo(r, videos, onChannel = channelOf(r)) { play(r) } }
                    if (page == null && asking?.isActive == true) item(key = "bones") { VideoBones(small = true) }
                    if (busy) item(key = "loading") { Loading() }
                    if (more != null && !busy) item(key = "more") { LaunchedEffect(more) { loadMore() } }
                }
                Section.Comments -> {
                    val all = remarks
                    if (all == null) item(key = "loading") { Loading() }
                    else if (all.isEmpty()) item(key = "none") { Text(stringResource(R.string.video_no_comments), color = Ytm.dim, fontSize = 14.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(32.dp)) }
                    else items(all, key = { "c-" + it.id }) { Remark(it) }
                    remarksNext?.let { t ->
                        item(key = "more") {
                            LaunchedEffect(t) {
                                val p = quiet { videos.moreComments(t) }
                                remarksNext = p?.next.takeIf { p?.comments?.isNotEmpty() == true }
                                remarks = (remarks.orEmpty() + p?.comments.orEmpty()).distinctBy { it.id }
                            }
                            Loading()
                        }
                    }
                }
                Section.Channel -> {
                    val all = channel
                    if (all == null) item(key = "bones") { VideoBones(small = true) }
                    else items(all, key = { "o-" + it.id }) { r -> SmallVideo(r, videos) { play(r) } }
                    channelNext?.let { t ->
                        item(key = "more") {
                            LaunchedEffect(t) {
                                val l = quiet { videos.site.channelMore(t, v.channelId, v.channel, v.avatar) }
                                channelNext = l?.next.takeIf { l?.videos?.isNotEmpty() == true }
                                channel = (channel.orEmpty() + l?.videos.orEmpty()).distinctBy { it.id }
                            }
                            Loading()
                        }
                    }
                }
            }
        }
    }

    /** Its channel opens in the Videos tab, so this page goes. */
    private fun channelOf(v: Video): (() -> Unit)? = if (v.channelId.isEmpty()) null else {
        {
            videos.openChannel(v)
            leave()
        }
    }

    /** One picked under the video: what song that was of no longer matters. */
    private fun play(v: Video) {
        song = null
        start(v)
    }

    @Composable
    private fun Remark(c: Comment) {
        var open by remember { mutableStateOf(false) }
        Row(Modifier.fillMaxWidth().clickable { open = !open }.padding(horizontal = 14.dp, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Avatar(c.avatar, c.author.removePrefix("@"), 34.dp)
            Column(Modifier.weight(1f)) {
                Text(listOf(c.author, c.published).filter { it.isNotEmpty() }.joinToString(" · "), color = Ytm.dim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(c.text, color = Ytm.text, fontSize = 14.sp, lineHeight = 1.4.em, maxLines = if (open) Int.MAX_VALUE else 5, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
                if (c.likes.isNotEmpty()) Row(Modifier.padding(top = 5.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Icon(Icons.Heart, contentDescription = null, tint = Ytm.dim, modifier = Modifier.size(13.dp))
                    Text(c.likes, color = Ytm.dim, fontSize = 12.sp)
                }
            }
        }
    }

    @Composable
    private fun About(v: Video, p: VideoPage?) {
        var open by remember(v.id) { mutableStateOf(false) }
        val later by videos.later.collectAsState()
        val autoplay by videos.autoplay.collectAsState()
        val onYouTube = !v.id.startsWith(VideoService.PHONE)
        Column(Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 12.dp)) {
            Column(Modifier.fillMaxWidth().clickable { open = !open }.padding(horizontal = 14.dp)) {
                Text(v.title, color = Ytm.text, fontSize = 18.sp, lineHeight = 1.3.em, fontWeight = FontWeight.Bold, maxLines = if (open) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis)
                Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(v.line(channelToo = false), color = Ytm.dim, fontSize = 13.sp, maxLines = 1)
                    if (!p?.description.isNullOrEmpty()) Text(stringResource(if (open) R.string.video_less else R.string.video_more), color = Ytm.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
                val about = p?.description.orEmpty()
                if (open && about.isNotEmpty()) Text(
                    about, color = Ytm.dim, fontSize = 13.5.sp, lineHeight = 1.45.em,
                    modifier = Modifier.padding(top = 10.dp).fillMaxWidth().background(Ytm.surface, Ytm.corners.panel(16)).padding(12.dp),
                )
            }
            if (!onYouTube) return@Column
            Row(
                Modifier.fillMaxWidth().clickable(enabled = v.channelId.isNotEmpty()) { section = Section.Channel }.padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Avatar(v.avatar, v.channel, 40.dp)
                Column(Modifier.weight(1f)) {
                    Text(v.channel, color = Ytm.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val subs = p?.subscribers.orEmpty()
                    if (subs.isNotEmpty()) Text(subs, color = Ytm.dim, fontSize = 12.5.sp, maxLines = 1)
                }
                if (v.channelId.isNotEmpty()) Icon(Icons.ChevronRight, contentDescription = null, tint = Ytm.dim, modifier = Modifier.size(20.dp))
            }
            val saved = later.any { it.id == v.id }
            LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item { Act(if (saved) Icons.Check else VideoIcons.Later, stringResource(R.string.video_later), saved) { videos.toggleLater(v) } }
                item { Act(Icons.Headphones, stringResource(R.string.video_listen), false) { listen(v) } }
                item { Act(Icons.Share, stringResource(R.string.share), false) { shareVideo(this@WatchActivity, v) } }
                item { Act(Icons.Repeat, stringResource(if (autoplay) R.string.video_autoplay_on else R.string.video_autoplay_off), autoplay) { goOnAlone(!autoplay) } }
            }
        }
    }

    @Composable
    private fun Act(icon: ImageVector, label: String, on: Boolean, onClick: () -> Unit) {
        Row(
            Modifier.clip(CircleShape).background(if (on) Ytm.accentSoft else Ytm.surface2).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            val ink = if (on) Ytm.accentText else Ytm.text
            Icon(icon, contentDescription = null, tint = ink, modifier = Modifier.size(17.dp))
            Text(label, color = ink, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }

    private val smallWindow: Boolean get() = packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

    private fun shape() = PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9))

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (player?.isPlaying != true || !smallWindow) return
        try {
            enterPictureInPictureMode(shape().build())
        } catch (_: RuntimeException) {
            // Turned off for the app, or not now: the sound goes on by itself.
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        small = isInPictureInPictureMode
        // Closed, and not opened up again.
        if (!isInPictureInPictureMode && lifecycle.currentState == Lifecycle.State.CREATED) {
            ending = true
            finish()
        }
    }

    override fun onStart() {
        super.onStart()
        music.connect()
        player?.picture(true)
    }

    override fun onStop() {
        // Going on in the app, the small player there has the picture by now.
        if (!isFinishing || ending) player?.picture(false)
        music.release()
        super.onStop()
    }

    override fun onDestroy() {
        player?.let {
            it.removeListener(listener)
            if (isFinishing && ending) {
                it.stop()
                it.clearMediaItems()
            }
        }
        player = null
        connecting?.let { MediaController.releaseFuture(it) }
        super.onDestroy()
    }

    companion object {
        private const val VIDEO = "video"
        private const val PLACE = "place"
        private const val SONG = "song"
        private const val IN_STEP = "inStep"

        /** How many videos to come the player is given. */
        private const val QUEUED = 20

        /** The page of the video that plays. */
        internal fun current(context: Context): Intent = Intent(context, WatchActivity::class.java)

        internal fun of(context: Context, v: Video): Intent =
            Intent(context, WatchActivity::class.java).putExtra(VIDEO, VideoModel.write(v)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        /** The video of [song], from [placeMs]; [inStep]: it is as long as the song, so a place in one is the same in the other. */
        internal fun of(context: Context, v: Video, song: String, placeMs: Long, inStep: Boolean): Intent =
            of(context, v).putExtra(SONG, song).putExtra(PLACE, if (inStep) placeMs else 0).putExtra(IN_STEP, inStep)

        internal fun of(context: Context, v: PhoneVideo): Intent = of(context, Video(VideoService.PHONE + v.id, v.title))
    }
}
