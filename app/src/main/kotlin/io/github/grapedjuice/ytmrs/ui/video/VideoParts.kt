package io.github.grapedjuice.ytmrs.ui.video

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
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.innertube.Video
import io.github.grapedjuice.ytmrs.ui.Icons
import io.github.grapedjuice.ytmrs.ui.Ytm
import io.github.grapedjuice.ytmrs.ui.phone.PhoneIcons

/** Channel, views and age on one line, those there are. */
internal fun Video.line(channelToo: Boolean = true): String = listOf(if (channelToo) channel else "", views, published).filter { it.isNotEmpty() }.joinToString(" · ")

/** The picture with the length on it. */
@Composable
internal fun VideoThumb(v: Video, modifier: Modifier) {
    Box(modifier.background(Ytm.placeholder)) {
        AsyncImage(model = v.thumb, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        Text(
            v.length.ifEmpty { stringResource(R.string.video_live) }.takeIf { v.length.isNotEmpty() || v.published.isEmpty() && v.views.isNotEmpty() } ?: return@Box,
            color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
            modifier = Modifier.align(Alignment.BottomEnd).padding(8.dp).background(Color.Black.copy(alpha = 0.75f), RoundedCornerShape(5.dp)).padding(horizontal = 5.dp, vertical = 2.dp),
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

/** A video as the front page has it: the picture as wide as the screen, the channel, title and line under it. */
@Composable
internal fun BigVideo(v: Video, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(bottom = 18.dp)) {
        VideoThumb(v, Modifier.fillMaxWidth().aspectRatio(16f / 9f))
        Row(Modifier.padding(start = 12.dp, end = 12.dp, top = 11.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Avatar(v.avatar, v.channel, 38.dp)
            Column(Modifier.weight(1f)) {
                Text(v.title, color = Ytm.text, fontSize = 15.5.sp, lineHeight = 1.3.em, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(v.line(), color = Ytm.dim, fontSize = 12.5.sp, lineHeight = 1.35.em, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 3.dp))
            }
        }
    }
}

/** A video in a list: a small picture with the words beside it. */
@Composable
internal fun SmallVideo(v: Video, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        VideoThumb(v, Modifier.width(160.dp).aspectRatio(16f / 9f).clip(RoundedCornerShape(10.dp)))
        Column(Modifier.weight(1f)) {
            Text(v.title, color = Ytm.text, fontSize = 14.sp, lineHeight = 1.3.em, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (v.channel.isNotEmpty()) Text(v.channel, color = Ytm.dim, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 3.dp))
            Text(v.line(channelToo = false), color = Ytm.dim, fontSize = 12.5.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
internal fun Loading() {
    Box(Modifier.fillMaxWidth().padding(36.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Ytm.accent, modifier = Modifier.size(32.dp)) }
}

/** Music or Video: which of the two the app is. */
@Composable
internal fun ModeSwitch(videos: Boolean, onPick: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    Row(modifier.clip(RoundedCornerShape(19.dp)).background(Ytm.surface).padding(3.dp)) {
        for (v in listOf(false, true)) {
            val on = v == videos
            val ink = if (on) Ytm.chipSelFg else Ytm.dim
            Row(
                Modifier.clip(RoundedCornerShape(16.dp)).background(if (on) Ytm.chipSelBg else Color.Transparent)
                    .clickable(role = Role.Tab) { if (!on) onPick(v) }.semantics { selected = on }.padding(horizontal = 11.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Icon(if (v) PhoneIcons.Video else Icons.Headphones, contentDescription = null, tint = ink, modifier = Modifier.size(15.dp))
                Text(stringResource(if (v) R.string.mode_video else R.string.mode_music), color = ink, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            }
        }
    }
}
