package eu.kanade.tachiyomi.extension.en.ehentai

import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EhentaiParsersTest {

    private val viewerHtml = """
        <html><head><title>Gallery</title></head><body>
        <div id="i3"><a href="#" onclick="return nl('reload-key')">Reload</a></div>
        <img id="img" src="https://hath.network/standard/0001.jpg">
        <div id="i6"><a href="https://e-hentai.org/fullimg/123/456/abcd-0001.jpg">Download original</a></div>
        </body></html>
    """.trimIndent()

    @Test
    fun standardImageUsesViewerImageSource() {
        val document = Jsoup.parse(viewerHtml, "https://e-hentai.org/s/token/123-1")

        assertEquals(
            "https://hath.network/standard/0001.jpg",
            parseImageUrl(document, wantOriginal = false),
        )
    }

    @Test
    fun originalImageUsesFullimgLink() {
        val document = Jsoup.parse(viewerHtml, "https://e-hentai.org/s/token/123-1")

        assertEquals(
            "https://e-hentai.org/fullimg/123/456/abcd-0001.jpg",
            parseImageUrl(document, wantOriginal = true),
        )
    }

    @Test
    fun originalRequestWithoutFullimgFallsBackToStandardOnInitialParse() {
        val html = viewerHtml.replace(
            """<div id="i6"><a href="https://e-hentai.org/fullimg/123/456/abcd-0001.jpg">Download original</a></div>""",
            "",
        )
        val document = Jsoup.parse(html, "https://e-hentai.org/s/token/123-1")

        assertEquals(
            "https://hath.network/standard/0001.jpg",
            parseImageUrl(document, wantOriginal = true),
        )
    }

    @Test
    fun nextUrlUsesJavascriptCursor() {
        val html = """<html><script>var nexturl = "https://e-hentai.org/?page=1&amp;f_search=tag";</script></html>"""

        assertEquals(
            "https://e-hentai.org/?page=1&f_search=tag",
            parseNextUrl(html, currentUrl = null),
        )
    }

    @Test
    fun toplistUsesNumberedNextLink() {
        val html = """
            <html><body><table class="ptt"><tr>
            <td><a href="https://e-hentai.org/toplist.php?tl=15&amp;p=2">3</a></td>
            </tr></table></body></html>
        """.trimIndent()

        assertEquals(
            "https://e-hentai.org/toplist.php?tl=15&p=2",
            parseNextUrl(html, currentUrl = "https://e-hentai.org/toplist.php?tl=15"),
        )
    }

    @Test
    fun pageCountPrefersLengthMetadata() {
        val html = """
            <html><body><div id="gdd"><table>
            <tr><td class="gdt1">Length:</td><td class="gdt2">45 pages</td></tr>
            </table></div></body></html>
        """.trimIndent()

        assertEquals(45, parsePageCount(Jsoup.parse(html)))
    }

    @Test
    fun pageCountFallsBackToShowingFooter() {
        val html = """<html><body><p class="gpc">Showing 1 - 20 of 45 images</p></body></html>"""

        assertEquals(45, parsePageCount(Jsoup.parse(html)))
    }

    @Test
    fun viewerLinksIgnoreNonViewerAnchors() {
        val html = """
            <html><body><div id="gdt">
            <a href="https://e-hentai.org/s/token1/123-1">1</a>
            <a href="https://e-hentai.org/s/token2/123-2">2</a>
            <a href="https://e-hentai.org/g/123/abc/">gallery</a>
            </div></body></html>
        """.trimIndent()

        assertEquals(
            listOf(
                "https://e-hentai.org/s/token1/123-1",
                "https://e-hentai.org/s/token2/123-2",
            ),
            parseViewerLinks(Jsoup.parse(html, "https://e-hentai.org/g/123/abc/")),
        )
    }

    @Test
    fun unknownPageCountIsNegative() {
        assertEquals(-1, parsePageCount(Jsoup.parse("<html></html>")))
    }

    @Test
    fun absentNextUrlIsNull() {
        assertNull(parseNextUrl("<html><body></body></html>", currentUrl = "https://e-hentai.org/"))
    }
}
