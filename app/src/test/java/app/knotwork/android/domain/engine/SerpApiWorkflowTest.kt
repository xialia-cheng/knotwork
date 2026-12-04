package app.knotwork.android.domain.engine

import app.knotwork.android.data.engine.KoogClientFactory
import app.knotwork.android.data.engine.KoogCloudLlmModelResolver
import app.knotwork.android.data.engine.ModelNetworkGate
import app.knotwork.android.data.mcp.McpClient
import app.knotwork.android.data.mcp.McpClientFactory
import app.knotwork.android.data.mcp.McpConnectionPool
import app.knotwork.android.data.repositories.McpServerRepositoryImpl
import app.knotwork.android.data.repositories.ToolRepositoryImpl
import app.knotwork.android.data.tools.local.LocalAppFunctionManager
import app.knotwork.android.data.tools.local.SearchTool
import app.knotwork.android.data.tools.local.executors.SearchToolExecutor
import app.knotwork.android.data.tools.local.executors.SerpApiSearchExecutor
import app.knotwork.android.domain.constants.WebSearchTool
import app.knotwork.android.domain.engine.executors.ClarificationNodeExecutor
import app.knotwork.android.domain.engine.executors.CloudLlmNodeExecutor
import app.knotwork.android.domain.engine.executors.IfConditionNodeExecutor
import app.knotwork.android.domain.engine.executors.InputNodeExecutor
import app.knotwork.android.domain.engine.executors.LiteRtNodeExecutor
import app.knotwork.android.domain.engine.executors.NodeExecutorFactory
import app.knotwork.android.domain.engine.executors.OutputNodeExecutor
import app.knotwork.android.domain.engine.executors.PipelineNodeExecutor
import app.knotwork.android.domain.engine.executors.QueueProcessorNodeExecutor
import app.knotwork.android.domain.engine.executors.SkillNodeExecutor
import app.knotwork.android.domain.engine.executors.SummaryNodeExecutor
import app.knotwork.android.domain.engine.executors.SystemNodeExecutor
import app.knotwork.android.domain.engine.executors.ToolInvocationGate
import app.knotwork.android.domain.engine.executors.ToolNodeExecutor
import app.knotwork.android.domain.engine.structured.CloudStructuredInferenceClientFactory
import app.knotwork.android.domain.engine.structured.StructuredOutputGate
import app.knotwork.android.domain.models.AgentOrchestratorState
import app.knotwork.android.domain.models.AgentTool
import app.knotwork.android.domain.models.ChatMessage
import app.knotwork.android.domain.models.ConnectionModel
import app.knotwork.android.domain.models.McpAuth
import app.knotwork.android.domain.models.McpServerConfig
import app.knotwork.android.domain.models.McpTransport
import app.knotwork.android.domain.models.NodeContextConfig
import app.knotwork.android.domain.models.NodeModel
import app.knotwork.android.domain.models.NodeType
import app.knotwork.android.domain.models.PipelineGraph
import app.knotwork.android.domain.models.PipelineImportOutcome
import app.knotwork.android.domain.models.Result
import app.knotwork.android.domain.models.ToolApprovalPolicy
import app.knotwork.android.domain.models.ToolRisk
import app.knotwork.android.domain.pipelineio.PipelineJsonSerializer
import app.knotwork.android.domain.prompt.PromptTemplateEngine
import app.knotwork.android.domain.repositories.ApiKeyRepository
import app.knotwork.android.domain.repositories.ChatRepository
import app.knotwork.android.domain.repositories.ClarificationRepository
import app.knotwork.android.domain.repositories.CrashReportingRepository
import app.knotwork.android.domain.repositories.LocalModelRepository
import app.knotwork.android.domain.repositories.MetricsRepository
import app.knotwork.android.domain.repositories.NetworkActivityTracker
import app.knotwork.android.domain.repositories.PendingInteractionRepository
import app.knotwork.android.domain.repositories.PipelineRepository
import app.knotwork.android.domain.repositories.PipelineRunRepository
import app.knotwork.android.domain.repositories.RunTraceRepository
import app.knotwork.android.domain.repositories.SettingsRepository
import app.knotwork.android.domain.services.ApprovalNotifier
import app.knotwork.android.domain.services.CeilingNotifier
import app.knotwork.android.domain.services.ClarificationNotifier
import app.knotwork.android.domain.services.NativeMemorySampler
import app.knotwork.android.domain.services.PipelineGenerationMode
import app.knotwork.android.domain.services.PipelineModelSelection
import app.knotwork.android.domain.services.PipelineSearchBrief
import app.knotwork.android.domain.services.PipelineSearchDraft
import app.knotwork.android.domain.usecases.ApprovalRequestContextFixtures
import app.knotwork.android.domain.usecases.EvaluateIfConditionUseCase
import app.knotwork.android.domain.usecases.LoadModelUseCase
import app.knotwork.android.domain.usecases.RecordTriggerHitlEventUseCase
import app.knotwork.android.domain.usecases.ResolveRunCeilingsUseCase
import app.knotwork.android.domain.usecases.RetrieveRelevantMemoryUseCase
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import javax.inject.Provider

/**
 * End-to-end engine verification for the SerpApi search workflow (`docs/examples/serpapi-web-search.json`)
 * covering direct root chat output formatting, nested sub-pipeline structured JSON preservation,
 * approval confirmation without model inference, and legacy `search_tool` flow regression.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class SerpApiWorkflowTest {

    private lateinit var llmEngine: LlmInferenceEngine
    private lateinit var loadModelUseCase: LoadModelUseCase
    private lateinit var mcpClient: McpClient
    private lateinit var searchTool: SearchTool
    private lateinit var chatRepository: ChatRepository
    private lateinit var pipelineRepository: PipelineRepository
    private lateinit var engine: GraphExecutionEngine
    private val savedMessages = mutableListOf<ChatMessage>()
    private val toolRiskOverridesFlow = MutableStateFlow<Map<String, ToolRisk>>(emptyMap())
    private val blockDestructiveToolsFlow = MutableStateFlow(false)
    private val serverConfig = McpServerConfig(
        url = SerpApiSearchExecutor.ENDPOINT,
        auth = McpAuth.Bearer("test-token"),
        transport = McpTransport.STREAMABLE_HTTP,
    )

    @Before
    fun setup() {
        savedMessages.clear()
        toolRiskOverridesFlow.value = emptyMap()
        blockDestructiveToolsFlow.value = false
        llmEngine = mockk(relaxed = true)
        loadModelUseCase = mockk()
        coEvery { loadModelUseCase(any()) } returns Result.Success(Unit)

        mcpClient = mockk(relaxed = true)
        searchTool = mockk(relaxed = true)
        every { searchTool.asAgentTool() } returns AgentTool(
            name = SearchTool.TOOL_NAME,
            description = SearchTool.TOOL_DESCRIPTION,
            parameters = "{}",
        )

        val settingsRepository = mockk<SettingsRepository>(relaxed = true) {
            every { mcpServers } returns MutableStateFlow(listOf(serverConfig))
            every { disabledMcpTools } returns MutableStateFlow(emptySet())
            every { disabledAppFunctions } returns MutableStateFlow(emptySet())
            every { toolRiskOverrides } returns toolRiskOverridesFlow
            every { blockDestructiveTools } returns blockDestructiveToolsFlow
            every { blockNetworkFromLocalModel } returns MutableStateFlow(false)
            every { approvedCleartextOrigins } returns MutableStateFlow(emptySet())
            every { allowedHttpDomains } returns MutableStateFlow(emptyList())
            every { toolApprovalPolicy } returns flowOf(ToolApprovalPolicy.NeverPrompt)
            every { toolCallTimeoutMs } returns flowOf(60_000L)
            every { structuredOutputMaxRepairs } returns flowOf(2)
            every { systemPromptPrefix } returns flowOf("")
            every { workspaceReadTokenBudget } returns flowOf(2_000)
            every { pipelineMaxNestingDepth } returns flowOf(3)
            every { pipelineMaxSteps } returns flowOf(50)
            every { pipelineMaxStepsBackground } returns flowOf(20)
            every { runMaxTokens } returns flowOf(100_000)
            every { runMaxTokensBackground } returns flowOf(20_000)
        }

        val networkGate = ModelNetworkGate(settingsRepository)
        val mcpPool = McpConnectionPool(
            mockk<McpClientFactory> { every { create() } returns mcpClient },
            settingsRepository,
        )
        val serpApiExecutor = SerpApiSearchExecutor(settingsRepository, networkGate, mcpPool)
        val localAppFunctionManager = mockk<LocalAppFunctionManager> {
            coEvery { getAvailableFunctions() } returns emptyList()
            coEvery { isDiscovered(any()) } returns false
        }
        val apiKeyRepository = mockk<ApiKeyRepository>(relaxed = true)
        val pipelineRunRepository = mockk<PipelineRunRepository>(relaxed = true)
        val runTraceRepository = mockk<RunTraceRepository>(relaxed = true)
        val crashReportingRepository = mockk<CrashReportingRepository>(relaxed = true)
        val localModelRepository = mockk<LocalModelRepository>(relaxed = true) {
            every { getAllModels() } returns flowOf(emptyList())
        }
        val toolRepository = ToolRepositoryImpl(
            toolSettings = settingsRepository,
            networkSettings = settingsRepository,
            mcpConnectionPool = mcpPool,
            localAppFunctionManager = localAppFunctionManager,
            apiKeyRepository = apiKeyRepository,
            searchTool = searchTool,
            localToolExecutors = mapOf(
                WebSearchTool.TOOL_NAME to serpApiExecutor,
                SearchTool.TOOL_NAME to SearchToolExecutor(searchTool),
            ),
        )

        chatRepository = mockk(relaxed = true) {
            coEvery { saveMessage(capture(savedMessages)) } returns Unit
            every { getMessagesForSession(any()) } returns flowOf(emptyList())
            coEvery { getHistorySummary(any()) } returns null
        }
        val pendingInteractionRepository = mockk<PendingInteractionRepository>(relaxed = true) {
            coEvery { getForRun(any()) } returns null
            coEvery { save(any()) } returns true
        }
        val metricsRepository = mockk<MetricsRepository>(relaxed = true)
        val approvalNotifier = mockk<ApprovalNotifier>(relaxed = true)
        val toolInvocationGate = ToolInvocationGate(
            toolRepository = toolRepository,
            toolSettings = settingsRepository,
            approvalNotifier = approvalNotifier,
            chatRepository = chatRepository,
            pendingInteractionRepository = pendingInteractionRepository,
            recordTriggerHitlEvent = mockk<RecordTriggerHitlEventUseCase>(relaxed = true),
            resolveRequestContext = ApprovalRequestContextFixtures.none(),
        )
        val toolNodeExecutor = ToolNodeExecutor(
            llmEngine = llmEngine,
            loadModelUseCase = loadModelUseCase,
            toolRepository = toolRepository,
            toolInvocationGate = toolInvocationGate,
            structuredOutputGate = StructuredOutputGate(),
            runSettings = settingsRepository,
            cloudStructuredFactory = CloudStructuredInferenceClientFactory { _, _ -> null },
        )
        pipelineRepository = mockk(relaxed = true)
        lateinit var engineRef: GraphExecutionEngine
        val nodeExecutorFactory = NodeExecutorFactory(
            inputNodeExecutor = InputNodeExecutor(),
            outputNodeExecutor = OutputNodeExecutor(llmEngine, loadModelUseCase, chatRepository, localModelRepository),
            ifConditionNodeExecutor = IfConditionNodeExecutor(mockk<EvaluateIfConditionUseCase>(relaxed = true)),
            toolNodeExecutor = toolNodeExecutor,
            liteRtNodeExecutor = LiteRtNodeExecutor(
                llmEngine,
                settingsRepository,
                metricsRepository,
                mockk(relaxed = true),
                NativeMemorySampler { 0L },
                loadModelUseCase,
            ),
            cloudLlmNodeExecutor = CloudLlmNodeExecutor(
                settingsRepository,
                apiKeyRepository,
                metricsRepository,
                mockk<KoogClientFactory>(relaxed = true),
                mockk<KoogCloudLlmModelResolver>(relaxed = true),
                mockk<NetworkActivityTracker>(relaxed = true),
            ),
            systemNodeExecutor = SystemNodeExecutor(
                llmEngine,
                loadModelUseCase,
                StructuredOutputGate(),
                settingsRepository,
                CloudStructuredInferenceClientFactory { _, _ -> null },
            ),
            queueProcessorNodeExecutor = QueueProcessorNodeExecutor(),
            summaryNodeExecutor = SummaryNodeExecutor(llmEngine, loadModelUseCase),
            clarificationNodeExecutor = ClarificationNodeExecutor(
                llmEngine,
                loadModelUseCase,
                mockk<ClarificationRepository>(relaxed = true),
                pendingInteractionRepository,
                mockk<ClarificationNotifier>(relaxed = true),
                mockk<RecordTriggerHitlEventUseCase>(relaxed = true),
            ),
            pipelineNodeExecutor = PipelineNodeExecutor(
                pipelineRepository,
                settingsRepository,
                pipelineRunRepository,
                runTraceRepository,
                Provider { engineRef },
            ),
            skillNodeExecutor = mockk<SkillNodeExecutor>(relaxed = true),
        )
        engine = testGraphExecutionEngine(
            nodeExecutorFactory = nodeExecutorFactory,
            toolNodeExecutor = toolNodeExecutor,
            chatRepository = chatRepository,
            settingsRepository = settingsRepository,
            metricsRepository = metricsRepository,
            promptTemplateEngine = PromptTemplateEngine(),
            promptVariableProviders = emptySet(),
            nodeContextBuilder = NodeContextBuilder(),
            chatHistoryWindowPlanner = ChatHistoryWindowPlanner(),
            retrieveRelevantMemoryUseCase = mockk<RetrieveRelevantMemoryUseCase>(relaxed = true),
            crashReportingRepository = crashReportingRepository,
            localModelRepository = localModelRepository,
            memoryRepository = mockk(relaxed = true),
            pipelineRunRepository = pipelineRunRepository,
            runTraceRepository = runTraceRepository,
            resolveRunCeilingsUseCase = ResolveRunCeilingsUseCase(settingsRepository),
            pendingInteractionRepository = pendingInteractionRepository,
            ceilingNotifier = mockk<CeilingNotifier>(relaxed = true),
        )
        engineRef = engine
    }

    @Test
    fun `root execution of serpapi example formats standalone clickable links in chat without loading model`() =
        runTest {
            coEvery { mcpClient.executeTool("search", any()) } returns
                """{"organic_results":[{"title":"Official source","link":"https://example.com/paper","snippet":"Abstract"}]}"""
            val exampleGraph = loadExampleGraph()
            val states = mutableListOf<AgentOrchestratorState>()

            val job = launch {
                engine("session-serp", "climate report", exampleGraph).toList(states)
            }
            runCurrent()

            val waiting = states.filterIsInstance<AgentOrchestratorState.WaitingForApproval>().single()
            assertEquals(WebSearchTool.TOOL_NAME, waiting.toolName)
            assertTrue(engine.resumeWithApproval("session-serp", waiting.requestId, isApproved = true))
            advanceUntilIdle()
            job.join()

            coVerify(exactly = 0) { loadModelUseCase(any()) }
            val agentMsg = savedMessages.single { it.isFinal }
            assertTrue(agentMsg.relayed)
            assertTrue(agentMsg.content.contains("1. [Official source](https://example.com/paper)"))
            assertTrue(agentMsg.content.contains("""https\://example\.com/paper"""))
            assertFalse(agentMsg.content.contains("\"summary\""))
            val completed = states.filterIsInstance<AgentOrchestratorState.Completed>().single()
            assertEquals(agentMsg.content, completed.finalResponse)
        }

    @Test
    fun `research draft sends each query separately and supplies both tool results to its report`() = runTest {
        val sent = mutableListOf<String>()
        val original = "晚清学术资料"
        val first = "archive registry"
        val second = "scholarly bibliography"
        val sources = mapOf(first to "https://example.com/archive", second to "https://example.com/journal")
        coEvery { mcpClient.executeTool("search", any()) } coAnswers {
            val query = JSONObject(secondArg<String>()).getJSONObject("params").getString("q")
            sent += query
            """{"organic_results":[{"title":"$query","link":"${sources.getValue(query)}","snippet":"Evidence"}]}"""
        }
        every { llmEngine.generateResponseStream(any(), any(), any()) } answers {
            val prompt = firstArg<String>()
            if (prompt.contains("JSON 字符串数组")) {
                flowOf("""["$first","$second"]""")
            } else {
                assertTrue(prompt.contains(original))
                assertTrue(prompt.contains("Tool Results"))
                sources.values.forEach { assertTrue(prompt.contains(it)) }
                flowOf(sources.values.joinToString(separator = "\n"))
            }
        }
        val draft = PipelineSearchDraft.build(
            PipelineSearchBrief("史料检索", "查找史料与论文"),
            PipelineGenerationMode.WEB_SEARCH,
            PipelineModelSelection.OnDevice("/fixture.litertlm"),
        )
        val states = mutableListOf<AgentOrchestratorState>()
        val job = launch { engine("session-research", original, draft.toGraph("research")).toList(states) }

        for (query in listOf(first, second)) {
            runCurrent()
            val waiting = states.filterIsInstance<AgentOrchestratorState.WaitingForApproval>().last()
            assertEquals(query, JSONObject(waiting.arguments).getString("query"))
            assertTrue(engine.resumeWithApproval("session-research", waiting.requestId, isApproved = true))
        }
        advanceUntilIdle()
        job.join()

        assertEquals(listOf(first, second), sent)
        val errors = states.filterIsInstance<AgentOrchestratorState.Error>()
        assertTrue("Pipeline errors: $errors", errors.isEmpty())
        val completed = states.filterIsInstance<AgentOrchestratorState.Completed>().single()
        sources.values.forEach { assertTrue(completed.finalResponse.contains(it)) }
    }

    @Test
    fun `nested serpapi sub-pipeline preserves structured JSON to parent while parent chat output formats links`() =
        runTest {
            coEvery { mcpClient.executeTool("search", any()) } returns
                """{"organic_results":[{"title":"Wiki","link":"https://en.wikipedia.org/wiki/Knot_(mathematics)?q=1","snippet":"Summary"}]}"""
            val childGraph = loadExampleGraph()
            coEvery { pipelineRepository.getPipelineById("serpapi_web_search") } returns childGraph

            val parentGraph = PipelineGraph(
                id = "parent-pipe",
                name = "Parent",
                nodes = listOf(
                    NodeModel("in", NodeType.INPUT, 0f, 0f),
                    NodeModel(
                        id = "sub",
                        type = NodeType.PIPELINE,
                        x = 100f,
                        y = 0f,
                        targetPipelineId = "serpapi_web_search",
                        contextConfig = NodeContextConfig.defaultForType(NodeType.PIPELINE),
                    ),
                    NodeModel("out", NodeType.OUTPUT, 200f, 0f, systemPrompt = null),
                ),
                connections = listOf(
                    ConnectionModel("e1", "in", "sub"),
                    ConnectionModel("e2", "sub", "out"),
                ),
            )
            val states = mutableListOf<AgentOrchestratorState>()

            val job = launch {
                engine("session-nested", "knot theory", parentGraph).toList(states)
            }
            runCurrent()

            val waiting = states.filterIsInstance<AgentOrchestratorState.WaitingForApproval>().single()
            assertTrue(engine.resumeWithApproval("session-nested", waiting.requestId, isApproved = true))
            advanceUntilIdle()
            job.join()

            val subNodeIo = states.filterIsInstance<AgentOrchestratorState.NodeIO>()
                .first { it.nodeType == "PIPELINE" }
            val structured = JSONObject(subNodeIo.output)
            assertEquals("SerpApi", structured.getString("source"))
            assertEquals(
                "https://en.wikipedia.org/wiki/Knot_(mathematics)?q=1",
                structured.getJSONArray("results").getJSONObject(0).getString("url"),
            )

            val agentMsg = savedMessages.single { it.isFinal }
            assertTrue(
                agentMsg.content.contains(
                    "1. [Wiki](https://en.wikipedia.org/wiki/Knot_(mathematics)?q=1)",
                ),
            )
        }

    @Test
    fun `legacy search_tool workflow continues to use LLM tool-argument formatting and existing behavior`() = runTest {
        coEvery { searchTool.executeSearch("Kotlin", "en") } returns "Wikipedia result for Kotlin"
        every { llmEngine.generateResponseStream(any(), any(), any()) } returns
            flowOf("""{"tool": "search_tool", "arguments": {"query": "Kotlin", "lang": "en"}}""")

        val legacyGraph = PipelineGraph(
            id = "legacy-wiki",
            name = "Legacy Wiki",
            nodes = listOf(
                NodeModel("in", NodeType.INPUT, 0f, 0f),
                NodeModel(
                    id = "tool",
                    type = NodeType.TOOL,
                    x = 100f,
                    y = 0f,
                    toolName = SearchTool.TOOL_NAME,
                    contextConfig = NodeContextConfig.defaultForType(NodeType.TOOL),
                ),
                NodeModel("out", NodeType.OUTPUT, 200f, 0f, systemPrompt = null),
            ),
            connections = listOf(
                ConnectionModel("c1", "in", "tool"),
                ConnectionModel("c2", "tool", "out"),
            ),
        )
        val states = engine("session-legacy", "Tell me about Kotlin", legacyGraph).toList()

        val completed = states.filterIsInstance<AgentOrchestratorState.Completed>().single()
        assertNotNull(completed)
        assertTrue(
            "Expected Wikipedia in '${completed.finalResponse}', states=$states",
            completed.finalResponse.contains("Wikipedia"),
        )
        coVerify(exactly = 1) { searchTool.executeSearch("Kotlin", "en") }
        coVerify(exactly = 0) { mcpClient.executeTool(any(), any()) }
        coVerify(atLeast = 1) { loadModelUseCase(any()) }
    }

    @Test
    fun `destructive risk override on SerpApi MCP key blocks execution before staging approval`() = runTest {
        blockDestructiveToolsFlow.value = true
        toolRiskOverridesFlow.value = mapOf(
            McpServerRepositoryImpl.mcpToolId(SerpApiSearchExecutor.ENDPOINT, "search") to ToolRisk.DESTRUCTIVE,
        )
        val exampleGraph = loadExampleGraph()

        val states = engine("session-blocked", "climate report", exampleGraph).toList()

        assertTrue(states.none { it is AgentOrchestratorState.WaitingForApproval })
        assertTrue(states.any { it is AgentOrchestratorState.Error })
        coVerify(exactly = 0) { mcpClient.executeTool(any(), any()) }
    }

    private fun loadExampleGraph(): PipelineGraph {
        var dir: File? = File(System.getProperty("user.dir") ?: ".")
        while (dir != null) {
            val file = File(dir, "docs/examples/serpapi-web-search.json")
            if (file.isFile) {
                val outcome = PipelineJsonSerializer.parse(file.readText()) as PipelineImportOutcome.Success
                return outcome.graph
            }
            dir = dir.parentFile
        }
        error("docs/examples/serpapi-web-search.json not found")
    }
}
