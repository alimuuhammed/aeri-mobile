package io.github.grapedjuice.ytmrs.ui.phone

import io.github.grapedjuice.ytmrs.ui.PillButton
import io.github.grapedjuice.ytmrs.ui.IconButton
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import io.github.grapedjuice.ytmrs.R
import io.github.grapedjuice.ytmrs.WatchActivity
import io.github.grapedjuice.ytmrs.player.PhoneList
import io.github.grapedjuice.ytmrs.player.PhoneMusic
import io.github.grapedjuice.ytmrs.player.PhoneVideo
import io.github.grapedjuice.ytmrs.player.PlaySource
import io.github.grapedjuice.ytmrs.player.SourceKind
import io.github.grapedjuice.ytmrs.ui.AppModel
import io.github.grapedjuice.ytmrs.ui.CardRow
import io.github.grapedjuice.ytmrs.ui.CollageArt
import io.github.grapedjuice.ytmrs.ui.Collection
import io.github.grapedjuice.ytmrs.ui.CollectionScreen
import io.github.grapedjuice.ytmrs.ui.EmptyPage
import io.github.grapedjuice.ytmrs.ui.Entry
import io.github.grapedjuice.ytmrs.ui.FilterChip
import io.github.grapedjuice.ytmrs.ui.GlassHeader
import io.github.grapedjuice.ytmrs.ui.Icons
import io.github.grapedjuice.ytmrs.ui.Load
import io.github.grapedjuice.ytmrs.ui.LocalContentFilter
import io.github.grapedjuice.ytmrs.ui.LocalUi
import io.github.grapedjuice.ytmrs.ui.NothingFound
import io.github.grapedjuice.ytmrs.ui.PageTitle
import io.github.grapedjuice.ytmrs.ui.Route
import io.github.grapedjuice.ytmrs.ui.SectionTitle
import io.github.grapedjuice.ytmrs.ui.SongRow
import io.github.grapedjuice.ytmrs.ui.Ui
import io.github.grapedjuice.ytmrs.ui.Ytm
import io.github.grapedjuice.ytmrs.ui.activity
import io.github.grapedjuice.ytmrs.ui.collageTop
import io.github.grapedjuice.ytmrs.ui.glass.underGlass
import io.github.grapedjuice.ytmrs.ui.headerScroll
import io.github.grapedjuice.ytmrs.ui.home.asCard
import io.github.grapedjuice.ytmrs.ui.icon
import io.github.grapedjuice.ytmrs.ui.openAppSettings
import io.github.grapedjuice.ytmrs.ui.openCard
import io.github.grapedjuice.ytmrs.ui.pageEndPadding
import io.github.grapedjuice.ytmrs.ui.settings.SearchBox
import io.github.grapedjuice.ytmrs.ui.statusTop
import kotlinx.coroutines.launch

internal object PhoneIcons {
    val Phone: ImageVector = icon("phone", "M7 2h10a2 2 0 0 1 2 2v16a2 2 0 0 1-2 2H7a2 2 0 0 1-2-2V4a2 2 0 0 1 2-2z", "M12 18h.01")
    val Video: ImageVector = icon("video", "M4 6h10a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H4a2 2 0 0 1-2-2V8a2 2 0 0 1 2-2z", "M16 11l6-3.5v9L16 13z")
}

private enum class PhoneTab(val label: Int) { Songs(R.string.phone_songs), Lists(R.string.phone_lists), Videos(R.string.phone_videos) }

/** Asks for [permission]; once Android shows no window for it any more, opens the app's page in Android's settings. */
@Composable
internal fun rememberAsk(permission: String, answered: (Boolean) -> Unit): () -> Unit {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted && activity(context)?.shouldShowRequestPermissionRationale(permission) == false) openAppSettings(context)
        answered(granted)
    }
    return { launcher.launch(permission) }
}

/** The art of the phone's music in the Library. */
@Composable
internal fun PhoneArt(modifier: Modifier) {
    Box(modifier.background(Ytm.accentSoft), contentAlignment = Alignment.Center) {
        Icon(PhoneIcons.Phone, contentDescription = null, tint = Ytm.accentText, modifier = Modifier.fillMaxSize(0.42f))
    }
}

internal fun PhoneList.title(ui: Ui): String = when {
    kind == PhoneList.Kind.Favorites -> ui.string(R.string.phone_favorites)
    name.isEmpty() -> ui.string(R.string.phone_most)
    else -> name
}

/** The phone's own songs, playlists and videos, with songs to try that go with them on top. */
@Composable
internal fun PhonePage(model: AppModel) {
    val ui = LocalUi.current
    val context = LocalContext.current
    val phone = model.services.phone
    val scope = rememberCoroutineScope()
    val shelf by phone.shelf.collectAsState()
    val videos by phone.videos.collectAsState()
    val picked by phone.picks.collectAsState()
    val state by ui.player.state.collectAsState()
    var tab by rememberSaveable { mutableStateOf(PhoneTab.Songs) }
    var maySongs by remember { mutableStateOf(phone.mayReadSongs) }
    var mayVideos by remember { mutableStateOf(phone.mayReadVideos) }
    val load: suspend () -> Unit = {
        maySongs = phone.mayReadSongs
        mayVideos = phone.mayReadVideos
        phone.refresh()
        phone.refreshVideos()
        phone.pick()
    }
    // Read again on each return: another app may have added or taken away songs, or the permission was changed.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) { lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { load() } }
    val askSongs = rememberAsk(PhoneMusic.AUDIO) { scope.launch { load() } }
    val askVideos = rememberAsk(PhoneMusic.VIDEO) { scope.launch { load() } }

    var importing by remember { mutableStateOf(false) }
    fun take(get: suspend () -> PhoneMusic.Imported) {
        importing = true
        // Goes on when the page is left.
        ui.scope.launch {
            val got = get()
            importing = false
            ui.toast(
                when {
                    got.lists == 0 -> ui.string(R.string.phone_import_none)
                    got.missing > 0 -> ui.string(R.string.phone_import_part, got.lists, got.found, got.missing)
                    else -> ui.string(R.string.phone_import_done, got.lists, got.found)
                },
            )
        }
    }
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris -> if (uris.isNotEmpty()) take { phone.import(uris) } }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { tree -> if (tree != null) take { phone.importFolder(tree) } }

    val find = rememberTextFieldState()
    val query = find.text.toString().trim()
    fun has(vararg words: String) = query.isEmpty() || words.any { it.contains(query, ignoreCase = true) }
    val songs = remember(shelf, query) { shelf.songs.filter { has(it.title, it.artistLine, it.album?.name.orEmpty()) } }
    val lists = remember(shelf, query) { shelf.lists.filter { has(it.title(ui)) } }
    val seen = remember(videos, query) { videos.orEmpty().filter { has(it.title) } }
    val filter = LocalContentFilter.current
    val picks = remember(picked, filter) { filter.tracks(picked).filterNot(filter::dims).map { it.asCard() } }

    val title = stringResource(R.string.phone_music)
    val source = PlaySource(SourceKind.Songs, title)
    val list = rememberLazyListState()
    val scrolled by remember { derivedStateOf { list.headerScroll() > 6f } }
    val collapsed by remember { derivedStateOf { list.headerScroll() > 60f } }
    Box(Modifier.fillMaxSize()) {
        LazyColumn(state = list, modifier = Modifier.underGlass().fillMaxSize(), contentPadding = pageEndPadding()) {
            item(key = "title") {
                Column(Modifier.padding(top = statusTop() + 60.dp)) {
                    PageTitle(title)
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(top = 2.dp, bottom = 12.dp),
                    ) {
                        items(PhoneTab.entries) { t -> FilterChip(stringResource(t.label), t == tab) { tab = t } }
                    }
                    SearchBox(find, R.string.phone_find)
                }
            }
            if (tab == PhoneTab.Videos) {
                when {
                    !mayVideos -> item(key = "ask-videos") { EmptyPage(PhoneIcons.Video, stringResource(R.string.phone_ask_videos_title), action = stringResource(R.string.phone_allow), onAction = askVideos) }
                    videos == null -> {}
                    seen.isEmpty() -> item(key = "none") { if (query.isEmpty()) EmptyPage(PhoneIcons.Video, stringResource(R.string.phone_no_videos)) else NothingFound(stringResource(R.string.nothing_found)) { find.clearText() } }
                    else -> items(seen, key = { "v-${it.id}" }, contentType = { "video" }) { v -> VideoRow(v) { context.startActivity(WatchActivity.of(context, v)) } }
                }
                return@LazyColumn
            }
            if (!maySongs) {
                item(key = "ask-songs") { EmptyPage(PhoneIcons.Phone, stringResource(R.string.phone_ask_title), stringResource(R.string.phone_ask_body), action = stringResource(R.string.phone_allow), onAction = askSongs) }
                return@LazyColumn
            }
            if (!shelf.ready) return@LazyColumn
            if (tab == PhoneTab.Songs) {
                if (picks.isNotEmpty() && query.isEmpty()) {
                    item(key = "picks-title") { SectionTitle(stringResource(R.string.phone_picks), Modifier.padding(bottom = 10.dp)) }
                    item(key = "picks") { Box(Modifier.padding(bottom = 18.dp)) { CardRow(picks) { c, o -> openCard(c, ui, o) } } }
                }
                items(songs.size, key = { "s-" + songs[it].id }, contentType = { "song" }) { i ->
                    val t = songs[i]
                    SongRow(t, t.id == state.mediaId, onClick = { ui.player.play(songs, i, source) })
                }
                if (songs.isEmpty()) item(key = "none") { if (query.isEmpty()) EmptyPage(PhoneIcons.Phone, stringResource(R.string.phone_no_songs)) else NothingFound(stringResource(R.string.nothing_found)) { find.clearText() } }
            } else {
                if (query.isEmpty()) item(key = "import") {
                    ImportCard(importing, onFiles = { files.launch(arrayOf("*/*")) }, onFolder = { folder.launch(null) })
                }
                items(lists, key = { it.id }, contentType = { "list" }) { l ->
                    ListRow(l, l.title(ui), onRemove = {
                        ui.scope.launch { if (l.kind == PhoneList.Kind.Folder) phone.hide(l) else phone.remove(l) }
                        if (l.kind == PhoneList.Kind.Folder) ui.toast(ui.string(R.string.phone_folder_hidden))
                    }) { ui.go(Route.PhoneSongs(l.id)) }
                }
                if (shelf.hidden > 0 && query.isEmpty()) item(key = "hidden") {
                    Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                        PillButton(pluralStringResource(R.plurals.phone_show_hidden, shelf.hidden, shelf.hidden), onClick = { ui.scope.launch { phone.showHidden() } })
                    }
                }
                if (lists.isEmpty()) item(key = "none") { if (query.isEmpty()) EmptyPage(Icons.ListMusic, stringResource(R.string.phone_no_lists), stringResource(R.string.phone_no_lists_body)) else NothingFound(stringResource(R.string.nothing_found)) { find.clearText() } }
            }
        }
        GlassHeader(title, scrolled, collapsed, onBack = { ui.nav.pop() }, onMore = null)
    }
}

/** Takes in the playlists of another player, from the files it exports. */
@Composable
private fun ImportCard(busy: Boolean, onFiles: () -> Unit, onFolder: () -> Unit) {
    Column(
        Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp).fillMaxWidth().clip(Ytm.corners.panel(18)).background(Ytm.surface).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(R.string.phone_import_title), color = Ytm.text, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        Text(stringResource(R.string.phone_import_body), color = Ytm.dim, fontSize = 13.sp)
        if (busy) Text(stringResource(R.string.phone_importing), color = Ytm.accentText, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        else Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton(stringResource(R.string.phone_import_files), onClick = onFiles)
            PillButton(stringResource(R.string.phone_import_folder), onClick = onFolder)
        }
    }
}

@Composable
private fun ListRow(l: PhoneList, title: String, onRemove: () -> Unit, onClick: () -> Unit) {
    val kind = when (l.kind) {
        PhoneList.Kind.Folder -> R.string.phone_folder
        PhoneList.Kind.Most -> R.string.phone_most
        else -> R.string.phone_playlist
    }
    val songs = pluralStringResource(R.plurals.songs_count, l.tracks.size, l.tracks.size)
    val end: (@Composable () -> Unit)? = when {
        l.kind == PhoneList.Kind.Folder -> ({ IconButton(Icons.Close, stringResource(R.string.phone_hide_folder), onRemove, size = 40.dp, iconSize = 18.dp) })
        l.id.startsWith(PhoneMusic.IMPORTED) -> ({ IconButton(Icons.Trash, stringResource(R.string.phone_remove_list), onRemove, size = 40.dp, iconSize = 18.dp) })
        else -> null
    }
    PhoneRow(title, stringResource(R.string.phone_list_sub, stringResource(kind), songs), onClick, end) { m -> CollageArt(l.tracks, m) }
}

@Composable
internal fun VideoRow(v: PhoneVideo, onClick: () -> Unit) {
    PhoneRow(v.title, DateUtils.formatElapsedTime(v.durationMs / 1000), onClick) { m ->
        Box(m.background(Ytm.surface), contentAlignment = Alignment.Center) { Icon(PhoneIcons.Video, contentDescription = null, tint = Ytm.dim, modifier = Modifier.size(24.dp)) }
    }
}

@Composable
private fun PhoneRow(title: String, sub: String, onClick: () -> Unit, end: (@Composable () -> Unit)? = null, art: @Composable (Modifier) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 68.dp).padding(start = 16.dp, end = if (end == null) 16.dp else 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        art(Modifier.size(56.dp).clip(Ytm.corners.thumb(12)))
        Column(Modifier.weight(1f)) {
            Text(title, color = Ytm.text, fontSize = 15.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(sub, color = Ytm.dim, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        end?.invoke()
    }
}

/** One of the phone's lists, played like any playlist. */
@Composable
internal fun PhoneSongsPage(entry: Entry, route: Route.PhoneSongs, model: AppModel) {
    val ui = LocalUi.current
    val shelf by model.services.phone.shelf.collectAsState()
    // Opened by itself, after the app was ended in the background.
    LaunchedEffect(Unit) { if (!shelf.ready) model.services.phone.refresh() }
    val l = shelf.list(route.id)
    val tracks = l?.tracks.orEmpty()
    val title = l?.title(ui).orEmpty()
    val c = if (!shelf.ready) null else Collection(
        title = title, thumbs = emptyList(), by = emptyList(),
        meta = pluralStringResource(R.plurals.songs_count, tracks.size, tracks.size),
        description = null, tracks = tracks, numbered = false, more = emptyList(),
        source = PlaySource(SourceKind.Songs, title),
        sortId = "phone-${route.id}", radio = null, shareUrl = null,
        art = { m -> CollageArt(tracks, m) },
        artTop = remember(tracks) { collageTop(tracks) },
        empty = stringResource(R.string.phone_list_gone),
        tintFromSongs = true,
    )
    val load: Load<Unit> = if (shelf.ready) Load.Ready(Unit) else Load.Loading
    CollectionScreen(entry, title, emptyList(), c, load, hasMore = false, failedMore = false, busy = false, onMore = {}, onRetry = {})
}
