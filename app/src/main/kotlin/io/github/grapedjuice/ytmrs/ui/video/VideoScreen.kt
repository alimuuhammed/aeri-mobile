package io.github.grapedjuice.ytmrs.ui.video

import io.github.grapedjuice.ytmrs.ui.SettingsPage
import io.github.grapedjuice.ytmrs.ui.Route
import io.github.grapedjuice.ytmrs.ui.AvatarButton
import io.github.grapedjuice.ytmrs.ui.AccountState
import io.github.grapedjuice.ytmrs.SignInActivity
import androidx.compose.runtime.mutableIntStateOf
import android.widget.Toast
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.VideoActivity
import io.github.grapedjuice.ytmrs.WatchActivity
import io.github.grapedjuice.ytmrs.innertube.Video
import io.github.grapedjuice.ytmrs.player.PhoneMusic
import io.github.grapedjuice.ytmrs.ui.AppModel
import io.github.grapedjuice.ytmrs.ui.EmptyPage
import io.github.grapedjuice.ytmrs.ui.FilterChip
import io.github.grapedjuice.ytmrs.ui.IconButton
import io.github.grapedjuice.ytmrs.ui.Icons
import io.github.grapedjuice.ytmrs.ui.PillButton
import io.github.grapedjuice.ytmrs.ui.Ytm
import io.github.grapedjuice.ytmrs.ui.phone.PhoneIcons
import io.github.grapedjuice.ytmrs.ui.phone.VideoRow
import io.github.grapedjuice.ytmrs.ui.phone.rememberAsk
import io.github.grapedjuice.ytmrs.ui.uiFont
import kotlinx.coroutines.launch

private enum class VideoTab(val label: Int, val icon: ImageVector) {
    Home(R.string.video_home, Icons.Home), Watched(R.string.video_watched, Icons.History), Phone(R.string.video_phone, PhoneIcons.Phone)
}

/** The app as a place for videos: a front page to scroll, a search, what was watched and the phone's own. */
@Composable
internal fun VideoScreen(model: AppModel, videos: VideoModel) {
    val context = LocalContext.current
    var tab by rememberSaveable { mutableStateOf(VideoTab.Home) }
    val query by videos.query.collectAsState()
    BackHandler(enabled = tab != VideoTab.Home || query != null) { if (tab != VideoTab.Home) tab = VideoTab.Home else videos.leaveSearch() }
    val epoch by model.account.epoch.collectAsState()
    var known by rememberSaveable { mutableIntStateOf(epoch) }
    LaunchedEffect(epoch) {
        if (epoch != known) videos.accountChanged()
        known = epoch
    }
    // What signing in has to say.
    LaunchedEffect(Unit) { model.account.notes.collect { Toast.makeText(context, it, Toast.LENGTH_LONG).show() } }
    val open: (Video) -> Unit = { context.startActivity(WatchActivity.of(context, it)) }
    Column(Modifier.fillMaxSize().background(Ytm.bg).statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(start = 12.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.app_name), color = Ytm.text, fontSize = 21.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.weight(1f).padding(start = 4.dp))
            ModeSwitch(true, videos::show)
            AvatarButton(model) {
                if (model.account.signedIn) {
                    // The account's page is among the music's settings.
                    model.nav.push(Route.Settings(SettingsPage.Account))
                    videos.show(false)
                } else {
                    context.startActivity(Intent(context, SignInActivity::class.java))
                }
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth().imePadding()) {
            when (tab) {
                VideoTab.Home -> Front(videos, query, open)
                VideoTab.Watched -> Watched(model, videos, open)
                VideoTab.Phone -> OnPhone(model)
            }
        }
        Row(Modifier.fillMaxWidth().background(Ytm.surface).navigationBarsPadding()) {
            for (t in VideoTab.entries) {
                val on = t == tab
                Column(
                    Modifier.weight(1f).clickable(role = Role.Tab) { tab = t }.semantics { selected = on }.padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    val ink = if (on) Ytm.accentText else Ytm.dim
                    Icon(t.icon, contentDescription = null, tint = ink, modifier = Modifier.size(23.dp))
                    Text(stringResource(t.label), color = ink, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun Front(videos: VideoModel, query: String?, open: (Video) -> Unit) {
    val feed by videos.feed.collectAsState()
    val topic by videos.topic.collectAsState()
    val list = rememberLazyListState()
    LaunchedEffect(Unit) { if (feed == VideoFeed()) videos.load() }
    // Another list starts at its top.
    var shown by remember { mutableStateOf(query to topic) }
    LaunchedEffect(query, topic) {
        if (shown != query to topic) list.scrollToItem(0)
        shown = query to topic
    }
    val atEnd by remember { derivedStateOf { (list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= list.layoutInfo.totalItemsCount - 4 } }
    LaunchedEffect(atEnd, feed.videos.size) { if (atEnd && feed.more) videos.more() }
    LazyColumn(state = list, modifier = Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
        item(key = "top") {
            Column {
                SearchField(query, videos)
                if (query == null) {
                    LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 10.dp)) {
                        items(VideoTopic.entries) { t -> FilterChip(stringResource(t.label), t == topic) { videos.pick(t) } }
                    }
                }
            }
        }
        items(feed.videos, key = { it.id }, contentType = { "video" }) { v -> BigVideo(v) { open(v) } }
        val failed = feed.failed
        when {
            feed.loading -> item(key = "loading") { Loading() }
            failed != null -> item(key = "failed") {
                Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(failed), color = Ytm.dim, fontSize = 14.5.sp)
                    PillButton(stringResource(R.string.retry), onClick = videos::load)
                }
            }
            feed.videos.isEmpty() -> item(key = "none") { EmptyPage(PhoneIcons.Video, stringResource(R.string.video_nothing)) }
        }
    }
}

@Composable
private fun SearchField(query: String?, videos: VideoModel) {
    val field = rememberTextFieldState(query.orEmpty())
    val focus = LocalFocusManager.current
    // Left with Back, or the front page picked: what was typed goes.
    LaunchedEffect(query) { if (query == null) field.clearText() }
    val hint = stringResource(R.string.video_search)
    Row(
        Modifier.padding(start = 12.dp, end = 12.dp, top = 4.dp, bottom = 12.dp).fillMaxWidth().heightIn(min = 46.dp).clip(RoundedCornerShape(23.dp)).background(Ytm.surface).padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(Icons.Search, contentDescription = null, tint = Ytm.dim, modifier = Modifier.size(18.dp))
        Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
            if (field.text.isEmpty()) Text(hint, color = Ytm.dim, fontSize = 15.sp, maxLines = 1)
            BasicTextField(
                state = field, lineLimits = TextFieldLineLimits.SingleLine,
                textStyle = TextStyle(fontFamily = uiFont, color = Ytm.text, fontSize = 15.sp), cursorBrush = SolidColor(Ytm.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                onKeyboardAction = {
                    focus.clearFocus()
                    videos.search(field.text.toString())
                },
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = hint },
            )
        }
        if (field.text.isNotEmpty()) IconButton(Icons.Close, stringResource(R.string.clear_search), { field.clearText(); videos.leaveSearch() }, size = 38.dp, iconSize = 18.dp)
    }
}

/** What was watched: on YouTube with the account, on any device, or here in the app. */
@Composable
private fun Watched(model: AppModel, videos: VideoModel, open: (Video) -> Unit) {
    val context = LocalContext.current
    val account by model.account.state.collectAsState()
    var here by rememberSaveable { mutableStateOf(false) }
    val watched by videos.watched.collectAsState()
    val feed by videos.account.collectAsState()
    val signedIn = account is AccountState.SignedIn
    // Read again each time it is opened: something may have been watched elsewhere.
    LaunchedEffect(signedIn, here) { if (signedIn && !here) videos.loadAccount() }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(stringResource(R.string.video_account), !here) { here = false }
            FilterChip(stringResource(R.string.video_here), here) { here = true }
        }
        when {
            here && watched.isEmpty() -> EmptyPage(Icons.History, stringResource(R.string.video_nothing_watched))
            here -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
                items(watched, key = { it.id }) { v -> SmallVideo(v) { open(v) } }
                item(key = "clear") { Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) { PillButton(stringResource(R.string.video_clear), onClick = videos::forgetWatched) } }
            }
            account is AccountState.Loading -> Loading()
            !signedIn -> EmptyPage(
                Icons.User, stringResource(R.string.video_sign_in), stringResource(R.string.video_sign_in_body),
                action = stringResource(R.string.sign_in_with_google), onAction = { context.startActivity(Intent(context, SignInActivity::class.java)) },
            )
            else -> LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
                items(feed.videos, key = { it.id }) { v -> SmallVideo(v) { open(v) } }
                val failed = feed.failed
                when {
                    feed.loading -> item(key = "loading") { Loading() }
                    failed != null -> item(key = "failed") {
                        Column(Modifier.fillMaxWidth().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            Text(stringResource(failed), color = Ytm.dim, fontSize = 14.5.sp)
                            PillButton(stringResource(R.string.retry), onClick = videos::loadAccount)
                        }
                    }
                    feed.videos.isEmpty() -> item(key = "none") { EmptyPage(Icons.History, stringResource(R.string.video_no_history), stringResource(R.string.video_no_history_body)) }
                    feed.more -> item(key = "more") { LaunchedEffect(feed.videos.size) { videos.moreAccount() } }
                }
            }
        }
    }
}

@Composable
private fun OnPhone(model: AppModel) {
    val context = LocalContext.current
    val phone = model.services.phone
    val scope = rememberCoroutineScope()
    var may by remember { mutableStateOf(phone.mayReadVideos) }
    val ask = rememberAsk(PhoneMusic.VIDEO) {
        may = phone.mayReadVideos
        scope.launch { phone.refreshVideos() }
    }
    LaunchedEffect(Unit) { phone.refreshVideos() }
    val all by phone.videos.collectAsState()
    val seen = all
    when {
        !may -> EmptyPage(PhoneIcons.Video, stringResource(R.string.phone_ask_videos_title), action = stringResource(R.string.phone_allow), onAction = ask)
        seen == null -> Loading()
        seen.isEmpty() -> EmptyPage(PhoneIcons.Video, stringResource(R.string.phone_no_videos))
        else -> LazyColumn(Modifier.fillMaxSize()) { items(seen, key = { it.id }) { v -> VideoRow(v) { context.startActivity(VideoActivity.of(context, v)) } } }
    }
}
