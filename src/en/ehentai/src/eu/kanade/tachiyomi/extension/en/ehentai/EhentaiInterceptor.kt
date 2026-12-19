package eu.kanade.tachiyomi.extension.en.ehentai

import okhttp3.Headers
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.jsoup.Jsoup
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Adds the configured browser User-Agent to every request.
 *
 * Referer headers are set at request-construction time (page requests use
 * `baseUrl/`, image requests use the viewer page URL) because the two kinds
 * of requests are built by different code paths.
 */
class EhentaiInterceptor(
    private val prefs: EhentaiPreferences,
    private val fallbackClient: OkHttpClient? = null,
    private val onImageUrlRefreshed: ((viewerUrl: String, imageUrl: String) -> Unit)? = null,
) : Interceptor {

    companion object {
        /** Internal request context used to refresh a failed H@H image URL. */
        const val VIEWER_URL_HEADER = "X-Ehentai-Viewer-Url"
        private val RELOAD_KEY_REGEX = Regex("""return\s+nl\(['\"]([^'\"]+)['\"]\)""")
        private const val CANCEL_POLL_MS = 100L
    }

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        var requestWithHeaders = request.newBuilder()
            .header("User-Agent", prefs.userAgent)
            .build()
        val viewerUrl = request.header(VIEWER_URL_HEADER) ?: request.header("Referer")
        var retryNumber = 0

        while (true) {
            try {
                val response = chain.proceed(requestWithHeaders)
                val retryableImage = isRetryableImageRequest(requestWithHeaders.url) ||
                    isRetryableImageRequest(response.request.url)
                if (!retryableImage) return response

                val responseBody = if (response.code == 403) {
                    response.peekBody(64 * 1024L).string()
                } else {
                    ""
                }
                if (!EhentaiRetryPolicy.isRetryableImageResponse(response.code, responseBody)) {
                    return response
                }
                if (retryNumber >= EhentaiRetryPolicy.MAX_IMAGE_RETRIES) return response

                val retryAfterHeader = response.header("Retry-After")
                val retryAfterMs = EhentaiRetryPolicy.retryAfterMillis(retryAfterHeader)
                if (retryAfterHeader != null &&
                    (retryAfterMs == null || retryAfterMs > EhentaiRetryPolicy.MAX_RETRY_AFTER_WAIT_MS)
                ) {
                    return response
                }
                if (response.code == 429 &&
                    !EhentaiRetryPolicy.shouldRetryRateLimit(retryNumber, retryAfterMs)
                ) {
                    return response
                }

                response.close()
                retryNumber++
                waitBeforeRetry(chain, retryNumber, retryAfterMs)
                refreshImageUrl(chain, viewerUrl, preferOriginal = requestWithHeaders.url.isOriginalImage())?.let { refreshedUrl ->
                    viewerUrl?.let { onImageUrlRefreshed?.invoke(it, refreshedUrl) }
                    requestWithHeaders = requestWithHeaders.newBuilder()
                        .url(refreshedUrl)
                        .removeHeader(VIEWER_URL_HEADER)
                        .build()
                }
            } catch (e: IOException) {
                if (!isRetryableImageRequest(requestWithHeaders.url) ||
                    !EhentaiRetryPolicy.isRetryableNetworkFailure(e)
                ) {
                    throw e
                }
                if (retryNumber >= EhentaiRetryPolicy.MAX_IMAGE_RETRIES) throw e
                retryNumber++
                waitBeforeRetry(chain, retryNumber, retryAfterMs = null)
                refreshImageUrl(chain, viewerUrl, preferOriginal = requestWithHeaders.url.isOriginalImage())?.let { refreshedUrl ->
                    viewerUrl?.let { onImageUrlRefreshed?.invoke(it, refreshedUrl) }
                    requestWithHeaders = requestWithHeaders.newBuilder()
                        .url(refreshedUrl)
                        .removeHeader(VIEWER_URL_HEADER)
                        .build()
                }
            }
        }
    }

    /**
     * OkHttp cancellation does not interrupt a sleeping retry thread, so poll
     * the call state while waiting and leave promptly when the reader closes.
     */
    private fun waitBeforeRetry(chain: Interceptor.Chain, retryNumber: Int, retryAfterMs: Long?) {
        val waitMs = retryAfterMs ?: EhentaiRetryPolicy.retryDelayMs(retryNumber)
        val deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(waitMs)
        while (true) {
            if (chain.call().isCanceled()) throw IOException("Canceled")
            val remainingMs = TimeUnit.NANOSECONDS.toMillis(deadline - System.nanoTime())
            if (remainingMs <= 0L) return
            try {
                Thread.sleep(remainingMs.coerceAtMost(CANCEL_POLL_MS))
            } catch (error: InterruptedException) {
                Thread.currentThread().interrupt()
                throw IOException("Retry interrupted", error)
            }
        }
    }

    private fun isImageHost(host: String): Boolean = host == "hath.network" || host.endsWith(".hath.network") ||
        host == "ehgt.org" || host.endsWith(".ehgt.org")

    /**
     * Original files are served from the gallery host as `/fullimg/...`, not
     * from a H@H node, but they expire for the same reason and use the same
     * viewer-page recovery.
     */
    private fun isRetryableImageRequest(url: HttpUrl): Boolean = isImageHost(url.host) ||
        (prefs.isSiteHost(url.host) && url.isOriginalImage())

    private fun HttpUrl.isOriginalImage(): Boolean = encodedPath.contains("/fullimg/")

    /**
     * Hath URLs expire and can also point at a temporarily unavailable node.
     * E-Hentai exposes the JavaScript `nl(key)` reload endpoint for exactly this
     * case; fetch it without the extension interceptor, then retry the image.
     *
     * When the request was for an original file, only a refreshed original URL
     * is accepted. Returning the standard image here would silently change the
     * user's selected quality.
     */
    private fun refreshImageUrl(
        chain: Interceptor.Chain,
        viewerUrl: String?,
        preferOriginal: Boolean,
    ): String? {
        val client = fallbackClient ?: return null
        if (viewerUrl.isNullOrBlank() || chain.call().isCanceled()) return null
        return try {
            val viewerHttpUrl = viewerUrl.toHttpUrl()
            val headers = Headers.Builder()
                .add("User-Agent", prefs.userAgent)
                .add("Referer", "${viewerHttpUrl.scheme}://${viewerHttpUrl.host}/")
                .build()
            val viewerHtml = client.newCall(Request.Builder().url(viewerUrl).headers(headers).build()).execute().use { response ->
                if (!response.isSuccessful) return null
                response.body.string()
            }
            val viewerDocument = Jsoup.parse(viewerHtml, viewerUrl)
            val originalUrl = viewerDocument.select(Constants.VIEWER_ORIGINAL_LINK)
                .firstOrNull { it.attr("href").contains("/fullimg/") }
                ?.absUrl("href")
                ?.takeIf(String::isNotBlank)
            if (preferOriginal) return originalUrl

            val reloadKey = RELOAD_KEY_REGEX.find(viewerHtml)?.groupValues?.get(1) ?: return null
            val reloadUrl = viewerHttpUrl.newBuilder()
                .addQueryParameter("nl", reloadKey)
                .build()
                .toString()
            val reloadHtml = client.newCall(Request.Builder().url(reloadUrl).headers(headers).build()).execute().use { response ->
                if (!response.isSuccessful) return null
                response.body.string()
            }
            Jsoup.parse(reloadHtml, reloadUrl).selectFirst("img#img[src]")?.absUrl("src")
        } catch (_: Exception) {
            null
        }
    }
}
