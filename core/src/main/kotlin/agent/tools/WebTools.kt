package agent.tools

import ai.koog.agents.core.tools.annotations.LLMDescription
import ai.koog.agents.core.tools.annotations.Tool
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

private const val MAX_WEB_BYTES = 400_000

/**
 * Fetch a URL and return readable text (HTML stripped) or raw HTML. Read-only
 * network access, so it needs no approval card (like `read`), but it is capped
 * in size and time.
 */
@Tool("webfetch")
@LLMDescription("Fetch a web page or HTTP resource and return its content as readable text. Use `format=\"markdown\"` (default) or `text` for HTML pages with tags removed, or `format=\"html\"` for the raw body. Great for reading docs, wikis, articles or raw text/JSON APIs. Output is capped at 2000 lines / 50 KB; longer output returns head and tail and saves the full text under .agent-tmp/tool-output/.")
fun webFetch(
    @LLMDescription("The http:// or https:// URL to fetch") url: String,
    @LLMDescription("Output format: markdown (default), text, or html") format: String = "markdown",
    @LLMDescription("Timeout in seconds, 5-60 (default 30)") timeoutSeconds: Int = 30,
): String {
    require(timeoutSeconds in 5..60) { "timeoutSeconds must be 5..60" }
    val uri = try { URI(url.trim()) } catch (e: Exception) { throw IllegalArgumentException("invalid URL: $url") }
    require(uri.scheme == "http" || uri.scheme == "https") { "only http/https URLs are supported" }
    val conn = (uri.toURL().openConnection() as HttpURLConnection).apply {
        connectTimeout = timeoutSeconds * 1000
        readTimeout = timeoutSeconds * 1000
        instanceFollowRedirects = true
        setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 15) KotHarness/1.0")
        setRequestProperty("Accept", "text/html,application/xhtml+xml,text/plain,application/json,*/*;q=0.8")
        setRequestProperty("Accept-Encoding", "identity")
    }
    try {
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val raw = stream?.use { input ->
            val buf = ByteArray(16_384)
            val out = java.io.ByteArrayOutputStream()
            var total = 0
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                val take = minOf(n, MAX_WEB_BYTES - total)
                if (take > 0) out.write(buf, 0, take)
                total += take
                if (total >= MAX_WEB_BYTES) break
            }
            out.toByteArray()
        } ?: ByteArray(0)
        val charset = conn.contentType?.substringAfter("charset=", "")?.substringBefore(';')?.trim()
            ?.takeIf { it.isNotBlank() } ?: "UTF-8"
        val body = try { String(raw, charset(charset)) } catch (_: Exception) { String(raw) }
        if (code !in 200..299) {
            val snippet = stripHtml(body).take(600)
            return "HTTP $code ${conn.responseMessage.orEmpty()}\n$snippet".trim()
        }
        val isHtml = (conn.contentType.orEmpty().contains("html", ignoreCase = true)) ||
            body.trimStart().startsWith("<")
        val text = when {
            format.equals("html", ignoreCase = true) || !isHtml -> body
            else -> stripHtml(body)
        }.trim()
        if (text.isEmpty()) return "(empty response, HTTP $code)"
        return ToolOutput.truncate(text, "webfetch")
    } catch (e: IOException) {
        throw IllegalStateException("fetch failed: ${e.message ?: e.javaClass.simpleName}")
    } finally {
        conn.disconnect()
    }
}

private fun charset(name: String): java.nio.charset.Charset = try {
    java.nio.charset.Charset.forName(name)
} catch (_: Exception) {
    Charsets.UTF_8
}

/**
 * Web search via Bing's public RSS endpoint (no API key needed). Returns
 * numbered results with title, URL and snippet; use [webFetch] to read a
 * result page in detail.
 */
@Tool("websearch")
@LLMDescription("Search the web for current information. Returns up to maxResults results as numbered items with title, URL and snippet. Use webfetch to open a result URL for details.")
fun webSearch(
    @LLMDescription("Search query") query: String,
    @LLMDescription("Maximum number of results to return, 1-10 (default 5)") maxResults: Int = 5,
    @LLMDescription("Timeout in seconds, 5-60 (default 30)") timeoutSeconds: Int = 30,
): String {
    require(query.isNotBlank()) { "query must not be empty" }
    require(timeoutSeconds in 5..60) { "timeoutSeconds must be 5..60" }
    val n = maxResults.coerceIn(1, 10)
    val url = "https://www.bing.com/search?format=rss&q=" + java.net.URLEncoder.encode(query.trim(), "UTF-8")
    val conn = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = timeoutSeconds * 1000
        readTimeout = timeoutSeconds * 1000
        instanceFollowRedirects = true
        setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 15) KotHarness/1.0")
        setRequestProperty("Accept", "application/rss+xml,application/xml,text/xml,*/*;q=0.8")
        setRequestProperty("Accept-Encoding", "identity")
    }
    try {
        val code = conn.responseCode
        val body = (if (code in 200..299) conn.inputStream else conn.errorStream)?.use { input ->
            val buf = ByteArray(8192)
            val out = java.io.ByteArrayOutputStream()
            var total = 0
            while (true) {
                val r = input.read(buf)
                if (r < 0) break
                val take = minOf(r, MAX_WEB_BYTES - total)
                if (take > 0) out.write(buf, 0, take)
                total += take
                if (total >= MAX_WEB_BYTES) break
            }
            String(out.toByteArray(), Charsets.UTF_8)
        }.orEmpty()
        if (code !in 200..299) return "Search failed: HTTP $code"
        val results = mutableListOf<String>()
        val itemRe = Regex("(?is)<item>(.*?)</item>")
        val titleRe = Regex("(?is)<title>(.*?)</title>")
        val linkRe = Regex("(?is)<link>(.*?)</link>")
        val descRe = Regex("(?is)<description>(.*?)</description>")
        fun clean(x: String): String = stripHtml(
            x.replace(Regex("(?is)<!\\[CDATA\\[(.*?)]]>"), "$1")
        ).replace(Regex("\\s+"), " ").trim()
        for (m in itemRe.findAll(body)) {
            val item = m.groupValues[1]
            val title = titleRe.find(item)?.groupValues?.get(1)?.let(::clean).orEmpty()
            val link = linkRe.find(item)?.groupValues?.get(1)?.let(::clean).orEmpty()
            val desc = descRe.find(item)?.groupValues?.get(1)?.let(::clean).orEmpty().take(240)
            if (title.isNotBlank() && link.isNotBlank()) {
                results += "${results.size + 1}. $title\n   $link" + if (desc.isNotBlank()) "\n   $desc" else ""
                if (results.size >= n) break
            }
        }
        return if (results.isEmpty()) "No search results for: $query" else results.joinToString("\n\n")
    } catch (e: IOException) {
        throw IllegalStateException("search failed: ${e.message ?: e.javaClass.simpleName}")
    } finally {
        conn.disconnect()
    }
}

/** Removes scripts/styles/tags and decodes the common HTML entities. */
fun stripHtml(html: String): String {
    var s = html.replace(Regex("(?is)<script[^>]*>.*?</script>"), " ")
    s = s.replace(Regex("(?is)<style[^>]*>.*?</style>"), " ")
    s = s.replace(Regex("(?is)<(br|/p|/div|/li|/h[1-6]|/tr)[^>]*>"), "\n")
    s = s.replace(Regex("(?s)<[^>]+>"), " ")
    val entity = mapOf(
        "&nbsp;" to " ", "&amp;" to "&", "&lt;" to "<", "&gt;" to ">", "&quot;" to "\"",
        "&#39;" to "'", "&apos;" to "'", "&mdash;" to "—", "&ndash;" to "–", "&hellip;" to "…",
    )
    for ((k, v) in entity) s = s.replace(k, v)
    s = s.replace(Regex("&#(\\d+);")) { m -> m.groupValues[1].toIntOrNull()?.let { it.toChar().toString() } ?: m.value }
    s = s.replace(Regex("&#x([0-9a-fA-F]+);")) { m -> m.groupValues[1].toIntOrNull(16)?.let { it.toChar().toString() } ?: m.value }
    s = s.lines().map { it.replace(Regex("[ \\t\\x0B\\f\\r]+"), " ").trim() }.filter { it.isNotEmpty() }
        .joinToString("\n")
    return s.replace(Regex("\\n{3,}"), "\n\n")
}
