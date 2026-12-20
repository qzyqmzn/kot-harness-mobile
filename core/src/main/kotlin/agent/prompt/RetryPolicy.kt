package agent.prompt

import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException
import java.io.IOException

/**
 * OpenCode's `model-retry.ts`, simplified for a phone: transient provider and
 * network failures are retried with exponential backoff (2s, 4s, 8s, 10s);
 * permanent failures (4xx auth/validation, content filter, cancellation) are
 * surfaced immediately. In-flight retries show up in the chat status line.
 */
object RetryPolicy {
    val DELAYS_MS: LongArray = longArrayOf(2_000, 4_000, 8_000, 10_000)

    private val RETRYABLE_MESSAGE = listOf(
        "timeout", "timed out", "connection", "connect", "reset", "broken pipe", "eof",
        "unreachable", "no route", "network", "unknownhost", "unable to resolve",
        "temporarily", "try again", "overloaded", "rate limit", "too many requests",
        "service unavailable", "bad gateway", "gateway", "502", "503", "504", "429", "408",
        "stream", "socket", "handshake", "ssl", "econn", "etimedout",
    )

    private val PERMANENT_MESSAGE = listOf(
        "401", "403", "400", "404", "422", "unauthorized", "forbidden", "invalid api key",
        "invalid_api_key", "model not found", "context length", "context_length",
        "content filter", "content_filter", "safety", "cancel",
    )

    fun isRetryable(error: Throwable): Boolean {
        if (error is CancellationException) return false
        if (error is InterruptedException) return false
        val text = buildString {
            append(error.javaClass.simpleName).append(' ')
            append(error.message.orEmpty()).append(' ')
            var cause = error.cause
            var depth = 0
            while (cause != null && depth < 4) {
                append(cause.javaClass.simpleName).append(' ').append(cause.message.orEmpty()).append(' ')
                cause = cause.cause
                depth++
            }
        }.lowercase()
        if (PERMANENT_MESSAGE.any { it in text }) return false
        if (error is IOException) return true
        return RETRYABLE_MESSAGE.any { it in text }
    }

    /** Runs [block], retrying transient failures with [delaysMs] backoff. */
    suspend fun <T> withRetry(
        delaysMs: LongArray = DELAYS_MS,
        onRetry: (attempt: Int, delayMs: Long, error: Throwable) -> Unit = { _, _, _ -> },
        block: suspend () -> T,
    ): T {
        var attempt = 0
        while (true) {
            try {
                return block()
            } catch (e: Throwable) {
                if (attempt >= delaysMs.size || !isRetryable(e)) throw e
                val wait = delaysMs[attempt]
                onRetry(attempt + 1, wait, e)
                delay(wait)
                attempt++
            }
        }
    }
}
