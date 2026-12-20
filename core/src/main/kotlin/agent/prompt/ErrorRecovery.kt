package agent.prompt

enum class RecoveryKind { CONTEXT_OVERFLOW, MEDIA_LIMIT, NONE }

/**
 * Classifies provider failures that OpenCode recovers from inside the runner
 * (`runner/step.ts`: Contracted/MediaLimit outcomes) instead of surfacing as a
 * plain error: context overflow / payload too large, and media count/size limits.
 */
object ErrorRecovery {
    private val CONTEXT_HINTS = listOf(
        "context length", "context_length", "context window", "maximum context", "max context",
        "too many tokens", "prompt is too long", "input is too long", "reduce the length",
        "token limit", "context overflow", "exceeds the maximum", "exceeds context",
        "payload too large", "request entity too large", "request too large", "http 413", "code 413",
        "413 request", "tokens exceed", "exceeds model",
    )

    private val MEDIA_HINTS = listOf(
        "too many images", "maximum number of images", "max number of images", "image limit",
        "at most", "media limit", "number of images", "too many files", "too many attachments",
        "too many pdf", "pdf pages", "file too large", "image too large", "attachment size",
        "exceeds the limit for images", "images in the request", "total image",
    )

    private fun textOf(error: Throwable): String = buildString {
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

    fun classify(error: Throwable): RecoveryKind {
        val text = textOf(error)
        val mediaContext = "image" in text || "images" in text || "media" in text ||
            "attachment" in text || "pdf" in text || "file" in text
        if (mediaContext && MEDIA_HINTS.any { it in text }) return RecoveryKind.MEDIA_LIMIT
        if (CONTEXT_HINTS.any { it in text }) return RecoveryKind.CONTEXT_OVERFLOW
        // plain "at most N ..." limits from provider media warnings
        if (mediaContext && Regex("at most \\d+").containsMatchIn(text)) return RecoveryKind.MEDIA_LIMIT
        return RecoveryKind.NONE
    }
}
