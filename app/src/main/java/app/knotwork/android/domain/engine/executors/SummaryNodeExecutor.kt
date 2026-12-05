package app.knotwork.android.domain.engine.executors

import app.knotwork.android.domain.constants.DefaultPrompts
import app.knotwork.android.domain.engine.CloudErrorSanitizer
import app.knotwork.android.domain.engine.LlmInferenceEngine
import app.knotwork.android.domain.engine.structured.CloudStructuredInferenceClientFactory
import app.knotwork.android.domain.engine.structured.ReasoningBlockSplitter
import app.knotwork.android.domain.models.AgentOrchestratorState
import app.knotwork.android.domain.models.ConsoleEventType
import app.knotwork.android.domain.models.ExecutionScope
import app.knotwork.android.domain.models.NodeExecutionResult
import app.knotwork.android.domain.models.NodeModel
import app.knotwork.android.domain.models.NodeOutput
import app.knotwork.android.domain.models.Result
import app.knotwork.android.domain.usecases.LoadModelUseCase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import timber.log.Timber
import javax.inject.Inject

/**
 * Executor for [NodeType.SUMMARY][app.knotwork.android.domain.models.NodeType.SUMMARY] nodes.
 *
 * Runs a synthesis pass (cloud when [NodeModel.cloudProvider] is configured and available,
 * otherwise the local LiteRT engine) that consolidates upstream results (`inputText`) into
 * a single coherent summary. Strips `<think>` reasoning blocks, streams terminal replies
 * live when [ExecutionScope.publishesChatReply] is true, and records model authorship.
 */
class SummaryNodeExecutor @Inject constructor(
    private val llmEngine: LlmInferenceEngine,
    private val loadModelUseCase: LoadModelUseCase,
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
        val nodeSystemPrompt = node.systemPrompt ?: DefaultPrompts.Summary.SYSTEM_FALLBACK
        val fullPrompt = if (inputText.contains(HEADER_ORIGINAL_TASK)) {
            "$nodeSystemPrompt\n\n$inputText"
        } else {
            DefaultPrompts.renderTemplate(
                DefaultPrompts.Summary.SYNTHESIS_TEMPLATE,
                mapOf(
                    "NODE_SYSTEM_PROMPT" to nodeSystemPrompt,
                    "ORIGINAL_TASK" to originalPrompt,
                    "RESULTS_OF_SUBTASKS" to inputText,
                ),
            )
        }

        val startTime = System.currentTimeMillis()
        val accumulatedResponse = StringBuilder()
        val onToken: suspend (String) -> Unit = { token ->
            accumulatedResponse.append(token)
            if (scope.publishesChatReply) {
                val visible = ReasoningBlockSplitter.split(accumulatedResponse.toString()).answer
                if (visible.isNotEmpty()) {
                    emit(NodeOutput.State(AgentOrchestratorState.Answering(visible, startTime)))
                } else {
                    emit(NodeOutput.State(AgentOrchestratorState.Thinking(accumulatedResponse.toString())))
                }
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
                    val errorMsg = "Error loading local model for summary node"
                    emit(NodeOutput.State(AgentOrchestratorState.Error(errorMsg)))
                    emit(NodeOutput.Result(NodeExecutionResult(error = errorMsg)))
                    return@flow
                }
                scope.inference.local(llmEngine, fullPrompt).collect { token -> onToken(token) }
                scope.run.generatingModel.apply {
                    localModelPath = llmEngine.currentModelPath
                    cloudLabel = null
                }
            }
        } catch (e: CancellationException) {
            // Preserve structured-concurrency cancellation: a broad `catch (Exception)`
            // would silently swallow cancellation and leave the parent coroutine running.
            throw e
        } catch (e: Exception) {
            val safeMessage = CloudErrorSanitizer.sanitize(e)
            Timber.tag("PipelineDebug").e(
                "[NODE_ERR] type=%s id=%s error in SummaryNodeExecutor generation: %s",
                node.type.name,
                node.id,
                safeMessage,
            )
            emit(NodeOutput.State(AgentOrchestratorState.Error(safeMessage)))
            emit(NodeOutput.Result(NodeExecutionResult(error = safeMessage)))
            return@flow
        }

        val split = ReasoningBlockSplitter.split(accumulatedResponse.toString().trim())
        val generatedText = split.answer
        val fullResponseText = if (generatedText.isNotEmpty()) generatedText else "No summary generated."

        emit(NodeOutput.Result(NodeExecutionResult(outputText = fullResponseText)))
    }

    private companion object {
        const val HEADER_ORIGINAL_TASK = "--- Original Task ---"
    }
}
