package io.github.grapedjuice.ytmrs.ui.video

import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.WatchActivity
import io.github.grapedjuice.ytmrs.innertube.Track
import io.github.grapedjuice.ytmrs.innertube.Video
import io.github.grapedjuice.ytmrs.player.listedId
import io.github.grapedjuice.ytmrs.player.toTrack
import io.github.grapedjuice.ytmrs.ui.Ui
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlin.math.abs

/** The song that plays, as the music video it was picked as when it plays in that one's place. */
internal fun Ui.playingSong(): Track? {
    val item = player.queue.value.current?.item ?: return null
    val t = item.toTrack()
    return if (item.listedId != item.mediaId) t.copy(id = item.listedId, video = true) else t
}

/** Turns what plays into its video, from the same place in it. */
internal fun Ui.watchPlaying() = playingSong()?.let { watch(it, player.state.value.mediaId) } ?: Unit

/** Opens the video of [track]; [playing] is the id it plays by now, if it does. */
internal fun Ui.watch(track: Track, playing: String? = null) {
    // The room, or the computer, goes on with the song: a video of it would talk over that.
    if (player.jam.active || player.state.value.computer != null) return toast(string(R.string.video_not_now))
    val videos = VideoModel.get(context)
    if (!videos.knowsVideoOf(track)) toast(string(R.string.video_looking))
    scope.launch {
        val v = try {
            videos.videoOf(track)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        if (v == null) return@launch toast(string(R.string.video_none))
        val on = playing != null && player.state.value.mediaId == playing
        context.startActivity(if (on) WatchActivity.of(context, v, playing, player.positionMs(), sameLength(v, player.state.value.durationMs)) else WatchActivity.of(context, v))
    }
}

/** Whether [v] is as long as a song of [ms], give or take a few seconds. */
internal fun sameLength(v: Video, ms: Long): Boolean {
    val parts = v.length.split(':').map { it.toLongOrNull() ?: return false }
    return abs(parts.fold(0L) { a, p -> a * 60 + p } - ms / 1000) <= 6
}
