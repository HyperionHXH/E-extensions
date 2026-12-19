package eu.kanade.tachiyomi.extension.en.ehentai

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.jsoup.Jsoup
import org.jsoup.nodes.Document

internal class GalleryPages(private val fetch: suspend (HttpUrl) -> Document) {
    private val lock = Mutex()
    private val batches = LinkedHashMap<HttpUrl, Map<Int, HttpUrl>>(16, 0.75f, true)

    suspend fun list(gallery: HttpUrl, eager: Boolean): List<HttpUrl> {
        val root = gallery.newBuilder().removeAllQueryParameters("p").fragment(null).build()
        val first = fetch(batchUrl(root, 0))
        val links = parseViewerLinks(first).distinct()
        val total = parsePageCount(first)
        val byPage = indexed(root, first)
        // Only infer pagination from a complete, contiguous first batch.
        if (!eager && total in links.size..MAX_PAGES && links.isNotEmpty() &&
            links.size == byPage.size && (1..links.size).all(byPage::containsKey)
        ) {
            lock.withLock { remember(batchUrl(root, 0), byPage) }
            return List(total) { index -> root.newBuilder().fragment("page=${index + 1},${links.size}").build() }
        }

        val count = if (total > 0 && links.isNotEmpty()) {
            (total.toLong() + links.size - 1) / links.size
        } else {
            parseThumbnailPageCount(first).toLong()
        }
        val result = links.toCollection(LinkedHashSet())
        for (batch in 1 until minOf(count, Constants.MAX_THUMB_PAGES.toLong()).toInt()) {
            val more = parseViewerLinks(fetch(batchUrl(root, batch)))
            check(result.addAll(more)) { "Gallery pagination returned no new pages" }
        }
        return result.mapNotNull { it.toHttpUrlOrNull() }
    }

    suspend fun viewer(url: HttpUrl): HttpUrl {
        val fragment = url.fragment ?: return url
        if (!fragment.startsWith("page=")) return url
        val root = url.newBuilder().fragment(null).build()
        val fields = fragment.removePrefix("page=").split(',', limit = 2)
        val number = fields.first().toIntOrNull()?.takeIf { it in 1..MAX_PAGES }
        val size = fields.getOrNull(1)?.toIntOrNull()?.takeIf { it in 1..MAX_PAGES }
        require(number != null && size != null) { "Invalid gallery page reference" }
        val batch = batchUrl(root, (number - 1) / size)
        return lock.withLock {
            val indexed = batches[batch] ?: indexed(root, fetch(batch)).also { remember(batch, it) }
            indexed[number] ?: error("Gallery did not return page $number")
        }
    }

    private fun remember(url: HttpUrl, pages: Map<Int, HttpUrl>) {
        batches[url] = pages
        if (batches.size > 16) batches.remove(batches.keys.first())
    }

    private fun indexed(gallery: HttpUrl, document: Document): Map<Int, HttpUrl> {
        val id = gallery.pathSegments.getOrNull(1)?.toLongOrNull()
        return buildMap {
            for (link in parseViewerLinks(document)) {
                val parsed = link.toHttpUrlOrNull() ?: continue
                val page = ViewerPage.parse(parsed) ?: continue
                if (parsed.host == gallery.host && page.gid == id) put(page.number, parsed)
            }
        }
    }

    private fun batchUrl(gallery: HttpUrl, index: Int): HttpUrl = gallery.newBuilder().apply {
        if (index == 0) setQueryParameter("nw", "always") else setQueryParameter("p", index.toString())
    }.build()

    private companion object {
        const val MAX_PAGES = Constants.MAX_THUMB_PAGES * Constants.THUMBNAILS_PER_PAGE
    }
}

internal class ViewerPage(val gid: Long, val number: Int, val imageKey: String) {
    companion object {
        fun parse(url: HttpUrl): ViewerPage? {
            val path = url.pathSegments
            if (path.size != 3 || path[0] != "s" || path[1].isBlank()) return null
            val gid = path[2].substringBefore('-').toLongOrNull() ?: return null
            val number = path[2].substringAfter('-', "").toIntOrNull()?.takeIf { it > 0 } ?: return null
            return ViewerPage(gid, number, path[1])
        }
    }
}

@Serializable
internal class ShowPageRequest(
    private val gid: Long,
    private val page: Int,
    private val imgkey: String,
    private val showkey: String,
    private val method: String,
)

@Serializable
internal class ShowPageResponse(@SerialName("i3") private val image: String? = null, val error: String? = null) {
    fun imageUrl(viewer: HttpUrl): String? {
        val fragment = image ?: return null
        return Jsoup.parseBodyFragment(fragment, viewer.toString()).selectFirst("img[src]")
            ?.absUrl("src")?.toHttpUrlOrNull()?.toString()
    }
}
