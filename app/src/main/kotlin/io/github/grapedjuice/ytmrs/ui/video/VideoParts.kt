package io.github.grapedjuice.ytmrs.ui.video

import io.github.grapedjuice.ytmrs.ui.Icons
import io.github.grapedjuice.ytmrs.ui.IconButton
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.collectAsState
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.DropdownMenu
import androidx.compose.foundation.layout.height
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.RepeatMode
import android.content.Intent
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Video
import io.github.grapedjuice.ytmrs.ui.Ytm

/** Channel, views and age on one line, those there are. */
internal fun Video.line(channelToo: Boolean = true): String = listOf(if (channelToo) channel else "", views, published).filter { it.isNotEmpty() }.joinToString(" · ")

/** The picture with the length on it. */
@Composable
internal fun VideoThumb(v: Video, modifier: Modifier, small: Boolean = false) {
    Box(modifier.background(Ytm.placeholder)) {
        AsyncImage(model = if (small) "https://i.ytimg.com/vi/${v.id}/mqdefault.jpg" else v.thumb, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        // How far it was watched.
        LocalPlaces.current[v.id]?.takeIf { it.part > 0.03f }?.let { p ->
            Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(4.dp).background(Color.White.copy(alpha = 0.35f)))
            Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(p.part).height(4.dp).background(Ytm.accent))
        }
        Text(
            v.length.ifEmpty { stringResource(R.string.video_live) }.takeIf { v.length.isNotEmpty() || v.published.isEmpty() && v.views.isNotEmpty() } ?: return@Box,
            color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
            modifier = Modifier.align(Alignment.BottomEnd).padding(if (small) 6.dp else 10.dp).background(Color.Black.copy(alpha = 0.75f), RoundedCornerShape(5.dp)).padding(horizontal = 5.dp, vertical = 2.dp),
        )
    }
}

@Composable
internal fun Avatar(url: String?, name: String, size: Dp) {
    Box(Modifier.size(size).clip(CircleShape).background(Ytm.surface2), contentAlignment = Alignment.Center) {
        if (url == null) Text(name.take(1).uppercase(), color = Ytm.dim, fontSize = 15.sp, fontWeight = FontWeight.Bold)
        else AsyncImage(model = url, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
    }
}

/** How far the videos were watched, for their pictures. */
internal val LocalPlaces = compositionLocalOf<Map<String, Place>> { emptyMap() }

/** A video as the front page has it: a large picture, the channel, title and line under it. */
@Composable
internal fun BigVideo(v: Video, videos: VideoModel, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(bottom = 20.dp)) {
        VideoThumb(v, Modifier.padding(horizontal = 12.dp).fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(16.dp)))
        Row(Modifier.padding(start = 16.dp, end = 4.dp, top = 11.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(if (v.channelId.isEmpty()) Modifier else Modifier.clip(CircleShape).clickable { videos.openChannel(v) }) { Avatar(v.avatar, v.channel, 38.dp) }
            Column(Modifier.weight(1f)) {
                Text(v.title, color = Ytm.text, fontSize = 15.5.sp, lineHeight = 1.3.em, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(v.line(), color = Ytm.dim, fontSize = 12.5.sp, lineHeight = 1.35.em, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 3.dp))
            }
            VideoMenu(v, videos)
        }
    }
}

/** A video in a list: a small picture with the words beside it. */
@Composable
internal fun SmallVideo(v: Video, videos: VideoModel, onChannel: (() -> Unit)? = null, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(start = 12.dp, top = 6.dp, bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        VideoThumb(v, Modifier.width(160.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(12.dp)), small = true)
        Column(Modifier.weight(1f)) {
            Text(v.title, color = Ytm.text, fontSize = 14.sp, lineHeight = 1.3.em, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (v.channel.isNotEmpty()) Text(v.channel, color = Ytm.dim, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 3.dp))
            Text(v.line(channelToo = false), color = Ytm.dim, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        VideoMenu(v, videos, onChannel)
    }
}

/** A video begun and not finished, in the row to go on with. */
@Composable
internal fun BegunVideo(v: Video, onClick: () -> Unit) {
    Column(Modifier.width(190.dp).clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick)) {
        VideoThumb(v, Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(12.dp)), small = true)
        Text(v.title, color = Ytm.text, fontSize = 13.sp, lineHeight = 1.3.em, fontWeight = FontWeight.SemiBold, maxLines = 2, minLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 7.dp))
    }
}

/** What else can be done with a video. [onChannel] stands in where its channel opens elsewhere. */
@Composable
private fun VideoMenu(v: Video, videos: VideoModel, onChannel: (() -> Unit)? = null) {
    val context = LocalContext.current
    val later by videos.later.collectAsState()
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(Icons.MoreV, stringResource(R.string.more_options), { open = true }, size = 36.dp, iconSize = 18.dp)
        DropdownMenu(open, onDismissRequest = { open = false }, containerColor = Ytm.surface2.compositeOver(Ytm.bg)) {
            @Composable
            fun row(label: Int, act: () -> Unit) = DropdownMenuItem(
                text = { Text(stringResource(label), color = Ytm.text, fontSize = 15.sp) },
                onClick = {
                    open = false
                    act()
                },
            )
            row(if (later.any { it.id == v.id }) R.string.video_later_remove else R.string.video_later) { videos.toggleLater(v) }
            if (onChannel != null || v.channelId.isNotEmpty()) row(R.string.video_channel) { if (onChannel != null) onChannel() else videos.openChannel(v) }
            row(R.string.share) { shareVideo(context, v) }
        }
    }
}

internal fun shareVideo(context: Context, v: Video) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "https://youtu.be/${v.id}")
    context.startActivity(Intent.createChooser(send, null))
}

/** Where videos will be, while they load. */
@Composable
internal fun VideoBones(small: Boolean = false) {
    val fade by rememberInfiniteTransition(label = "bones").animateFloat(0.45f, 1f, infiniteRepeatable(tween(850), RepeatMode.Reverse), label = "bones")
    @Composable
    fun bone(m: Modifier, round: Dp = 7.dp) = Box(m.graphicsLayer { alpha = fade }.clip(RoundedCornerShape(round)).background(Ytm.placeholder))
    Column(Modifier.fillMaxWidth()) {
        repeat(if (small) 6 else 3) {
            if (small) Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                bone(Modifier.width(160.dp).aspectRatio(16f / 9f), 12.dp)
                Column(Modifier.weight(1f).padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                    bone(Modifier.fillMaxWidth(0.9f).height(13.dp))
                    bone(Modifier.fillMaxWidth(0.6f).height(13.dp))
                }
            } else Column(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                bone(Modifier.fillMaxWidth().aspectRatio(16f / 9f), 16.dp)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    bone(Modifier.size(38.dp), 19.dp)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                        bone(Modifier.fillMaxWidth(0.9f).height(14.dp))
                        bone(Modifier.fillMaxWidth(0.5f).height(12.dp))
                    }
                }
            }
        }
    }
}

@Composable
internal fun Loading() {
    Box(Modifier.fillMaxWidth().padding(36.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Ytm.accent, modifier = Modifier.size(32.dp)) }
}
