package io.github.grapedjuice.ytmrs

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
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.ui.PlayerView
import io.github.grapedjuice.ytmrs.innertube.PlayerClient
import io.github.grapedjuice.ytmrs.innertube.Video
import io.github.grapedjuice.ytmrs.innertube.VideoPage
import io.github.grapedjuice.ytmrs.player.PlayerState
import io.github.grapedjuice.ytmrs.player.YtmServices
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
 * the phone shows the picture alone. Left with Home, it goes on in a small window.
 */
@OptIn(UnstableApi::class)
class WatchActivity : ComponentActivity() {
    private lateinit var player: ExoPlayer
    private lateinit var videos: VideoModel

    private var video by mutableStateOf<Video?>(null)
    private var page by mutableStateOf<VideoPage?>(null)
    private var related by mutableStateOf<List<Video>>(emptyList())
    private var more by mutableStateOf<String?>(null)
    private var busy by mutableStateOf(false)
    private var failed by mutableStateOf(false)
    private var small by mutableStateOf(false)

    /** Watched before this one, to go back to. */
    private var before by mutableStateOf<List<Video>>(emptyList())
    private var opening: Job? = null
    private var asking: Job? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT), navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        videos = VideoModel.get(this)
        val attributes = AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build()
        player = ExoPlayer.Builder(this).setAudioAttributes(attributes, true).setHandleAudioBecomingNoisy(true).build()
        player.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) {
                failed = true
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                // The screen stays lit only while something moves on it.
                if (isPlaying) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        })
        val asked = (savedInstanceState?.getString(VIDEO) ?: intent.getStringExtra(VIDEO))?.let(VideoModel::read)
        if (asked == null) return finish()
        open(asked, savedInstanceState?.getLong(PLACE) ?: 0)
        val model = AppModel.get(this)
        setContent { AppLook(model, PlayerState()) { Watch() } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.getStringExtra(VIDEO)?.let(VideoModel::read)?.let(::go)
    }

    /** Another video in this one's place, with this one behind it. */
    private fun go(v: Video) {
        video?.let { before = before + it }
        open(v)
    }

    private fun open(v: Video, from: Long = 0) {
        video = v
        page = null
        related = emptyList()
        more = null
        busy = false
        failed = false
        player.stop()
        player.clearMediaItems()
        videos.noteWatched(v)
        opening?.cancel()
        opening = lifecycleScope.launch { start(v, from) }
        asking?.cancel()
        asking = lifecycleScope.launch {
            val p = quiet { videos.site.page(v) } ?: return@launch
            page = p
            related = p.related.videos
            more = p.related.next
        }
    }

    private suspend fun start(v: Video, from: Long) {
        val services = YtmServices.get(this)
        val address = quiet {
            services.accountLoaded.await()
            services.resolver.videoPlaylist(v.id)
        }
        if (address == null) {
            failed = true
            return
        }
        val network = OkHttpDataSource.Factory(services.http).setUserAgent(PlayerClient.VISIONOS_UA)
        player.setMediaSource(HlsMediaSource.Factory(network).createMediaSource(MediaItem.fromUri(address)), from)
        player.prepare()
        player.play()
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
        BackHandler(enabled = side || before.isNotEmpty()) {
            if (side) return@BackHandler turn(false)
            val last = before.last()
            before = before.dropLast(1)
            open(last)
        }
        Column(Modifier.fillMaxSize().background(if (full) androidx.compose.ui.graphics.Color.Black else Ytm.bg)) {
            // One place in the tree whichever way up the phone is, so the picture goes on as it turns.
            Box(
                (if (full) Modifier.fillMaxSize() else Modifier.background(androidx.compose.ui.graphics.Color.Black).statusBarsPadding().fillMaxWidth().aspectRatio(16f / 9f)),
                contentAlignment = Alignment.Center,
            ) {
                AndroidView(
                    factory = { c ->
                        PlayerView(c).apply {
                            setBackgroundColor(Color.BLACK)
                            setShowBuffering(PlayerView.SHOW_BUFFERING_ALWAYS)
                            setShowPreviousButton(false)
                            setShowNextButton(false)
                            setPlayer(this@WatchActivity.player)
                            setFullscreenButtonClickListener { turn(resources.configuration.orientation != Configuration.ORIENTATION_LANDSCAPE) }
                        }
                    },
                    update = { it.useController = !small && !failed },
                    modifier = Modifier.fillMaxSize(),
                )
                if (failed && !small) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(stringResource(R.string.video_failed), color = androidx.compose.ui.graphics.Color.White, fontSize = 15.sp, textAlign = TextAlign.Center)
                        PillButton(stringResource(R.string.try_again), onClick = { video?.let { open(it) } })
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
            items(related, key = { it.id }) { r -> SmallVideo(r) { go(r) } }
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

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (!player.isPlaying || !packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)) return
        try {
            enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9)).build())
        } catch (_: RuntimeException) {
            // Turned off for the app, or not now: it stops, as without it.
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        small = isInPictureInPictureMode
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        video?.let { outState.putString(VIDEO, VideoModel.write(it)) }
        outState.putLong(PLACE, player.currentPosition)
    }

    override fun onStop() {
        // Also when the small window is closed.
        player.pause()
        super.onStop()
    }

    override fun onDestroy() {
        player.release()
        super.onDestroy()
    }

    companion object {
        private const val VIDEO = "video"
        private const val PLACE = "place"

        internal fun of(context: Context, v: Video): Intent = Intent(context, WatchActivity::class.java).putExtra(VIDEO, VideoModel.write(v))
    }
}
