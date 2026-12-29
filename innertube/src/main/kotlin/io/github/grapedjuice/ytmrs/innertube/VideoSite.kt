package io.github.grapedjuice.ytmrs.innertube

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/** Any video of YouTube's, not only music. The words come from YouTube as it writes them. */
data class Video(
    val id: String,
    val title: String,
    val channel: String = "",
    /** The channel's picture. */
    val avatar: String? = null,
    /** "4:13"; empty for a live one. */
    val length: String = "",
    val views: String = "",
    val published: String = "",
    /** The channel's own id ("UC…"), when the answer had it. */
    val channelId: String = "",
) {
    val thumb: String get() = "https://i.ytimg.com/vi/$id/hq720.jpg"
}

/** Some videos, and what loads the ones after them. */
data class VideoList(val videos: List<Video>, val next: String? = null)

/** What stands under a video while it is watched, and what to watch after it. */
data class VideoPage(val video: Video, val subscribers: String, val description: String, val related: VideoList)

/** www.youtube.com as its own site asks it, for videos of every kind. */
class VideoSite(private val api: InnerTube, private val clock: () -> Long = System::currentTimeMillis) {
    suspend fun search(query: String): VideoList = VideoParse.list(call("search", buildJsonObject {
        put("query", query)
        put("params", ONLY_VIDEOS)
    }))

    suspend fun searchMore(token: String): VideoList = VideoParse.list(call("search", next(token)))

    /** The account's own front page; nothing signed out. */
    suspend fun home(): VideoList = if (api.account == null) VideoList(emptyList()) else VideoParse.list(call("browse", buildJsonObject { put("browseId", "FEwhat_to_watch") }, signed = true))

    /** What the account watched on YouTube, on any device, the latest first. */
    suspend fun history(): VideoList {
        if (api.account == null) throw NotSignedIn()
        val v = call("browse", buildJsonObject { put("browseId", "FEhistory") }, signed = true)
        val l = VideoParse.list(v)
        // Cookies that don't sign in any more get a page that asks to.
        if (l.videos.isEmpty() && AccountParse.loggedOut(v)) throw NotSignedIn()
        return l
    }

    /** The videos of the channel [id], the latest first. Its page doesn't say at each whose it is: that is [name]. */
    suspend fun channel(id: String, name: String, avatar: String?): VideoList = VideoParse.list(call("browse", buildJsonObject {
        put("browseId", id)
        put("params", CHANNEL_VIDEOS)
    })).of(id, name, avatar)

    suspend fun channelMore(token: String, id: String, name: String, avatar: String?): VideoList = VideoParse.list(call("browse", next(token))).of(id, name, avatar)

    private fun VideoList.of(id: String, name: String, avatar: String?) = copy(videos = videos.map { it.copy(channel = name, channelId = id, avatar = avatar) })

    suspend fun homeMore(token: String): VideoList = VideoParse.list(call("browse", next(token), signed = true))

    suspend fun page(video: Video): VideoPage = VideoParse.page(call("next", buildJsonObject { put("videoId", video.id) }), video)

    suspend fun relatedMore(token: String): VideoList = VideoParse.list(call("next", next(token)))

    private fun next(token: String) = buildJsonObject { put("continuation", token) }

    /** Only the front page is asked for as the account: a search here leaves no trace in it. */
    private suspend fun call(endpoint: String, body: JsonObject, signed: Boolean = false): JsonObject {
        val session = if (signed) api.account else null
        val visitor = session?.visitorData ?: api.visitorData()
        val loc = api.locale
        val payload = JsonObject(body + ("context" to buildJsonObject {
            putJsonObject("client") {
                put("clientName", "WEB")
                put("clientVersion", VERSION)
                put("visitorData", visitor)
                put("hl", loc.hl)
                put("gl", loc.gl)
            }
            putJsonObject("user") { if (api.restricted) put("enableSafetyMode", true) }
        }))
        val req = Request.Builder().url("$SITE/youtubei/v1/$endpoint?prettyPrint=false")
            .header("User-Agent", PlayerClient.WEB_UA)
            .header("Origin", SITE).header("X-Origin", SITE).header("Referer", "$SITE/")
            .header("X-YouTube-Client-Name", "1").header("X-YouTube-Client-Version", VERSION)
            .header("X-Goog-Visitor-Id", visitor)
            .apply {
                if (session == null) header("Cookie", "SOCS=CAI") else for ((k, v) in session.headers(SITE, clock() / 1000)) header(k, v)
            }
            .post(InnerTube.json.encodeToString(JsonObject.serializer(), payload).toRequestBody("application/json".toMediaType()))
            .build()
        return api.http.newCall(req).await(15_000).use { r ->
            if (session != null) api.keep(r.headers("Set-Cookie"), session)
            val text = r.body.wholeText()
            if (!r.isSuccessful) throw ApiError(r.code, "")
            InnerTube.json.parseToJsonElement(text).jsonObject
        }
    }

    private companion object {
        const val SITE = "https://www.youtube.com"
        const val VERSION = "2.20260708.00.00"
        const val CHANNEL_VIDEOS = "EgZ2aWRlb3PyBgQKAjoA"
        const val ONLY_VIDEOS = "EgIQAQ%3D%3D"
    }
}

/**
 * Finds the videos in YouTube's answers wherever they stand: the site moves its lists about, and a
 * video's own entry changes far less. Shorts and ads are passed over.
 */
internal object VideoParse {
    private val VIDEOS = listOf("videoRenderer", "compactVideoRenderer", "gridVideoRenderer")
    private val SKIPPED = setOf("reelShelfRenderer", "shortsLockupViewModel", "adSlotRenderer", "richShelfRenderer")

    fun list(v: JsonElement?): VideoList {
        val out = ArrayList<Video>()
        var token: String? = null
        fun walk(e: JsonElement?) {
            when (e) {
                is JsonArray -> e.forEach(::walk)
                is JsonObject -> for ((k, x) in e) when (k) {
                    in SKIPPED -> {}
                    in VIDEOS -> video(x)?.let(out::add)
                    "lockupViewModel" -> lockup(x)?.let(out::add)
                    // The last one is the list's own.
                    "continuationItemRenderer" -> token(x)?.let { token = it }
                    else -> walk(x)
                }
                else -> {}
            }
        }
        walk(v)
        return VideoList(out.distinctBy { it.id }, token)
    }

    fun page(v: JsonElement?, asked: Video): VideoPage {
        val watch = v["contents"]["twoColumnWatchNextResults"]
        val parts = watch["results"]["results"]["contents"].items
        val first = parts.firstNotNullOfOrNull { it["videoPrimaryInfoRenderer"] }
        val second = parts.firstNotNullOfOrNull { it["videoSecondaryInfoRenderer"] }
        val owner = second["owner"]["videoOwnerRenderer"]
        val video = asked.copy(
            title = text(first["title"]).ifEmpty { asked.title },
            channel = text(owner["title"]).ifEmpty { asked.channel },
            avatar = image(owner["thumbnail"]["thumbnails"]) ?: asked.avatar,
            views = text(first["viewCount"]["videoViewCountRenderer"]["shortViewCount"]).ifEmpty { text(first["viewCount"]["videoViewCountRenderer"]["viewCount"]) }.ifEmpty { asked.views },
            published = text(first["relativeDateText"]).ifEmpty { asked.published },
            channelId = channel(owner["navigationEndpoint"]).ifEmpty { channel(owner["title"]["runs"].items.firstOrNull()["navigationEndpoint"]) }.ifEmpty { asked.channelId },
        )
        val related = list(watch["secondaryResults"])
        return VideoPage(
            video, text(owner["subscriberCountText"]), second["attributedDescription"]["content"].str ?: text(second["description"]),
            related.copy(videos = related.videos.filter { it.id != asked.id }),
        )
    }

    private fun video(r: JsonElement?): Video? {
        val id = id(r["videoId"].str) ?: return null
        val title = text(r["title"]).ifEmpty { return null }
        return Video(
            id, title,
            channel = text(r["ownerText"]).ifEmpty { text(r["longBylineText"]) }.ifEmpty { text(r["shortBylineText"]) },
            avatar = image(r["channelThumbnailSupportedRenderers"]["channelThumbnailWithLinkRenderer"]["thumbnail"]["thumbnails"]) ?: image(r["channelThumbnail"]["thumbnails"]),
            length = text(r["lengthText"]),
            views = text(r["shortViewCountText"]).ifEmpty { text(r["viewCountText"]) },
            published = text(r["publishedTimeText"]),
            channelId = listOf("ownerText", "longBylineText", "shortBylineText").firstNotNullOfOrNull { k -> channel(r[k]["runs"].items.firstOrNull()["navigationEndpoint"]).ifEmpty { null } }.orEmpty(),
        )
    }

    private fun lockup(l: JsonElement?): Video? {
        if (l["contentType"].str != "LOCKUP_CONTENT_TYPE_VIDEO") return null
        val id = id(l["contentId"].str) ?: return null
        val m = l["metadata"]["lockupMetadataViewModel"]
        val title = m["title"]["content"].str ?: return null
        val rows = m["metadata"]["contentMetadataViewModel"]["metadataRows"].items
            .map { r -> r["metadataParts"].items.mapNotNull { it["text"]["content"].str } }.filter { it.isNotEmpty() }
        val overlays = l["contentImage"]["thumbnailViewModel"]["overlays"].items
        val badges = overlays.flatMap { o ->
            o["thumbnailOverlayBadgeViewModel"]["thumbnailBadges"].items + o["thumbnailBottomOverlayViewModel"]["badges"].items
        }.mapNotNull { it["thumbnailBadgeViewModel"]["text"].str }
        // On a channel's own page nothing says whose it is, and the views come first.
        val own = rows.size == 1 && rows[0].size > 1
        val second = if (own) rows[0] else rows.getOrNull(1).orEmpty()
        return Video(
            id, title,
            channel = if (own) "" else rows.firstOrNull()?.firstOrNull().orEmpty(),
            avatar = image(m["image"]["decoratedAvatarViewModel"]["avatar"]["avatarViewModel"]["image"]["sources"]),
            length = badges.firstOrNull { b -> b.any(Char::isDigit) && ':' in b }.orEmpty(),
            views = second.getOrNull(0).orEmpty(),
            published = second.getOrNull(1).orEmpty(),
            channelId = channel(m["image"]["decoratedAvatarViewModel"]["rendererContext"]["commandContext"]["onTap"]["innertubeCommand"]),
        )
    }

    private fun token(c: JsonElement?): String? {
        val e = c["continuationEndpoint"]
        return e["continuationCommand"]["token"].str
            ?: e["commandExecutorCommand"]["commands"].items.firstNotNullOfOrNull { it["continuationCommand"]["token"].str }
    }

    /** The channel a link leads to; empty for anything else. */
    private fun channel(e: JsonElement?): String = e["browseEndpoint"]["browseId"].str?.takeIf { it.startsWith("UC") }.orEmpty()

    private fun id(s: String?): String? = s?.takeIf { it.length == 11 }

    private fun text(t: JsonElement?): String = t["simpleText"].str ?: t["runs"].items.joinToString("") { it["text"].str.orEmpty() }

    private fun image(thumbs: JsonElement?): String? = thumbs.items.lastOrNull()["url"].str?.let { if (it.startsWith("//")) "https:$it" else it }
}
