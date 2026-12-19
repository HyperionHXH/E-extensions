package eu.kanade.tachiyomi.extension.en.ehentai

import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class GalleryPagesTest {
    private val gallery = "https://e-hentai.org/g/123/gallery/".toHttpUrl()

    @Test
    fun openingLongGalleryFetchesOnlyOneBatchAndJumpFetchesOnlyItsBatch() = runBlocking {
        val requests = mutableListOf<Int>()
        val pages = GalleryPages { url ->
            val batch = url.queryParameter("p")?.toInt() ?: 0
            requests += batch
            val first = batch * 20 + 1
            Jsoup.parse(
                "<p class=gpc>Showing $first - ${first + 19} of 100 images</p>" +
                    (first until first + 20).joinToString("", prefix = "<div id=gdt>", postfix = "</div>") {
                        "<a href='/s/key$it/123-$it'>Page $it</a>"
                    },
                url.toString(),
            )
        }
        val list = pages.list(gallery, eager = false)
        assertEquals(100, list.size)
        assertEquals(listOf(0), requests)
        assertEquals("/s/key1/123-1", pages.viewer(list.first()).encodedPath)
        assertEquals("/s/key99/123-99", pages.viewer(list[98]).encodedPath)
        assertEquals("/s/key100/123-100", pages.viewer(list.last()).encodedPath)
        assertEquals(listOf(0, 4), requests)
    }

    @Test
    fun unknownLengthDoesNotInventPages() = runBlocking {
        val pages = GalleryPages { url ->
            val batch = url.queryParameter("p")?.toInt() ?: 0
            Jsoup.parse(
                "<table class=ptt><tr><td><a href='?p=1'>2</a></td></tr></table>" +
                    "<div id=gdt><a href='/s/key/123-${batch + 1}'>Page</a></div>",
                url.toString(),
            )
        }
        val list = pages.list(gallery, eager = false)
        assertEquals(listOf("/s/key/123-1", "/s/key/123-2"), list.map { it.encodedPath })
    }

    @Test
    fun showPageFragmentYieldsTheImageNotTheNavigationLink() {
        val viewer = "https://e-hentai.org/s/key/123-2".toHttpUrl()
        assertEquals(
            "https://hath.network/image.jpg?x=1&y=2",
            ShowPageResponse("<a href='/s/next/123-3'><img src='https://hath.network/image.jpg?x=1&amp;y=2'></a>").imageUrl(viewer),
        )
        assertNull(ShowPageResponse("<a href='/s/next/123-3'>Next</a>").imageUrl(viewer))
    }
}
