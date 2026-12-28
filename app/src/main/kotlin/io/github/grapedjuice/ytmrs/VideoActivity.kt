package io.github.grapedjuice.ytmrs

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.annotation.OptIn
import androidx.core.net.toUri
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
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.TrackJson
import io.github.grapedjuice.ytmrs.innertube.videoOf
import io.github.grapedjuice.ytmrs.player.PhoneVideo
import io.github.grapedjuice.ytmrs.player.YtmServices
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Plays one video in full screen, either way up: a song's official music video, or a video on the
 * phone. It takes the sound over, so the music stops while it plays.
 */
@OptIn(UnstableApi::class)
class VideoActivity : ComponentActivity() {
    private var player: ExoPlayer? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT), navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT))
        super.onCreate(savedInstanceState)
        val attributes = AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build()
        val p = ExoPlayer.Builder(this).setAudioAttributes(attributes, true).setHandleAudioBecomingNoisy(true).build()
        player = p
        p.addListener(object : Player.Listener {
            override fun onPlayerError(error: PlaybackException) = stop(R.string.video_failed)
        })
        val view = PlayerView(this).apply {
            setBackgroundColor(Color.BLACK)
            setShowBuffering(PlayerView.SHOW_BUFFERING_ALWAYS)
            setShowPreviousButton(false)
            setShowNextButton(false)
            keepScreenOn = true
            setPlayer(p)
        }
        setContentView(view)
        WindowCompat.getInsetsController(window, view).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
        val from = savedInstanceState?.getLong(PLACE) ?: 0
        val file = intent.getStringExtra(FILE)
        val track = intent.getStringExtra(TRACK)?.let(TrackJson::read)?.let(TrackJson::decode)
        when {
            file != null -> {
                p.setMediaItem(MediaItem.fromUri(file.toUri()), from)
                begin(p)
            }
            track != null -> lifecycleScope.launch { online(p, track, from) }
            else -> finish()
        }
    }

    private suspend fun online(p: ExoPlayer, track: Track, from: Long) {
        val services = YtmServices.get(this)
        val address = try {
            services.accountLoaded.await()
            withContext(Dispatchers.IO) {
                val id = if (track.video || track.musicVideo) track.id else services.api.videoOf(track)?.id
                id?.let { services.resolver.videoPlaylist(it) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return stop(R.string.video_failed)
        }
        if (address == null) return stop(R.string.video_none)
        val network = OkHttpDataSource.Factory(services.http).setUserAgent(PlayerClient.VISIONOS_UA)
        p.setMediaSource(HlsMediaSource.Factory(network).createMediaSource(MediaItem.fromUri(address)), from)
        begin(p)
    }

    private fun begin(p: ExoPlayer) {
        p.prepare()
        p.play()
    }

    private fun stop(why: Int) {
        if (isFinishing) return
        Toast.makeText(this, why, Toast.LENGTH_LONG).show()
        finish()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        player?.let { outState.putLong(PLACE, it.currentPosition) }
    }

    override fun onStop() {
        player?.pause()
        super.onStop()
    }

    override fun onDestroy() {
        player?.release()
        player = null
        super.onDestroy()
    }

    companion object {
        private const val FILE = "file"
        private const val TRACK = "track"
        private const val PLACE = "place"

        fun of(context: Context, video: PhoneVideo): Intent = Intent(context, VideoActivity::class.java).putExtra(FILE, video.uri.toString())

        /** The video of [track], or its song's official one. */
        fun of(context: Context, track: Track): Intent = Intent(context, VideoActivity::class.java).putExtra(TRACK, TrackJson.write(TrackJson.encode(track)))
    }
}
