package app.knotwork.android.data.tools.local

import app.knotwork.android.BuildConfig
import app.knotwork.android.data.engine.ModelNetworkGate
import app.knotwork.android.domain.constants.RepositoryLinks
import app.knotwork.android.domain.engine.LlmInferenceEngine
import app.knotwork.android.domain.models.AgentTool
import app.knotwork.android.domain.repositories.NetworkActivityTracker
import app.knotwork.android.domain.repositories.ToolSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * A local tool that performs a simple web search using the Wikipedia API.
 * This is used for queries that require fetching external data.
 *
 * **Why the network check lives here and not in the caller.** Two independent callers
 * reach [executeSearch]: [app.knotwork.android.data.tools.local.executors.SearchToolExecutor]
 * for the agent's own runs, and
 * [app.knotwork.android.data.tools.local.appfunctions.SearchAppFunction] for a caller on
 * the device going through the AppFunctions runtime. The second one bypasses
 * `ToolRepositoryImpl` entirely, so a check placed in the repository would hold for one
 * path and not the other. Placing it on the line that opens the connection is the only
 * arrangement where every caller is covered by construction. The `lang` check
 * ([searchUrl]) lives here for the same reason.
 *
 * @property llmEngine On-device engine used to summarise an over-long article extract.
 * @property networkGate Decides whether this tool may reach the network right now — the
 *   "Block network from local model" restriction covers it (see [ModelNetworkGate]).
 * @property okHttpClient Shared HTTP client enforcing the app-wide cleartext guard.
 *   A per-call derivative disables redirects and applies bounded timeouts.
 * @property networkActivityTracker Told about every lookup that gets as far as opening a
 *   connection, so the More tab's privacy indicator does not report "no network calls"
 *   while this tool — on by default — is reaching Wikipedia.
 * @property toolSettings Holds the Tools screen's per-tool switch. Read here for the
 *   same reason as the network check: switching `search_tool` off has to stop the
 *   published AppFunction too, which never passes through the tool catalogue.
 * @property urlOverride Test seam remapping validated Wikipedia URLs onto a local server;
 *   `null` in production.
 */
@Singleton
class SearchTool internal constructor(
    private val llmEngine: LlmInferenceEngine,
    private val networkGate: ModelNetworkGate,
    private val okHttpClient: OkHttpClient,
    private val networkActivityTracker: NetworkActivityTracker,
    private val toolSettings: ToolSettings,
    private val urlOverride: ((HttpUrl) -> HttpUrl)? = null,
) {

    /** Creates [SearchTool] with the production shared [OkHttpClient]. */
    @Inject
    constructor(
        llmEngine: LlmInferenceEngine,
        networkGate: ModelNetworkGate,
        okHttpClient: OkHttpClient,
        networkActivityTracker: NetworkActivityTracker,
        toolSettings: ToolSettings,
    ) : this(
        llmEngine = llmEngine,
        networkGate = networkGate,
        okHttpClient = okHttpClient,
        networkActivityTracker = networkActivityTracker,
        toolSettings = toolSettings,
        urlOverride = null,
    )

    companion object {
        const val TOOL_NAME = "search_tool"

        /**
         * What every caller gets while `search_tool` is switched off on the Tools
         * screen: the agent through the catalogue (which also withholds the tool)
         * and another app through the published AppFunction alike.
         */
        const val SWITCHED_OFF_ERROR =
            "Error: search_tool is switched off on the Tools screen. Switch it on there to use it."
        const val TOOL_DESCRIPTION =
            "Searches Wikipedia for up-to-date information about a topic. " +
                "Use this when you need facts or data to answer a user's question."
        const val TOOL_PARAMETERS = """
            {
              "type": "object",
              "properties": {
                "query": { "type": "string", "description": "The topic to search for" },
                "lang": { "type": "string", "description": "Required. The 2-letter language code. This code MUST match the language of the keywords you provided in the query field. Use standard codes, e.g., \"en\" (English), \"es\" (Spanish), \"zh\" (Chinese), \"fr\" (French), \"de\" (German), \"ja\" (Japanese), \"ko\" (Korean), \"it\" (Italian), \"pt\" (Portuguese), \"ru\" (Russian), \"ar\" (Arabic), \"hi\" (Hindi)." }
              },
              "required": ["query", "lang"]
            }
        """

        /**
         * Maximum number of characters of the Wikipedia extract kept verbatim. Longer
         * extracts are either summarised via the local LLM or cleanly truncated.
         */
        private const val EXTRACT_CHAR_LIMIT: Int = 2_000

        /** TCP connect timeout, in milliseconds, for the Wikipedia API request. */
        private const val HTTP_CONNECT_TIMEOUT_MS: Int = 5_000

        /** TCP read timeout, in milliseconds, for the Wikipedia API request. */
        private const val HTTP_READ_TIMEOUT_MS: Long = 5_000L

        /** Call deadline, in milliseconds, covering connect, request, and bounded read. */
        private const val HTTP_CALL_TIMEOUT_MS: Long = 10_000L

        /** Maximum Wikipedia JSON payload size read into memory (512 KiB). */
        internal const val MAX_RESPONSE_BYTES: Long = 524_288L

        /** Expected HTTP success status code from the MediaWiki API. */
        private const val HTTP_OK = 200

        /**
         * What `lang` must be: one DNS label — lower-case letters, digits and hyphens,
         * at most 63 of them. That is the whole property the URL needs, since the
         * value then cannot end the host (`/`, `?`, `#`), add a userinfo (`@`) or a
         * port (`:`), or add a label (`.`): the request can only go to a subdomain of
         * `wikipedia.org`. A stricter "language code" shape would be wrong — Simple
         * English is `simple`, and `zh-min-nan` / `be-tarask` are real editions.
         */
        private val WIKIPEDIA_SUBDOMAIN = Regex("^[a-z0-9-]{1,63}$")

        /**
         * The `User-Agent` every lookup sends: the app, its version and where to reach
         * its maintainer — the `<client>/<version> (<contact>)` form Wikimedia's
         * user-agent policy asks for.
         *
         * Set explicitly because the platform's default names the device and OkHttp's
         * default (`okhttp/…`) receives `403` from Wikimedia (measured 24.09.2026).
         */
        val USER_AGENT: String = "Zhiwen/${BuildConfig.VERSION_NAME} (${RepositoryLinks.REPOSITORY_URL})"

        /** The tool result for a `lang` that is not a Wikipedia subdomain. */
        const val INVALID_LANG_ERROR =
            "Error: 'lang' must be a Wikipedia language code such as \"en\", \"de\" or \"simple\"."

        /**
         * Returns the Wikipedia edition [lang] names, or `null` when it cannot be one.
         *
         * The single place the `lang` rule lives, so the agent path ([searchUrl]) and a
         * caller that wants to reject the argument earlier (`SearchAppFunction`) can
         * never disagree. Case and surrounding whitespace are forgiven (`" EN "` is `en`).
         *
         * @param lang Caller-supplied language code.
         * @return The normalised edition — one DNS label, see [WIKIPEDIA_SUBDOMAIN] — or
         *   `null`.
         */
        fun wikipediaEdition(lang: String): String? =
            lang.trim().lowercase(Locale.ROOT).takeIf(WIKIPEDIA_SUBDOMAIN::matches)
    }

    /**
     * Returns the [AgentTool] representation of this tool.
     */
    fun asAgentTool(): AgentTool = AgentTool(
        name = TOOL_NAME,
        description = TOOL_DESCRIPTION,
        parameters = TOOL_PARAMETERS.trimIndent(),
    )

    private fun truncateCleanly(extract: String): String {
        val substring = extract.substring(0, EXTRACT_CHAR_LIMIT)
        val lastPunctuation = maxOf(
            substring.lastIndexOf('.'),
            maxOf(substring.lastIndexOf('!'), substring.lastIndexOf('?')),
        )

        if (lastPunctuation > 0) {
            return substring.substring(0, lastPunctuation + 1)
        }

        val lastSpace = substring.lastIndexOf(' ')
        if (lastSpace > 0) {
            return substring.substring(0, lastSpace) + "..."
        }

        return "$substring..."
    }

    /**
     * Shortens an over-long article extract to fit [EXTRACT_CHAR_LIMIT].
     *
     * A short extract is kept verbatim. A longer one is summarised by the local model when
     * one is loaded, and cut at a sentence boundary otherwise — or when the summary fails.
     *
     * @param extract The article introduction as Wikipedia returned it.
     * @return The text to hand the caller: the extract itself, its summary or its cut.
     */
    private suspend fun fitExtract(extract: String): String {
        if (extract.length <= EXTRACT_CHAR_LIMIT) return extract
        if (!llmEngine.isInitialized) return truncateCleanly(extract)
        return try {
            val prompt = "Summarize the following text within $EXTRACT_CHAR_LIMIT " +
                "characters retaining the main factual information:\n\n" +
                "$extract\n\nSUMMARY: "
            val summary = StringBuilder()
            llmEngine.generateResponseStream(prompt).collect { token -> summary.append(token) }
            summary.toString()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            truncateCleanly(extract)
        }
    }

    /**
     * Puts the found article's title, and the search term it answered, above its text.
     *
     * The request takes the top hit of a full-text search, and that hit can be about a
     * different subject than the term: measured against the live API on 22.10.2026,
     * `Scio Farms Estates` returns the article on the Italian town Gioia del Colle (whose
     * dialect name is "Sciò"). Handed the extract alone, the model could not tell, and it
     * answered that the estate's address was that town (issue #573). With both names in
     * the result, the mismatch is in front of the model, and in the run trace.
     *
     * @param title The article title from the API answer; blank when the answer had none.
     * @param query The search term the caller asked for.
     * @param text The article text to hand back, already fitted by [fitExtract].
     * @return The text under a header naming the article and the search term.
     */
    private fun namedArticle(title: String, query: String, text: String): String {
        val article = if (title.isBlank()) "Wikipedia article" else "Wikipedia article \"$title\""
        return "$article (top result for \"$query\"):\n\n$text"
    }

    /**
     * Builds the Wikipedia API request for [query] in the [lang] edition.
     *
     * `lang` sits in the authority of the URL and arrives from a caller the app does
     * not control — the model's own tool call, or another app through AppFunctions —
     * so it passes [wikipediaEdition] rather than being interpolated as given.
     *
     * @param query The search term; percent-encoded into the query string.
     * @param lang The Wikipedia edition, e.g. `en`, `de`, `simple`, `zh-min-nan`.
     * @return The request URL, whose host is always `<lang>.wikipedia.org`, or `null`
     *   when [lang] is not a single DNS label.
     */
    internal fun searchUrl(query: String, lang: String): URL? {
        val edition = wikipediaEdition(lang) ?: return null
        val encodedQuery = URLEncoder.encode(query, Charsets.UTF_8.name())
        // Using generator=search is much more flexible than titles= because it does a real search.
        return URL(
            "https://$edition.wikipedia.org/w/api.php?action=query&format=json" +
                "&prop=extracts&exintro=true&explaintext=true&generator=search" +
                "&gsrsearch=$encodedQuery&gsrlimit=1",
        )
    }

    /**
     * Executes the search query against Wikipedia.
     *
     * @param query The search query.
     * @param lang The Wikipedia edition to search, e.g. `en` (see [searchUrl]).
     * @return The top article's text under a header naming that article and [query]
     *   (see [namedArticle]); the refusal text when the
     *   "Block network from local model" restriction is on; or
     *   [INVALID_LANG_ERROR], before any connection, when [lang] is not a
     *   Wikipedia subdomain.
     */
    suspend fun executeSearch(query: String, lang: String): String = withContext(Dispatchers.IO) {
        if (TOOL_NAME in toolSettings.disabledAppFunctions.first()) return@withContext SWITCHED_OFF_ERROR
        networkGate.networkToolRefusal(TOOL_NAME)?.let { return@withContext it }
        // Refused rather than replaced with `en`: a silent fallback would search the
        // wrong edition and hand the model a confident answer to a different question.
        val targetUrl = searchUrl(query, lang)?.toHttpUrlOrNull() ?: return@withContext INVALID_LANG_ERROR
        val requestUrl = urlOverride?.invoke(targetUrl) ?: targetUrl
        val client = okHttpClient.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(HTTP_CONNECT_TIMEOUT_MS.toLong(), TimeUnit.MILLISECONDS)
            .readTimeout(HTTP_READ_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .callTimeout(HTTP_CALL_TIMEOUT_MS, TimeUnit.MILLISECONDS)
            .build()
        val request = Request.Builder()
            .url(requestUrl)
            .get()
            .header("User-Agent", USER_AGENT)
            .build()
        try {
            // Recorded before sending: a lookup that fails half-way still sent the search term.
            networkActivityTracker.recordOutbound()
            client.newCall(request).execute().use { response ->
                if (response.code != HTTP_OK) {
                    return@withContext "Failed to fetch data: HTTP ${response.code}"
                }
                val source = response.body.source()
                if (source.request(MAX_RESPONSE_BYTES + 1)) {
                    return@withContext "Error: search response exceeded $MAX_RESPONSE_BYTES bytes."
                }
                parseExtractResult(query, source.readUtf8())
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            return@withContext "Error executing search: ${e.message}"
        }
    }

    /** Parses the MediaWiki search extract payload and formats or summarises it. */
    private suspend fun parseExtractResult(query: String, responseBody: String): String {
        val jsonResponse = JSONObject(responseBody)
        val queryObj = jsonResponse.optJSONObject("query")
            ?: return "No results found for '$query'."
        val pagesObj = queryObj.optJSONObject("pages")
        if (pagesObj == null || pagesObj.keys().hasNext().not()) {
            return "No results found for '$query'."
        }
        val firstKey = pagesObj.keys().next()
        if (firstKey == "-1") {
            return "No results found for '$query'."
        }
        val page = pagesObj.getJSONObject(firstKey)
        val extract = page.optString("extract", "No summary available.")
        return namedArticle(page.optString("title"), query, fitExtract(extract))
    }
}
