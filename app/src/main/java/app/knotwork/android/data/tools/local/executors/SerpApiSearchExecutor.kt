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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.net.URI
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
        networkGate.networkToolRefusal(toolName)?.let { return failure(it) }
        val query = parseObject(arguments)?.string("query")?.trim().orEmpty()
        if (query.isEmpty() || query.length > MAX_QUERY_CHARS) {
            return failure("Enter a search query of 1 to $MAX_QUERY_CHARS characters.")
        }
        val config = configuredServer(settings.mcpServers.first())
            ?: return failure("Configure SerpApi MCP at $ENDPOINT with Streamable HTTP and Bearer authentication.")
        val toolKey = McpServerRepositoryImpl.mcpToolId(config.url, REMOTE_TOOL)
        val toolRefusal = when {
            toolKey in settings.disabledMcpTools.first() ->
                "Enable SerpApi's search tool in the MCP server settings."
            settings.toolRiskOverrides.first()[toolKey] == ToolRisk.DESTRUCTIVE &&
                settings.blockDestructiveTools.first() -> "SerpApi search is blocked by the destructive-tools setting."
            else -> null
        }
        toolRefusal?.let { return failure(it) }

        return try {
            val client = pool.withServer(config.url) { client(config) }
            val args = JSONObject().put("params", JSONObject().put("engine", "google").put("q", query))
            pool.withSessionRecovery(config.url, client) { transport ->
                val refusal = networkGate.networkToolRefusal(toolName)
                if (refusal != null) {
                    failure(refusal)
                } else {
                    normalize(transport.executeTool(REMOTE_TOOL, args.toString()))
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // The remote exception can include request details or credentials.
            failure("SerpApi search is unavailable. Check the server connection and account quota.")
        }
    }

    companion object {
        /** Official Streamable HTTP endpoint. Alternate URLs never receive this query. */
        const val ENDPOINT = "https://mcp.serpapi.com/mcp"
        private const val REMOTE_TOOL = "search"
        private const val MAX_QUERY_CHARS = 500
        private const val MAX_RESULTS = 8
        private const val MAX_TITLE_CHARS = 300
        private const val MAX_SUMMARY_CHARS = 1000
        private const val MAX_URL_CHARS = 2048

        /** Tool descriptor used by the application catalogue. */
        fun descriptor(): AgentTool = AgentTool(
            name = WebSearchTool.TOOL_NAME,
            description = "Send a query to the configured SerpApi account and return Google search citations.",
            parameters = """{"type":"object","properties":{"query":{"type":"string"}},"required":["query"]}""",
            risk = ToolRisk.SENSITIVE,
        )

        /** Looks for the official server with the explicit Bearer scheme. */
        fun configuredServer(configs: List<McpServerConfig>): McpServerConfig? = configs.firstOrNull {
            it.url == ENDPOINT &&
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

        private fun unpack(envelope: JSONObject): JSONObject? {
            val content = envelope.optJSONArray("content")
            val text = when {
                envelope.has("structuredContent") -> envelope.optJSONObject("structuredContent")?.string("result")
                content != null -> content.optJSONObject(0)?.string("text")
                else -> return envelope
            }
            return text?.let(::parseObject)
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

        private fun isWebUrl(value: String): Boolean {
            if (value.length > MAX_URL_CHARS) return false
            val url = runCatching { URI(value) }.getOrNull() ?: return false
            return url.scheme in setOf("https", "http") && url.host != null && url.rawUserInfo == null
        }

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
