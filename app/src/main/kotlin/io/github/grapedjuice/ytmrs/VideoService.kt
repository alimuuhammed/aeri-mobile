package io.github.grapedjuice.ytmrs

import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.delay
import kotlinx.coroutines.cancel
import kotlinx.coroutines.MainScope
import android.os.Looper
import android.os.Handler
import android.app.PendingIntent
import android.content.Intent
import android.net.Uri
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import io.github.grapedjuice.ytmrs.innertube.PlayerClient
import io.github.grapedjuice.ytmrs.innertube.Video
import io.github.grapedjuice.ytmrs.player.PhoneVideo
import io.github.grapedjuice.ytmrs.player.YtmServices
import io.github.grapedjuice.ytmrs.ui.video.VideoModel
import kotlinx.coroutines.runBlocking
import java.io.IOException

/**
 * Plays the videos. It outlives the screen they are watched on: with that gone, or the phone's own
 * screen off, the sound goes on, with its controls in the notification and on the lock screen.
 */
@OptIn(UnstableApi::class)
class VideoService : MediaSessionService() {
    private var session: MediaSession? = null

    /** The video that was tried once more, with a fresh address. */
    private var triedAgain: String? = null

    override fun onCreate() {
        super.onCreate()
        setMediaNotificationProvider(
            DefaultMediaNotificationProvider.Builder(this).setNotificationId(NOTICE).setChannelId("video").setChannelName(R.string.nav_videos).build()
                .apply { setSmallIcon(io.github.grapedjuice.ytmrs.player.R.drawable.ic_playback) },
        )
        val services = YtmServices.get(this)
        val videos = VideoModel.get(this)
        val network = DefaultDataSource.Factory(this, OkHttpDataSource.Factory(services.http).setUserAgent(PlayerClient.VISIONOS_UA))
        // A video's address is looked up only as it is about to load: it would not keep in a long queue.
        val found = ResolvingDataSource.Factory(network) { spec ->
            if (spec.uri.scheme != SCHEME) return@Factory spec
            val id = spec.uri.schemeSpecificPart
            val address = try {
                runBlocking { videos.address(id) }
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw IOException("stopped", e)
            }
            spec.withUri(address.toUri())
        }
        val player = ExoPlayer.Builder(this, DefaultMediaSourceFactory(found))
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            // It starts as soon as there is a little of it.
            .setLoadControl(DefaultLoadControl.Builder().setBufferDurationsMs(30_000, 60_000, 700, 1_500).build())
            .build()
        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                videos.now.value = mediaItem?.toVideo()
                mediaItem?.toVideo()?.let(videos::noteWatched)
            }

            override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
                // It played to its end, or another was picked.
                if (oldPosition.mediaItemIndex == newPosition.mediaItemIndex && oldPosition.mediaItem?.mediaId == newPosition.mediaItem?.mediaId) return
                val id = oldPosition.mediaItem?.mediaId ?: return
                if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION) videos.places.value[id]?.let { videos.notePlace(id, it.length, it.length) }
                else videos.places.value[id]?.let { videos.notePlace(id, oldPosition.positionMs, it.length) }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                notePlace(player)
                noting.removeCallbacksAndMessages(null)
                if (isPlaying) noting.postDelayed(object : Runnable {
                    override fun run() {
                        notePlace(player)
                        noting.postDelayed(this, NOTE_EVERY_MS)
                    }
                }, NOTE_EVERY_MS)
            }

            override fun onPlayerError(error: PlaybackException) {
                val id = player.currentMediaItem?.mediaId ?: return
                if (triedAgain == id) {
                    // One that came up by itself is passed over: the screen may be off, with nobody to try again.
                    if (player.currentMediaItemIndex > 0 && player.hasNextMediaItem()) {
                        player.seekToNextMediaItem()
                        player.prepare()
                    }
                    return
                }
                // An address goes stale, or was refused: once more with another one.
                triedAgain = id
                videos.forgetAddress(id)
                player.prepare()
            }
        })
        videos.player.value = player
        scope.launch {
            combine(videos.screens.any, videos.quality, ::Pair).collectLatest { (seen, height) ->
                // One page may be making way for another.
                if (!seen) delay(UNSEEN_MS)
                player.picture(seen, height)
            }
        }
        val open = PendingIntent.getActivity(this, 0, Intent(this, WatchActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        session = MediaSession.Builder(this, player).setId("video").setSessionActivity(open).setCallback(Rebuild).build()
    }

    private val scope = MainScope()

    /** Fetches the picture only while it is [seen]: with nobody to see it, the sound is enough. [height] is the one picked, 0 for whatever the connection allows. */
    private fun Player.picture(seen: Boolean, height: Int) {
        val p = trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, !seen)
        if (height == 0) p.clearVideoSizeConstraints().setMinVideoSize(0, 0).setViewportSizeToPhysicalDisplaySize(true)
        else p.setMaxVideoSize(Int.MAX_VALUE, height).setMinVideoSize(0, height).clearViewportSizeConstraints()
        trackSelectionParameters = p.build()
    }

    private val noting = Handler(Looper.getMainLooper())

    /** Remembers how far the video is, to go on from there another time. */
    private fun notePlace(p: Player) {
        val id = p.currentMediaItem?.mediaId ?: return
        val length = p.duration.takeIf { it != C.TIME_UNSET && !p.isCurrentMediaItemLive } ?: return
        VideoModel.get(this).notePlace(id, p.currentPosition, length)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onTaskRemoved(rootIntent: Intent?) {
        pauseAllPlayersAndStopSelf()
    }

    override fun onDestroy() {
        noting.removeCallbacksAndMessages(null)
        scope.cancel()
        VideoModel.get(this).run {
            now.value = null
            player.value = null
        }
        session?.run {
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }

    /** What the screen asks for comes without its address: it is put back here. */
    private object Rebuild : MediaSession.Callback {
        override fun onAddMediaItems(mediaSession: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: MutableList<MediaItem>): ListenableFuture<MutableList<MediaItem>> =
            Futures.immediateFuture(mediaItems.mapTo(ArrayList()) { item ->
                val phone = item.mediaId.removePrefix(PHONE).takeIf { it != item.mediaId }?.toLongOrNull()
                if (phone != null) item.buildUpon().setUri(PhoneVideo(phone, "", 0).uri).build()
                else item.buildUpon().setUri(Uri.fromParts(SCHEME, item.mediaId, null)).setMimeType(MimeTypes.APPLICATION_M3U8).build()
            })
    }

    companion object {
        private const val SCHEME = "ytvideo"
        private const val NOTICE = 7301
        private const val NOTE_EVERY_MS = 10_000L
        private const val UNSEEN_MS = 1_000L

        /** Before the number of a video on the phone, in its id. */
        const val PHONE = "file:"
    }
}

/** What the player is given for [this], and what the lock screen shows of it. */
internal fun Video.toItem(): MediaItem = MediaItem.Builder().setMediaId(id).setMediaMetadata(
    MediaMetadata.Builder().setTitle(title).setArtist(channel)
        .setArtworkUri(if (id.startsWith(VideoService.PHONE)) null else "https://i.ytimg.com/vi/$id/hqdefault.jpg".toUri())
        .setMediaType(MediaMetadata.MEDIA_TYPE_VIDEO).setIsPlayable(true).setIsBrowsable(false).build(),
).build()

internal fun MediaItem.toVideo(): Video = Video(mediaId, mediaMetadata.title?.toString().orEmpty(), mediaMetadata.artist?.toString().orEmpty())
