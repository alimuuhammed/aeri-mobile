package io.github.grapedjuice.ytmrs

import android.content.ComponentName
import android.os.Build
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import io.github.grapedjuice.ytmrs.player.PhoneVideo
import io.github.grapedjuice.ytmrs.player.PlayerController
import kotlin.math.abs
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
import androidx.media3.common.C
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
 * the song from where the video was.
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
            if (asked != null) start(asked, intent.getLongExtra(PLACE, 0)) else c.currentMediaItem?.toVideo()?.let(::show) ?: finish()
            picture(lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED))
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
        c.setMediaItem(v.toItem(), from)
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
        if (c.hasNextMediaItem() || c.currentMediaItem?.mediaId != video?.id) return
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

    /** The picture is only fetched while someone can see it. */
    private fun picture(on: Boolean) {
        val c = player ?: return
        c.trackSelectionParameters = c.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, !on).build()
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
        }
        finish()
    }

    private fun turn(side: Boolean) {
        requestedOrientation = if (side) ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
    }

    /** Down: out of full screen, then back to the music. Up: full screen. The player's own buttons still get their taps. */
    private fun Modifier.swipes(side: Boolean): Modifier = pointerInput(side) {
        val far = 80.dp.toPx()
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            var by = Offset.Zero
            do {
                val e = awaitPointerEvent(PointerEventPass.Initial)
                val c = e.changes.firstOrNull { it.id == down.id } ?: break
                by = c.position - down.position
                // A drag is ours, not a tap on what is under it.
                if (abs(by.y) > far / 3 && abs(by.y) > abs(by.x) * 1.5f) c.consume()
            } while (c.pressed)
            if (abs(by.y) < far || abs(by.y) < abs(by.x) * 1.5f) return@awaitEachGesture
            if (by.y < 0) turn(true) else if (side) turn(false) else leave()
        }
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
        Column(Modifier.fillMaxSize().background(if (full) androidx.compose.ui.graphics.Color.Black else Ytm.bg)) {
            // One place in the tree whichever way up the phone is, so the picture goes on as it turns.
            Box(
                (if (full) Modifier.fillMaxSize() else Modifier.background(androidx.compose.ui.graphics.Color.Black).statusBarsPadding().fillMaxWidth().aspectRatio(16f / 9f)).swipes(side),
                contentAlignment = Alignment.Center,
            ) {
                val c = player
                AndroidView(
                    factory = { ctx ->
                        PlayerView(ctx).apply {
                            setBackgroundColor(Color.BLACK)
                            setShowBuffering(PlayerView.SHOW_BUFFERING_ALWAYS)
                            setFullscreenButtonClickListener { turn(resources.configuration.orientation != Configuration.ORIENTATION_LANDSCAPE) }
                        }
                    },
                    update = {
                        it.setPlayer(c)
                        it.useController = !small && !failed
                    },
                    onRelease = { it.setPlayer(null) },
                    modifier = Modifier.fillMaxSize(),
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
        }
    }

    @Composable
    private fun Under() {
        val v = page?.video ?: video ?: return
        val list = rememberLazyListState()
        LaunchedEffect(v.id) { list.scrollToItem(0) }
        LazyColumn(state = list, modifier = Modifier.fillMaxSize().navigationBarsPadding(), contentPadding = PaddingValues(bottom = 20.dp)) {
            item(key = "about") { About(v, page) }
            items(related, key = { it.id }) { r -> SmallVideo(r) { start(r) } }
            if (page == null && asking?.isActive == true || busy) item(key = "loading") { Loading() }
            if (more != null && !busy) item(key = "more") { LaunchedEffect(more) { loadMore() } }
        }
    }

    @Composable
    private fun About(v: Video, p: VideoPage?) {
        var open by remember(v.id) { mutableStateOf(false) }
        Column(Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 12.dp)) {
            Text(v.title, color = Ytm.text, fontSize = 18.sp, lineHeight = 1.3.em, fontWeight = FontWeight.Bold, maxLines = if (open) Int.MAX_VALUE else 2, overflow = TextOverflow.Ellipsis)
            Text(v.line(channelToo = false), color = Ytm.dim, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
            Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Avatar(v.avatar, v.channel, 40.dp)
                Column(Modifier.weight(1f)) {
                    Text(v.channel, color = Ytm.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    val subs = p?.subscribers.orEmpty()
                    if (subs.isNotEmpty()) Text(subs, color = Ytm.dim, fontSize = 12.5.sp, maxLines = 1)
                }
                PillButton(stringResource(R.string.share), onClick = { share(v) })
            }
            val about = p?.description.orEmpty()
            if (about.isNotEmpty()) {
                Text(
                    about, color = Ytm.dim, fontSize = 13.sp, lineHeight = 1.4.em, maxLines = if (open) Int.MAX_VALUE else 3, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth().background(Ytm.surface, Ytm.corners.panel(16)).clickable { open = !open }.padding(12.dp),
                )
            }
        }
    }

    private fun share(v: Video) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "https://youtu.be/${v.id}")
        startActivity(Intent.createChooser(send, null))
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
        if (!isInPictureInPictureMode && lifecycle.currentState == Lifecycle.State.CREATED) finish()
    }

    override fun onStart() {
        super.onStart()
        music.connect()
        picture(true)
    }

    override fun onStop() {
        picture(false)
        music.release()
        super.onStop()
    }

    override fun onDestroy() {
        player?.let {
            it.removeListener(listener)
            if (isFinishing) {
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

        internal fun of(context: Context, v: Video): Intent =
            Intent(context, WatchActivity::class.java).putExtra(VIDEO, VideoModel.write(v)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        /** The video of [song], from [placeMs]; [inStep]: it is as long as the song, so a place in one is the same in the other. */
        internal fun of(context: Context, v: Video, song: String, placeMs: Long, inStep: Boolean): Intent =
            of(context, v).putExtra(SONG, song).putExtra(PLACE, if (inStep) placeMs else 0).putExtra(IN_STEP, inStep)

        internal fun of(context: Context, v: PhoneVideo): Intent = of(context, Video(VideoService.PHONE + v.id, v.title))
    }
}
