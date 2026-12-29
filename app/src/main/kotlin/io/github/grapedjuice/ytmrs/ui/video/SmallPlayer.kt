package io.github.grapedjuice.ytmrs.ui.video

import androidx.compose.runtime.collectAsState
import android.content.ComponentName
import android.graphics.Color as AndroidColor
import androidx.annotation.OptIn
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.media3.ui.PlayerView
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.VideoService
import io.github.grapedjuice.ytmrs.WatchActivity
import io.github.grapedjuice.ytmrs.innertube.Video
import io.github.grapedjuice.ytmrs.ui.IconButton
import io.github.grapedjuice.ytmrs.ui.Icons
import io.github.grapedjuice.ytmrs.ui.Ytm

/** The video going on at the bottom of the Videos tab after its page was left. A tap opens that again. */
@OptIn(UnstableApi::class)
@Composable
internal fun SmallPlayer(v: Video, modifier: Modifier) {
    val context = LocalContext.current
    var player by remember { mutableStateOf<MediaController?>(null) }
    val videos = remember { VideoModel.get(context) }
    // The picture straight from the player: two controllers would take the surface from each other.
    val picture by videos.player.collectAsState()
    var seen by remember { mutableStateOf(false) }
    LifecycleStartEffect(Unit) {
        val me = Any()
        videos.screens.show(me)
        seen = true
        val future = MediaController.Builder(context, SessionToken(context, ComponentName(context, VideoService::class.java))).buildAsync()
        future.addListener({
            player = runCatching { future.get() }.getOrNull()
        }, ContextCompat.getMainExecutor(context))
        onStopOrDispose {
            videos.screens.hide(me)
            seen = false
            player = null
            MediaController.releaseFuture(future)
        }
    }
    val p = player
    val now = if (p == null) Playback() else rememberPlayback(p)
    val accent = Ytm.accent
    Row(
        modifier.padding(horizontal = 12.dp).fillMaxWidth().height(68.dp).clip(RoundedCornerShape(16.dp)).background(Ytm.surface2.compositeOver(Ytm.bg))
            .clickable { context.startActivity(WatchActivity.current(context)) }
            .drawBehind { if (now.length > 0) drawRect(accent, Offset(0f, size.height - 3.dp.toPx()), Size(size.width * (now.at.toFloat() / now.length).coerceIn(0f, 1f), 3.dp.toPx())) },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(Modifier.height(68.dp).aspectRatio(16f / 9f).background(androidx.compose.ui.graphics.Color.Black)) {
            AndroidView(
                factory = { c ->
                    PlayerView(c).apply {
                        useController = false
                        setShutterBackgroundColor(AndroidColor.TRANSPARENT)
                    }
                },
                update = { it.setPlayer(if (seen) picture else null) },
                onRelease = { it.setPlayer(null) },
                modifier = Modifier.fillMaxSize(),
            )
        }
        Column(Modifier.weight(1f).padding(start = 4.dp)) {
            Text(v.title, color = Ytm.text, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(v.channel, color = Ytm.dim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        IconButton(if (now.playing) Icons.PauseSolid else Icons.PlaySolid, stringResource(if (now.playing) R.string.video_pause else R.string.video_play), { if (now.playing) p?.pause() else p?.play() }, size = 40.dp, iconSize = 22.dp)
        IconButton(Icons.Close, stringResource(R.string.video_close), {
            p?.stop()
            p?.clearMediaItems()
        }, size = 40.dp, iconSize = 20.dp)
    }
}
