package io.github.grapedjuice.ytmrs.ui.video

import android.content.Context
import android.media.AudioManager
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.media3.common.C
import androidx.media3.common.Player
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.ui.Icons
import io.github.grapedjuice.ytmrs.ui.Ytm
import io.github.grapedjuice.ytmrs.ui.activity
import io.github.grapedjuice.ytmrs.ui.icon
import io.github.grapedjuice.ytmrs.ui.np.formatTime
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

internal object VideoIcons {
    val Full: ImageVector = icon("full", "M8 3H5a2 2 0 0 0-2 2v3", "M21 8V5a2 2 0 0 0-2-2h-3", "M3 16v3a2 2 0 0 0 2 2h3", "M16 21h3a2 2 0 0 0 2-2v-3")
    val Unfull: ImageVector = icon("unfull", "M8 3v3a2 2 0 0 1-2 2H3", "M21 8h-3a2 2 0 0 1-2-2V3", "M3 16h3a2 2 0 0 1 2 2v3", "M16 21v-3a2 2 0 0 1 2-2h3")
    val Later: ImageVector = icon("later", "M12 3a9 9 0 1 0 0 18a9 9 0 0 0 0-18z", "M12 7v5l3 2")
    val Fit: ImageVector = icon("fit", "M4 6h16a1 1 0 0 1 1 1v10a1 1 0 0 1-1 1H4a1 1 0 0 1-1-1V7a1 1 0 0 1 1-1z", "M8 10l-2 2l2 2", "M16 10l2 2l-2 2")
    val Bubble: ImageVector = icon("bubble", "M21 15a2 2 0 0 1-2 2H7l-4 4V5a2 2 0 0 1 2-2h14a2 2 0 0 1 2 2z")
}

/** What the player does right now, as its controls show it. */
internal data class Playback(
    val playing: Boolean = false,
    val waiting: Boolean = false,
    val at: Long = 0,
    val length: Long = 0,
    val loaded: Long = 0,
    val next: Boolean = false,
    val previous: Boolean = false,
    val speed: Float = 1f,
    /** The heights the picture comes in, the largest first. */
    val heights: List<Int> = emptyList(),
)

/** Reads [p] a few times a second, while this shows. */
@Composable
internal fun rememberPlayback(p: Player): Playback {
    var now by remember(p) { mutableStateOf(p.read()) }
    LaunchedEffect(p) {
        while (true) {
            now = p.read()
            delay(250)
        }
    }
    return now
}

private fun Player.read() = Playback(
    playing = playWhenReady && playbackState != Player.STATE_ENDED,
    waiting = playbackState == Player.STATE_BUFFERING,
    at = currentPosition.coerceAtLeast(0),
    length = duration.takeIf { it != C.TIME_UNSET }?.coerceAtLeast(0) ?: 0,
    loaded = bufferedPosition.coerceAtLeast(0),
    next = hasNextMediaItem(),
    previous = hasPreviousMediaItem(),
    speed = playbackParameters.speed,
    heights = currentTracks.groups.filter { it.type == C.TRACK_TYPE_VIDEO }
        .flatMap { g -> (0 until g.length).filter { g.isTrackSupported(it) }.map { g.getTrackFormat(it).height } }
        .filter { it > 0 }.distinct().sortedDescending(),
)

/** How far a double tap goes. */
private const val JUMP_MS = 10_000L
private val SPEEDS = listOf(0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f)

/**
 * The controls over a video. A tap shows and hides them; two taps on a side jump ten seconds, and
 * each further tap ten more; a finger held down plays at double speed. In full screen a finger going
 * up and down sets the brightness on the left and the volume on the right. Otherwise a drag is told
 * to [onPull] as it goes and to [onPulled] as it ends.
 */
@Composable
internal fun VideoControls(
    p: Player,
    title: String,
    full: Boolean,
    quality: Int,
    onQuality: (Int) -> Unit,
    filled: Boolean,
    onFill: () -> Unit,
    onFull: () -> Unit,
    onClose: () -> Unit,
    onPull: (Float) -> Unit,
    onPulled: (Float) -> Unit,
) {
    val now = rememberPlayback(p)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var shown by remember { mutableStateOf(true) }
    var touched by remember { mutableIntStateOf(0) }
    var menu by remember { mutableStateOf(false) }
    // The place a finger on the bar has it at; below zero while there is none.
    var scrub by remember { mutableLongStateOf(-1L) }
    // Gone after a while, not while something is held or the video stands still.
    LaunchedEffect(shown, touched, now.playing, scrub >= 0, menu) {
        if (!shown || !now.playing || scrub >= 0 || menu) return@LaunchedEffect
        delay(3200)
        shown = false
    }
    var jumped by remember { mutableIntStateOf(0) }
    LaunchedEffect(jumped) {
        if (jumped == 0) return@LaunchedEffect
        delay(650)
        jumped = 0
    }
    var fast by remember { mutableStateOf(false) }
    var level by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    val pull by rememberUpdatedState(onPull)
    val pulled by rememberUpdatedState(onPulled)

    // Time runs from left to right whatever the language.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Box(Modifier.fillMaxSize()) {
            Box(
                Modifier.fillMaxSize().pointerInput(p, full) {
                    var lastTap = 0L
                    var lastSide = 0
                    var single: Job? = null
                    val window = activity(context)?.window
                    val audio = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        val third = (down.position.x / size.width * 3).toInt().coerceIn(0, 2)
                        val side = third - 1
                        var by = Offset.Zero
                        var moved = false
                        var held = false
                        val wasSpeed = p.playbackParameters.speed
                        val wasLight = window?.attributes?.screenBrightness?.takeIf { it >= 0f } ?: 0.5f
                        val most = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                        val wasLoud = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
                        while (true) {
                            val e = if (moved || held) awaitPointerEvent() else withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) { awaitPointerEvent() }
                            if (e == null) {
                                held = true
                                if (p.isPlaying) {
                                    fast = true
                                    p.setPlaybackSpeed(2f)
                                }
                                continue
                            }
                            val c = e.changes.firstOrNull { it.id == down.id } ?: break
                            by = c.position - down.position
                            if (!c.pressed) break
                            if (held) continue
                            if (!moved && by.getDistance() < viewConfiguration.touchSlop) continue
                            moved = true
                            c.consume()
                            val up = -by.y / size.height
                            when {
                                full && side < 0 && window != null -> {
                                    val light = (wasLight + up).coerceIn(0.01f, 1f)
                                    window.attributes = window.attributes.apply { screenBrightness = light }
                                    level = R.string.video_brightness to (light * 100).roundToInt()
                                }
                                full && side > 0 -> {
                                    val loud = (wasLoud + up * most).roundToInt().coerceIn(0, most)
                                    // A phone set to Do not disturb may refuse.
                                    runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, loud, 0) }
                                    level = R.string.video_volume to loud * 100 / most.coerceAtLeast(1)
                                }
                                abs(by.y) > abs(by.x) -> pull(by.y)
                            }
                        }
                        level = null
                        if (fast) {
                            fast = false
                            p.setPlaybackSpeed(wasSpeed)
                        }
                        if (moved) {
                            if (!full || side == 0) pulled(if (abs(by.y) > abs(by.x)) by.y else 0f)
                            return@awaitEachGesture
                        }
                        if (held) return@awaitEachGesture
                        val t = System.currentTimeMillis()
                        if (side != 0 && side == lastSide && t - lastTap < 320) {
                            single?.cancel()
                            jumped = if (jumped * side > 0) jumped + 10 * side else 10 * side
                            val end = p.duration.takeIf { it != C.TIME_UNSET } ?: Long.MAX_VALUE
                            p.seekTo((p.currentPosition + JUMP_MS * side).coerceIn(0, end))
                        } else {
                            single?.cancel()
                            single = scope.launch {
                                // On a side it may still become two taps.
                                if (side != 0) delay(300)
                                shown = !shown
                            }
                        }
                        lastTap = t
                        lastSide = side
                    }
                },
            )
            if (jumped != 0) Bubble("${if (jumped > 0) "+" else "−"}${abs(jumped)}", Modifier.align(if (jumped > 0) Alignment.CenterEnd else Alignment.CenterStart).padding(horizontal = 36.dp))
            if (fast) Bubble("2×", Modifier.align(Alignment.TopCenter).padding(top = 18.dp))
            level?.let { (what, n) -> Bubble("${stringResource(what)} $n%", Modifier.align(Alignment.TopCenter).padding(top = 18.dp)) }
            if (now.waiting && !shown) CircularProgressIndicator(color = Color.White, strokeWidth = 3.dp, modifier = Modifier.align(Alignment.Center).size(42.dp))

            AnimatedVisibility(shown, enter = fadeIn(), exit = fadeOut()) {
                Box(Modifier.fillMaxSize().background(SHADE)) {
                    Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(horizontal = if (full) 20.dp else 4.dp, vertical = if (full) 10.dp else 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        RoundButton(Icons.ChevronDown, stringResource(R.string.video_close), 44.dp, 24.dp, onClick = onClose)
                        if (full) Text(title, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(horizontal = 6.dp))
                        else Spacer(Modifier.weight(1f))
                        Picker("${speedName(now.speed)}×", stringResource(R.string.video_speed), SPEEDS, { "${speedName(it)}×" }, now.speed, { menu = it }) { p.setPlaybackSpeed(it) }
                        val auto = stringResource(R.string.video_auto)
                        if (now.heights.size > 1) Picker(if (quality == 0) auto else "${quality}p", stringResource(R.string.video_quality), listOf(0) + now.heights, { if (it == 0) auto else "${it}p" }, quality, { menu = it }, onQuality)
                        if (full) RoundButton(VideoIcons.Fit, stringResource(if (filled) R.string.video_fit else R.string.video_fill), 44.dp, 22.dp, onClick = onFill)
                    }
                    Row(Modifier.align(Alignment.Center), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(if (full) 44.dp else 28.dp)) {
                        RoundButton(Icons.SkipBack, stringResource(R.string.video_previous), 48.dp, 26.dp, enabled = now.previous || now.at > 3000) { p.seekToPrevious(); touched++ }
                        if (now.waiting) Box(Modifier.size(64.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Color.White, strokeWidth = 3.dp, modifier = Modifier.size(42.dp)) }
                        else RoundButton(if (now.playing) Icons.PauseSolid else Icons.PlaySolid, stringResource(if (now.playing) R.string.video_pause else R.string.video_play), 64.dp, 32.dp, dark = true) {
                            touched++
                            when {
                                now.playing -> p.pause()
                                p.playbackState == Player.STATE_ENDED -> { p.seekToDefaultPosition(); p.play() }
                                else -> p.play()
                            }
                        }
                        RoundButton(Icons.SkipForward, stringResource(R.string.video_next), 48.dp, 26.dp, enabled = now.next) { p.seekToNextMediaItem(); touched++ }
                    }
                    Row(
                        Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(start = if (full) 28.dp else 12.dp, end = if (full) 20.dp else 2.dp, bottom = if (full) 12.dp else 0.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        val at = if (scrub >= 0) scrub else now.at
                        Text(formatTime(at), color = Color.White, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
                        Bar(at, now, onMove = { scrub = it }) {
                            scrub = -1
                            p.seekTo(it)
                            touched++
                        }
                        Text(formatTime(now.length), color = Color.White, fontSize = 12.5.sp)
                        RoundButton(if (full) VideoIcons.Unfull else VideoIcons.Full, stringResource(R.string.video_fullscreen), 44.dp, 20.dp, onClick = onFull)
                    }
                }
            }
        }
    }
}

private val SHADE = Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.6f), 0.35f to Color.Black.copy(alpha = 0.3f), 0.65f to Color.Black.copy(alpha = 0.3f), 1f to Color.Black.copy(alpha = 0.7f))

private fun speedName(s: Float): String = if (s % 1f == 0f) s.toInt().toString() else s.toString()

/** Where the video is: a finger anywhere on it takes it along. */
@Composable
private fun RowScope.Bar(at: Long, now: Playback, onMove: (Long) -> Unit, onDone: (Long) -> Unit) {
    val length by rememberUpdatedState(now.length)
    val move by rememberUpdatedState(onMove)
    val done by rememberUpdatedState(onDone)
    var thick by remember { mutableStateOf(false) }
    val accent = Ytm.accent
    val words = stringResource(R.string.video_place)
    Box(
        Modifier.weight(1f).height(40.dp)
            .semantics {
                contentDescription = words
                progressBarRangeInfo = ProgressBarRangeInfo(at.toFloat(), 0f..now.length.coerceAtLeast(1).toFloat())
                setProgress { done(it.toLong()); true }
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    if (length <= 0) return@awaitEachGesture
                    fun place(x: Float) = ((x / size.width).coerceIn(0f, 1f) * length).toLong()
                    thick = true
                    var to = place(down.position.x)
                    move(to)
                    while (true) {
                        val c = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        c.consume()
                        if (!c.pressed) break
                        to = place(c.position.x)
                        move(to)
                    }
                    thick = false
                    done(to)
                }
            }
            .drawBehind {
                val h = (if (thick) 6.dp else 4.dp).toPx()
                val y = (size.height - h) / 2
                val whole = now.length.coerceAtLeast(1).toFloat()
                fun line(part: Float, c: Color) = drawRoundRect(c, Offset(0f, y), Size(size.width * part.coerceIn(0f, 1f), h), CornerRadius(h / 2))
                line(1f, Color.White.copy(alpha = 0.28f))
                line(now.loaded / whole, Color.White.copy(alpha = 0.45f))
                line(at / whole, accent)
                drawCircle(accent, (if (thick) 9.dp else 6.5.dp).toPx(), Offset(size.width * (at / whole).coerceIn(0f, 1f), size.height / 2))
            },
    )
}

@Composable
private fun Bubble(text: String, modifier: Modifier) {
    Text(text, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = modifier.background(Color.Black.copy(alpha = 0.6f), CircleShape).padding(horizontal = 16.dp, vertical = 9.dp))
}

@Composable
internal fun RoundButton(icon: ImageVector, words: String, size: Dp, iconSize: Dp, enabled: Boolean = true, dark: Boolean = false, onClick: () -> Unit) {
    Box(
        Modifier.size(size).clip(CircleShape).background(if (dark) Color.Black.copy(alpha = 0.45f) else Color.Transparent).clickable(enabled = enabled, onClick = onClick).semantics { contentDescription = words },
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription = null, tint = Color.White.copy(alpha = if (enabled) 1f else 0.35f), modifier = Modifier.size(iconSize)) }
}

/** A word that opens a list to pick from. */
@Composable
private fun <T> Picker(label: String, words: String, all: List<T>, name: (T) -> String, picked: T, onOpen: (Boolean) -> Unit, onPick: (T) -> Unit) {
    var open by remember { mutableStateOf(false) }
    fun turn(on: Boolean) {
        open = on
        onOpen(on)
    }
    Box {
        Text(
            label, color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(4.dp).clip(RoundedCornerShape(8.dp)).background(Color.White.copy(alpha = 0.16f)).clickable { turn(true) }.semantics { contentDescription = "$words, $label" }.padding(horizontal = 10.dp, vertical = 8.dp),
        )
        DropdownMenu(open, onDismissRequest = { turn(false) }, containerColor = MENU) {
            for (x in all) DropdownMenuItem(
                text = { Text(name(x), color = if (x == picked) Ytm.accentText else Color.White, fontSize = 15.sp, fontWeight = if (x == picked) FontWeight.Bold else FontWeight.Medium) },
                onClick = {
                    turn(false)
                    onPick(x)
                },
            )
        }
    }
}

private val MENU = Color(0xFF242428)
