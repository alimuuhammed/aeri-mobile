package io.github.grapedjuice.ytmrs.innertube

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VideoParseTest {
    private fun json(s: String) = InnerTube.json.parseToJsonElement(s)

    @Test
    fun aSearchHasItsVideosAndWhatComesNext() {
        val l = VideoParse.list(json("""{"contents":{"x":[
            {"adSlotRenderer":{"videoRenderer":{"videoId":"adadadadada","title":{"simpleText":"Ad"}}}},
            {"videoRenderer":{"videoId":"aaaaaaaaaaa","title":{"runs":[{"text":"One "},{"text":"two"}]},"ownerText":{"runs":[{"text":"Chan"}]},
              "lengthText":{"simpleText":"4:13"},"shortViewCountText":{"simpleText":"1M views"},"publishedTimeText":{"simpleText":"2 years ago"},
              "channelThumbnailSupportedRenderers":{"channelThumbnailWithLinkRenderer":{"thumbnail":{"thumbnails":[{"url":"//yt3.ggpht.com/a"}]}}}}},
            {"videoRenderer":{"videoId":"aaaaaaaaaaa","title":{"simpleText":"Again"}}},
            {"continuationItemRenderer":{"continuationEndpoint":{"continuationCommand":{"token":"T"}}}}]}}"""))
        assertEquals(listOf(Video("aaaaaaaaaaa", "One two", "Chan", "https://yt3.ggpht.com/a", "4:13", "1M views", "2 years ago")), l.videos)
        assertEquals("T", l.next)
    }

    @Test
    fun aWatchPageHasDetailsAndRelatedOnes() {
        val p = VideoParse.page(json("""{"contents":{"twoColumnWatchNextResults":{
            "results":{"results":{"contents":[
              {"videoPrimaryInfoRenderer":{"title":{"runs":[{"text":"Full title"}]},"viewCount":{"videoViewCountRenderer":{"viewCount":{"simpleText":"5 views"}}},"relativeDateText":{"simpleText":"1 day ago"}}},
              {"videoSecondaryInfoRenderer":{"owner":{"videoOwnerRenderer":{"title":{"runs":[{"text":"Owner"}]},"subscriberCountText":{"simpleText":"9K"}}},"attributedDescription":{"content":"About"}}},
              {"itemSectionRenderer":{"contents":[{"continuationItemRenderer":{"continuationEndpoint":{"continuationCommand":{"token":"COMMENTS"}}}}]}}]}},
            "secondaryResults":{"secondaryResults":{"results":[
              {"lockupViewModel":{"contentId":"bbbbbbbbbbb","contentType":"LOCKUP_CONTENT_TYPE_VIDEO",
                "contentImage":{"thumbnailViewModel":{"overlays":[{"thumbnailOverlayBadgeViewModel":{"thumbnailBadges":[{"thumbnailBadgeViewModel":{"text":"3:33"}}]}}]}},
                "metadata":{"lockupMetadataViewModel":{"title":{"content":"Next"},"metadata":{"contentMetadataViewModel":{"metadataRows":[
                  {"metadataParts":[{"text":{"content":"C"}}]},{"metadataParts":[{"text":{"content":"7 views"}},{"text":{"content":"3 days ago"}}]}]}}}}}},
              {"lockupViewModel":{"contentId":"PL1","contentType":"LOCKUP_CONTENT_TYPE_PLAYLIST"}},
              {"compactVideoRenderer":{"videoId":"aaaaaaaaaaa","title":{"simpleText":"Itself"}}},
              {"continuationItemRenderer":{"continuationEndpoint":{"commandExecutorCommand":{"commands":[{"continuationCommand":{"token":"MORE"}}]}}}}]}}}}}"""),
            Video("aaaaaaaaaaa", "Short"))
        assertEquals("Full title", p.video.title)
        assertEquals(listOf("Owner", "5 views", "1 day ago", "9K", "About"), listOf(p.video.channel, p.video.views, p.video.published, p.subscribers, p.description))
        assertEquals(listOf(Video("bbbbbbbbbbb", "Next", "C", null, "3:33", "7 views", "3 days ago")), p.related.videos)
        assertEquals("MORE", p.related.next)
    }

    @Test
    fun aChannelsOwnPageHasNoNamesInIt() {
        val v = VideoParse.list(json("""{"richItemRenderer":{"content":{"lockupViewModel":{"contentId":"ccccccccccc","contentType":"LOCKUP_CONTENT_TYPE_VIDEO",
            "metadata":{"lockupMetadataViewModel":{"title":{"content":"Mine"},"metadata":{"contentMetadataViewModel":{"metadataRows":[
              {"metadataParts":[{"text":{"content":"7 views"}},{"text":{"content":"3 days ago"}}]}]}}}}}}}}""")).videos.single()
        assertEquals(Video("ccccccccccc", "Mine", "", null, "", "7 views", "3 days ago"), v)
    }

    @Test
    fun aVideoKnowsItsChannel() {
        val v = VideoParse.list(json("""{"videoRenderer":{"videoId":"aaaaaaaaaaa","title":{"simpleText":"T"},
            "ownerText":{"runs":[{"text":"Chan","navigationEndpoint":{"browseEndpoint":{"browseId":"UC123"}}}]}}}""")).videos.single()
        assertEquals("UC123", v.channelId)
    }

    @Test
    fun anAnswerWithNothingInItIsEmpty() {
        assertEquals(VideoList(emptyList()), VideoParse.list(json("{}")))
        val p = VideoParse.page(json("{}"), Video("aaaaaaaaaaa", "Kept"))
        assertEquals("Kept", p.video.title)
        assertNull(p.related.next)
    }
}
