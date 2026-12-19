package eu.kanade.tachiyomi.extension.en.ehentai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class EhentaiRetryPolicyTest {

    @Test
    fun retryAfterSecondsConvertToMillis() {
        assertEquals(5_000L, EhentaiRetryPolicy.retryAfterMillis("5"))
        assertEquals(20_000L, EhentaiRetryPolicy.retryAfterMillis("20"))
    }

    @Test
    fun retryAfterZeroOrHttpDateIsUnusable() {
        assertNull(EhentaiRetryPolicy.retryAfterMillis("0"))
        assertNull(EhentaiRetryPolicy.retryAfterMillis("-3"))
        assertNull(EhentaiRetryPolicy.retryAfterMillis("Wed, 21 Oct 2026 07:28:00 GMT"))
        assertNull(EhentaiRetryPolicy.retryAfterMillis(null))
    }

    @Test
    fun oversizedRetryAfterDoesNotOverflow() {
        assertEquals(Long.MAX_VALUE, EhentaiRetryPolicy.retryAfterMillis("99999999999"))
    }

    @Test
    fun rateLimitIsRetriedAtMostOnceWithinInlineWait() {
        assertTrue(EhentaiRetryPolicy.shouldRetryRateLimit(0, 5_000L))
        assertFalse(EhentaiRetryPolicy.shouldRetryRateLimit(1, 5_000L))
        assertFalse(EhentaiRetryPolicy.shouldRetryRateLimit(0, null))
        assertFalse(EhentaiRetryPolicy.shouldRetryRateLimit(0, Long.MAX_VALUE))
    }

    @Test
    fun backoffIsBounded() {
        assertEquals(500L, EhentaiRetryPolicy.retryDelayMs(1))
        assertEquals(1_000L, EhentaiRetryPolicy.retryDelayMs(2))
        assertEquals(2_000L, EhentaiRetryPolicy.retryDelayMs(3))
        assertEquals(15_000L, EhentaiRetryPolicy.retryDelayMs(9))
    }

    @Test
    fun permanentBlockBodyIsNotRetried() {
        assertFalse(EhentaiRetryPolicy.isRetryableImageResponse(403, "Your IP address has been banned."))
        assertFalse(EhentaiRetryPolicy.isRetryableImageResponse(403, "Excessive request rate"))
        assertTrue(EhentaiRetryPolicy.isRetryableImageResponse(403))
        assertTrue(EhentaiRetryPolicy.isRetryableImageResponse(404))
        assertTrue(EhentaiRetryPolicy.isRetryableImageResponse(429))
        assertTrue(EhentaiRetryPolicy.isRetryableImageResponse(503))
        assertFalse(EhentaiRetryPolicy.isRetryableImageResponse(400))
    }

    @Test
    fun pageStatusRetryabilityMatchesPolicy() {
        assertTrue(EhentaiRetryPolicy.isRetryablePageFailure(EhentaiHttpException(429, null, "rate limited")))
        assertTrue(EhentaiRetryPolicy.isRetryablePageFailure(EhentaiHttpException(500, null, "server error")))
        assertFalse(EhentaiRetryPolicy.isRetryablePageFailure(EhentaiHttpException(403, null, "forbidden")))
    }
}
