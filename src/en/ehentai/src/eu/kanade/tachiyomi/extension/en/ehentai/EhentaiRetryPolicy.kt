package eu.kanade.tachiyomi.extension.en.ehentai

import java.io.IOException
import java.net.ConnectException
import java.net.UnknownHostException

/** Retry rules shared by page requests and H@H image requests. */
internal object EhentaiRetryPolicy {
    /** Additional attempts after the first try. H@H nodes fail in bursts, so allow a few. */
    const val MAX_IMAGE_RETRIES = 3

    /** Additional attempts after the first try for list/gallery/viewer pages. */
    const val MAX_PAGE_RETRIES = 3

    private const val MAX_RETRY_DELAY_MS = 15_000L

    /**
     * A 429 is retried at most once, and only when the server told us how long
     * to wait. Longer waits (or a second 429) are surfaced instead of hammered.
     */
    const val MAX_RETRY_AFTER_WAIT_MS = 20_000L

    private val permanentBlockMarkers = listOf(
        "temporarily banned",
        "permanently banned",
        "your ip address has been banned",
        "your ip has been banned",
        "ip address has been banned",
        "excessive request rate",
        "access denied",
    )

    fun isRetryableImageResponse(code: Int, body: String = ""): Boolean = when {
        code == 403 -> !isExplicitlyBlocked(body)
        code == 404 || code == 429 || code >= 500 -> true
        else -> false
    }

    fun isExplicitlyBlocked(body: String): Boolean {
        val normalized = body.lowercase()
        return permanentBlockMarkers.any(normalized::contains)
    }

    fun isRetryableNetworkFailure(error: Throwable): Boolean {
        if (error.message.equals("Canceled", ignoreCase = true)) return false

        val causes = generateSequence(error) { it.cause }.toList()
        if (causes.any { it is UnknownHostException }) return false
        if (causes.any { it is ConnectException && it.message.isConnectionRefused() }) return false
        return error is IOException
    }

    fun isRetryablePageFailure(error: Throwable): Boolean = when (error) {
        is EhentaiHttpException -> error.statusCode == 429 || error.statusCode >= 500
        else -> isRetryableNetworkFailure(error) ||
            Regex("HTTP(?: error)? (?:429|5\\d{2})").containsMatchIn(error.message.orEmpty())
    }

    /**
     * `Retry-After` in delta-seconds form. The HTTP-date form is ignored rather
     * than guessed, because retrying too early is what the header exists to
     * avoid. Values beyond [MAX_RETRY_AFTER_WAIT_MS] collapse to that bound's
     * sentinel instead of multiplying into a negative or overflowed value.
     */
    fun retryAfterMillis(value: String?): Long? {
        val seconds = value?.trim()?.toLongOrNull()?.takeIf { it > 0 } ?: return null
        if (seconds > MAX_RETRY_AFTER_WAIT_MS / 1000L) return Long.MAX_VALUE
        return seconds * 1000L
    }

    fun shouldRetryRateLimit(retryNumber: Int, retryAfterMs: Long?): Boolean = retryNumber == 0 && retryAfterMs != null && retryAfterMs <= MAX_RETRY_AFTER_WAIT_MS

    fun retryDelayMs(retryNumber: Int): Long {
        val exponent = (retryNumber - 1).coerceAtLeast(0).coerceAtMost(5)
        return (500L shl exponent).coerceAtMost(MAX_RETRY_DELAY_MS)
    }

    private fun String?.isConnectionRefused(): Boolean = this?.contains("connection refused", ignoreCase = true) == true ||
        this?.contains("actively refused", ignoreCase = true) == true
}

/** A page request that produced a non-success status, with its retry hint. */
internal class EhentaiHttpException(
    val statusCode: Int,
    val retryAfterHeader: String?,
    message: String,
) : IOException(message)

/**
 * The site answered with its login form. Callers may fall back to the other
 * mirror for account pages; transport failures and rate limits must not be
 * treated as a login redirect.
 */
internal class EhentaiLoginRequiredException(message: String) : Exception(message)
