package eu.kanade.tachiyomi.extension.en.ehentai

import android.content.SharedPreferences
import okhttp3.Headers
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EhentaiInterceptorTest {

    private val prefs = EhentaiPreferences(FakeSharedPreferences())

    private val viewerHtml = """
        <html><body>
        <div id="i3"><a href="#" onclick="return nl('reload-key')">Reload</a></div>
        <img id="img" src="https://abc.hath.network/fresh.jpg">
        <div id="i6"><a href="https://e-hentai.org/fullimg/123/456/abcd-0001.jpg">Download original</a></div>
        </body></html>
    """.trimIndent()

    private fun fixtureResponse(
        chain: Interceptor.Chain,
        code: Int,
        body: String = "",
        headers: Map<String, String> = emptyMap(),
    ): Response = Response.Builder()
        .request(chain.request())
        .protocol(Protocol.HTTP_1_1)
        .code(code)
        .message("fixture")
        .apply { headers.forEach { (name, value) -> header(name, value) } }
        .body(body.toResponseBody("text/html".toMediaType()))
        .build()

    private fun clientWith(
        fallbackHtml: String = viewerHtml,
        terminal: Interceptor,
    ): OkHttpClient {
        val fallback = OkHttpClient.Builder()
            .addInterceptor { chain -> fixtureResponse(chain, 200, fallbackHtml) }
            .build()
        return OkHttpClient.Builder()
            .addInterceptor(EhentaiInterceptor(prefs, fallback))
            .addInterceptor(terminal)
            .build()
    }

    private fun imageRequest(url: String): Request {
        val viewerUrl = "https://e-hentai.org/s/token/123-1"
        return Request.Builder()
        .url(url)
        .headers(Headers.Builder().add("Referer", viewerUrl).build())
        .build()
    }

    @Test
    fun imageRetriesAreBounded() {
        var attempts = 0
        val client = clientWith(terminal = { chain ->
            attempts++
            fixtureResponse(chain, 500)
        })

        client.newCall(imageRequest("https://abc.hath.network/i.jpg")).execute().use { response ->
            assertEquals(500, response.code)
        }
        assertEquals(1 + EhentaiRetryPolicy.MAX_IMAGE_RETRIES, attempts)
    }

    @Test
    fun originalImageRetriesNeverSwitchToStandardUrl() {
        var attempts = 0
        val paths = mutableListOf<String>()
        val withoutOriginalLink = viewerHtml.replace(
            """<div id="i6"><a href="https://e-hentai.org/fullimg/123/456/abcd-0001.jpg">Download original</a></div>""",
            "",
        )
        val client = clientWith(fallbackHtml = withoutOriginalLink, terminal = { chain ->
            attempts++
            paths.add(chain.request().url.encodedPath)
            fixtureResponse(chain, 404)
        })

        client.newCall(imageRequest("https://e-hentai.org/fullimg/123/456/abcd-0001.jpg")).execute().use { response ->
            assertEquals(404, response.code)
        }
        assertEquals(1 + EhentaiRetryPolicy.MAX_IMAGE_RETRIES, attempts)
        assertTrue(paths.all { it.contains("/fullimg/") })
    }

    @Test
    fun unusableLongRetryAfterStopsImmediately() {
        var attempts = 0
        val client = clientWith(terminal = { chain ->
            attempts++
            fixtureResponse(chain, 429, headers = mapOf("Retry-After" to "3600"))
        })

        client.newCall(imageRequest("https://abc.hath.network/i.jpg")).execute().use { response ->
            assertEquals(429, response.code)
        }
        assertEquals(1, attempts)
    }

    @Test
    fun rateLimitWithShortRetryAfterRetriesOnce() {
        var attempts = 0
        val client = clientWith(terminal = { chain ->
            attempts++
            if (attempts == 1) {
                fixtureResponse(chain, 429, headers = mapOf("Retry-After" to "1"))
            } else {
                fixtureResponse(chain, 200, "image fixture")
            }
        })

        client.newCall(imageRequest("https://abc.hath.network/i.jpg")).execute().use { response ->
            assertEquals(200, response.code)
        }
        assertEquals(2, attempts)
    }

    @Test
    fun permanentBlockIsNotRetried() {
        var attempts = 0
        val client = clientWith(terminal = { chain ->
            attempts++
            fixtureResponse(chain, 403, "Your IP address has been banned.")
        })

        client.newCall(imageRequest("https://abc.hath.network/i.jpg")).execute().use { response ->
            assertEquals(403, response.code)
        }
        assertEquals(1, attempts)
    }
}

private class FakeSharedPreferences : SharedPreferences {
    private val values = mutableMapOf<String, Any?>()

    override fun getAll(): MutableMap<String, *> = HashMap(values)

    override fun getString(key: String?, defValue: String?): String? =
        values[key.orEmpty()] as? String ?: defValue

    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
        values[key.orEmpty()] as? MutableSet<String> ?: defValues

    override fun getInt(key: String?, defValue: Int): Int = values[key.orEmpty()] as? Int ?: defValue

    override fun getLong(key: String?, defValue: Long): Long = values[key.orEmpty()] as? Long ?: defValue

    override fun getFloat(key: String?, defValue: Float): Float = values[key.orEmpty()] as? Float ?: defValue

    override fun getBoolean(key: String?, defValue: Boolean): Boolean = values[key.orEmpty()] as? Boolean ?: defValue

    override fun contains(key: String?): Boolean = values.containsKey(key.orEmpty())

    override fun edit(): SharedPreferences.Editor = Editor()

    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

    private inner class Editor : SharedPreferences.Editor {
        private val changes = mutableMapOf<String, Any?>()
        private val removals = mutableSetOf<String>()

        override fun putString(key: String?, value: String?): SharedPreferences.Editor = apply { changes[key.orEmpty()] = value }

        override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor = apply {
            changes[key.orEmpty()] = values
        }

        override fun putInt(key: String?, value: Int): SharedPreferences.Editor = apply { changes[key.orEmpty()] = value }

        override fun putLong(key: String?, value: Long): SharedPreferences.Editor = apply { changes[key.orEmpty()] = value }

        override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = apply { changes[key.orEmpty()] = value }

        override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = apply { changes[key.orEmpty()] = value }

        override fun remove(key: String?): SharedPreferences.Editor = apply { removals.add(key.orEmpty()) }

        override fun clear(): SharedPreferences.Editor = apply { values.clear() }

        override fun commit(): Boolean {
            removals.forEach(values::remove)
            values.putAll(changes)
            return true
        }

        override fun apply() {
            commit()
        }
    }
}
