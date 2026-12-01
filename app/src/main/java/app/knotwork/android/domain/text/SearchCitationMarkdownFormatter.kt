package app.knotwork.android.domain.text

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.net.URI
import java.util.Locale

/**
 * Formats structured search citation payloads (such as SerpApi tool output) into readable Markdown
 * with standalone, verified HTTP(S) links at the chat output boundary.
 *
 * When the upstream payload is not a recognized search citation object, [formatIfSearchResult]
 * returns the input text verbatim so normal replies, code blocks, and non-search JSON stay untouched.
 * Sub-pipelines bypass this formatter and continue receiving raw structured JSON.
 */
object SearchCitationMarkdownFormatter {

    /** Maximum accepted URL length, matching the SerpApi citation normalizer ceiling. */
    const val MAX_URL_CHARS: Int = 2048

    private val ALLOWED_SCHEMES: Set<String> = setOf("http", "https")
    private val PAYLOAD_KEYS: Set<String> = setOf("source", "results", "error")
    private val ENTRY_KEYS: Set<String> = setOf("title", "url", "summary")
    private const val PLAIN_TEXT_ESCAPE_CHARS = "\\`*_{}[]()#+-.!~<>|=:$&"

    private data class CitationEntry(val title: String, val url: String, val summary: String)

    private data class CitationPayload(val source: String, val error: String?, val entries: List<CitationEntry>)

    /**
     * Validates [rawUrl] as an HTTP or HTTPS web URL with a non-blank host and no embedded credentials
     * or control/whitespace characters.
     *
     * @param rawUrl Candidate URL string read from a search citation record.
     * @return The trimmed URL when valid, or `null` when unsafe, malformed, or over-length.
     */
    @Suppress("ReturnCount")
    fun validatedHttpUrl(rawUrl: String): String? {
        val candidate = rawUrl.trim()
        if (candidate.isEmpty() || candidate.length > MAX_URL_CHARS) return null
        if (candidate.any { it.isISOControl() || it.isWhitespace() }) return null
        val uri = runCatching { URI(candidate) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return null
        if (scheme !in ALLOWED_SCHEMES || uri.isOpaque) return null
        if (uri.host.isNullOrBlank() || uri.rawUserInfo != null) return null
        return candidate
    }

    /**
     * Converts [rawText] to formatted Markdown citations when it is a structured search citation payload;
     * returns [rawText] unchanged otherwise.
     *
     * @param rawText Candidate text arriving at a root chat OUTPUT node.
     * @return Escaped Markdown with deduplicated HTTP(S) links for search payloads, else [rawText].
     */
    fun formatIfSearchResult(rawText: String): String {
        val payload = parsePayload(rawText) ?: return rawText
        return render(payload)
    }

    /**
     * Escapes CommonMark / GFM syntax and normalizes line breaks so untrusted titles, summaries, and
     * error messages render strictly as plain text without triggering links, emphasis, or headings.
     *
     * @param text Untrusted plain text.
     * @return Single-line escaped text suitable for Markdown prose and link labels.
     */
    fun escapePlainText(text: String): String {
        val normalized = collapseSingleLine(text)
        if (normalized.isEmpty()) return ""
        return buildString(normalized.length) {
            for (ch in normalized) {
                if (ch in PLAIN_TEXT_ESCAPE_CHARS) append('\\')
                append(ch)
            }
        }
    }

    @Suppress("ReturnCount")
    private fun parsePayload(rawText: String): CitationPayload? {
        val trimmed = rawText.trim()
        if (!trimmed.startsWith('{') || !trimmed.endsWith('}')) return null
        val root = try {
            JSONObject(trimmed)
        } catch (_: JSONException) {
            return null
        }
        val rootKeys = root.keys().asSequence().toSet()
        if (rootKeys.isEmpty() || !rootKeys.all { it in PAYLOAD_KEYS }) return null
        val source = root.optStringOrNull("source")?.trim().orEmpty()
        if (source.isEmpty()) return null
        val error = if (root.has("error") && !root.isNull("error")) {
            (root.opt("error") as? String) ?: return null
        } else {
            null
        }
        val resultsArray = root.optJSONArray("results") ?: return null
        val entries = parseEntries(resultsArray) ?: return null
        return CitationPayload(source = source, error = error, entries = entries)
    }

    private fun parseEntries(resultsArray: JSONArray): List<CitationEntry>? {
        val entries = mutableListOf<CitationEntry>()
        val seenUrls = mutableSetOf<String>()
        for (index in 0 until resultsArray.length()) {
            val rawRow = parseRawRow(resultsArray.optJSONObject(index) ?: return null) ?: return null
            val url = validatedHttpUrl(rawRow.url)
            if (url != null && seenUrls.add(url)) {
                entries += rawRow.copy(url = url)
            }
        }
        return entries
    }

    private fun parseRawRow(row: JSONObject): CitationEntry? {
        if (!row.keys().asSequence().all { it in ENTRY_KEYS }) return null
        val title = row.optOptionalString("title") ?: return null
        val rawUrl = row.optOptionalString("url") ?: return null
        val summary = row.optOptionalString("summary") ?: return null
        return CitationEntry(
            title = collapseSingleLine(title),
            url = rawUrl,
            summary = collapseSingleLine(summary),
        )
    }

    private fun render(payload: CitationPayload): String = buildString {
        append("**")
        append(escapePlainText(payload.source))
        append("**")
        val errorMessage = payload.error?.let(::collapseSingleLine).orEmpty()
        if (payload.entries.isEmpty()) {
            append("\n\n")
            if (errorMessage.isNotEmpty()) {
                append(escapePlainText(errorMessage))
            } else {
                append("No results found.")
            }
            return@buildString
        }
        if (errorMessage.isNotEmpty()) {
            append("\n\n")
            append(escapePlainText(errorMessage))
        }
        payload.entries.forEachIndexed { index, entry ->
            append("\n\n")
            val linkDestination = encodeLinkDestination(entry.url)
            val linkLabel = escapePlainText(entry.title).ifEmpty { escapePlainText(entry.url) }
            append(index + 1)
            append(". [")
            append(linkLabel)
            append("](")
            append(linkDestination)
            append(')')
            if (entry.title.isNotEmpty()) {
                append("\n   ")
                append(escapePlainText(entry.url))
            }
            if (entry.summary.isNotEmpty()) {
                append("\n   ")
                append(escapePlainText(entry.summary))
            }
        }
    }

    private fun encodeLinkDestination(url: String): String {
        val encodeAt = BooleanArray(url.length)
        val openParenIndices = ArrayDeque<Int>()
        for (i in url.indices) {
            when (url[i]) {
                '(' -> openParenIndices.addLast(i)
                ')' -> if (openParenIndices.isNotEmpty()) openParenIndices.removeLast() else encodeAt[i] = true
                '\\', '<', '>' -> encodeAt[i] = true
            }
        }
        for (unmatchedIndex in openParenIndices) {
            encodeAt[unmatchedIndex] = true
        }
        return buildString(url.length) {
            for (i in url.indices) {
                val ch = url[i]
                if (!encodeAt[i]) {
                    append(ch)
                } else {
                    append(percentEncodedDelimiter(ch))
                }
            }
        }
    }

    private fun percentEncodedDelimiter(ch: Char): String = when (ch) {
        '(' -> "%28"
        ')' -> "%29"
        '\\' -> "%5C"
        '<' -> "%3C"
        '>' -> "%3E"
        else -> ch.toString()
    }

    private fun collapseSingleLine(text: String): String {
        if (text.isEmpty()) return ""
        val result = StringBuilder(text.length)
        var pendingSpace = false
        for (ch in text) {
            if (ch.isWhitespace() || ch.isISOControl()) {
                if (result.isNotEmpty()) pendingSpace = true
            } else {
                if (pendingSpace) {
                    result.append(' ')
                    pendingSpace = false
                }
                result.append(ch)
            }
        }
        return result.toString()
    }

    private fun JSONObject.optStringOrNull(key: String): String? =
        if (!has(key) || isNull(key)) null else opt(key) as? String

    private fun JSONObject.optOptionalString(key: String): String? =
        if (!has(key) || isNull(key)) "" else opt(key) as? String
}
