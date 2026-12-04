package app.knotwork.android.data.tools.local.executors

import app.knotwork.android.data.engine.ModelNetworkGate
import app.knotwork.android.data.mcp.McpConnectionPool
import app.knotwork.android.data.repositories.McpServerRepositoryImpl
import app.knotwork.android.domain.constants.WebSearchTool
import app.knotwork.android.domain.models.AgentTool
import app.knotwork.android.domain.models.McpAuth
import app.knotwork.android.domain.models.McpServerConfig
import app.knotwork.android.domain.models.McpTransport
import app.knotwork.android.domain.models.ToolExecutionContext
import app.knotwork.android.domain.models.ToolRisk
import app.knotwork.android.domain.repositories.LocalToolExecutor
import app.knotwork.android.domain.repositories.ToolSettings
import app.knotwork.android.domain.repositories.WebSearchAvailability
import app.knotwork.android.domain.text.SearchCitationMarkdownFormatter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import javax.inject.Inject

/**
 * Calls the SerpApi MCP search tool on the configured account and returns bounded citations.
 * The pool supplies the app's existing TLS transport, traffic indicator and credential handling.
 */
class SerpApiSearchExecutor @Inject constructor(
    private val settings: ToolSettings,
    private val networkGate: ModelNetworkGate,
    private val pool: McpConnectionPool,
) : LocalToolExecutor {
    override val toolName: String = WebSearchTool.TOOL_NAME

    override suspend fun execute(arguments: String, context: ToolExecutionContext): String {
        preconditionFailure()?.let { return failure(it) }
        val query = parseObject(arguments)?.string("query")?.trim().orEmpty()
        if (query.isEmpty() || query.length > MAX_QUERY_CHARS) {
            return failure("Enter a search query of 1 to $MAX_QUERY_CHARS characters.")
        }
        val config = configuredServer(settings.mcpServers.first())
            ?: return failure("Configure SerpApi MCP at $ENDPOINT with Streamable HTTP and Bearer authentication.")
        serverRefusal(config)?.let { return failure(it) }

        return try {
            val client = pool.withServer(config.url) { client(config) }
            val args = JSONObject().put("params", JSONObject().put("engine", "google").put("q", query))
            pool.withSessionRecovery(config.url, client) { transport ->
                val refusal = preconditionFailure()
                if (refusal != null) {
                    failure(refusal)
                } else {
                    normalize(transport.executeTool(REMOTE_TOOL, args.toString()))
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The remote exception can include request details or credentials.
            failure(classifyFailure(e))
        }
    }

    /** Evaluates local preconditions without fetching a catalogue or sending a query. */
    suspend fun availability(): WebSearchAvailability {
        if (networkGate.networkToolRefusal(toolName) != null) return WebSearchAvailability.NETWORK_BLOCKED
        if (toolName in settings.disabledAppFunctions.first()) return WebSearchAvailability.DISABLED
        val config = configuredServer(settings.mcpServers.first()) ?: return WebSearchAvailability.NOT_CONFIGURED
        return if (serverRefusal(config) == null) WebSearchAvailability.READY else WebSearchAvailability.DISABLED
    }

    private suspend fun preconditionFailure(): String? {
        networkGate.networkToolRefusal(toolName)?.let { return it }
        if (toolName in settings.disabledAppFunctions.first()) {
            return "SerpApi search is disabled in Tools settings."
        }
        return null
    }

    private suspend fun serverRefusal(config: McpServerConfig): String? {
        val toolKey = McpServerRepositoryImpl.mcpToolId(config.url, REMOTE_TOOL)
        val overrides = settings.toolRiskOverrides.first()
        val isDestructive = overrides[toolName] == ToolRisk.DESTRUCTIVE ||
            overrides[toolKey] == ToolRisk.DESTRUCTIVE
        return when {
            toolKey in settings.disabledMcpTools.first() ->
                "Enable SerpApi's search tool in the MCP server settings."
            isDestructive && settings.blockDestructiveTools.first() ->
                "SerpApi search is blocked by the destructive-tools setting."
            else -> null
        }
    }

    companion object {
        /** Official Streamable HTTP endpoint. Alternate URLs never receive this query. */
        const val ENDPOINT = "https://mcp.serpapi.com/mcp"

        /** Remote MCP tool name called on [ENDPOINT]. */
        internal const val REMOTE_TOOL = "search"
        private const val MAX_QUERY_CHARS = 500
        private const val MAX_RESULTS = 8
        private const val MAX_TITLE_CHARS = 300
        private const val MAX_SUMMARY_CHARS = 1000
        private const val MAX_CAUSE_DEPTH = 8

        /** Tool descriptor used by the application catalogue. */
        fun descriptor(): AgentTool = AgentTool(
            name = WebSearchTool.TOOL_NAME,
            description = "Send a query to the configured SerpApi account and return Google search citations.",
            parameters = """{"type":"object","properties":{"query":{"type":"string"}},"required":["query"]}""",
            risk = ToolRisk.SENSITIVE,
        )

        /** Looks for the official server with the explicit Bearer scheme. */
        fun configuredServer(configs: List<McpServerConfig>): McpServerConfig? = configs.firstOrNull {
            it.url.trim().trimEnd('/') == ENDPOINT &&
                it.transport == McpTransport.STREAMABLE_HTTP &&
                (it.auth as? McpAuth.Bearer)?.token?.isNotBlank() == true &&
                it.headers.keys.none { name -> name.equals("Authorization", ignoreCase = true) }
        }

        internal fun normalize(raw: String): String {
            val envelope = parseObject(raw)
            if (envelope == null || envelope.optBoolean("isError")) {
                return failure("SerpApi did not return a usable search response.")
            }
            val payload = unpack(envelope)
            if (payload == null || payload.has("error")) {
                return failure("SerpApi did not return a usable search response.")
            }
            val records = payload.optJSONArray("organic_results")
            val metadata = payload.optJSONObject("search_metadata")
            val emptySuccess = !payload.has("organic_results") && metadata?.string("status") == "Success"
            if (records == null && !emptySuccess) {
                return failure("SerpApi did not return a recognized search result.")
            }
            return JSONObject().put("source", "SerpApi").put("results", citations(records)).toString()
        }

        @Suppress("ReturnCount")
        private fun unpack(envelope: JSONObject): JSONObject? {
            val structured = envelope.optJSONObject("structuredContent")
            if (structured != null) {
                if (structured.has("organic_results") || structured.has("search_metadata") || structured.has("error")) {
                    return structured
                }
                structured.optJSONObject("result")?.let { return it }
                structured.string("result")?.let(::parseObject)?.let { return it }
            }
            val content = envelope.optJSONArray("content")
            if (content != null) {
                for (index in 0 until content.length()) {
                    val text = content.optJSONObject(index)?.string("text") ?: continue
                    parseObject(text)?.let { return it }
                }
                return null
            }
            if (envelope.has("structuredContent")) return null
            return envelope
        }

        private fun classifyFailure(error: Throwable): String {
            val details = generateSequence(error) { it.cause }
                .take(MAX_CAUSE_DEPTH)
                .mapNotNull { it.message?.lowercase() }
                .joinToString(" ")
            return when {
                "401" in details || "403" in details || "unauthorized" in details || "forbidden" in details ->
                    "SerpApi rejected the API key. Check your MCP Bearer token."
                "429" in details || "too many requests" in details || "rate limit" in details || "quota" in details ->
                    "SerpApi rate limit or quota reached. Try again later."
                else ->
                    "SerpApi search is unavailable. Check the server connection and account quota."
            }
        }

        private fun citations(records: JSONArray?): JSONArray {
            val entries = JSONArray()
            val urls = mutableSetOf<String>()
            for (index in 0 until (records?.length() ?: 0)) {
                val row = records?.optJSONObject(index) ?: continue
                val title = row.string("title")?.trim().orEmpty()
                val url = row.string("link")?.trim().orEmpty()
                if (title.isEmpty() || !isWebUrl(url) || !urls.add(url)) continue
                entries.put(
                    JSONObject()
                        .put("title", title.take(MAX_TITLE_CHARS))
                        .put("url", url)
                        .put("summary", row.string("snippet").orEmpty().take(MAX_SUMMARY_CHARS)),
                )
                if (entries.length() == MAX_RESULTS) break
            }
            return entries
        }

        private fun isWebUrl(value: String): Boolean = SearchCitationMarkdownFormatter.validatedHttpUrl(value) != null

        private fun JSONObject.string(key: String): String? = opt(key) as? String

        private fun parseObject(text: String): JSONObject? = try {
            JSONObject(text)
        } catch (_: JSONException) {
            null
        }

        private fun failure(message: String): String = JSONObject()
            .put("source", "SerpApi")
            .put("error", message)
            .put("results", JSONArray())
            .toString()
    }
}
