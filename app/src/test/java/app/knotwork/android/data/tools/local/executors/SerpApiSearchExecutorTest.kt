package app.knotwork.android.data.tools.local.executors

import app.knotwork.android.data.engine.ModelNetworkGate
import app.knotwork.android.data.mcp.McpClient
import app.knotwork.android.data.mcp.McpClientFactory
import app.knotwork.android.data.mcp.McpConnectionPool
import app.knotwork.android.data.repositories.McpServerRepositoryImpl
import app.knotwork.android.domain.constants.WebSearchTool
import app.knotwork.android.domain.models.McpAuth
import app.knotwork.android.domain.models.McpServerConfig
import app.knotwork.android.domain.models.McpTransport
import app.knotwork.android.domain.models.ToolRisk
import app.knotwork.android.domain.repositories.NetworkSettings
import app.knotwork.android.domain.repositories.ToolSettings
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Exercises fixed-endpoint dispatch and citation normalization with offline MCP fixtures. */
class SerpApiSearchExecutorTest {
    private val config = McpServerConfig(
        url = SerpApiSearchExecutor.ENDPOINT,
        auth = McpAuth.Bearer("test-fixture"),
        transport = McpTransport.STREAMABLE_HTTP,
    )
    private val configs = MutableStateFlow(listOf(config))
    private val localOnly = MutableStateFlow(false)
    private val disabledMcp = MutableStateFlow(emptySet<String>())
    private val disabledApps = MutableStateFlow(emptySet<String>())
    private val riskOverrides = MutableStateFlow(emptyMap<String, ToolRisk>())
    private val blockDestructive = MutableStateFlow(false)
    private val settings = mockk<ToolSettings> {
        every { mcpServers } returns configs
        every { disabledMcpTools } returns disabledMcp
        every { disabledAppFunctions } returns disabledApps
        every { toolRiskOverrides } returns riskOverrides
        every { blockDestructiveTools } returns blockDestructive
    }
    private val network = mockk<NetworkSettings> {
        every { blockNetworkFromLocalModel } returns localOnly
        every { approvedCleartextOrigins } returns MutableStateFlow(emptySet())
    }
    private val client = mockk<McpClient>(relaxed = true)
    private val factory = mockk<McpClientFactory> { every { create() } returns client }
    private val executor = SerpApiSearchExecutor(
        settings,
        ModelNetworkGate(network),
        McpConnectionPool(factory, network),
    )
    private val payload =
        """{"organic_results":[{"title":"Official source","link":"https://example.com/paper","snippet":"Abstract"}]}"""

    @Test
    fun `uses only the official configured connection and sends the exact query`() = runTest {
        configs.value = listOf(config.copy(url = "https://other.example/mcp"), config)
        coEvery { client.executeTool("search", any()) } returns payload

        val reply = JSONObject(executor.execute("""{"query":"气候报告"}"""))

        assertEquals("SerpApi", reply.getString("source"))
        assertEquals("https://example.com/paper", reply.getJSONArray("results").getJSONObject(0).getString("url"))
        coVerify(exactly = 1) { client.connect(config) }
        coVerify(exactly = 1) {
            client.executeTool(
                "search",
                match {
                    val params = JSONObject(it).getJSONObject("params")
                    params.getString("engine") == "google" && params.getString("q") == "气候报告"
                },
            )
        }
    }

    @Test
    fun `accepts official endpoint with trailing slash`() = runTest {
        val withSlash = config.copy(url = "${SerpApiSearchExecutor.ENDPOINT}/")
        configs.value = listOf(withSlash)
        coEvery { client.executeTool("search", any()) } returns payload

        val reply = JSONObject(executor.execute("""{"query":"slash check"}"""))

        assertFalse(reply.has("error"))
        assertEquals("SerpApi", reply.getString("source"))
    }

    @Test
    fun `missing credentials local only disabled tool and destructive block all avoid network calls`() = runTest {
        val query = """{"query":"weather"}"""
        localOnly.value = true
        assertTrue(JSONObject(executor.execute(query)).has("error"))
        localOnly.value = false

        disabledApps.value = setOf(WebSearchTool.TOOL_NAME)
        assertTrue(JSONObject(executor.execute(query)).has("error"))
        disabledApps.value = emptySet()

        configs.value = listOf(config.copy(auth = McpAuth.None))
        assertTrue(JSONObject(executor.execute(query)).has("error"))
        configs.value = listOf(config)

        disabledMcp.value = setOf(McpServerRepositoryImpl.mcpToolId(config.url, "search"))
        assertTrue(JSONObject(executor.execute(query)).has("error"))
        disabledMcp.value = emptySet()

        blockDestructive.value = true
        riskOverrides.value = mapOf(WebSearchTool.TOOL_NAME to ToolRisk.DESTRUCTIVE)
        assertTrue(JSONObject(executor.execute(query)).has("error"))
        riskOverrides.value = mapOf(McpServerRepositoryImpl.mcpToolId(config.url, "search") to ToolRisk.DESTRUCTIVE)
        assertTrue(JSONObject(executor.execute(query)).has("error"))

        verify(exactly = 0) { factory.create() }
    }

    @Test
    fun `distinguishes auth and rate-limit failures without exposing raw exception text`() = runTest {
        coEvery { client.executeTool("search", any()) } throws IllegalStateException("HTTP 401 Bearer secret-token")
        val authErr = executor.execute("""{"query":"test"}""")
        assertTrue(authErr.contains("API key"))
        assertFalse(authErr.contains("secret-token"))

        coEvery { client.executeTool("search", any()) } throws
            IllegalStateException("HTTP 429 Too Many Requests ?api_key=abc")
        val quotaErr = executor.execute("""{"query":"test"}""")
        assertTrue(quotaErr.contains("rate limit"))
        assertFalse(quotaErr.contains("abc"))
    }

    @Test
    fun `normalizes MCP envelopes including null structuredContent fallback and preserves valid citations`() {
        val text = JSONObject().put("type", "text").put("text", payload)
        val structured = JSONObject().put("structuredContent", JSONObject().put("result", payload))
        val directStructured = JSONObject().put("structuredContent", JSONObject(payload))
        val content = JSONObject().put("content", JSONArray().put(text))
        val nullStructuredFallback = JSONObject()
            .put("structuredContent", JSONObject.NULL)
            .put("content", JSONArray().put(text))

        for (result in listOf(structured, directStructured, content, nullStructuredFallback)) {
            val reply = JSONObject(SerpApiSearchExecutor.normalize(result.toString()))
            assertFalse(reply.has("error"))
            assertEquals("Official source", reply.getJSONArray("results").getJSONObject(0).getString("title"))
        }
    }

    @Test
    fun `distinguishes a successful empty search from a malformed result and Koog error string`() {
        val empty = JSONObject(SerpApiSearchExecutor.normalize("""{"search_metadata":{"status":"Success"}}"""))
        val malformed = SerpApiSearchExecutor.normalize(
            """{"search_metadata":{"status":"Success"},"organic_results":{}}""",
        )
        val koogError = SerpApiSearchExecutor.normalize("Error: 401 Unauthorized")

        assertFalse(empty.has("error"))
        assertEquals(0, empty.getJSONArray("results").length())
        assertTrue(JSONObject(malformed).has("error"))
        assertTrue(JSONObject(koogError).has("error"))
        assertFalse(koogError.contains("401"))
    }

    @Test
    fun `drops unsafe links and does not expose provider errors`() {
        val unsafe = """{"organic_results":[{"title":"Bad","link":"javascript:alert(1)"}]}"""
        assertEquals(0, JSONObject(SerpApiSearchExecutor.normalize(unsafe)).getJSONArray("results").length())
        val error = SerpApiSearchExecutor.normalize("""{"error":"secret test data"}""")
        assertTrue(JSONObject(error).has("error"))
        assertFalse(error.contains("secret test data"))
        assertTrue(JSONObject(SerpApiSearchExecutor.normalize("{}")).has("error"))
    }
}
