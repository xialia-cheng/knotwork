package app.knotwork.android.domain.engine.executors

import app.knotwork.android.domain.constants.DefaultPrompts
import app.knotwork.android.domain.engine.CloudErrorSanitizer
import app.knotwork.android.domain.engine.LlmInferenceEngine
import app.knotwork.android.domain.engine.structured.CloudStructuredInferenceClientFactory
import app.knotwork.android.domain.engine.structured.ReasoningBlockSplitter
import app.knotwork.android.domain.models.AgentOrchestratorState
import app.knotwork.android.domain.models.ChatMessage
import app.knotwork.android.domain.models.ConsoleEventType
import app.knotwork.android.domain.models.ExecutionScope
import app.knotwork.android.domain.models.NodeExecutionResult
import app.knotwork.android.domain.models.NodeModel
import app.knotwork.android.domain.models.NodeOutput
import app.knotwork.android.domain.models.Result
import app.knotwork.android.domain.models.Role
import app.knotwork.android.domain.repositories.ChatRepository
import app.knotwork.android.domain.repositories.LocalModelRepository
import app.knotwork.android.domain.text.SearchCitationMarkdownFormatter
import app.knotwork.android.domain.usecases.LoadModelUseCase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import timber.log.Timber
import javax.inject.Inject

/**
 * Executor for [NodeType.OUTPUT][app.knotwork.android.domain.models.NodeType.OUTPUT] nodes —
 * the terminal node of every pipeline run.
 *
 * Two modes:
 * - **With `systemPrompt`**: runs a formatting pass (cloud when [NodeModel.cloudProvider]
 *   is configured and available, otherwise local LiteRT) over the upstream `inputText`,
 *   stripping `<think>` blocks and common LLM conversational prefixes before persisting the
 *   final response as an [AGENT][app.knotwork.android.domain.models.Role.AGENT] [ChatMessage].
 * - **Without `systemPrompt`**: persists the upstream `inputText` as-is.
 */
class OutputNodeExecutor @Inject constructor(
    private val llmEngine: LlmInferenceEngine,
    private val loadModelUseCase: LoadModelUseCase,
    private val chatRepository: ChatRepository,
    private val localModelRepository: LocalModelRepository,
    private val cloudStructuredFactory: CloudStructuredInferenceClientFactory =
        CloudStructuredInferenceClientFactory { _, _ -> null },
) : NodeExecutor {
    override fun execute(
        node: NodeModel,
        inputText: String,
        sessionId: String,
        originalPrompt: String,
        runId: String?,
        scope: ExecutionScope,
    ): Flow<NodeOutput> = flow {
        val nodeSystemPrompt = node.systemPrompt
        if (!nodeSystemPrompt.isNullOrBlank()) {
            val fullPrompt = DefaultPrompts.renderTemplate(
                DefaultPrompts.Output.FORMATTING_TEMPLATE,
                mapOf(
                    "NODE_SYSTEM_PROMPT" to nodeSystemPrompt,
                    "INPUT_TEXT" to inputText,
                ),
            )

            val startTime = System.currentTimeMillis()
            val accumulatedResponse = StringBuilder()
            val onToken: suspend (String) -> Unit = { token ->
                accumulatedResponse.append(token)
                val visible = ReasoningBlockSplitter.split(accumulatedResponse.toString()).answer
                if (scope.run.depth == 0 && visible.isNotEmpty()) {
                    emit(NodeOutput.State(AgentOrchestratorState.Answering(visible, startTime)))
                } else {
                    emit(NodeOutput.State(AgentOrchestratorState.Thinking(accumulatedResponse.toString())))
                }
            }

            val providerId = node.cloudProvider?.takeIf { it.isNotBlank() }
            val resolvedCloud = if (providerId != null) {
                cloudStructuredFactory.createForConfig(providerId, onToken)
            } else {
                null
            }
            if (providerId != null && resolvedCloud == null) {
                emit(
                    NodeOutput.Console(
                        ConsoleEventType.Error,
                        "Cloud provider '$providerId' unavailable for '${node.label}'; falling back to the local model",
                    ),
                )
            }

            try {
                if (resolvedCloud != null) {
                    val (provider, cloudClient) = resolvedCloud
                    scope.inference.cloudCall(provider.id, model = null)
                    val raw = cloudClient.infer(fullPrompt, temperature = null)
                    if (accumulatedResponse.isEmpty() && raw.isNotEmpty()) {
                        accumulatedResponse.append(raw)
                    }
                    scope.run.generatingModel.apply {
                        cloudLabel = provider.id
                        localModelPath = null
                    }
                } else {
                    val loadResult = loadModelUseCase(node.modelPath)
                    if (loadResult is Result.Error) {
                        val errorMsg = "Error loading local model for output node"
                        emit(NodeOutput.State(AgentOrchestratorState.Error(errorMsg)))
                        emit(NodeOutput.Result(NodeExecutionResult(error = errorMsg)))
                        return@flow
                    }
                    scope.inference.local(llmEngine, fullPrompt).collect { token -> onToken(token) }
                }
            } catch (e: CancellationException) {
                // Preserve structured-concurrency cancellation: a broad `catch (Exception)`
                // would silently swallow cancellation and leave the parent coroutine running.
                throw e
            } catch (e: Exception) {
                val safeMessage = CloudErrorSanitizer.sanitize(e)
                Timber.tag("PipelineDebug").e(
                    "[NODE_ERR] type=%s id=%s error in OutputNodeExecutor generation: %s",
                    node.type.name,
                    node.id,
                    safeMessage,
                )
                emit(NodeOutput.State(AgentOrchestratorState.Error(safeMessage)))
                emit(NodeOutput.Result(NodeExecutionResult(error = safeMessage)))
                return@flow
            }

            val generatingModelName = if (scope.run.depth == 0) resolveGeneratingModelName(scope) else null
            val generatedText = ReasoningBlockSplitter.split(accumulatedResponse.toString().trim()).answer
            var finalOutput = if (generatedText.isNotEmpty()) generatedText else inputText

            // Heuristic cleanup for common LLM conversational fillers
            val lowerCaseOutput = finalOutput.lowercase()
            val prefixesToRemove = listOf(
                "here is the formatted output:",
                "here is the output:",
                "formatted output:",
                "here is the result:",
            )
            for (prefix in prefixesToRemove) {
                if (lowerCaseOutput.startsWith(prefix)) {
                    finalOutput = finalOutput.substring(prefix.length).trim()
                    break
                }
            }

            // Only the root run's OUTPUT writes to the user-facing chat. A nested
            // sub-pipeline OUTPUT (depth > 0) returns its text up to the parent
            // PIPELINE node via the Completed/Result below instead of flooding
            // the chat with every intermediate sub-pipeline result.
            val deliveredOutput = if (scope.run.depth == 0) {
                SearchCitationMarkdownFormatter.formatIfSearchResult(finalOutput)
            } else {
                finalOutput
            }
            if (scope.run.depth == 0) {
                chatRepository.saveMessage(
                    ChatMessage(
                        sessionId = sessionId,
                        role = Role.AGENT,
                        content = deliveredOutput,
                        timestamp = System.currentTimeMillis(),
                        modelName = generatingModelName,
                        // An empty generation falls back to the input above,
                        // which no model wrote here.
                        relayed = generatedText.isEmpty(),
                    ),
                )
            }
            emit(NodeOutput.State(AgentOrchestratorState.Completed(deliveredOutput)))
            emit(NodeOutput.Result(NodeExecutionResult(outputText = deliveredOutput)))
        } else {
            val generatingModelName = if (scope.run.depth == 0) resolveGeneratingModelName(scope) else null
            // See above: nested OUTPUTs return their text as the PIPELINE node
            // result rather than persisting a chat message.
            val deliveredOutput = if (scope.run.depth == 0) {
                SearchCitationMarkdownFormatter.formatIfSearchResult(inputText)
            } else {
                inputText
            }
            if (scope.run.depth == 0) {
                chatRepository.saveMessage(
                    ChatMessage(
                        sessionId = sessionId,
                        role = Role.AGENT,
                        content = deliveredOutput,
                        timestamp = System.currentTimeMillis(),
                        modelName = generatingModelName,
                        // Echo mode saves its input as the reply: a model's text
                        // behind a model node, a tool's result behind a TOOL.
                        relayed = !scope.inputWrittenByModel,
                    ),
                )
            }
            emit(NodeOutput.State(AgentOrchestratorState.Completed(deliveredOutput)))
            emit(NodeOutput.Result(NodeExecutionResult(outputText = deliveredOutput)))
        }
    }

    /**
     * Resolves the display name of the model that generated this answer:
     *  1. the cloud provider label recorded by a `CLOUD` answering node, else
     *  2. the on-device model name resolved from the path recorded by a `LITE_RT`
     *     answering node, else
     *  3. the active model name (legacy graphs / no recorded answering node).
     *
     * @param scope The execution scope carrying the run tree's
     *   [RunGeneratingModel][app.knotwork.android.domain.models.RunGeneratingModel].
     * @return The model display name, or `null` when none can be resolved.
     */
    private suspend fun resolveGeneratingModelName(scope: ExecutionScope): String? {
        val generating = scope.run.generatingModel
        generating.cloudLabel?.let { return it }
        generating.localModelPath?.let { path ->
            localModelRepository.getAllModels().first().firstOrNull { it.path == path }?.name?.let { return it }
        }
        return localModelRepository.getActiveModel()?.name
    }
}
